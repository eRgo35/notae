//! [`WebApp`]: everything the wasm bindings expose, in plain Rust. The core runs under
//! [`Driver::Pump`] on the host's thread; what it tells the host collects in an outbox the host
//! drains after each call ([`WebApp::take_outbox`]).

use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

use notae_app_core::api::{
    Action, CoreListener, Driver, Effect, NotaeCore, PdfOpenError, Snapshot,
};
use notae_app_core::data_files::{DataFiles, SqliteDataFiles};
use notae_app_core::sync::{HttpResponse, SyncTrigger};
use serde::ser::{Serialize, SerializeStruct, Serializer};

use crate::prepared::{LIBRARY_HANDLE, PreparedLibrary};

/// The prefix of the data files the host owns.
const WEB_PREFIX: &str = "web/";

/// The `web/` files [`PreparedLibrary`] owns, written only through [`WebApp::set_library`].
const LIBRARY_PREFIX: &str = "web/library-";

/// One thing the core told the host.
#[derive(Debug, Clone, PartialEq)]
pub enum Outgoing {
    /// A new state to draw (boxed: a snapshot is far larger than an effect).
    Snapshot(Box<Snapshot>),
    /// Platform work to do.
    Effect(Effect),
}

/// `{"type":"snapshot","snapshot":…}` or `{"type":"effect","effect":…}`.
impl Serialize for Outgoing {
    fn serialize<S: Serializer>(&self, serializer: S) -> Result<S::Ok, S::Error> {
        let mut object = serializer.serialize_struct("Outgoing", 2)?;
        match self {
            Self::Snapshot(snapshot) => {
                object.serialize_field("type", "snapshot")?;
                object.serialize_field("snapshot", snapshot)?;
            }
            Self::Effect(effect) => {
                object.serialize_field("type", "effect")?;
                object.serialize_field("effect", effect)?;
            }
        }
        object.end()
    }
}

/// The core's listener: keeps what it is told until the host takes it.
#[derive(Default)]
struct Outbox(Mutex<Vec<Outgoing>>);

impl Outbox {
    fn lock(&self) -> MutexGuard<'_, Vec<Outgoing>> {
        self.0.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// Empties the outbox: the effects in order, then only the newest snapshot.
    fn take(&self) -> Vec<Outgoing> {
        let items = std::mem::take(&mut *self.lock());
        let mut newest: Option<Box<Snapshot>> = None;
        let mut taken = Vec::new();
        for item in items {
            match item {
                Outgoing::Snapshot(snapshot) => {
                    if newest
                        .as_ref()
                        .is_none_or(|newest| snapshot.revision >= newest.revision)
                    {
                        newest = Some(snapshot);
                    }
                }
                Outgoing::Effect(effect) => taken.push(Outgoing::Effect(effect)),
            }
        }
        taken.extend(newest.map(Outgoing::Snapshot));
        taken
    }
}

impl CoreListener for Outbox {
    fn on_snapshot(&self, snapshot: Snapshot) {
        self.lock().push(Outgoing::Snapshot(Box::new(snapshot)));
    }

    fn on_effect(&self, effect: Effect) {
        self.lock().push(Outgoing::Effect(effect));
    }
}

fn to_json<T: Serialize>(value: &T) -> String {
    serde_json::to_string(value).unwrap_or_else(|error| {
        eprintln!("notae: cannot serialize: {error}");
        "null".to_owned()
    })
}

/// The app on the web: the core over SQLite data files and a [`PreparedLibrary`].
pub struct WebApp {
    core: Arc<NotaeCore>,
    library: Arc<PreparedLibrary>,
    files: Arc<SqliteDataFiles>,
    outbox: Arc<Outbox>,
}

impl WebApp {
    /// Opens the data files at `data_path` and the index at `index_path` (on the web the
    /// OPFS pool names `data.sqlite` and `index.sqlite`), and reloads the prepared library.
    ///
    /// # Errors
    /// When the data files cannot be opened.
    pub fn open(data_path: &str, index_path: &str) -> Result<Self, String> {
        let files = Arc::new(SqliteDataFiles::open(data_path).map_err(|error| error.to_string())?);
        let library = Arc::new(PreparedLibrary::load(
            Arc::clone(&files) as Arc<dyn DataFiles>
        ));
        let outbox = Arc::new(Outbox::default());
        let core = NotaeCore::with_data(
            Arc::clone(&files) as Arc<dyn DataFiles>,
            index_path.to_owned(),
            Driver::Pump,
            Arc::clone(&library) as _,
            Arc::clone(&outbox) as _,
        );
        Ok(Self {
            core,
            library,
            files,
            outbox,
        })
    }

    /// Applies one [`Action`] given as JSON.
    ///
    /// # Errors
    /// When the JSON is not an action.
    pub fn dispatch(&self, action_json: &str) -> Result<(), String> {
        let action: Action =
            serde_json::from_str(action_json).map_err(|error| error.to_string())?;
        self.core.dispatch(action);
        Ok(())
    }

    /// The system Back; `false` when the app has nothing to go back to.
    pub fn back(&self) -> bool {
        self.core.back()
    }

    /// Does the core's background work; `true` when it did any, so the host pumps again.
    pub fn pump(&self) -> bool {
        self.core.pump()
    }

    /// The outbox as a JSON array, emptied: effects in order, then only the newest snapshot.
    pub fn take_outbox(&self) -> String {
        to_json(&self.outbox.take())
    }

    /// The current snapshot as JSON.
    pub fn snapshot_json(&self) -> String {
        to_json(&self.core.snapshot())
    }

    /// Replaces the prepared library ([`PreparedLibrary::set`]).
    ///
    /// # Errors
    /// Why the manifest was refused or could not be saved.
    pub fn set_library(&self, manifest_json: &str, sidecar: Option<&[u8]>) -> Result<(), String> {
        self.library.set(manifest_json, sidecar)
    }

    /// The prepared library's manifest as JSON, `None` without one.
    pub fn library_manifest(&self) -> Option<String> {
        self.library.manifest_json()
    }

    /// Forgets the prepared library.
    ///
    /// # Errors
    /// When its data files cannot be removed.
    pub fn clear_library(&self) -> Result<(), String> {
        self.library.clear().map_err(|error| error.to_string())
    }

    /// Opens the prepared library, named `display_name`, as the library folder.
    pub fn library_root_picked(&self, display_name: String) {
        self.core
            .library_root_picked(display_name, LIBRARY_HANDLE.to_owned());
    }

    /// The PDF from `Effect::OpenPdf` opened (`None`), or why not, as a [`PdfOpenError`] in JSON.
    ///
    /// # Errors
    /// When the JSON is not a [`PdfOpenError`].
    pub fn pdf_opened(&self, error_json: Option<&str>) -> Result<(), String> {
        let error = error_json
            .map(serde_json::from_str::<PdfOpenError>)
            .transpose()
            .map_err(|error| error.to_string())?;
        self.core.pdf_opened(error);
        Ok(())
    }

    /// The export from `Effect::WriteExport` was saved (`None`), or why not.
    pub fn file_written(&self, error: Option<String>) {
        self.core.file_written(error);
    }

    /// The text of the file chosen after `Effect::PickImportFile`: an export or a shared set.
    pub fn import_file_read(&self, text: String) {
        self.core.import_file_read(text);
    }

    /// The file chosen after `Effect::PickImportFile` could not be read, with the browser's message.
    pub fn import_file_failed(&self, detail: String) {
        self.core.import_file_failed(detail);
    }

    /// The scores whose text or thumbnail the host should supply, as a JSON array.
    pub fn backfill_needed_json(&self) -> String {
        to_json(&self.core.backfill_needed())
    }

    /// Stores page texts given as `[[note_key, text], …]`; returns how many were applied.
    ///
    /// # Errors
    /// When the JSON is not such an array.
    pub fn store_page_texts(&self, texts_json: &str) -> Result<usize, String> {
        let texts: Vec<(String, String)> =
            serde_json::from_str(texts_json).map_err(|error| error.to_string())?;
        Ok(self.core.store_page_texts(texts))
    }

    /// Stores a score's first-page PNG.
    ///
    /// # Errors
    /// When `note_key` is not a content key or the bytes cannot be written.
    pub fn store_thumbnail(&self, note_key: &str, png: &[u8]) -> Result<(), String> {
        self.core
            .store_thumbnail(note_key, png)
            .map_err(|error| error.to_string())
    }

    /// Reads a data file the host may see: names under `thumbnails/` or `web/` only; else `None`.
    pub fn read_data(&self, name: &str) -> Option<Vec<u8>> {
        if !(name.starts_with("thumbnails/") || name.starts_with(WEB_PREFIX)) {
            return None;
        }
        self.files
            .read(name)
            .inspect_err(|error| eprintln!("notae: cannot read {name}: {error}"))
            .ok()
            .flatten()
    }

    /// Writes a data file the host owns: names under `web/` only, except `web/library-*`.
    ///
    /// # Errors
    /// When the name is not the host's or the bytes cannot be written.
    pub fn write_data(&self, name: &str, bytes: &[u8]) -> Result<(), String> {
        if !name.starts_with(WEB_PREFIX) || name.starts_with(LIBRARY_PREFIX) {
            return Err(format!("{name:?} is not a host data file"));
        }
        self.files
            .write(name, bytes)
            .map_err(|error| error.to_string())
    }

    /// Starts a sync chain on `server` and its first round; the `SyncError` as JSON when it is
    /// refused at once.
    pub fn sync_create(&self, server: String) -> Option<String> {
        self.core.sync_create(server).as_ref().map(to_json)
    }

    /// Joins the chain of `words` on `server` and begins its first round; the `SyncError` as JSON
    /// when it is refused at once.
    pub fn sync_join(&self, server: String, words: String) -> Option<String> {
        self.core.sync_join(server, words).as_ref().map(to_json)
    }

    /// Turns sync back on from the kept secret, at start.
    pub fn sync_resume(&self, server: String, seed_hex: String) {
        self.core.sync_resume(server, seed_hex);
    }

    /// Starts a round for `trigger`, a `SyncTrigger`'s name; `false` when none started.
    pub fn sync_start_round(&self, trigger: &str) -> bool {
        let trigger = match trigger {
            "Foreground" => SyncTrigger::Foreground,
            "LocalChange" => SyncTrigger::LocalChange,
            "Manual" => SyncTrigger::Manual,
            _ => {
                eprintln!("notae: no such sync trigger: {trigger}");
                return false;
            }
        };
        self.core.sync_start_round(trigger)
    }

    /// The round's next `HttpRequest` as JSON, `None` when the round is over or none runs.
    pub fn sync_next_request_json(&self) -> Option<String> {
        self.core.sync_next_request().as_ref().map(to_json)
    }

    /// The server's answer to the last request.
    pub fn sync_handle_response(&self, status: u16, body: String) {
        self.core
            .sync_handle_response(HttpResponse { status, body });
    }

    /// The last request got no answer, with the browser's message.
    pub fn sync_transport_failed(&self, detail: String) {
        self.core.sync_transport_failed(detail);
    }

    /// The sync code's 24 words, while sync is on.
    pub fn sync_words(&self) -> Option<String> {
        self.core.sync_words()
    }

    /// The sync code as a `QrMatrix` in JSON, while sync is on.
    pub fn sync_qr_json(&self) -> Option<String> {
        self.core.sync_qr().as_ref().map(to_json)
    }

    /// The `QrPayload` as JSON of a Notae sync code in a grayscale frame, `None` without one.
    pub fn sync_decode_qr_json(&self, gray: &[u8], width: u32, height: u32) -> Option<String> {
        self.core
            .sync_decode_qr(gray.to_vec(), width, height)
            .as_ref()
            .map(to_json)
    }

    /// Chooses what syncs.
    ///
    /// # Errors
    /// When the JSON is not a `SyncKinds`.
    pub fn sync_set_kinds_json(&self, kinds_json: &str) -> Result<(), String> {
        self.core
            .sync_set_kinds(serde_json::from_str(kinds_json).map_err(|error| error.to_string())?);
        Ok(())
    }

    /// Turns sync off on this device; the data stays.
    pub fn sync_leave(&self) {
        self.core.sync_leave();
    }

    /// Begins the round that deletes the chain on the server; `false` when none started.
    pub fn sync_delete_chain(&self) -> bool {
        self.core.sync_delete_chain()
    }
}
