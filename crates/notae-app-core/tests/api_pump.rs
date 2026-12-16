//! `NotaeCore` under the Pump driver, as the web drives it: no threads, the host calls `pump`
//! and every platform call runs on its thread.
#![allow(clippy::disallowed_methods, reason = "tests read the native clock")]

#[path = "support/fake_platform.rs"]
mod fake_platform;

use std::sync::{Arc, Mutex, MutexGuard, Weak, mpsc};
use std::thread;
use std::time::Duration;

use fake_platform::{FakePlatform, readable};
use notae_app_core::api::{
    Action, CoreListener, Driver, Effect, NotaeCore, Screen, Snapshot, StatusMessage,
};
use notae_app_core::data_files::{DataFiles, FsDataFiles, SqliteDataFiles};

const ROOT: &str = "content://tree/scores";
const OTHER: &str = "content://tree/other";

/// Every snapshot Kotlin (here, the web host) would receive, in arrival order.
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

    /// The newest snapshot, as Kotlin keeps it: the highest revision wins.
    fn latest(&self) -> Option<Snapshot> {
        self.lock()
            .iter()
            .max_by_key(|snapshot| snapshot.revision)
            .cloned()
    }
}

fn library_platform(titles: &[&str]) -> Arc<FakePlatform> {
    let platform = Arc::new(FakePlatform::default());
    platform.set_entries(Ok(titles
        .iter()
        .map(|title| readable(&format!("{title}.pdf"), title.as_bytes()))
        .collect()));
    platform
}

fn is_library(snapshot: &Snapshot) -> bool {
    snapshot.screen == Screen::Library
}

fn is_finished(snapshot: &Snapshot) -> bool {
    matches!(
        snapshot.banner.message,
        Some(StatusMessage::Finished { .. })
    )
}

fn titles(snapshot: &Snapshot) -> Vec<&str> {
    snapshot.rows.iter().map(|row| row.title.as_str()).collect()
}

fn pump_core(
    files: Arc<dyn DataFiles>,
    index: &std::path::Path,
    platform: &Arc<FakePlatform>,
    listener: &Arc<RecordingListener>,
) -> Arc<NotaeCore> {
    NotaeCore::with_data(
        files,
        index.to_string_lossy().into_owned(),
        Driver::Pump,
        Arc::clone(platform) as _,
        Arc::clone(listener) as _,
    )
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
fn pump_core_opens_and_scans_a_library_on_the_calling_thread() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave", "Kyrie"]);
    let listener = Arc::new(RecordingListener::default());
    let files = Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
    let core = pump_core(
        files,
        &dir.path().join("index.sqlite"),
        &platform,
        &listener,
    );

    core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
    core.dispatch(Action::Rescan);
    pump_to_idle(&core);

    let latest = listener.latest().expect("a snapshot");
    assert!(is_library(&latest), "{latest:#?}");
    assert!(is_finished(&latest), "{latest:#?}");
    assert_eq!(titles(&latest), vec!["Ave", "Kyrie"]);
    let calls = platform.calls();
    assert!(calls.contains(&format!("enumerate {ROOT}")), "{calls:?}");
    let here = thread::current().id();
    assert!(
        platform.threads().iter().all(|thread| *thread == here),
        "every platform call runs on the pumping thread"
    );
}

#[test]
fn library_handle_names_the_open_library() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let listener = Arc::new(RecordingListener::default());
    let files = Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
    let core = pump_core(
        files,
        &dir.path().join("index.sqlite"),
        &platform,
        &listener,
    );
    assert_eq!(core.library_handle(), None);

    core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
    pump_to_idle(&core);

    assert_eq!(core.library_handle().as_deref(), Some(ROOT));
}

#[test]
fn pump_core_does_nothing_until_pumped() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let listener = Arc::new(RecordingListener::default());
    let files = Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
    let core = pump_core(
        files,
        &dir.path().join("index.sqlite"),
        &platform,
        &listener,
    );

    core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
    thread::sleep(Duration::from_millis(100));

    assert!(!listener.lock().iter().any(is_library));
    assert!(!is_library(&core.snapshot()));
    assert!(
        !platform
            .calls()
            .iter()
            .any(|call| call.starts_with("check_root"))
    );
}

#[test]
fn pump_core_keeps_its_data_in_sqlite_data_files() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let index = dir.path().join("index.sqlite");
    let files = Arc::new(
        SqliteDataFiles::open(&dir.path().join("data.sqlite").to_string_lossy())
            .expect("data files"),
    );
    let platform = library_platform(&["Ave", "Kyrie"]);
    let listener = Arc::new(RecordingListener::default());
    let core = pump_core(Arc::clone(&files) as _, &index, &platform, &listener);
    core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
    pump_to_idle(&core);
    let library = listener.latest().expect("a snapshot");
    assert_eq!(titles(&library), vec!["Ave", "Kyrie"]);

    core.dispatch(Action::ToggleFavorite {
        note_key: library.rows[0].note_key.clone(),
    });
    drop(core);

    let favorites = files
        .read("favorites.json")
        .expect("readable")
        .expect("favorites saved");
    serde_json::from_slice::<serde_json::Value>(&favorites).expect("favorites parse");
    assert!(files.read("library-root.json").expect("readable").is_some());

    let listener = Arc::new(RecordingListener::default());
    let core = pump_core(files as _, &index, &platform, &listener);
    pump_to_idle(&core);
    let reopened = listener.latest().expect("a snapshot");
    assert!(is_library(&reopened), "{reopened:#?}");
    assert_eq!(titles(&reopened), vec!["Ave", "Kyrie"]);
    assert!(reopened.rows[0].favorite);
    assert!(!reopened.rows[1].favorite);
}

/// Records snapshots and pumps the core once from inside each one.
#[derive(Default)]
struct PumpingListener {
    recording: RecordingListener,
    core: Mutex<Weak<NotaeCore>>,
}

impl CoreListener for PumpingListener {
    fn on_snapshot(&self, snapshot: Snapshot) {
        self.recording.on_snapshot(snapshot);
        let core = self
            .core
            .lock()
            .expect("listener lock is healthy")
            .upgrade();
        if let Some(core) = core {
            core.pump();
        }
    }

    fn on_effect(&self, _effect: Effect) {}
}

#[test]
fn pumping_from_inside_the_listener_does_not_deadlock() {
    let (done, finished) = mpsc::channel();
    thread::spawn(move || {
        let dir = tempfile::tempdir().expect("temporary directory");
        let platform = library_platform(&["Ave", "Kyrie"]);
        let listener = Arc::new(PumpingListener::default());
        let core = NotaeCore::with_data(
            Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files")),
            dir.path()
                .join("index.sqlite")
                .to_string_lossy()
                .into_owned(),
            Driver::Pump,
            Arc::clone(&platform) as _,
            Arc::clone(&listener) as _,
        );
        *listener.core.lock().expect("listener lock is healthy") = Arc::downgrade(&core);

        core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
        pump_to_idle(&core);
        let _ = done.send(listener.recording.latest());
    });

    let latest = finished
        .recv_timeout(Duration::from_secs(10))
        .expect("the open and scan finish without a deadlock")
        .expect("a snapshot");
    assert!(is_library(&latest) && is_finished(&latest), "{latest:#?}");
    assert_eq!(titles(&latest), vec!["Ave", "Kyrie"]);
}

#[test]
fn picking_a_second_library_drops_the_first_ones_queued_work() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave", "Kyrie"]);
    let listener = Arc::new(RecordingListener::default());
    let files = Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
    let core = pump_core(
        files,
        &dir.path().join("index.sqlite"),
        &platform,
        &listener,
    );

    core.library_root_picked("Scores".to_owned(), ROOT.to_owned());
    // One pump opens the first library; its scan waits in the worker's queue.
    assert!(core.pump());
    core.dispatch(Action::Rescan);
    platform.set_entries(Ok(vec![readable("Gloria.pdf", b"Gloria")]));
    core.library_root_picked("Other".to_owned(), OTHER.to_owned());
    pump_to_idle(&core);

    let latest = listener.latest().expect("a snapshot");
    assert!(is_library(&latest), "{latest:#?}");
    assert_eq!(titles(&latest), vec!["Gloria"]);
    assert_eq!(latest.settings.library_name.as_deref(), Some("Other"));
    let calls = platform.calls();
    assert!(calls.contains(&format!("check_root {ROOT}")), "{calls:?}");
    assert!(
        !calls
            .iter()
            .any(|call| call.starts_with(&format!("enumerate {ROOT}"))
                || call.starts_with(&format!("hash {ROOT}"))),
        "the first library's queued scan never ran: {calls:?}"
    );
}
