//! The back-fill API: on the web the scan cannot read PDFs, so the host reads each score's text
//! and renders its thumbnail afterwards and hands them to the core.
#![allow(clippy::disallowed_methods, reason = "tests read the native clock")]

#[path = "support/fake_platform.rs"]
mod fake_platform;

use std::sync::{Arc, Mutex, MutexGuard};

use fake_platform::{FakePlatform, readable, sha256_hex};
use notae_app_core::api::{Action, Backfill, CoreListener, Driver, Effect, NotaeCore, Snapshot};
use notae_app_core::data_files::SqliteDataFiles;

const ROOT: &str = "content://tree/scores";

/// Every snapshot the host would receive, in arrival order.
#[derive(Default)]
struct RecordingListener {
    snapshots: Mutex<Vec<Snapshot>>,
}

impl CoreListener for RecordingListener {
    fn on_snapshot(&self, snapshot: Snapshot) {
        self.lock().push(snapshot);
    }

    fn on_effect(&self, _effect: Effect) {}
}

impl RecordingListener {
    fn lock(&self) -> MutexGuard<'_, Vec<Snapshot>> {
        self.snapshots.lock().expect("listener lock is healthy")
    }

    /// The newest snapshot: the highest revision wins.
    fn latest(&self) -> Snapshot {
        self.lock()
            .iter()
            .max_by_key(|snapshot| snapshot.revision)
            .cloned()
            .expect("a snapshot")
    }
}

/// A Pump core over SQLite data files (no file paths, as on the web) that scanned "Ave" and
/// "Kyrie" without reading their text or rendering their thumbnails.
struct Scanned {
    _dir: tempfile::TempDir,
    core: Arc<NotaeCore>,
    listener: Arc<RecordingListener>,
}

impl Scanned {
    fn new() -> Self {
        let dir = tempfile::tempdir().expect("temporary directory");
        let files = Arc::new(
            SqliteDataFiles::open(&dir.path().join("data.sqlite").to_string_lossy())
                .expect("data files"),
        );
        let platform = Arc::new(FakePlatform::default());
        platform.set_entries(Ok(vec![
            readable("Ave.pdf", b"Ave"),
            readable("Kyrie.pdf", b"Kyrie"),
        ]));
        platform.set_text(Ok(None));
        platform.set_thumbnail(Ok(false));
        let listener = Arc::new(RecordingListener::default());
        let core = NotaeCore::with_data(
            files,
            dir.path()
                .join("index.sqlite")
                .to_string_lossy()
                .into_owned(),
            Driver::Pump,
            platform as _,
            Arc::clone(&listener) as _,
        );
        core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
        core.dispatch(Action::Rescan);
        pump_to_idle(&core);
        Self {
            _dir: dir,
            core,
            listener,
        }
    }

    /// The content key of the score titled `title` (its fixture bytes are the title).
    fn key(&self, title: &str) -> String {
        sha256_hex(title.as_bytes())
    }

    fn backfill(&self, title: &str) -> Backfill {
        let key = self.key(title);
        self.core
            .backfill_needed()
            .into_iter()
            .find(|item| item.note_key == key)
            .expect("the score still needs something")
    }
}

/// Pumps until the core has nothing left to do.
fn pump_to_idle(core: &NotaeCore) {
    for _ in 0..1000 {
        if !core.pump() {
            return;
        }
    }
    panic!("the core was still busy after 1000 pumps");
}

#[test]
fn after_a_scan_without_pdf_access_every_score_needs_text_and_a_thumbnail() {
    let scanned = Scanned::new();

    let items = scanned.core.backfill_needed();

    assert_eq!(items.len(), 2, "{items:#?}");
    assert!(
        items
            .iter()
            .all(|item| item.needs_text && item.needs_thumbnail),
        "{items:#?}"
    );
    let paths: Vec<&str> = items
        .iter()
        .map(|item| item.relative_path.as_str())
        .collect();
    assert_eq!(paths, vec!["Ave.pdf", "Kyrie.pdf"]);
    assert_eq!(items[0].note_key, scanned.key("Ave"));
}

#[test]
fn stored_text_becomes_searchable_and_leaves_the_list() {
    let scanned = Scanned::new();
    let ave = scanned.key("Ave");

    let applied = scanned
        .core
        .store_page_texts(vec![(ave.clone(), "Gloria in excelsis\nDeo".into())]);
    pump_to_idle(&scanned.core);
    scanned.core.dispatch(Action::OpenSearch);
    scanned.core.dispatch(Action::SearchChanged {
        query: "excelsis".into(),
    });
    pump_to_idle(&scanned.core);

    assert_eq!(applied, 1);
    let latest = scanned.listener.latest();
    let titles: Vec<&str> = latest.rows.iter().map(|row| row.title.as_str()).collect();
    assert_eq!(titles, vec!["Ave"], "{latest:#?}");
    assert!(!latest.rows[0].text_pending, "{:#?}", latest.rows[0]);
    assert!(!scanned.backfill("Ave").needs_text);
    assert!(scanned.backfill("Kyrie").needs_text);
}

#[test]
fn a_stored_thumbnail_shows_in_the_next_snapshot_and_leaves_the_list() {
    let scanned = Scanned::new();
    let ave = scanned.key("Ave");
    let before = scanned.listener.lock().len();

    scanned
        .core
        .store_thumbnail(&ave, b"png")
        .expect("the thumbnail is stored");

    assert_eq!(scanned.listener.lock().len(), before + 1);
    let latest = scanned.listener.latest();
    let row = latest
        .rows
        .iter()
        .find(|row| row.note_key == ave)
        .expect("Ave is listed");
    assert_eq!(row.thumbnail, Some(format!("thumbnails/{ave}.png")));
    assert!(!scanned.backfill("Ave").needs_thumbnail);
}

#[test]
fn unknown_keys_are_skipped() {
    let scanned = Scanned::new();

    let applied = scanned.core.store_page_texts(vec![
        ("0".repeat(64), "x".into()),
        ("nonsense".into(), "x".into()),
    ]);

    assert_eq!(applied, 0);
}

#[test]
fn blank_texts_are_skipped() {
    let scanned = Scanned::new();
    let ave = scanned.key("Ave");

    let applied = scanned.core.store_page_texts(vec![(ave, " \n\t".into())]);

    assert_eq!(applied, 0);
    assert!(scanned.backfill("Ave").needs_text);
}

#[test]
fn the_threads_driver_lists_nothing() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = Arc::new(FakePlatform::default());
    platform.set_entries(Ok(vec![readable("Ave.pdf", b"Ave")]));
    let listener = Arc::new(RecordingListener::default());
    let core = NotaeCore::new(
        dir.path().to_string_lossy().into_owned(),
        Arc::clone(&platform) as _,
        Arc::clone(&listener) as _,
    );
    core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
    let deadline = std::time::Instant::now() + std::time::Duration::from_secs(10);
    while listener
        .lock()
        .iter()
        .all(|snapshot| snapshot.rows.is_empty())
    {
        assert!(
            std::time::Instant::now() < deadline,
            "the scan never finished"
        );
        std::thread::sleep(std::time::Duration::from_millis(10));
    }

    assert!(core.backfill_needed().is_empty());
}
