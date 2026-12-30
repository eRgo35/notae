//! The UniFFI API the Kotlin app talks to: one [`NotaeCore`] object.
//!
//! Kotlin builds it with the app's data directory, its [`PlatformLibrary`] and a
//! [`CoreListener`]. It reports what the user did with [`NotaeCore::dispatch`] and
//! [`NotaeCore::back`], and the outcome of platform work it was asked for with the other
//! methods. The core answers with a [`Snapshot`] after every change and asks for platform work
//! with an [`Effect`].
//!
//! # Threads
//!
//! The state lives behind one mutex. [`NotaeCore::dispatch`] applies an action under it,
//! releases it, then calls the listener on the caller's thread; it never calls the
//! [`PlatformLibrary`] and never waits for a platform call: the worker holds the library
//! source's lock while it calls the platform, and nothing on this path takes that lock. A core
//! thread (`notae-core`) opens the library root (the only
//! [`PlatformLibrary::check_root`] call), drains the operation worker's events, applies each
//! batch under the lock and pushes a snapshot after releasing it. The worker thread makes every
//! other platform call. Because the listener is never called with the lock held, it may call
//! back into the core. Snapshots from different threads can arrive out of order: keep the one
//! with the highest [`Snapshot::revision`]. Dropping the last reference stops the core thread
//! and the worker.
//!
//! Under [`Driver::Pump`] (the web) there are no threads: the host calls [`NotaeCore::pump`],
//! which does the core thread's and the worker's work on the host's thread.
//!
//! # Data directory
//!
//! `recent.txt`, `ui-prefs.txt`, `favorites.json`, `score-notes.json`, `sets.json`, `index.sqlite`, `thumbnails/`,
//! and `library-root.json`, the open folder, so a new core over the same directory reopens it.
//! `pending-set.json` is a received shared set waiting for the confirmation, so it outlives the
//! process. `sync-state.json` is what sync knows about its chain while it is on.
//!
//! # Sync
//!
//! The `sync_*` methods drive the sync engine (`crate::sync`) under the same lock; none calls
//! the platform. The host keeps the seed ([`Effect::StoreSyncSecret`],
//! [`Effect::ForgetSyncSecret`]) and hands it back with [`NotaeCore::sync_resume`] at start. A
//! round: [`NotaeCore::sync_start_round`] (or `sync_create` / `sync_join`, which begin their
//! first round), then loop [`NotaeCore::sync_next_request`] → send it (no redirects) →
//! [`NotaeCore::sync_handle_response`] or [`NotaeCore::sync_transport_failed`], until
//! `sync_next_request` is `None`. Pulled changes are saved before the round goes on, and each
//! answer pushes a snapshot. [`Effect::SyncSoon`] asks for a round after a local change.

mod action;
mod effect;
mod snapshot;

use std::io;
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};
use std::thread::{self, JoinHandle};
use std::time::Duration;
use web_time::Instant;

use notae_domain::{IndexStatus, Sha256Digest};
use notae_index::IndexStore;
use notae_sync::Kind;

pub use action::Action;
pub use effect::Effect;
pub use snapshot::{
    AddPicker, AddToSetSheet, Banner, ComposerEntry, DeleteSetConfirmation, Edited, ExportStatus,
    ImportConfirmation, ImportError, ImportStatus, LayoutPrefs, LibraryLayout, LibrarySection,
    LineFile, MetadataDraft, Origin, PageSpan, PdfOpenError, PositionOf, RemoveItemConfirmation,
    Row, ScanSummary, Screen, SearchBox, SearchScope, SectionEntry, SectionTitle, Selection,
    SetCard, SetChoice, SetDialog, SetEntry, SettingsInfo, SetupError, SetupScreen,
    SharedSetReview, Snapshot, Snippet, StatusMessage, Subtitle, UnmatchedPiece, VersionName,
    Viewer, ViewerBarNote, ViewerNotes, ViewerVersion,
};

use crate::backup::{BackupError, ImportFile};
use crate::data_files::{DataFiles, FsDataFiles};
use crate::operations::events::OperationEvent;
use crate::operations::rescan::{OperationController, apply_host_text};
use crate::overlays::Overlay;
use crate::pdf_pages::PdfError;
use crate::platform::{PlatformCatalog, PlatformLibrary};
use crate::sets::SetFields;
use crate::state::{EventError, Transition, UiEvent};
use crate::storage::{LibraryRoot, LibraryRootId, LibrarySource, SharedLibraryCatalog};
use crate::storage::{StorageError, StorageState};
use crate::store_file::StoreFile;
use crate::sync::{
    HttpRequest, HttpResponse, LocalRecord, QrMatrix, QrPayload, SyncEngine, SyncError, SyncInfo,
    SyncKinds, SyncOutcome, SyncPhase, SyncTrigger, qr_decode,
};
use crate::text::Failure;
use crate::thumbnails::ThumbnailCache;
use crate::ui::browse;
use crate::ui::metadata_editor::EditableMetadata;
use crate::ui::search::UiError;
use crate::ui::{
    AutomaticScan, DeletionLog, SetMove, StartupPresentation, StorageStateKindView, UiModel,
};
use crate::ui_prefs::OpenScoresIn;

/// How long the core thread waits for a worker event before it checks for other work.
const POLL: Duration = Duration::from_millis(50);

/// The file that remembers the open library folder.
const ROOT_FILE: &str = "library-root.json";

/// The file that keeps a shared set waiting for the confirmation.
const PENDING_SET_FILE: &str = "pending-set.json";

/// Where the privacy policy (`PRIVACY.md`) is published, for Settings' "Privacy policy".
pub const PRIVACY_POLICY_URL: &str = "https://notae.c2yz.com/privacy/";

/// What the core tells Kotlin. Both methods may be called on any thread.
#[uniffi::export(with_foreign)]
pub trait CoreListener: Send + Sync {
    /// The state changed; draw `snapshot` unless a newer revision is already shown.
    fn on_snapshot(&self, snapshot: Snapshot);

    /// Do this platform work.
    fn on_effect(&self, effect: Effect);
}

/// How the core does its background work.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Driver {
    /// A core thread and a worker thread, as on Android.
    Threads,
    /// No threads: the host calls [`NotaeCore::pump`], and all work runs on its thread (the web).
    Pump,
}

/// The drawings an action may change, to tell whether sync has something new.
enum DrawnOn {
    /// A set item's own: `(set id, item id)`.
    Item(String, String),
    /// A score's, by content key.
    Score(String),
}

/// A score the host should complete after a scan on a platform that cannot read PDFs during one.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize)]
pub struct Backfill {
    /// The SHA-256 content key.
    pub note_key: String,
    /// Where the PDF is in the library folder.
    pub relative_path: String,
    /// Status `OcrPending`: the text layer was never read.
    pub needs_text: bool,
    /// No thumbnail stored.
    pub needs_thumbnail: bool,
}

/// The app's state and logic, owned by the Kotlin view model.
#[derive(uniffi::Object)]
pub struct NotaeCore {
    shared: Arc<Shared>,
    core_thread: Option<JoinHandle<()>>,
}

#[uniffi::export]
impl NotaeCore {
    /// Loads the stores in `data_dir` and reopens the saved library folder, if any, on the core
    /// thread. Until that check finishes the snapshot shows [`Screen::Loading`].
    #[uniffi::constructor]
    pub fn new(
        data_dir: String,
        platform: Arc<dyn PlatformLibrary>,
        listener: Arc<dyn CoreListener>,
    ) -> Arc<Self> {
        let data_dir = PathBuf::from(data_dir);
        let index_path = data_dir.join("index.sqlite").to_string_lossy().into_owned();
        let files = match FsDataFiles::new(data_dir) {
            Ok(files) => Some(Arc::new(files) as Arc<dyn DataFiles>),
            Err(error) => {
                eprintln!("notae: cannot use the data directory: {error}");
                None
            }
        };
        Self::build(files, index_path, Driver::Threads, platform, listener)
    }

    /// Applies a user action, then sends the snapshot and any effects it asks for.
    pub fn dispatch(&self, action: Action) {
        let (snapshot, effects) = {
            let mut state = self.shared.lock();
            let drawn = match &action {
                Action::SaveOverlay {
                    set_id, item_id, ..
                }
                | Action::SetOverlaySetOnly {
                    set_id, item_id, ..
                } => Some(DrawnOn::Item(set_id.clone(), item_id.clone())),
                Action::SaveScoreOverlay { note_key, .. } => Some(DrawnOn::Score(note_key.clone())),
                _ => None,
            };
            let before = state.synced_data(drawn.as_ref());
            let mut effects = state.apply(action);
            if before.is_some() && state.synced_data(drawn.as_ref()) != before {
                effects.push(Effect::SyncSoon);
            }
            (state.next_snapshot(), effects)
        };
        self.shared.listener.on_snapshot(snapshot);
        for effect in effects {
            self.shared.listener.on_effect(effect);
        }
    }

    /// Closes the innermost thing open: the viewer, a sheet, a dialog, a chosen search result's
    /// details (back to Search), search or settings, the details below them, then reorder mode,
    /// then an open set (back to the list of sets), then any section other than All (back to the
    /// library). Returns `false` when nothing is left, so Kotlin lets the system finish the
    /// activity.
    pub fn back(&self) -> bool {
        let snapshot = {
            let mut state = self.shared.lock();
            if !state.back() {
                return false;
            }
            state.next_snapshot()
        };
        self.shared.listener.on_snapshot(snapshot);
        true
    }

    /// The current state, for the first frame.
    pub fn snapshot(&self) -> Snapshot {
        self.shared.lock().snapshot()
    }

    /// The folder picker returned a folder, with its permission already taken. The core thread
    /// (or the next [`NotaeCore::pump`]) checks and opens it, and saves it for the next launch.
    pub fn library_root_picked(&self, display_name: String, handle: String) {
        self.shared.lock().open_request = Some((
            LibraryRoot::new(display_name, handle),
            AutomaticScan::Opened,
        ));
        if let Some(core_thread) = &self.core_thread {
            core_thread.thread().unpark();
        }
    }

    /// The folder picker could not run, or its folder could not be kept. The setup screen shows
    /// `detail` as a storage error, whether or not a library was open, as 0.3.0 did.
    pub fn library_root_pick_failed(&self, detail: String) {
        let snapshot = {
            let mut state = self.shared.lock();
            state
                .model
                .set_storage(StorageState::Error(StorageError::Other(detail)));
            state.next_snapshot()
        };
        self.shared.listener.on_snapshot(snapshot);
    }

    /// The export from [`Effect::WriteExport`] was saved (`None`), or failed with the
    /// platform's message. A cancelled save-file picker reports nothing.
    pub fn file_written(&self, error: Option<String>) {
        let snapshot = {
            let mut state = self.shared.lock();
            state.export = Some(match error {
                None => {
                    log_prefs(state.model.record_export());
                    ExportStatus::Exported
                }
                Some(detail) => ExportStatus::Failed { detail },
            });
            state.next_snapshot()
        };
        self.shared.listener.on_snapshot(snapshot);
    }

    /// The file chosen after [`Effect::PickImportFile`] was read. An export file or a shared set
    /// waits for the confirmation ([`Snapshot::import_confirmation`]), a shared set until the
    /// library is up with its whole rows: a shared set closes Search, so they come back. Any other
    /// file is reported in [`SettingsInfo::import_status`].
    pub fn import_file_read(&self, text: String) {
        let snapshot = {
            let mut state = self.shared.lock();
            match crate::backup::parse_import(&text) {
                Ok(file) => {
                    if matches!(file, ImportFile::Set(_))
                        && matches!(state.model.state().screen(), crate::state::Screen::Search)
                    {
                        state.close_search();
                    }
                    state.import_status = None;
                    state.hold_import(file, &text);
                }
                Err(error) => {
                    state.take_pending_import();
                    state.import_status = Some(ImportStatus::Failed {
                        error: error.into(),
                    });
                }
            }
            state.next_snapshot()
        };
        self.shared.listener.on_snapshot(snapshot);
    }

    /// The open-file picker from [`Effect::PickImportFile`] could not run, or its file could not
    /// be read, with the platform's message. A cancelled picker reports nothing.
    pub fn import_file_failed(&self, detail: String) {
        let snapshot = {
            let mut state = self.shared.lock();
            state.take_pending_import();
            state.import_status = Some(ImportStatus::Failed {
                error: ImportError::Unreadable { detail },
            });
            state.next_snapshot()
        };
        self.shared.listener.on_snapshot(snapshot);
    }

    /// The PDF from [`Effect::OpenPdf`] opened (`None`), or why it did not. An opened score
    /// joins Recent; a failure is shown until the next successful open.
    pub fn pdf_opened(&self, error: Option<PdfOpenError>) {
        let (snapshot, effects) = {
            let mut state = self.shared.lock();
            let before = state.synced_data(None);
            let opened = state.opening_pdf.take();
            match error {
                None => {
                    state.model.set_pdf_launch_error(None);
                    if let Some(note_key) = opened
                        && let Err(error) = state.model.record_opened(&note_key)
                    {
                        eprintln!("notae: cannot save recent scores: {error}");
                    }
                }
                Some(error) => state.model.set_pdf_launch_error(Some(error.into())),
            }
            let changed = before.is_some() && state.synced_data(None) != before;
            (state.next_snapshot(), changed.then_some(Effect::SyncSoon))
        };
        self.shared.listener.on_snapshot(snapshot);
        if let Some(effect) = effects {
            self.shared.listener.on_effect(effect);
        }
    }

    /// Starts a new sync chain on `server` and its first round, which pushes the settings and
    /// ends with [`Effect::StoreSyncSecret`]. `None` when the round began; nothing is sent until
    /// [`NotaeCore::sync_next_request`].
    pub fn sync_create(&self, server: String) -> Option<SyncError> {
        self.shared
            .sync_step(Some(SyncError::Storage), |engine, _| {
                (engine.create(&server).err(), Vec::new())
            })
    }

    /// Joins the chain of the 24 `words` on `server` and begins its first round, which pulls and
    /// ends with [`Effect::StoreSyncSecret`]. A code the server does not know ends it with
    /// [`SyncError::NoChain`], sync off and nothing local changed. `None` when the round began.
    pub fn sync_join(&self, server: String, words: String) -> Option<SyncError> {
        self.shared
            .sync_step(Some(SyncError::Storage), |engine, _| {
                (engine.join(&server, &words).err(), Vec::new())
            })
    }

    /// Turns sync on with the seed the host kept, at start. A seed or address that does not
    /// read leaves sync off and asks for [`Effect::ForgetSyncSecret`].
    pub fn sync_resume(&self, server: String, seed_hex: String) {
        self.shared.sync_step((), |engine, _| {
            let outcomes = match engine.resume(&server, &seed_hex) {
                Ok(()) => Vec::new(),
                Err(error) => {
                    eprintln!("notae: the kept sync secret does not open: {error:?}");
                    vec![SyncOutcome::ForgetSecret]
                }
            };
            ((), outcomes)
        });
    }

    /// Starts a round, with the core's clock. False when sync is off, a round runs, or a
    /// [`SyncTrigger::Foreground`] round ran less than three minutes ago.
    pub fn sync_start_round(&self, trigger: SyncTrigger) -> bool {
        self.shared.sync_step(false, |engine, _| {
            (
                engine.start_round(trigger, crate::clock::unix_now_ms()),
                Vec::new(),
            )
        })
    }

    /// The round's next request for the host to send, or `None` when no round runs (always
    /// while sync is off) or the round is over.
    pub fn sync_next_request(&self) -> Option<HttpRequest> {
        let mut state = self.shared.lock();
        let engine = state.sync.clone()?;
        let mut engine = lock_engine(&engine);
        engine.next_request(&state.model.sync_stores())
    }

    /// The server's answer to the last request. Changed stores are saved, and a snapshot and
    /// any effects follow.
    pub fn sync_handle_response(&self, response: HttpResponse) {
        self.shared.sync_step((), |engine, model| {
            let outcomes = engine.handle_response(
                response,
                &mut model.sync_stores(),
                crate::clock::unix_now_ms(),
            );
            ((), outcomes)
        });
    }

    /// The last request could not be sent or answered (`detail` is the host's message): the
    /// round ends with [`SyncError::Offline`].
    pub fn sync_transport_failed(&self, detail: String) {
        self.shared.sync_step((), |engine, _| {
            engine.transport_failed(detail);
            ((), Vec::new())
        });
    }

    /// The handle of the open library, as [`NotaeCore::library_root_picked`] got it; `None`
    /// while none is open. Settings tells a ZIP or link library from a folder by it.
    pub fn library_handle(&self) -> Option<String> {
        self.shared.lock().model.library_root_handle()
    }

    /// The sync code's 24 words, while sync is on.
    pub fn sync_words(&self) -> Option<String> {
        let engine = self.shared.lock().sync.clone()?;
        lock_engine(&engine).words()
    }

    /// The QR code with the server address and the sync code, while sync is on.
    pub fn sync_qr(&self) -> Option<QrMatrix> {
        let engine = self.shared.lock().sync.clone()?;
        lock_engine(&engine).qr()
    }

    /// Finds a Notae sync code in an 8-bit grayscale camera frame (row-major, `width * height`
    /// bytes); `None` when there is none.
    pub fn sync_decode_qr(&self, gray: Vec<u8>, width: u32, height: u32) -> Option<QrPayload> {
        qr_decode(&gray, width, height)
    }

    /// Chooses what syncs; a kind turned on is pulled again from the start on the next round.
    pub fn sync_set_kinds(&self, kinds: SyncKinds) {
        self.shared.sync_step((), |engine, _| {
            engine.set_kinds(kinds);
            ((), Vec::new())
        });
    }

    /// Turns sync off on this device and asks for [`Effect::ForgetSyncSecret`]; the data stays,
    /// here and on the server.
    pub fn sync_leave(&self) {
        self.shared.sync_step((), |engine, _| ((), engine.leave()));
    }

    /// Begins a round that deletes the chain on the server; it ends with sync off and
    /// [`Effect::ForgetSyncSecret`]. False when sync is not on or a round runs.
    pub fn sync_delete_chain(&self) -> bool {
        self.shared
            .sync_step(false, |engine, _| (engine.delete_chain(), Vec::new()))
    }
}

impl NotaeCore {
    /// Not exported to Kotlin. Loads the stores in `files` and reopens the saved library folder,
    /// if any, on the core thread or, under [`Driver::Pump`], on the next [`NotaeCore::pump`].
    /// `index_path` is handed to `IndexStore::open` (a file path on Android, a name in the OPFS
    /// pool on the web).
    pub fn with_data(
        files: Arc<dyn DataFiles>,
        index_path: String,
        driver: Driver,
        platform: Arc<dyn PlatformLibrary>,
        listener: Arc<dyn CoreListener>,
    ) -> Arc<Self> {
        Self::build(Some(files), index_path, driver, platform, listener)
    }

    /// Pump driver: opens a requested library, runs the worker's queued commands, applies its
    /// events and expires an old result, then pushes one snapshot if anything changed.
    /// Returns `true` when it did any work, so the host can pump again.
    ///
    /// A scan runs in parts, one per pump: its start (listing, planning) is one, and then each
    /// pump writes additions and indexes files for about 50 ms, so a host on one thread can
    /// answer between them. While a scan runs the worker takes no other command; those queued
    /// run after it, as on the threaded worker. Never holds the lock
    /// while calling the listener, so the listener may call back into the core, `pump`
    /// included. A panic in the worker (a platform call) propagates to the caller.
    ///
    /// Host contract: pump after every call that changes state, and on a timer (the finished
    /// result banner expires in a tick). A platform call must not re-enter `pump`: the run
    /// holds the worker-state lock, and a re-entrant lock panics on wasm. When a library is
    /// replaced, its scan stops and its queued metadata saves run first; its other queued
    /// commands are dropped.
    /// Threads driver: returns `false` and does nothing.
    pub fn pump(&self) -> bool {
        if self.shared.driver != Driver::Pump {
            return false;
        }
        let ran = self.shared.worker_run_pending();
        self.shared.tick(None) || ran
    }

    /// Pump driver: every indexed score with status Ready or OcrPending that needs text or a
    /// thumbnail, in library order. Empty under the Threads driver or with no library open.
    pub fn backfill_needed(&self) -> Vec<Backfill> {
        let (controller, thumbnails) = {
            let state = self.shared.lock();
            (
                state.operations.clone(),
                state.model.thumbnail_cache().cloned(),
            )
        };
        let Some(controller) = controller else {
            return Vec::new();
        };
        let notes = match controller.with_index(IndexStore::list_all) {
            Some(Ok(notes)) => notes,
            Some(Err(error)) => {
                eprintln!("notae: cannot list scores to complete: {error}");
                return Vec::new();
            }
            None => return Vec::new(),
        };
        // One directory read instead of a check per score.
        let rendered = thumbnails.as_ref().map(ThumbnailCache::rendered_keys);
        notes
            .iter()
            .filter(|note| matches!(note.status(), IndexStatus::Ready | IndexStatus::OcrPending))
            .filter_map(|note| {
                let note_key = note.fingerprint().sha256().to_string();
                let needs_text = note.status() == IndexStatus::OcrPending;
                let needs_thumbnail = rendered
                    .as_ref()
                    .is_some_and(|rendered| !rendered.contains(&note_key));
                (needs_text || needs_thumbnail).then(|| Backfill {
                    note_key,
                    relative_path: note.path().as_str().to_owned(),
                    needs_text,
                    needs_thumbnail,
                })
            })
            .collect()
    }

    /// Stores text the host read (`(note_key, raw text)`; the core normalizes it), then refreshes
    /// the rows with one `set_search` of the current query; the next `pump` sends the snapshot.
    /// Unknown keys and blank texts are skipped. Returns how many were applied.
    pub fn store_page_texts(&self, texts: Vec<(String, String)>) -> usize {
        let Some(controller) = self.shared.lock().operations.clone() else {
            return 0;
        };
        let applied = controller
            .with_index(|local| {
                texts
                    .into_iter()
                    .filter(|(_, text)| !text.trim().is_empty())
                    .filter_map(|(key, text)| {
                        let hash = key.parse::<Sha256Digest>().ok()?;
                        apply_host_text(local, &hash, text)
                            .inspect_err(|error| {
                                eprintln!("notae: cannot store the text of {key}: {error}");
                            })
                            .ok()
                    })
                    .filter(|applied| *applied)
                    .count()
            })
            .unwrap_or(0);
        if applied > 0 {
            let state = self.shared.lock();
            let search = state.model.state().search();
            let (query, scope) = (search.query.clone(), search.scope);
            state.search(|controller| controller.set_search(query, scope));
        }
        applied
    }

    /// Stores a first-page PNG through `ThumbnailCache::store` and pushes one snapshot.
    ///
    /// # Errors
    /// A platform error when there are no data files, `note_key` is not a content key, or the
    /// bytes cannot be written.
    pub fn store_thumbnail(&self, note_key: &str, png: &[u8]) -> Result<(), PdfError> {
        let cache = self
            .shared
            .lock()
            .model
            .thumbnail_cache()
            .cloned()
            .ok_or_else(|| PdfError::Platform("no data files to keep thumbnails in".to_owned()))?;
        cache.store(note_key, png)?;
        let snapshot = self.shared.lock().next_snapshot();
        self.shared.listener.on_snapshot(snapshot);
        Ok(())
    }

    /// Without `files` (the data directory is unusable) the stores live in memory only.
    fn build(
        files: Option<Arc<dyn DataFiles>>,
        index_path: String,
        driver: Driver,
        platform: Arc<dyn PlatformLibrary>,
        listener: Arc<dyn CoreListener>,
    ) -> Arc<Self> {
        let mut model = UiModel::new();
        let store = |name: &str| {
            files
                .as_ref()
                .map(|files| StoreFile::new(Arc::clone(files), name))
        };
        let root_file = store(ROOT_FILE);
        let pending_set_file = store(PENDING_SET_FILE);
        if let Some(files) = &files {
            model.set_data_files(Arc::clone(files));
        }
        // Sync keeps `sync-state.json` next to the stores, so it needs the data folder.
        let sync = files
            .as_ref()
            .map(|files| Arc::new(Mutex::new(SyncEngine::load(Arc::clone(files)))));
        if let Some(engine) = &sync {
            model.set_deletion_log(Arc::new(SyncDeletions(Arc::clone(engine))));
        }
        let saved_root = root_file.as_ref().and_then(load_root);
        if saved_root.is_none() {
            model.finish_startup_without_library();
        }
        let shared = Arc::new(Shared {
            state: Mutex::new(CoreState {
                model,
                operations: None,
                root: None,
                open_request: saved_root.map(|root| (root, AutomaticScan::Restored)),
                revision: 0,
                set_dialog: None,
                export: None,
                opening_pdf: None,
                pending_import: pending_set_file.as_ref().and_then(load_pending_set),
                pending_set_file,
                import_status: None,
                result_over_search: false,
                sync,
            }),
            platform,
            listener,
            root_file,
            index_path,
            driver,
            stop: AtomicBool::new(false),
        });
        let core_thread = match driver {
            Driver::Threads => spawn_core_thread(&shared),
            Driver::Pump => None,
        };
        Arc::new(Self {
            shared,
            core_thread,
        })
    }
}

/// Starts the core thread; without it no library can open, which the setup screen says.
fn spawn_core_thread(shared: &Arc<Shared>) -> Option<JoinHandle<()>> {
    let core_thread = thread::Builder::new().name("notae-core".to_owned()).spawn({
        let shared = Arc::clone(shared);
        move || shared.run()
    });
    match core_thread {
        Ok(handle) => Some(handle),
        Err(error) => {
            let mut state = shared.lock();
            state.open_request = None;
            state
                .model
                .set_storage(StorageState::Error(StorageError::Other(error.to_string())));
            None
        }
    }
}

impl Drop for NotaeCore {
    fn drop(&mut self) {
        self.shared.stop.store(true, Ordering::Release);
        // A running scan would hold the worker, and so this drop, until it finished.
        if let Some(operations) = &self.shared.lock().operations {
            let _ = operations.cancel();
        }
        if let Some(core_thread) = self.core_thread.take() {
            core_thread.thread().unpark();
            // A listener that drops the last reference from a callback runs on the core thread,
            // which stops by itself once it returns.
            if core_thread.thread().id() != thread::current().id() {
                let _ = core_thread.join();
            }
        }
    }
}

/// What the core thread and the calls from Kotlin share.
struct Shared {
    state: Mutex<CoreState>,
    platform: Arc<dyn PlatformLibrary>,
    listener: Arc<dyn CoreListener>,
    /// Remembers the open library folder ([`ROOT_FILE`]); `None` without data files.
    root_file: Option<StoreFile>,
    index_path: String,
    driver: Driver,
    stop: AtomicBool,
}

impl Shared {
    fn lock(&self) -> MutexGuard<'_, CoreState> {
        self.state.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// Runs `step` on the sync engine with the model under the lock, saves what it changed,
    /// then, after releasing the lock, sends the snapshot and the effects. Without an engine
    /// (no data folder) returns `none` and sends nothing.
    fn sync_step<T>(
        &self,
        none: T,
        step: impl FnOnce(&mut SyncEngine, &mut UiModel) -> (T, Vec<SyncOutcome>),
    ) -> T {
        let (value, snapshot, effects) = {
            let mut state = self.lock();
            let Some(engine) = state.sync.clone() else {
                return none;
            };
            let (value, effects) = {
                let mut engine = lock_engine(&engine);
                let (value, outcomes) = step(&mut engine, &mut state.model);
                (value, state.sync_effects(&mut engine, outcomes))
            };
            (value, state.next_snapshot(), effects)
        };
        self.listener.on_snapshot(snapshot);
        for effect in effects {
            self.listener.on_effect(effect);
        }
        value
    }

    /// The core thread: does the core's work until the core is dropped.
    fn run(&self) {
        while !self.stop.load(Ordering::Acquire) {
            self.tick(Some(POLL));
        }
    }

    /// Runs the open worker's queued commands, outside the lock; `true` when it ran any. Only
    /// an inline worker ([`Driver::Pump`]) has any. A worker about to be replaced by a requested
    /// root runs nothing: its queued work is dropped with it.
    fn worker_run_pending(&self) -> bool {
        let controller = {
            let state = self.lock();
            if state.open_request.is_some() {
                return false;
            }
            state.operations.clone()
        };
        controller.is_some_and(|controller| controller.run_pending())
    }

    /// Opens a requested root, or applies the worker's events (waiting up to `wait` for the
    /// first; `None` takes only what is there and never parks) and clears an old result from
    /// the banner. Pushes a snapshot when anything changed; `true` when it did any work.
    fn tick(&self, wait: Option<Duration>) -> bool {
        let (open_request, controller) = {
            let mut state = self.lock();
            (state.open_request.take(), state.operations.clone())
        };
        if let Some((root, scan)) = open_request {
            // Not held across `open_root`, which hands the old worker to the new one.
            drop(controller);
            self.open_root(root, scan);
            return true;
        }
        let first = match (&controller, wait) {
            (Some(controller), Some(wait)) => controller.wait_event(wait),
            (Some(controller), None) => Ok(controller.try_event()),
            (None, Some(wait)) => {
                thread::park_timeout(wait);
                Ok(None)
            }
            (None, None) => Ok(None),
        };
        let (snapshot, retired) = {
            let mut state = self.lock();
            let mut changed = false;
            let mut retired = None;
            match (&controller, first) {
                (Some(controller), Ok(Some(first))) if state.is_current(controller) => {
                    changed = true;
                    retired = state.apply_event(first);
                    while retired.is_none()
                        && let Some(event) = controller.try_event()
                    {
                        retired = state.apply_event(event);
                    }
                }
                // The worker died (a panic in a platform call): retire it, so this loop
                // parks instead of spinning on the closed channel, and say so.
                (Some(controller), Err(error)) if state.is_current(controller) => {
                    changed = true;
                    retired = state.operations.take();
                    state.apply_event(OperationEvent::Failed {
                        failure: (&error).into(),
                    });
                }
                _ => {}
            }
            #[allow(
                clippy::disallowed_methods,
                reason = "web_time: std on native, JS clock on wasm32"
            )]
            let now = Instant::now();
            changed |= state.model.expire_finished_result(now);
            (changed.then(|| state.next_snapshot()), retired)
        };
        // A retired worker is joined here, outside the lock.
        drop(retired);
        drop(controller);
        let changed = snapshot.is_some();
        if let Some(snapshot) = snapshot {
            self.listener.on_snapshot(snapshot);
        }
        changed
    }

    /// Checks `root` with the platform and opens it with a new worker, or shows why it
    /// cannot be opened.
    fn open_root(&self, root: LibraryRoot, scan: AutomaticScan) {
        // One worker at a time writes the index: the old one is cancelled here and the new
        // one waits for it to stop. The core thread never waits for it, since it may be
        // blocked in a platform call.
        let mut old = self.lock().operations.take();
        if let Some(old) = &old {
            let _ = old.cancel();
        }
        // Its events are dropped from here on, so its operation can no longer finish.
        self.lock().model.reset_operation();
        let opened = self
            .platform
            .check_root(root.handle().to_owned())
            .map_err(StorageError::from)
            .and_then(|()| self.start_worker(&root, &mut old));
        // Not handed to a new worker: stop it off the core thread, or in place without one.
        if let Some(old) = old {
            match self.driver {
                Driver::Threads => retire_in_background(old),
                Driver::Pump => drop(old),
            }
        }
        let snapshot = {
            let mut state = self.lock();
            match opened {
                Ok((controller, source)) => {
                    // Before the worker gets its first command, so copying the root out of
                    // the source never waits for it.
                    state.model.set_storage(StorageState::Ready(source));
                    // A saved section index belongs to the library it was chosen in.
                    if scan == AutomaticScan::Opened {
                        log_prefs(state.model.select_library_section(None));
                    }
                    let search = state.model.state().search().clone();
                    if let Err(error) = controller.set_search(search.query, search.scope) {
                        state.apply_event(OperationEvent::Failed {
                            failure: (&error).into(),
                        });
                    }
                    state.operations = Some(Arc::new(controller));
                    state.begin_scan(Some(scan));
                    if let Some(file) = &self.root_file
                        && let Err(error) = save_root(file, &root)
                    {
                        eprintln!("notae: cannot save the library folder: {error}");
                    }
                    state.root = Some(root);
                }
                Err(StorageError::PermissionLost) => {
                    state
                        .model
                        .set_storage(StorageState::PermissionLost(root.clone()));
                    state.root = Some(root);
                }
                Err(error) => {
                    state.model.set_storage(StorageState::Error(error));
                    state.root = Some(root);
                }
            }
            state.next_snapshot()
        };
        self.listener.on_snapshot(snapshot);
    }

    /// Opens the index and starts the worker over `root`, after the worker in `previous`
    /// (taken from it once the new worker exists). Under [`Driver::Pump`] the worker is inline
    /// and `previous` is dropped in place, after running its queued metadata saves.
    fn start_worker(
        &self,
        root: &LibraryRoot,
        previous: &mut Option<Arc<OperationController>>,
    ) -> Result<(OperationController, Arc<Mutex<LibrarySource>>), StorageError> {
        if self.driver == Driver::Pump
            && let Some(old) = previous.take()
        {
            // An edit saved during its scan is kept, as the threaded worker keeps it.
            old.finish_edits();
            // Close the old worker's index first: never two connections to one index file.
            drop(old);
        }
        let local = IndexStore::open(&self.index_path)
            .map_err(|error| StorageError::Other(error.to_string()))?;
        let catalog = PlatformCatalog::new(Arc::clone(&self.platform), root.handle().to_owned());
        let source = Arc::new(Mutex::new(LibrarySource::new(
            root.clone(),
            Box::new(catalog),
        )));
        let worker_catalog = Box::new(SharedLibraryCatalog(Arc::clone(&source)));
        let thumbnails = self.lock().model.thumbnail_cache().cloned();
        let controller = match self.driver {
            Driver::Threads => {
                OperationController::after(local, worker_catalog, thumbnails, previous.take())
                    .map_err(|error| StorageError::Other(error.to_string()))?
            }
            Driver::Pump => OperationController::inline(local, worker_catalog, thumbnails),
        };
        Ok((controller, source))
    }
}

/// Shuts `worker` down and joins it on a thread of its own. When no thread can start, the
/// refused closure is dropped here and joins it in place.
fn retire_in_background(worker: Arc<OperationController>) {
    let _ = thread::Builder::new()
        .name("notae-index-retire".to_owned())
        .spawn(move || drop(worker));
}

/// Everything behind the core's lock.
struct CoreState {
    model: UiModel,
    /// The worker over the open library.
    operations: Option<Arc<OperationController>>,
    /// The library folder last opened, whether it is open, lost or failed to open.
    root: Option<LibraryRoot>,
    /// A folder the core thread should open next, and what its first scan counts as.
    open_request: Option<(LibraryRoot, AutomaticScan)>,
    revision: u64,
    set_dialog: Option<SetDialog>,
    export: Option<ExportStatus>,
    /// The content key of the PDF Kotlin was asked to open.
    opening_pdf: Option<String>,
    /// A read export or shared set file waiting for the import confirmation.
    pending_import: Option<ImportFile>,
    /// Where a shared set in `pending_import` is kept ([`PENDING_SET_FILE`]); `None` without
    /// data files.
    pending_set_file: Option<StoreFile>,
    /// The outcome of the last import.
    import_status: Option<ImportStatus>,
    /// The details show a chosen search result, over Search; see [`CoreState::result_open`].
    result_over_search: bool,
    /// The sync engine; `None` without a data folder. Locked only under this state's lock.
    sync: Option<Arc<Mutex<SyncEngine>>>,
}

impl CoreState {
    fn snapshot(&self) -> Snapshot {
        snapshot::build(
            &self.model,
            &snapshot::Extras {
                revision: self.revision,
                set_dialog: self.set_dialog.as_ref(),
                export: self.export.as_ref(),
                pending_import: self.pending_import.as_ref(),
                import_status: self.import_status.as_ref(),
                details_over_search: self.result_open(),
                sync: self.sync.as_ref().map_or_else(
                    || SyncInfo {
                        phase: SyncPhase::Off,
                        server: None,
                        kinds: SyncKinds::default(),
                        running: false,
                        last_success_ms: None,
                        last_error: None,
                    },
                    |engine| lock_engine(engine).info(),
                ),
            },
        )
    }

    /// While sync is on, the synced data a local change could touch: the records of the kinds
    /// that sync, without drawings (whose files are not read here), and the drawings `drawn`.
    /// `None` while sync is not on.
    fn synced_data(
        &mut self,
        drawn: Option<&DrawnOn>,
    ) -> Option<(Vec<LocalRecord>, Option<Overlay>)> {
        let kinds = {
            let engine = lock_engine(self.sync.as_ref()?);
            let info = engine.info();
            if info.phase != SyncPhase::On {
                return None;
            }
            info.kinds
        };
        let allows = |kind| kinds.allows(kind);
        let without_drawings = SyncKinds {
            everything: false,
            favorites: allows(Kind::Favorite),
            sets: allows(Kind::Set),
            score_notes: allows(Kind::ScoreNote),
            drawings: false,
            recent: allows(Kind::Recent),
            settings: allows(Kind::Settings),
        };
        let records = self.model.sync_stores().local_records(&without_drawings);
        let drawing = drawn.filter(|_| allows(Kind::Drawing)).and_then(|drawn| {
            let store = self.model.overlays()?;
            match drawn {
                DrawnOn::Item(set_id, item_id) => store.get(set_id, item_id),
                DrawnOn::Score(key) => store.get_score(key),
            }
        });
        Some((records, drawing))
    }

    /// Hands the host's part of sync outcomes on as effects; stores a step changed are saved
    /// first, and the engine told whether they were.
    fn sync_effects(&mut self, engine: &mut SyncEngine, outcomes: Vec<SyncOutcome>) -> Vec<Effect> {
        let mut effects = Vec::new();
        let mut queue = std::collections::VecDeque::from(outcomes);
        while let Some(outcome) = queue.pop_front() {
            match outcome {
                SyncOutcome::Saved(changed) => {
                    let ok = self.model.save_synced(changed);
                    queue.extend(engine.stores_saved(ok));
                }
                SyncOutcome::StoreSecret { server, seed_hex } => {
                    effects.push(Effect::StoreSyncSecret { server, seed_hex });
                }
                SyncOutcome::ForgetSecret => effects.push(Effect::ForgetSyncSecret),
                SyncOutcome::ApplyLanguage { tag } => effects.push(Effect::ApplyLanguage { tag }),
            }
        }
        effects
    }

    /// The details of a chosen search result are open over Search, which keeps its query and
    /// results under them: Back returns to Search (issue #76). A result that left the hits (an
    /// edit or a scan) is no longer open, so Back closes Search instead of doing nothing.
    fn result_open(&self) -> bool {
        self.result_over_search
            && matches!(self.model.state().screen(), crate::state::Screen::Search)
            && self.model.selected_row().is_some()
    }

    /// Closes the details of a chosen search result, back to Search.
    fn close_result(&mut self) {
        self.result_over_search = false;
        self.model.select_note(None);
    }

    /// Holds `file`, read from `text`, for the import confirmation. A shared set is also saved,
    /// so it survives the process: Android may end it while the set waits.
    fn hold_import(&mut self, file: ImportFile, text: &str) {
        self.take_pending_import();
        if matches!(file, ImportFile::Set(_))
            && let Some(saved) = &self.pending_set_file
            && let Err(error) = saved.write_text(text)
        {
            eprintln!("notae: cannot save the received set: {error}");
        }
        self.pending_import = Some(file);
    }

    /// Drops the file waiting for the import confirmation, and the saved copy of a shared set.
    fn take_pending_import(&mut self) -> Option<ImportFile> {
        let file = self.pending_import.take();
        if matches!(file, Some(ImportFile::Set(_)))
            && let Some(saved) = &self.pending_set_file
            && let Err(error) = saved.remove()
        {
            eprintln!("notae: cannot remove the received set: {error}");
        }
        file
    }

    /// Counts a change and builds its snapshot.
    fn next_snapshot(&mut self) -> Snapshot {
        self.revision += 1;
        self.snapshot()
    }

    fn is_current(&self, controller: &Arc<OperationController>) -> bool {
        self.operations
            .as_ref()
            .is_some_and(|current| Arc::ptr_eq(current, controller))
    }

    /// Applies one worker event. A scan that lost the folder's permission shows the
    /// permission-lost screen and retires the worker, which is returned to be dropped outside
    /// the lock.
    fn apply_event(&mut self, event: OperationEvent) -> Option<Arc<OperationController>> {
        let lost = matches!(
            &event,
            OperationEvent::Failed {
                failure: Failure::LibraryPermissionLost
            }
        );
        if let Err(error) = self.model.apply_operation_event(event) {
            eprintln!("notae: rejected worker event: {error}");
        }
        if !lost {
            return None;
        }
        // The setup screen explains the loss; no failure banner waits behind it.
        report(self.model.dispatch(UiEvent::AcknowledgeOperation));
        let root = self.root.clone().unwrap_or_else(LibraryRoot::placeholder);
        self.model.set_storage(StorageState::PermissionLost(root));
        self.operations.take()
    }

    /// Runs `command` on the worker; the worker has stopped when no library is open.
    fn on_worker(
        &self,
        command: impl FnOnce(&OperationController) -> Result<(), UiError>,
    ) -> Result<(), UiError> {
        self.operations
            .as_deref()
            .ok_or(UiError::WorkerStopped)
            .and_then(command)
    }

    /// Starts a scan of the open library: the model shows it, the worker runs it. A scan
    /// already in progress is reported, not doubled.
    fn begin_rescan(&mut self) {
        self.begin_scan(None);
    }

    /// Starts a scan as [`Self::begin_rescan`]; an `automatic` one (on opening the library)
    /// leaves no banner when it changed nothing.
    fn begin_scan(&mut self, automatic: Option<AutomaticScan>) {
        let started = if let Some(scan) = automatic {
            self.model.start_automatic_rescan(scan)
        } else {
            self.model.start_rescan()
        };
        match started {
            Ok(Transition::BeginRescan) => {
                if let Err(error) = self.on_worker(OperationController::start_rescan) {
                    self.apply_event(OperationEvent::Failed {
                        failure: (&error).into(),
                    });
                }
            }
            outcome => report(outcome),
        }
    }

    fn apply(&mut self, action: Action) -> Vec<Effect> {
        let result_open = self.result_open();
        let model = &mut self.model;
        match action {
            Action::PickLibraryRoot => {
                return vec![Effect::PickLibraryRoot {
                    initial_uri: self.root.as_ref().map(|root| root.handle().to_owned()),
                }];
            }
            Action::Rescan => self.begin_rescan(),
            Action::CancelRescan => {
                if let Err(error) = self.on_worker(OperationController::cancel) {
                    eprintln!("notae: rescan cancellation rejected: {error}");
                }
            }
            Action::AcknowledgeOperation => report(model.dispatch(UiEvent::AcknowledgeOperation)),
            Action::SelectSection { key } => {
                log_prefs(model.select_section(browse::LibrarySection::from_key(&key)));
            }
            Action::OpenSet { set_id } => {
                log_prefs(model.select_section(browse::LibrarySection::Set(set_id)));
            }
            // Ctrl K on a result's details goes back to the Search under them.
            Action::OpenSearch if result_open => self.close_result(),
            Action::OpenSearch => {
                // Search opens over the library's details, never over a stale result.
                self.result_over_search = false;
                report(model.dispatch(UiEvent::OpenSearch));
            }
            // Typed before Search closed (the web app searches a pause after the last key): the
            // library it went back to stays whole.
            Action::SearchChanged { .. }
                if !matches!(model.state().screen(), crate::state::Screen::Search) => {}
            Action::SearchChanged { query } => {
                report(model.dispatch(UiEvent::UpdateSearchQuery {
                    query: query.clone(),
                }));
                let scope = model.state().search().scope;
                self.search(|controller| controller.set_search(query, scope));
            }
            Action::SearchScopeChanged { scope } => {
                let scope = scope.into();
                report(model.dispatch(UiEvent::UpdateSearchScope { scope }));
                let query = model.state().search().query.clone();
                self.search(|controller| controller.set_search(query, scope));
            }
            Action::VoiceSearch => return vec![Effect::StartVoiceSearch],
            Action::CloseSearch => self.close_search(),
            // The result's details open over Search, which stays as it is under them.
            Action::SearchResultChosen { note_key } => {
                model.select_note(Some(note_key));
                self.result_over_search = true;
            }
            Action::EditMetadata { note_key } => {
                model.begin_metadata_edit(note_key.clone());
                if let Err(error) = self.on_worker(|worker| worker.load_metadata(note_key)) {
                    self.apply_event(OperationEvent::MetadataFailed {
                        failure: (&error).into(),
                    });
                }
            }
            Action::SaveMetadata {
                note_key,
                number,
                title,
                composer,
                tags,
            } => {
                let metadata = EditableMetadata {
                    note_key,
                    id: number,
                    title,
                    composer_or_artist: composer,
                    tags: tags
                        .split(',')
                        .map(str::trim)
                        .filter(|tag| !tag.is_empty())
                        .map(str::to_owned)
                        .collect(),
                };
                if let Err(error) = self.on_worker(|worker| worker.save_metadata(metadata)) {
                    self.apply_event(OperationEvent::MetadataFailed {
                        failure: (&error).into(),
                    });
                }
            }
            Action::CancelMetadata => model.close_metadata_editor(),
            Action::SetLibraryView { view } => log_prefs(model.set_library_view(view)),
            Action::SetScoreSort { sort } => log_prefs(model.set_score_sort(sort)),
            Action::SetSetsSort { sort } => log_prefs(model.set_sets_sort(sort)),
            Action::SetSetsArchiveCollapsed { collapsed } => {
                log_prefs(model.set_sets_archive_collapsed(collapsed));
            }
            Action::SelectComposerFilter { name } => log_prefs(model.select_composer_filter(name)),
            Action::SelectLibrarySection { index } => {
                log_prefs(model.select_library_section(index));
            }
            Action::SetOpenScoresIn { choice } => log_prefs(model.set_open_scores_in(choice)),
            Action::SetViewerLook {
                layout,
                pages,
                scale,
            } => {
                log_prefs(model.set_viewer_look(layout, pages, scale));
            }
            Action::SetViewerVersion { choice } => {
                log_prefs(model.set_viewer_version(choice));
            }
            Action::SetNativeNotation { on } => log_prefs(model.set_native_notation(on)),
            Action::SetWhitePaper { on } => log_prefs(model.set_white_paper(on)),
            Action::SetEdgeTaps { on } => log_prefs(model.set_edge_taps(on)),
            Action::SetNotationSize { percent } => log_prefs(model.set_notation_size(percent)),
            Action::SetDrawColor { tool, color } => log_prefs(model.set_draw_color(tool, color)),
            Action::SetLanguage { tag, chosen } => log_prefs(model.set_language(&tag, chosen)),
            Action::SetSystemLanguage { tag } => model.set_system_language(tag),
            Action::StylusSeen => log_prefs(model.set_stylus_seen()),
            Action::TourFinished => log_prefs(model.set_tour_shown(true)),
            Action::ShowTour => log_prefs(model.set_tour_shown(false)),
            Action::CloseViewer => {
                model.close_viewer();
            }
            Action::ViewerPrevious => model.viewer_step(false),
            Action::ViewerNext => model.viewer_step(true),
            Action::ViewerShow { item_id } => model.viewer_show(&item_id),
            Action::ViewerHintSeen => log_prefs(model.viewer_hint_seen()),
            Action::SaveOverlay {
                set_id,
                item_id,
                overlay,
            } => model.save_overlay(&set_id, &item_id, &overlay),
            Action::SaveScoreOverlay { note_key, overlay } => {
                model.save_score_overlay(&note_key, &overlay);
            }
            Action::SetOverlaySetOnly {
                set_id,
                item_id,
                set_only,
            } => model.set_overlay_set_only(&set_id, &item_id, set_only),
            Action::SetCompactWindow { compact } => model.set_compact_window(compact),
            Action::SetSidebarCollapsed {
                portrait,
                collapsed,
            } => log_prefs(model.set_sidebar_collapsed(portrait, collapsed)),
            Action::SelectScore { selection_id } => model.select_note(Some(selection_id)),
            Action::ClearSelection if result_open => self.close_result(),
            Action::ClearSelection => model.select_note(None),
            Action::ToggleFavorite { note_key } => {
                if let Err(error) = model.toggle_favorite(&note_key) {
                    eprintln!("notae: cannot save favorites: {error}");
                }
            }
            Action::SaveScoreNote { note_key, text } => model.set_score_note(&note_key, &text),
            Action::SaveBarNote {
                note_key,
                bar,
                text,
            } => model.set_bar_note(&note_key, bar, &text),
            Action::DeleteBarNote { note_key, bar } => model.remove_bar_note(&note_key, bar),
            Action::OpenPdf {
                relative_path,
                note_key,
                item_id,
            } => {
                // A score row exists only while a library is open.
                let Some(uri) = model.library_root_handle() else {
                    eprintln!("notae: no library is open to open a PDF from");
                    return Vec::new();
                };
                if model.ui_prefs().open_scores_in == OpenScoresIn::Notae {
                    if !model.open_viewer(&note_key, item_id.as_deref()) {
                        eprintln!("notae: the score to open is not in the library");
                    }
                    return Vec::new();
                }
                if let Some(item_id) = &item_id {
                    model.mark_set_item_opened(item_id);
                }
                self.opening_pdf = Some(note_key.clone());
                return vec![Effect::OpenPdf {
                    uri,
                    relative_path,
                    note_key,
                    item_id,
                }];
            }
            Action::OpenSettings => {
                report(model.dispatch(UiEvent::OpenSettings));
                self.export = None;
                self.import_status = None;
            }
            Action::CloseSettings => report(model.dispatch(UiEvent::CloseSettings)),
            Action::OpenLicenses => report(model.dispatch(UiEvent::OpenLicenses)),
            Action::CloseLicenses => report(model.dispatch(UiEvent::CloseLicenses)),
            Action::ExportSets => {
                self.export = None;
                let (suggested_name, json) = model.export_sets(crate::clock::unix_now());
                return vec![Effect::WriteExport {
                    suggested_name,
                    json,
                }];
            }
            Action::ShareSet {
                set_id,
                with_notes,
                with_drawings,
            } => {
                // A search's hits lack the other pieces' numbers and titles; Search covers the
                // set, so this is only the moment before the whole library's rows return.
                let Some(set) = model.sets().get(&set_id).filter(|_| !model.rows_filtered()) else {
                    return Vec::new();
                };
                let rows = model.search_rows();
                return vec![Effect::ShareSet {
                    file_name: crate::share::share_file_name(&set.name),
                    json: crate::share::share_json(
                        set,
                        rows,
                        with_notes,
                        Some(model.shown_set_overlays(&set_id))
                            .filter(|drawn| with_drawings && !drawn.is_empty())
                            .as_deref(),
                    ),
                    text: crate::share::share_text(set, rows, with_notes),
                }];
            }
            Action::OpenPrivacyPolicy => {
                return vec![Effect::OpenUrl {
                    url: PRIVACY_POLICY_URL.to_owned(),
                }];
            }
            Action::ImportRequested => {
                self.import_status = None;
                return vec![Effect::PickImportFile];
            }
            Action::ImportConfirmed => match self.take_pending_import() {
                Some(ImportFile::Backup(backup)) => {
                    self.model.import_backup(backup);
                    self.import_status = Some(ImportStatus::Imported);
                }
                Some(ImportFile::Set(shared)) => {
                    self.model.import_shared_set(&shared, false);
                    self.import_status = Some(ImportStatus::Imported);
                }
                None => {}
            },
            Action::ImportKeepBoth => {
                if let Some(ImportFile::Set(shared)) = &self.pending_import {
                    model.import_shared_set(shared, true);
                    self.take_pending_import();
                    self.import_status = Some(ImportStatus::Imported);
                }
            }
            Action::ImportCancelled => {
                self.take_pending_import();
            }
            Action::NewSet => {
                // A plain New set never carries a piece left from the checklist.
                model.set_dialog_cancelled();
                self.set_dialog = Some(empty_set_dialog());
            }
            Action::EditSet { set_id } => {
                if let Some(set) = model.sets().get(&set_id) {
                    self.set_dialog = Some(SetDialog {
                        set_id: Some(set.id.clone()),
                        name: set.name.clone(),
                        date: set.date.clone(),
                        notes: set.notes.clone(),
                        error: None,
                    });
                }
            }
            Action::SaveSetDialog { name, date, notes } => {
                let Some(dialog) = &mut self.set_dialog else {
                    return Vec::new();
                };
                let fields = SetFields {
                    name: name.clone(),
                    date: date.clone(),
                    notes: notes.clone(),
                };
                let saved = match &dialog.set_id {
                    None => model.create_set(fields).map(drop),
                    Some(id) => model.update_set(id, fields),
                };
                match saved {
                    Ok(()) => self.set_dialog = None,
                    Err(error) => {
                        dialog.name = name;
                        dialog.date = date;
                        dialog.notes = notes;
                        dialog.error = Some(error);
                    }
                }
            }
            Action::CancelSetDialog => {
                model.set_dialog_cancelled();
                self.set_dialog = None;
            }
            Action::DeleteSet { set_id } => model.request_delete_set(&set_id),
            Action::ArchiveSet { set_id, archived } => model.archive_set(&set_id, archived),
            Action::MoveSet { set_id, delta } => model.move_set(&set_id, SetMove::By(delta)),
            Action::MoveSetTo { set_id, index } => {
                let index = usize::try_from(index).unwrap_or(usize::MAX);
                model.move_set(&set_id, SetMove::To(index));
            }
            Action::ConfirmDeleteSet => model.confirm_delete_set(),
            Action::CancelDeleteSet => model.cancel_delete_set(),
            Action::AddToSet { note_key } => model.add_to_set_requested(&note_key),
            Action::ToggleSetMembership { set_id, note_key } => {
                model.set_membership_toggled(&set_id, &note_key);
            }
            Action::AddToSetNewSet => {
                model.add_to_set_new_set_requested();
                self.set_dialog = Some(empty_set_dialog());
            }
            Action::CloseAddToSet => model.add_to_set_closed(),
            Action::AddScoresToSet { set_id, note_keys } => {
                model.add_scores_to_set(&set_id, &note_keys);
            }
            Action::SortSet { set_id, by } => model.sort_set(&set_id, by),
            Action::ShareScores { note_keys } => {
                let relative_paths = model.score_paths(&note_keys);
                // Scores are known only while a library is open.
                if let Some(uri) = model.library_root_handle()
                    && !relative_paths.is_empty()
                {
                    return vec![Effect::ShareScores {
                        uri,
                        relative_paths,
                    }];
                }
            }
            Action::RemoveSetItem { item_id } => model.remove_set_item_requested(&item_id),
            Action::ConfirmRemoveSetItem => model.confirm_remove_item(),
            Action::CancelRemoveSetItem => {
                model.cancel_remove_item();
            }
            Action::OpenAddPicker => model.add_picker_opened(),
            Action::AddPickerSearch { query } => {
                model.add_picker_search_changed(&query);
                // A blank query lists the whole library without the worker.
                if !query.trim().is_empty() {
                    self.search(|controller| controller.search_picker(query));
                }
            }
            Action::ToggleAddPickerPiece { note_key } => model.add_picker_toggled(&note_key),
            Action::CloseAddPicker => model.add_picker_closed(),
            Action::ReorderStarted => model.reorder_started(),
            Action::ReorderFinished => model.reorder_finished(),
            Action::MoveSetItem { item_id, delta } => {
                model.move_set_item(&item_id, SetMove::By(delta));
            }
            Action::MoveSetItemTo { item_id, index } => {
                let index = usize::try_from(index).unwrap_or(usize::MAX);
                model.move_set_item(&item_id, SetMove::To(index));
            }
            Action::AddNote { text } => model.add_note_requested(&text),
            Action::EditNote { item_id, text } => model.edit_note_requested(&item_id, &text),
            Action::SaveSetNote { item_id, text } => model.save_set_note(&item_id, &text),
        }
        Vec::new()
    }

    /// Sends a search to the worker; a failure is logged, as 0.3.0 did.
    fn search(&self, command: impl FnOnce(&OperationController) -> Result<(), UiError>) {
        if let Err(error) = self.on_worker(command) {
            eprintln!("notae: search failed: {error}");
        }
    }

    /// Leaves search and refreshes the library rows. The details open before search stay open
    /// (ruling R45); a chosen result's details over it close with it, even when the result
    /// left the hits, so it cannot reappear beside the library.
    fn close_search(&mut self) {
        if self.result_over_search {
            self.close_result();
        }
        let scope = self.model.state().search().scope;
        report(self.model.dispatch(UiEvent::CloseSearch));
        self.search(|controller| controller.set_search(String::new(), scope));
    }

    /// Closes the innermost thing open; `false` when nothing is.
    fn back(&mut self) -> bool {
        // The import confirmation can be open over the setup screen, before any library; a
        // shared set waiting for the library is not shown, so Back leaves it.
        let shown = match &self.pending_import {
            Some(ImportFile::Backup(_)) => true,
            Some(ImportFile::Set(_)) => snapshot::shared_set_shown(&self.model),
            None => false,
        };
        if shown {
            self.take_pending_import();
            return true;
        }
        let model = &mut self.model;
        let library_open = model.startup_presentation() == StartupPresentation::Ready
            && matches!(model.storage_kind(), StorageStateKindView::Ready { .. });
        if !library_open {
            return false;
        }
        let result_open = self.result_open();
        let model = &mut self.model;
        if model.cancel_remove_item() || model.close_viewer() {
        } else if model.add_to_set_key().is_some() {
            model.add_to_set_closed();
        } else if self.set_dialog.take().is_some() {
            model.set_dialog_cancelled();
        } else if model.pending_delete_set_name().is_some() {
            model.cancel_delete_set();
        } else if model.metadata_editor().is_some() {
            model.close_metadata_editor();
        } else if model.add_picker_open() {
            model.add_picker_closed();
        // A chosen result's details are drawn over Search, so they close first, back to it.
        } else if result_open {
            self.close_result();
        // Search and Settings (with the licenses over it) are drawn over the details, so they close
        // before them (ruling R45).
        } else if matches!(model.state().screen(), crate::state::Screen::Search) {
            self.close_search();
        } else if matches!(model.state().screen(), crate::state::Screen::Licenses) {
            report(model.dispatch(UiEvent::CloseLicenses));
        } else if matches!(model.state().screen(), crate::state::Screen::Settings) {
            report(model.dispatch(UiEvent::CloseSettings));
        } else if model.selected_row().is_some() {
            model.select_note(None);
        } else if model.reordering() {
            model.reorder_finished();
        } else if matches!(model.section(), browse::LibrarySection::Set(_)) {
            log_prefs(model.select_section(browse::LibrarySection::Sets));
        // Every other section returns to the library before the app goes to the background.
        } else if !matches!(model.section(), browse::LibrarySection::All) {
            log_prefs(model.select_section(browse::LibrarySection::All));
        } else {
            return false;
        }
        true
    }
}

fn empty_set_dialog() -> SetDialog {
    SetDialog {
        set_id: None,
        name: String::new(),
        date: None,
        notes: None,
        error: None,
    }
}

fn lock_engine(engine: &Mutex<SyncEngine>) -> MutexGuard<'_, SyncEngine> {
    engine.lock().unwrap_or_else(PoisonError::into_inner)
}

/// The user's deletions, logged by the sync engine as tombstones to push, only while sync is on
/// (or a round runs), so `sync-state.json` does not grow while sync is off. Called under the
/// core's lock, which every holder of the engine's lock also holds.
struct SyncDeletions(Arc<Mutex<SyncEngine>>);

impl DeletionLog for SyncDeletions {
    fn deleted(&self, kind: Kind, natural_key: &str, now_ms: i64) {
        let mut engine = lock_engine(&self.0);
        let info = engine.info();
        if info.phase == SyncPhase::On || info.running {
            engine.record_deletion(kind, natural_key, now_ms);
        }
    }
}

/// Logs a transition the state machine refused; the UI disables the controls that cause one.
fn report(outcome: Result<Transition, EventError>) {
    if let Err(error) = outcome {
        eprintln!("notae: rejected action: {error}");
    }
}

fn log_prefs(result: io::Result<()>) {
    if let Err(error) = result {
        eprintln!("notae: cannot save UI preferences: {error}");
    }
}

/// The saved library folder; `None` when there is none or the file is unreadable.
fn load_root(file: &StoreFile) -> Option<LibraryRoot> {
    let text = file.read_text()?;
    let value: serde_json::Value = serde_json::from_str(&text).ok()?;
    let field = |name: &str| value.get(name)?.as_str().map(str::to_owned);
    Some(LibraryRoot::from_parts(
        LibraryRootId::from_string(field("id")?),
        field("display_name")?,
        field("handle")?,
    ))
}

/// The shared set saved while it waited for the confirmation, if any.
fn load_pending_set(file: &StoreFile) -> Option<ImportFile> {
    let text = file.read_text()?;
    match crate::backup::parse_import(&text) {
        Ok(file @ ImportFile::Set(_)) => Some(file),
        _ => None,
    }
}

/// Saves the library folder through a temporary file.
fn save_root(file: &StoreFile, root: &LibraryRoot) -> io::Result<()> {
    let text = serde_json::json!({
        "id": root.id().as_str(),
        "display_name": root.display_name(),
        "handle": root.handle(),
    })
    .to_string();
    file.write_text(&text)
}

impl From<BackupError> for ImportError {
    fn from(error: BackupError) -> Self {
        match error {
            BackupError::NotNotae => Self::NotNotae,
            BackupError::UnsupportedVersion => Self::UnsupportedVersion,
            BackupError::Invalid => Self::Invalid,
        }
    }
}
