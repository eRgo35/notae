//! Sync through `NotaeCore` against the real sync server: each device is a core on its own data
//! folder over the same library, and every request goes through `notae_sync_server::handle` on an
//! in-memory store.
#![allow(clippy::disallowed_methods, reason = "tests read the native clock")]

#[path = "support/fake_platform.rs"]
mod fake_platform;

use std::collections::BTreeMap;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex, MutexGuard};
use std::thread;
use std::time::Duration;

use fake_platform::{FakePlatform, readable, sha256_hex};
use notae_app_core::api::{Action, CoreListener, Driver, Effect, NotaeCore, SetEntry, Snapshot};
use notae_app_core::data_files::{DataFiles, FsDataFiles};
use notae_app_core::overlays::{Overlay, PageOverlay, Stroke, Tool};
use notae_app_core::sync::{
    HttpRequest, HttpResponse, SyncError, SyncKinds, SyncPhase, SyncTrigger,
};
use notae_app_core::ui_prefs::OpenScoresIn;
use notae_sync_server::{Request, Store, handle};

const SERVER: &str = "http://localhost:8080";
const ROOT: &str = "content://tree/scores";

/// What the host would receive.
#[derive(Default)]
struct Recorder {
    snapshots: Mutex<Vec<Snapshot>>,
    effects: Mutex<Vec<Effect>>,
}

fn lock<T>(mutex: &Mutex<T>) -> MutexGuard<'_, T> {
    mutex.lock().expect("lock is healthy")
}

impl CoreListener for Recorder {
    fn on_snapshot(&self, snapshot: Snapshot) {
        lock(&self.snapshots).push(snapshot);
    }

    fn on_effect(&self, effect: Effect) {
        lock(&self.effects).push(effect);
    }
}

/// Data files whose writes can be made to fail.
#[derive(Debug)]
struct Files {
    inner: FsDataFiles,
    fail_writes: AtomicBool,
}

impl DataFiles for Files {
    fn read(&self, name: &str) -> io::Result<Option<Vec<u8>>> {
        self.inner.read(name)
    }
    fn write(&self, name: &str, bytes: &[u8]) -> io::Result<()> {
        if self.fail_writes.load(Ordering::SeqCst) {
            return Err(io::Error::other("the disk is full"));
        }
        self.inner.write(name, bytes)
    }
    fn exists(&self, name: &str) -> io::Result<bool> {
        self.inner.exists(name)
    }
    fn remove(&self, name: &str) -> io::Result<()> {
        self.inner.remove(name)
    }
    fn remove_all(&self, prefix: &str) -> io::Result<()> {
        self.inner.remove_all(prefix)
    }
    fn list(&self, prefix: &str) -> io::Result<Vec<String>> {
        self.inner.list(prefix)
    }
    fn locator(&self, name: &str) -> String {
        self.inner.locator(name)
    }
    fn path(&self, name: &str) -> Option<PathBuf> {
        self.inner.path(name)
    }
}

/// One device: a core on its own folder over the shared library.
struct Device {
    dir: tempfile::TempDir,
    files: Arc<Files>,
    core: Arc<NotaeCore>,
    recorder: Arc<Recorder>,
    _platform: Arc<FakePlatform>,
}

fn title(n: usize) -> String {
    format!("Score {n:02}")
}

impl Device {
    /// A device whose library holds `scores` PDFs, scanned.
    fn new(scores: usize) -> Self {
        let dir = tempfile::tempdir().expect("temporary directory");
        let platform = Arc::new(FakePlatform::default());
        platform.set_entries(Ok((0..scores)
            .map(|n| readable(&format!("{}.pdf", title(n)), title(n).as_bytes()))
            .collect()));
        let files = Arc::new(Files {
            inner: FsDataFiles::new(dir.path().to_path_buf()).expect("data files"),
            fail_writes: AtomicBool::new(false),
        });
        let recorder = Arc::new(Recorder::default());
        let core = NotaeCore::with_data(
            Arc::clone(&files) as Arc<dyn DataFiles>,
            dir.path()
                .join("index.sqlite")
                .to_string_lossy()
                .into_owned(),
            Driver::Pump,
            Arc::clone(&platform) as _,
            Arc::clone(&recorder) as _,
        );
        core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
        let device = Self {
            dir,
            files,
            core,
            recorder,
            _platform: platform,
        };
        device.pump();
        assert_eq!(
            device.snapshot().rows.len(),
            scores,
            "the library is scanned"
        );
        device
    }

    fn pump(&self) {
        for _ in 0..1000 {
            if !self.core.pump() {
                return;
            }
        }
        panic!("the core was still busy after 1000 pumps");
    }

    fn snapshot(&self) -> Snapshot {
        self.core.snapshot()
    }

    fn act(&self, action: Action) {
        self.core.dispatch(action);
        self.pump();
    }

    fn key(&self, n: usize) -> String {
        sha256_hex(title(n).as_bytes())
    }

    /// The whole library's rows.
    fn rows(&self) -> Vec<notae_app_core::api::Row> {
        self.act(Action::SelectSection {
            key: "all".to_owned(),
        });
        self.snapshot().rows
    }

    fn favorite(&self, n: usize) {
        self.act(Action::ToggleFavorite {
            note_key: self.key(n),
        });
    }

    fn favorites(&self) -> Vec<String> {
        let mut titles: Vec<String> = self
            .rows()
            .into_iter()
            .filter(|row| row.favorite)
            .map(|row| row.title)
            .collect();
        titles.sort();
        titles
    }

    fn note(&self, n: usize) -> Option<String> {
        let title = title(n);
        self.rows()
            .into_iter()
            .find(|row| row.title == title)
            .and_then(|row| row.score_note)
    }

    fn write_note(&self, n: usize, text: &str) {
        self.act(Action::SaveScoreNote {
            note_key: self.key(n),
            text: text.to_owned(),
        });
    }

    /// Makes a set holding score `n`; returns its id.
    fn new_set(&self, name: &str, n: usize) -> String {
        self.act(Action::NewSet);
        self.act(Action::SaveSetDialog {
            name: name.to_owned(),
            date: None,
            notes: None,
        });
        let id = self.set_id(name).expect("the set was made");
        self.act(Action::ToggleSetMembership {
            set_id: id.clone(),
            note_key: self.key(n),
        });
        id
    }

    fn set_id(&self, name: &str) -> Option<String> {
        self.snapshot()
            .set_cards
            .into_iter()
            .find(|card| card.name == name)
            .map(|card| card.id)
    }

    fn set_names(&self) -> Vec<String> {
        let mut names: Vec<String> = self
            .snapshot()
            .set_cards
            .into_iter()
            .map(|card| card.name)
            .collect();
        names.sort();
        names
    }

    /// The item ids of set `id`'s pieces.
    fn item_ids(&self, id: &str) -> Vec<String> {
        self.act(Action::OpenSet {
            set_id: id.to_owned(),
        });
        let items = self
            .snapshot()
            .set_entries
            .into_iter()
            .filter_map(|entry| match entry {
                SetEntry::Piece { row } => row.item_id,
                SetEntry::Note { .. } => None,
            })
            .collect();
        self.act(Action::SelectSection {
            key: "all".to_owned(),
        });
        items
    }

    fn draw(&self, set_id: &str, item_id: &str, n: usize) {
        self.act(Action::SaveOverlay {
            set_id: set_id.to_owned(),
            item_id: item_id.to_owned(),
            overlay: Overlay {
                content_key: self.key(n),
                pages: vec![PageOverlay {
                    page: 0,
                    strokes: vec![Stroke {
                        tool: Tool::Pen,
                        color: 0xFF00_0000,
                        width: 0.003,
                        points: vec![0.1, 0.2, 0.3, 0.4],
                    }],
                    texts: Vec::new(),
                }],
                modified: 0,
            },
        });
    }

    fn drawing_files(&self) -> Vec<PathBuf> {
        let mut found = Vec::new();
        let overlays = self.dir.path().join("overlays");
        for set in std::fs::read_dir(&overlays).into_iter().flatten().flatten() {
            for item in std::fs::read_dir(set.path())
                .into_iter()
                .flatten()
                .flatten()
            {
                found.push(item.path());
            }
        }
        found
    }

    fn section_count(&self, key: &str) -> u32 {
        self.snapshot()
            .sections
            .into_iter()
            .find(|section| section.key == key)
            .map(|section| section.count)
            .expect("the section exists")
    }

    fn effects(&self) -> Vec<Effect> {
        std::mem::take(&mut *lock(&self.recorder.effects))
    }

    fn phase(&self) -> SyncPhase {
        self.snapshot().sync.phase
    }

    /// Every data file but the index, by path.
    fn stores(&self) -> BTreeMap<PathBuf, Vec<u8>> {
        let mut files = BTreeMap::new();
        collect(self.dir.path(), self.dir.path(), &mut files);
        files
    }
}

fn collect(root: &Path, dir: &Path, files: &mut BTreeMap<PathBuf, Vec<u8>>) {
    for entry in std::fs::read_dir(dir).expect("the folder reads").flatten() {
        let path = entry.path();
        if path.is_dir() {
            collect(root, &path, files);
        } else if !path
            .file_name()
            .is_some_and(|name| name.to_string_lossy().starts_with("index.sqlite"))
        {
            let bytes = std::fs::read(&path).expect("the file reads");
            files.insert(path.strip_prefix(root).expect("below").to_path_buf(), bytes);
        }
    }
}

/// Sends one request to the server.
fn send(store: &mut Store, request: &HttpRequest) -> HttpResponse {
    let url = request
        .url
        .strip_prefix(SERVER)
        .expect("the request goes to the server");
    let response = handle(
        store,
        &Request {
            method: request.method.clone(),
            url: url.to_owned(),
            authorization: Some(format!("Bearer {}", request.bearer)),
            body: request.body.clone().unwrap_or_default().into_bytes(),
        },
    );
    HttpResponse {
        status: response.status,
        body: String::from_utf8(response.body).expect("the body is text"),
    }
}

/// Runs the round the core has started, to its end.
fn run_round(core: &NotaeCore, store: &mut Store) {
    for _ in 0..100 {
        let Some(request) = core.sync_next_request() else {
            return;
        };
        let response = send(store, &request);
        core.sync_handle_response(response);
    }
    panic!("the round did not end after 100 requests");
}

/// Starts a round and runs it.
fn sync(device: &Device, store: &mut Store) {
    assert!(
        device.core.sync_start_round(SyncTrigger::Manual),
        "a round starts"
    );
    run_round(&device.core, store);
    assert_eq!(device.snapshot().sync.last_error, None);
}

fn secret_stored(effects: &[Effect]) -> bool {
    effects
        .iter()
        .any(|effect| matches!(effect, Effect::StoreSyncSecret { server, seed_hex } if server == SERVER && seed_hex.len() == 64))
}

/// A makes a chain, B joins it.
fn pair(a: &Device, b: &Device, store: &mut Store) {
    assert_eq!(a.core.sync_create(SERVER.to_owned()), None);
    run_round(&a.core, store);
    assert!(secret_stored(&a.effects()), "A keeps the secret");
    assert_eq!(a.phase(), SyncPhase::On);
    let words = a.core.sync_words().expect("A has a code");
    assert_eq!(b.core.sync_join(SERVER.to_owned(), words), None);
    run_round(&b.core, store);
    assert!(secret_stored(&b.effects()), "B keeps the secret");
    assert_eq!(b.phase(), SyncPhase::On);
}

fn server() -> Store {
    Store::in_memory().expect("an in-memory server")
}

fn tick() {
    thread::sleep(Duration::from_millis(3));
}

#[test]
fn off_core_makes_no_request() {
    let a = Device::new(2);
    a.favorite(0);
    assert_eq!(a.phase(), SyncPhase::Off);
    assert!(!a.core.sync_start_round(SyncTrigger::Manual));
    assert!(!a.core.sync_start_round(SyncTrigger::Foreground));
    assert_eq!(a.core.sync_next_request(), None);
    assert_eq!(a.core.sync_words(), None);
    assert_eq!(a.core.sync_qr(), None);
}

#[test]
fn favorite_on_one_device_appears_on_the_other() {
    let mut store = server();
    let (a, b) = (Device::new(3), Device::new(3));
    pair(&a, &b, &mut store);

    a.favorite(1);
    sync(&a, &mut store);
    sync(&b, &mut store);

    assert_eq!(b.favorites(), vec![title(1)]);
    assert!(
        b.recorder
            .snapshots
            .lock()
            .expect("lock")
            .iter()
            .any(|snapshot| snapshot.rows.iter().any(|row| row.favorite)),
        "the pulled favorite was pushed to the host in a snapshot"
    );
}

#[test]
fn concurrent_note_edits_newest_wins() {
    let mut store = server();
    let (a, b) = (Device::new(2), Device::new(2));
    pair(&a, &b, &mut store);

    a.write_note(0, "from A");
    tick();
    b.write_note(0, "from B");
    sync(&a, &mut store);
    sync(&b, &mut store);
    sync(&a, &mut store);

    assert_eq!(a.note(0).as_deref(), Some("from B"));
    assert_eq!(b.note(0).as_deref(), Some("from B"));
}

#[test]
fn set_delete_tombstones_its_drawings_on_the_other() {
    let mut store = server();
    let (a, b) = (Device::new(2), Device::new(2));
    pair(&a, &b, &mut store);
    let set_id = a.new_set("Advent", 0);
    let item = a.item_ids(&set_id).pop().expect("the set has a piece");
    a.draw(&set_id, &item, 0);
    sync(&a, &mut store);
    sync(&b, &mut store);
    assert_eq!(b.set_names(), vec!["Advent".to_owned()]);
    assert_eq!(b.drawing_files().len(), 1, "B has the drawing");

    a.act(Action::DeleteSet {
        set_id: set_id.clone(),
    });
    a.act(Action::ConfirmDeleteSet);
    sync(&a, &mut store);
    sync(&b, &mut store);

    assert!(b.set_names().is_empty());
    assert!(b.drawing_files().is_empty(), "{:?}", b.drawing_files());
}

#[test]
fn join_with_local_data_unions() {
    let mut store = server();
    let (a, b) = (Device::new(3), Device::new(3));
    a.favorite(0);
    let set_id = a.new_set("Mass", 0);
    // B gets A's set as it is now, through an export.
    a.act(Action::ExportSets);
    let export = a
        .effects()
        .into_iter()
        .find_map(|effect| match effect {
            Effect::WriteExport { json, .. } => Some(json),
            _ => None,
        })
        .expect("an export");
    b.core.import_file_read(export);
    b.act(Action::ImportConfirmed);
    b.act(Action::ToggleFavorite { note_key: b.key(0) });
    b.favorite(2);
    assert_eq!(b.set_names(), vec!["Mass".to_owned()]);
    tick();
    // A's set changes after B's copy.
    a.act(Action::EditSet {
        set_id: set_id.clone(),
    });
    a.act(Action::SaveSetDialog {
        name: "Mass in G".to_owned(),
        date: None,
        notes: None,
    });

    pair(&a, &b, &mut store);
    sync(&a, &mut store);

    for device in [&a, &b] {
        assert_eq!(device.favorites(), vec![title(0), title(2)]);
        assert_eq!(device.set_names(), vec!["Mass in G".to_owned()]);
    }
}

#[test]
fn wrong_code_join_gets_no_chain_and_changes_nothing() {
    let mut store = server();
    let (a, b) = (Device::new(2), Device::new(2));
    assert_eq!(a.core.sync_create(SERVER.to_owned()), None);
    run_round(&a.core, &mut store);
    b.favorite(1);
    b.write_note(0, "mine");
    let before = b.stores();

    let other = Device::new(1);
    assert_eq!(other.core.sync_create(SERVER.to_owned()), None);
    let words = other.core.sync_words().expect("a third code");
    // The third code's chain never reaches the server.
    assert_eq!(b.core.sync_join(SERVER.to_owned(), words), None);
    run_round(&b.core, &mut store);

    let snapshot = b.snapshot();
    assert_eq!(snapshot.sync.phase, SyncPhase::Off);
    assert_eq!(snapshot.sync.last_error, Some(SyncError::NoChain));
    assert!(!secret_stored(&b.effects()));
    assert_eq!(b.stores(), before);
}

#[test]
fn join_against_a_wrong_server_changes_nothing() {
    let b = Device::new(2);
    b.favorite(1);
    let before = b.stores();
    let words = notae_sync::SyncCode::generate().expect("a code").words();

    assert_eq!(b.core.sync_join(SERVER.to_owned(), words), None);
    assert!(b.core.sync_next_request().is_some());
    b.core.sync_handle_response(HttpResponse {
        status: 200,
        body: "<html>Welcome to the hotel wifi</html>".to_owned(),
    });

    let snapshot = b.snapshot();
    assert_eq!(snapshot.sync.phase, SyncPhase::Off);
    assert_eq!(snapshot.sync.last_error, Some(SyncError::BadResponse));
    assert_eq!(b.core.sync_next_request(), None);
    assert!(!secret_stored(&b.effects()));
    assert_eq!(b.stores(), before);
}

#[test]
fn bad_address_and_code_are_refused_at_once() {
    let a = Device::new(1);
    assert_eq!(
        a.core.sync_create("http://example.com".to_owned()),
        Some(SyncError::BadAddress)
    );
    assert!(matches!(
        a.core
            .sync_join(SERVER.to_owned(), "not a sync code".to_owned()),
        Some(SyncError::BadCode { .. })
    ));
    assert_eq!(a.core.sync_next_request(), None);
    assert_eq!(a.phase(), SyncPhase::Off);
}

#[test]
fn delete_on_server_turns_the_other_device_off() {
    let mut store = server();
    let (a, b) = (Device::new(2), Device::new(2));
    pair(&a, &b, &mut store);
    a.favorite(0);
    sync(&a, &mut store);
    sync(&b, &mut store);

    assert!(a.core.sync_delete_chain());
    run_round(&a.core, &mut store);
    assert_eq!(a.phase(), SyncPhase::Off);
    assert!(a.effects().contains(&Effect::ForgetSyncSecret));

    assert!(b.core.sync_start_round(SyncTrigger::Manual));
    run_round(&b.core, &mut store);
    let snapshot = b.snapshot();
    assert_eq!(snapshot.sync.phase, SyncPhase::Off);
    assert_eq!(snapshot.sync.last_error, Some(SyncError::Deleted));
    assert!(b.effects().contains(&Effect::ForgetSyncSecret));
    assert_eq!(b.favorites(), vec![title(0)], "B keeps its data");
    assert!(!b.dir.path().join("sync-state.json").exists());
}

#[test]
fn kind_switched_off_is_neither_pushed_nor_applied_then_repulled() {
    let mut store = server();
    let (a, b) = (Device::new(3), Device::new(3));
    pair(&a, &b, &mut store);
    let no_favorites = SyncKinds {
        everything: false,
        favorites: false,
        ..SyncKinds::default()
    };
    b.core.sync_set_kinds(no_favorites);
    assert_eq!(b.snapshot().sync.kinds, no_favorites);

    a.favorite(0);
    sync(&a, &mut store);
    sync(&b, &mut store);
    assert!(b.favorites().is_empty(), "not applied");
    b.favorite(1);
    sync(&b, &mut store);
    sync(&a, &mut store);
    assert_eq!(a.favorites(), vec![title(0)], "not pushed");

    b.core.sync_set_kinds(SyncKinds::default());
    sync(&b, &mut store);
    sync(&a, &mut store);
    assert_eq!(b.favorites(), vec![title(0), title(1)]);
    assert_eq!(a.favorites(), vec![title(0), title(1)]);
}

#[test]
fn settings_record_carries_language_and_open_scores_in() {
    let mut store = server();
    let (a, b) = (Device::new(1), Device::new(1));
    pair(&a, &b, &mut store);
    b.effects();

    a.act(Action::SetLanguage {
        tag: "pl".to_owned(),
        chosen: true,
    });
    a.act(Action::SetOpenScoresIn {
        choice: OpenScoresIn::SystemApp,
    });
    sync(&a, &mut store);
    sync(&b, &mut store);

    assert!(b.effects().contains(&Effect::ApplyLanguage {
        tag: "pl".to_owned()
    }));
    let snapshot = b.snapshot();
    assert_eq!(snapshot.language, "pl");
    assert_eq!(snapshot.layout.open_scores_in, OpenScoresIn::SystemApp);
}

#[test]
fn recent_merges_to_twenty_newest() {
    let mut store = server();
    let (a, b) = (Device::new(40), Device::new(40));
    pair(&a, &b, &mut store);
    let open = |device: &Device, n: usize| {
        device.act(Action::OpenPdf {
            relative_path: format!("{}.pdf", title(n)),
            note_key: device.key(n),
            item_id: None,
        });
        device.act(Action::CloseViewer);
        tick();
    };
    for n in 0..15 {
        open(&a, n);
    }
    for n in 15..30 {
        open(&b, n);
    }
    sync(&a, &mut store);
    sync(&b, &mut store);
    sync(&a, &mut store);

    assert_eq!(a.section_count("recent"), 20);
    assert_eq!(b.section_count("recent"), 20);
    let recent = |device: &Device| {
        device.act(Action::SelectSection {
            key: "recent".to_owned(),
        });
        let mut titles: Vec<String> = device
            .snapshot()
            .rows
            .into_iter()
            .map(|row| row.title)
            .collect();
        titles.sort();
        titles
    };
    let newest: Vec<String> = (10..30).map(title).collect();
    assert_eq!(recent(&a), newest);
    assert_eq!(recent(&b), newest);
}

#[test]
fn edit_during_round_is_pushed_next_round() {
    let mut store = server();
    let (a, b) = (Device::new(1), Device::new(1));
    pair(&a, &b, &mut store);
    a.write_note(0, "first");

    assert!(a.core.sync_start_round(SyncTrigger::Manual));
    let pull = a.core.sync_next_request().expect("a pull");
    assert_eq!(pull.method, "GET");
    a.core.sync_handle_response(send(&mut store, &pull));
    let push = a.core.sync_next_request().expect("a push");
    assert_eq!(push.method, "POST");
    // The user edits while the push is on its way.
    tick();
    a.write_note(0, "second");
    a.core.sync_handle_response(send(&mut store, &push));
    // Not marked as pushed: it goes out in this round or the next.
    run_round(&a.core, &mut store);
    sync(&a, &mut store);
    sync(&b, &mut store);
    assert_eq!(b.note(0).as_deref(), Some("second"));
    assert_eq!(a.note(0).as_deref(), Some("second"));
}

#[test]
fn local_change_emits_sync_soon_only_when_on() {
    let mut store = server();
    let a = Device::new(2);
    a.favorite(0);
    assert!(!a.effects().contains(&Effect::SyncSoon), "off");

    assert_eq!(a.core.sync_create(SERVER.to_owned()), None);
    run_round(&a.core, &mut store);
    a.effects();
    a.act(Action::SetSidebarCollapsed {
        portrait: true,
        collapsed: true,
    });
    assert!(
        !a.effects().contains(&Effect::SyncSoon),
        "nothing synced changed"
    );
    a.favorite(1);
    assert_eq!(
        a.effects()
            .iter()
            .filter(|effect| **effect == Effect::SyncSoon)
            .count(),
        1
    );
    let set_id = a.new_set("Advent", 0);
    a.effects();
    let item = a.item_ids(&set_id).pop().expect("a piece");
    a.effects();
    a.draw(&set_id, &item, 0);
    assert!(a.effects().contains(&Effect::SyncSoon), "a drawing");
}

#[test]
fn deletions_while_off_are_not_logged() {
    let a = Device::new(2);
    a.favorite(0);
    a.favorite(0);
    a.write_note(1, "x");
    a.write_note(1, "");
    assert!(!a.dir.path().join("sync-state.json").exists());
}

#[test]
fn deletions_while_on_are_pushed() {
    let mut store = server();
    let (a, b) = (Device::new(2), Device::new(2));
    pair(&a, &b, &mut store);
    a.favorite(0);
    sync(&a, &mut store);
    sync(&b, &mut store);
    assert_eq!(b.favorites(), vec![title(0)]);

    a.favorite(0);
    sync(&a, &mut store);
    sync(&b, &mut store);
    assert!(b.favorites().is_empty());
}

#[test]
fn a_join_whose_stores_cannot_be_saved_turns_off_without_the_secret() {
    let mut store = server();
    let (a, b) = (Device::new(2), Device::new(2));
    a.favorite(0);
    assert_eq!(a.core.sync_create(SERVER.to_owned()), None);
    run_round(&a.core, &mut store);
    sync(&a, &mut store);
    let words = a.core.sync_words().expect("a code");

    b.files.fail_writes.store(true, Ordering::SeqCst);
    assert_eq!(b.core.sync_join(SERVER.to_owned(), words), None);
    run_round(&b.core, &mut store);

    let snapshot = b.snapshot();
    assert_eq!(snapshot.sync.phase, SyncPhase::Off);
    assert_eq!(snapshot.sync.last_error, Some(SyncError::Storage));
    assert!(!secret_stored(&b.effects()));
}

#[test]
fn resume_turns_sync_back_on_after_a_restart() {
    let mut store = server();
    let a = Device::new(2);
    assert_eq!(a.core.sync_create(SERVER.to_owned()), None);
    run_round(&a.core, &mut store);
    let (server, seed_hex) = a
        .effects()
        .into_iter()
        .find_map(|effect| match effect {
            Effect::StoreSyncSecret { server, seed_hex } => Some((server, seed_hex)),
            _ => None,
        })
        .expect("the secret");
    a.core.sync_leave();
    assert!(a.effects().contains(&Effect::ForgetSyncSecret));
    assert_eq!(a.phase(), SyncPhase::Off);

    a.core.sync_resume(server, seed_hex);
    assert_eq!(a.phase(), SyncPhase::On);
    assert!(a.core.sync_words().is_some());
    assert!(a.core.sync_qr().is_some());
    sync(&a, &mut store);
}

#[test]
fn resume_with_a_secret_that_does_not_open_forgets_it() {
    let a = Device::new(1);
    a.core.sync_resume(SERVER.to_owned(), "not hex".to_owned());
    assert_eq!(a.phase(), SyncPhase::Off);
    assert!(a.effects().contains(&Effect::ForgetSyncSecret));
}

#[test]
fn a_shown_code_decodes_from_its_qr() {
    let mut store = server();
    let a = Device::new(1);
    assert_eq!(a.core.sync_create(SERVER.to_owned()), None);
    run_round(&a.core, &mut store);
    let matrix = a.core.sync_qr().expect("a QR code");
    // Four pixels per module and a quiet zone of four modules.
    let scale = 4;
    let side = (matrix.size + 8) * scale;
    let mut gray = vec![255u8; (side * side) as usize];
    for y in 0..side {
        for x in 0..side {
            let (mx, my) = (x / scale, y / scale);
            if (4..matrix.size + 4).contains(&mx)
                && (4..matrix.size + 4).contains(&my)
                && matrix.dark[((my - 4) * matrix.size + mx - 4) as usize]
            {
                gray[(y * side + x) as usize] = 0;
            }
        }
    }
    let payload = a
        .core
        .sync_decode_qr(gray, side, side)
        .expect("the code reads");
    assert_eq!(payload.server, SERVER);
    assert_eq!(Some(payload.words), a.core.sync_words());
}

impl Device {
    fn draw_on_score(&self, n: usize, strokes: usize) {
        let stroke = Stroke {
            tool: Tool::Pen,
            color: 0xFF00_0000,
            width: 0.003,
            points: vec![0.1, 0.2, 0.3, 0.4],
        };
        self.act(Action::SaveScoreOverlay {
            note_key: self.key(n),
            overlay: Overlay {
                content_key: self.key(n),
                pages: vec![PageOverlay {
                    page: 0,
                    strokes: vec![stroke; strokes],
                    texts: Vec::new(),
                }],
                modified: 0,
            },
        });
    }

    /// The strokes the viewer shows on score `n` opened from the library.
    fn score_strokes(&self, n: usize) -> usize {
        let row = self
            .rows()
            .into_iter()
            .find(|row| row.note_key == self.key(n))
            .expect("the score is in the library");
        self.act(Action::OpenPdf {
            relative_path: row.relative_path,
            note_key: row.note_key,
            item_id: None,
        });
        let strokes = self
            .snapshot()
            .viewer
            .expect("the viewer is open")
            .overlay
            .map_or(0, |overlay| {
                overlay.pages.iter().map(|page| page.strokes.len()).sum()
            });
        self.act(Action::CloseViewer);
        strokes
    }
}

#[test]
fn score_marks_follow_the_score_to_another_device() {
    let mut store = server();
    let (a, b) = (Device::new(2), Device::new(2));
    pair(&a, &b, &mut store);

    a.effects();
    a.draw_on_score(1, 2);
    assert!(
        a.effects().contains(&Effect::SyncSoon),
        "a score mark is a change to sync"
    );
    sync(&a, &mut store);
    sync(&b, &mut store);
    assert_eq!(b.score_strokes(1), 2);
    assert!(b.drawing_files().is_empty(), "no set item got the marks");

    tick();
    b.draw_on_score(1, 3);
    sync(&b, &mut store);
    sync(&a, &mut store);
    assert_eq!(a.score_strokes(1), 3, "the newer marks win");

    tick();
    a.draw_on_score(1, 0);
    sync(&a, &mut store);
    sync(&b, &mut store);
    assert_eq!(b.score_strokes(1), 0, "erasing them all is a tombstone");
}
