//! The UniFFI API: `NotaeCore` driven the way the Kotlin app drives it, with a scripted
//! platform and a listener that records what Kotlin would receive.
#![allow(clippy::disallowed_methods, reason = "tests read the native clock")]

#[path = "support/fake_platform.rs"]
mod fake_platform;

use std::path::Path;
use std::sync::mpsc;
use std::sync::{Arc, Condvar, Mutex, MutexGuard};
use std::thread;
use std::time::{Duration, Instant};

use fake_platform::{FakePlatform, entry, readable, sha256_hex};
use notae_app_core::SetStore;
use notae_app_core::api::{
    Action, CoreListener, Effect, ExportStatus, ImportConfirmation, ImportError, ImportStatus,
    LibraryLayout, LibrarySection, LineFile, NotaeCore, PageSpan, PositionOf, Screen, SearchScope,
    SetEntry, SetupError, SetupScreen, SharedSetReview, Snapshot, StatusMessage, Subtitle,
    UnmatchedPiece, VersionName, ViewerNotes, ViewerVersion,
};
use notae_app_core::platform::{DocumentContent, PlatformError};
use notae_app_core::score_notes::ScoreNotes;
use notae_app_core::store_file::StoreFile;
use notae_app_core::text::{Failure, RowStatus};
use notae_app_core::ui_prefs::{
    OpenScoresIn, VersionChoice, ViewerLayout, ViewerPages, ViewerScale,
};
use notae_domain::{Notation, SIDECAR_FILE, SIDECAR_VERSION, SidecarEntry, SidecarFile, Version};

const ROOT: &str = "content://tree/scores";

/// What Kotlin would receive: every snapshot and effect, in arrival order.
#[derive(Default)]
struct RecordingListener {
    received: Mutex<Received>,
    changed: Condvar,
}

#[derive(Default)]
struct Received {
    snapshots: Vec<Snapshot>,
    effects: Vec<Effect>,
}

impl CoreListener for RecordingListener {
    fn on_snapshot(&self, snapshot: Snapshot) {
        self.lock().snapshots.push(snapshot);
        self.changed.notify_all();
    }

    fn on_effect(&self, effect: Effect) {
        self.lock().effects.push(effect);
        self.changed.notify_all();
    }
}

impl RecordingListener {
    fn lock(&self) -> MutexGuard<'_, Received> {
        self.received.lock().expect("listener lock is healthy")
    }

    /// The newest snapshot, as Kotlin keeps it: the highest revision wins.
    fn latest(received: &Received) -> Option<&Snapshot> {
        received
            .snapshots
            .iter()
            .max_by_key(|snapshot| snapshot.revision)
    }

    /// Waits until the newest snapshot satisfies `done`, and returns it.
    fn wait_for(&self, what: &str, done: impl Fn(&Snapshot) -> bool) -> Snapshot {
        let deadline = Instant::now() + Duration::from_secs(30);
        let mut received = self.lock();
        loop {
            if let Some(snapshot) = Self::latest(&received).filter(|snapshot| done(snapshot)) {
                return snapshot.clone();
            }
            let left = deadline.saturating_duration_since(Instant::now());
            assert!(
                !left.is_zero(),
                "timed out waiting for {what}; last snapshot: {:#?}",
                Self::latest(&received)
            );
            received = self
                .changed
                .wait_timeout(received, left)
                .expect("listener lock is healthy")
                .0;
        }
    }

    fn effects(&self) -> Vec<Effect> {
        self.lock().effects.clone()
    }

    fn snapshot_count(&self) -> usize {
        self.lock().snapshots.len()
    }
}

struct Harness {
    core: Arc<NotaeCore>,
    platform: Arc<FakePlatform>,
    listener: Arc<RecordingListener>,
}

fn start(data_dir: &Path, platform: Arc<FakePlatform>) -> Harness {
    let listener = Arc::new(RecordingListener::default());
    let core = NotaeCore::new(
        data_dir.to_string_lossy().into_owned(),
        Arc::clone(&platform) as _,
        Arc::clone(&listener) as _,
    );
    Harness {
        core,
        platform,
        listener,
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

/// Opens the fake library and scans it; returns the snapshot with the rows.
fn open_and_scan(harness: &Harness) -> Snapshot {
    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    harness.listener.wait_for("the library", is_library);
    harness.core.dispatch(Action::Rescan);
    harness.listener.wait_for("the finished scan", is_finished)
}

/// Creates a set holding the first row's piece and leaves it open.
fn set_with_first_piece(harness: &Harness, library: &Snapshot) -> Snapshot {
    harness.core.dispatch(Action::NewSet);
    harness.core.dispatch(Action::SaveSetDialog {
        name: "Mass".to_owned(),
        date: None,
        notes: None,
    });
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::ToggleAddPickerPiece {
        note_key: library.rows[0].note_key.clone(),
    });
    harness.core.dispatch(Action::CloseAddPicker);
    harness.core.snapshot()
}

#[test]
fn notae_core_is_send_and_sync() {
    fn assert_send_sync<T: Send + Sync>() {}
    assert_send_sync::<NotaeCore>();
}

#[test]
fn fresh_core_starts_unconfigured() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), Arc::new(FakePlatform::default()));

    let snapshot = harness.core.snapshot();

    assert_eq!(
        snapshot.screen,
        Screen::Setup {
            setup: SetupScreen::Unconfigured
        }
    );
    assert!(snapshot.rows.is_empty());
    assert_eq!(snapshot.banner.message, None);
    assert!(snapshot.rescan_enabled);
    assert!(!harness.core.back(), "nothing to close on the setup screen");
    assert!(harness.platform.calls().is_empty());
}

#[test]
fn set_language_shows_in_the_snapshot_and_survives_a_restart() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), Arc::new(FakePlatform::default()));
    assert_eq!(harness.core.snapshot().language, "");
    harness.core.dispatch(Action::SetLanguage {
        tag: "pl".to_owned(),
        chosen: true,
    });
    assert_eq!(harness.core.snapshot().language, "pl");
    drop(harness);

    let harness = start(dir.path(), Arc::new(FakePlatform::default()));
    assert_eq!(harness.core.snapshot().language, "pl");
}

#[test]
fn tour_shows_once_after_library_opens() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    assert!(!harness.core.snapshot().show_tour, "no library, no tour");

    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    harness.listener.wait_for("the library", is_library);
    assert!(harness.core.snapshot().show_tour);

    harness.core.dispatch(Action::TourFinished);
    assert!(!harness.core.snapshot().show_tour);
    drop(harness);

    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    harness.listener.wait_for("the library", is_library);
    assert!(
        !harness.core.snapshot().show_tour,
        "finished stays finished"
    );
}

#[test]
fn show_tour_brings_it_back() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    harness.listener.wait_for("the library", is_library);
    harness.core.dispatch(Action::TourFinished);
    assert!(!harness.core.snapshot().show_tour);

    harness.core.dispatch(Action::ShowTour);

    assert!(harness.core.snapshot().show_tour);
}

#[test]
fn picking_root_and_rescan_produces_library_rows() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));

    harness.core.dispatch(Action::PickLibraryRoot);
    assert_eq!(
        harness.listener.effects(),
        vec![Effect::PickLibraryRoot { initial_uri: None }]
    );

    let scanned = open_and_scan(&harness);
    harness.core.dispatch(Action::PickLibraryRoot);
    assert_eq!(
        harness.listener.effects().last(),
        Some(&Effect::PickLibraryRoot {
            initial_uri: Some(ROOT.to_owned())
        }),
        "Change starts the picker at the open folder"
    );

    assert_eq!(titles(&scanned), vec!["Ave Maria", "Barka"]);
    assert_eq!(scanned.settings.library_name.as_deref(), Some("Scores"));
    let Some(StatusMessage::Finished { summary }) = scanned.banner.message else {
        unreachable!("is_finished matched");
    };
    assert_eq!(summary.added, 2);
    assert_eq!(summary.failures, 0);
    assert_eq!(scanned.sections[0].count, 2, "All scores counts both");
    let calls = harness.platform.calls();
    assert_eq!(calls[0], format!("check_root {ROOT}"));
    assert!(calls.contains(&format!("enumerate {ROOT}")));
    let test_thread = thread::current().id();
    assert!(
        harness
            .platform
            .threads()
            .iter()
            .all(|thread| *thread != test_thread),
        "the platform is never called on the dispatching thread"
    );
}

#[test]
fn picking_a_root_scans_without_rescan() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));

    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    let scanned = harness.listener.wait_for("the finished scan", is_finished);

    assert_eq!(titles(&scanned), vec!["Ave Maria", "Barka"]);
}

#[test]
fn restarting_with_a_saved_root_scans() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let first = start(dir.path(), Arc::clone(&platform));
    first
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    // The first scan is indexed before the restart, so the index never depends on how far a
    // scan cancelled by the drop got (issue #107).
    first.listener.wait_for("the first scan", is_finished);
    drop(first);

    // A startup scan that changes nothing leaves no banner, so the folder gains a score: the
    // restart's scan has something to report, and only a scan can find it.
    let restarted = start(
        dir.path(),
        library_platform(&["Ave Maria", "Barka", "Cantate"]),
    );
    let scanned = restarted
        .listener
        .wait_for("the finished scan", |snapshot| {
            is_library(snapshot) && is_finished(snapshot)
        });

    assert_eq!(titles(&scanned), vec!["Ave Maria", "Barka", "Cantate"]);
    assert!(
        restarted
            .platform
            .calls()
            .contains(&format!("enumerate {ROOT}"))
    );
}

/// Picks the root and waits until its scan is blocked inside `enumerate`.
fn pick_with_blocked_scan(harness: &Harness) -> std::sync::mpsc::Sender<()> {
    let release = harness.platform.hold_enumerate();
    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    wait_for_calls(&harness.platform, "enumerate", 1);
    release
}

/// Waits until the platform has received `method` at least `times` times.
fn wait_for_calls(platform: &FakePlatform, method: &str, times: usize) {
    let deadline = Instant::now() + Duration::from_secs(10);
    let prefix = format!("{method} ");
    while platform
        .calls()
        .iter()
        .filter(|call| call.starts_with(&prefix))
        .count()
        < times
    {
        assert!(
            Instant::now() < deadline,
            "{method} was not called {times} times"
        );
        thread::sleep(Duration::from_millis(5));
    }
}

#[test]
fn re_picking_a_root_during_a_scan_scans_the_new_root() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let release = pick_with_blocked_scan(&harness);

    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    // The core thread cancels the old worker, which waits in `enumerate`, before it checks
    // the new root.
    wait_for_calls(&harness.platform, "check_root", 2);
    drop(release);
    let scanned = harness.listener.wait_for("the finished scan", is_finished);

    assert_eq!(titles(&scanned), vec!["Ave Maria", "Barka"]);
    assert!(!scanned.banner.busy);
}

#[test]
fn a_re_picked_root_is_not_scanned_until_the_old_worker_stops() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let release = pick_with_blocked_scan(&harness);

    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    wait_for_calls(&harness.platform, "check_root", 2);
    // The new worker exists but waits: two workers never write the index at once.
    thread::sleep(Duration::from_millis(200));
    let enumerations = |platform: &FakePlatform| {
        platform
            .calls()
            .iter()
            .filter(|call| call.starts_with("enumerate "))
            .count()
    };
    assert_eq!(enumerations(&harness.platform), 1);

    drop(release);
    harness.listener.wait_for("the finished scan", is_finished);
    assert_eq!(enumerations(&harness.platform), 2);
}

#[test]
fn re_picking_a_root_that_lost_permission_leaves_no_scan_running() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let release = pick_with_blocked_scan(&harness);

    harness
        .platform
        .set_root(Err(PlatformError::PermissionLost));
    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    wait_for_calls(&harness.platform, "check_root", 2);
    drop(release);
    let lost = harness.listener.wait_for("permission lost", |snapshot| {
        matches!(
            snapshot.screen,
            Screen::Setup {
                setup: SetupScreen::PermissionLost { .. }
            }
        )
    });

    assert!(!lost.banner.busy, "no scan is showing without a worker");
}

#[test]
fn back_closes_innermost_first() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let LibrarySetKey(set_id) = open_set_key(&in_set);
    let Some(SetEntry::Piece { row: piece }) = in_set.set_entries.first() else {
        panic!("the set holds the piece: {:#?}", in_set.set_entries);
    };
    // Reorder mode, then details, search, a dialog and a sheet, all open at once.
    harness.core.dispatch(Action::ReorderStarted);
    assert!(harness.core.snapshot().reordering);
    harness.core.dispatch(Action::SelectScore {
        selection_id: piece.selection_id.clone(),
    });
    harness.core.dispatch(Action::OpenSearch);
    harness.core.dispatch(Action::DeleteSet {
        set_id: set_id.clone(),
    });
    harness.core.dispatch(Action::AddToSet {
        note_key: piece.note_key.clone(),
    });
    let all_open = harness.core.snapshot();
    assert!(all_open.add_to_set.is_some());
    assert!(all_open.delete_set.is_some());
    assert!(all_open.selection.is_some());
    assert_eq!(all_open.screen, Screen::Search);

    assert!(harness.core.back(), "closes the sheet");
    let after = harness.core.snapshot();
    assert!(after.add_to_set.is_none());
    assert!(after.delete_set.is_some());

    assert!(harness.core.back(), "closes the dialog");
    let after = harness.core.snapshot();
    assert!(after.delete_set.is_none());
    assert!(after.selection.is_some());

    // Search is drawn over the details (ruling R45), so it closes first.
    assert!(harness.core.back(), "closes search");
    let after = harness.core.snapshot();
    assert_eq!(after.screen, Screen::Library);
    assert_eq!(after.section_key, format!("set:{set_id}"));
    assert!(after.selection.is_some(), "the details stay open");

    assert!(harness.core.back(), "closes the details");
    assert!(harness.core.snapshot().selection.is_none());

    harness.core.dispatch(Action::OpenSettings);
    assert_eq!(harness.core.snapshot().screen, Screen::Settings);
    assert!(harness.core.back(), "closes settings");
    assert_eq!(harness.core.snapshot().screen, Screen::Library);
    assert!(harness.core.snapshot().reordering);

    assert!(harness.core.back(), "finishes reorder mode");
    let after = harness.core.snapshot();
    assert!(!after.reordering);
    assert_eq!(
        after.section_key,
        format!("set:{set_id}"),
        "still in the set"
    );

    assert!(harness.core.back(), "leaves the set for the list of sets");
    assert_eq!(harness.core.snapshot().section_key, "sets");

    assert!(harness.core.back(), "returns from Sets to the library");
    assert_eq!(harness.core.snapshot().section_key, "all");

    assert!(
        !harness.core.back(),
        "the library itself has nothing to close"
    );
    assert_eq!(harness.core.snapshot().section_key, "all", "unchanged");
    // Every back that closed something told Kotlin.
    let received = harness.listener.snapshot_count();
    assert!(received >= 8, "{received} snapshots");
}

#[test]
fn back_from_another_section_returns_to_the_library_first() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    // A composer, so the library has a composer section.
    let note_key = library.rows[0].note_key.clone();
    harness.core.dispatch(Action::EditMetadata {
        note_key: note_key.clone(),
    });
    harness.core.dispatch(Action::SaveMetadata {
        note_key,
        number: String::new(),
        title: library.rows[0].title.clone(),
        composer: "Schubert".to_owned(),
        tags: String::new(),
    });
    let composed = harness
        .listener
        .wait_for("the composer section", |snapshot| {
            !snapshot.composers.is_empty()
        });
    let composer = composed.composers[0].key.clone();

    for key in ["recent", "favorites", "sets", composer.as_str()] {
        harness.core.dispatch(Action::SelectSection {
            key: key.to_owned(),
        });
        assert_eq!(harness.core.snapshot().section_key, key);
        assert!(harness.core.back(), "Back leaves {key}");
        assert_eq!(harness.core.snapshot().section_key, "all", "from {key}");
        assert!(!harness.core.back(), "the library sends the app away");
    }
}

#[test]
fn back_closes_search_and_settings_before_the_details() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let selection_id = library.rows[1].selection_id.clone();
    harness.core.dispatch(Action::SelectScore {
        selection_id: selection_id.clone(),
    });
    let selected = |snapshot: &Snapshot| {
        snapshot
            .selection
            .as_ref()
            .map(|s| s.row.selection_id.clone())
    };

    harness.core.dispatch(Action::OpenSearch);
    assert!(harness.core.back(), "closes search");
    let after = harness.core.snapshot();
    assert_eq!(after.screen, Screen::Library);
    assert_eq!(
        selected(&after),
        Some(selection_id.clone()),
        "back keeps the details"
    );

    harness.core.dispatch(Action::OpenSearch);
    harness.core.dispatch(Action::CloseSearch);
    let after = harness.core.snapshot();
    assert_eq!(after.screen, Screen::Library);
    assert_eq!(
        selected(&after),
        Some(selection_id.clone()),
        "Escape keeps the details too"
    );

    harness.core.dispatch(Action::OpenSettings);
    assert!(harness.core.back(), "closes settings");
    let after = harness.core.snapshot();
    assert_eq!(after.screen, Screen::Library);
    assert_eq!(
        selected(&after),
        Some(selection_id),
        "back keeps the details"
    );

    assert!(harness.core.back(), "closes the details");
    assert!(harness.core.snapshot().selection.is_none());
}

fn selected_id(snapshot: &Snapshot) -> Option<String> {
    snapshot
        .selection
        .as_ref()
        .map(|selection| selection.row.selection_id.clone())
}

/// Types `query` in Search and waits until its hits are the rows.
fn search_for(harness: &Harness, query: &str, hits: &[&str]) {
    harness.core.dispatch(Action::SearchChanged {
        query: query.to_owned(),
    });
    harness
        .listener
        .wait_for("the search hits", |snapshot| titles(snapshot) == hits);
}

/// Leaves Search without a result and waits for the whole library's rows.
fn close_search_and_wait(harness: &Harness, rows: usize) -> Snapshot {
    harness.core.dispatch(Action::CloseSearch);
    harness.listener.wait_for("the library rows", |snapshot| {
        is_library(snapshot)
            && snapshot.rows.len() == rows
            && (snapshot.rows.iter()).all(|row| row.status != RowStatus::MissingFromLibrary)
    })
}

#[test]
fn a_search_that_excludes_the_selection_keeps_the_details() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    let library = open_and_scan(&harness);
    let barka = library.rows[1].selection_id.clone();
    harness.core.dispatch(Action::SelectScore {
        selection_id: barka.clone(),
    });

    harness.core.dispatch(Action::OpenSearch);
    search_for(&harness, "Ave", &["Ave Maria"]);
    let closed = close_search_and_wait(&harness, 2);
    assert_eq!(selected_id(&closed), Some(barka.clone()), "in the library");
    drop(harness);
    let restarted = start(dir.path(), Arc::clone(&platform));
    let restored = restarted
        .listener
        .wait_for("the restored rows", |snapshot| snapshot.rows.len() == 2);
    assert_eq!(selected_id(&restored), Some(barka), "and in ui-prefs");

    // Inside a set, the selection is the item id of the set's copy of Ave Maria.
    let in_set = set_with_first_piece(&restarted, &restored);
    let item = in_set.rows[0].selection_id.clone();
    restarted.core.dispatch(Action::SelectScore {
        selection_id: item.clone(),
    });
    restarted.core.dispatch(Action::OpenSearch);
    search_for(&restarted, "Barka", &["Barka"]);
    let closed = close_search_and_wait(&restarted, 1);
    assert_eq!(selected_id(&closed), Some(item), "in a set");
}

#[test]
fn a_search_typed_before_search_closed_is_dropped_after_it() {
    // The web app searches a pause after the last key: one still waiting when Escape closes
    // Search reaches the core after CloseSearch, and must not filter the library.
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    open_and_scan(&harness);
    harness.core.dispatch(Action::OpenSearch);
    search_for(&harness, "Ave", &["Ave Maria"]);
    close_search_and_wait(&harness, 2);

    harness.core.dispatch(Action::SearchChanged {
        query: "Barka".to_owned(),
    });
    let after = harness.core.snapshot();
    assert!(is_library(&after));
    assert_eq!(after.search.query, "", "the library is not searched");
}

#[test]
fn a_score_deleted_during_search_is_unselected_when_search_closes() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::SelectScore {
        selection_id: library.rows[1].selection_id.clone(),
    });
    harness.core.dispatch(Action::OpenSearch);
    search_for(&harness, "Ave", &["Ave Maria"]);
    platform.set_entries(Ok(vec![readable("Ave Maria.pdf", b"Ave Maria")]));
    harness.core.dispatch(Action::AcknowledgeOperation);
    assert!(
        !is_finished(&harness.core.snapshot()),
        "the first result is gone"
    );
    harness.core.dispatch(Action::Rescan);
    harness.listener.wait_for("the second scan", is_finished);

    let closed = close_search_and_wait(&harness, 1);
    assert_eq!(selected_id(&closed), None);
}

/// Searches the titles for "Ave" and chooses the hit, opening its details over Search.
fn choose_ave_maria(harness: &Harness) -> Snapshot {
    harness.core.dispatch(Action::OpenSearch);
    harness.core.dispatch(Action::SearchScopeChanged {
        scope: SearchScope::Titles,
    });
    search_for(harness, "Ave", &["Ave Maria"]);
    let hit = harness.core.snapshot().rows[0].note_key.clone();
    harness
        .core
        .dispatch(Action::SearchResultChosen { note_key: hit });
    harness.core.snapshot()
}

/// Search as it was left: the query, the scope and the hits.
fn assert_results_kept(snapshot: &Snapshot) {
    assert_eq!(snapshot.screen, Screen::Search);
    assert_eq!(snapshot.search.query, "Ave");
    assert_eq!(snapshot.search.scope, SearchScope::Titles);
    assert_eq!(titles(snapshot), ["Ave Maria"]);
    assert_eq!(snapshot.selection, None);
    assert!(!snapshot.details_over_search);
}

#[test]
fn back_from_a_chosen_result_returns_to_the_results() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    open_and_scan(&harness);

    let chosen = choose_ave_maria(&harness);
    assert_eq!(
        chosen.screen,
        Screen::Search,
        "Search stays under the details"
    );
    assert!(chosen.details_over_search);
    assert_eq!(
        chosen.selection.map(|selection| selection.row.title),
        Some("Ave Maria".to_owned())
    );

    // The viewer opened from the details closes first, then the details.
    open(&harness, &harness.core.snapshot().rows[0]);
    assert!(harness.core.back(), "closes the viewer");
    let after = harness.core.snapshot();
    assert_eq!(after.viewer, None);
    assert!(after.details_over_search, "the details stay over Search");
    assert!(harness.core.back(), "closes the details");
    assert_results_kept(&harness.core.snapshot());

    // Back from Search returns to the library under it, with nothing selected.
    assert!(harness.core.back(), "closes search");
    let library = harness.listener.wait_for("the library rows", |snapshot| {
        is_library(snapshot) && snapshot.rows.len() == 2
    });
    assert_eq!(library.selection, None);
    assert!(!library.details_over_search);

    // Search opened afresh starts empty.
    harness.core.dispatch(Action::OpenSearch);
    let fresh = harness.core.snapshot();
    assert_eq!(fresh.screen, Screen::Search);
    assert_eq!(fresh.search.query, "");
    assert_eq!(fresh.search.scope, SearchScope::Everything);
}

#[test]
fn escape_and_ctrl_k_from_a_chosen_result_return_to_the_results() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    open_and_scan(&harness);

    choose_ave_maria(&harness);
    // Escape and the back arrow on the details.
    harness.core.dispatch(Action::ClearSelection);
    assert_results_kept(&harness.core.snapshot());

    let hit = harness.core.snapshot().rows[0].note_key.clone();
    harness
        .core
        .dispatch(Action::SearchResultChosen { note_key: hit });
    assert!(harness.core.snapshot().details_over_search);
    // Search is already under the details, so Ctrl K goes back to it.
    harness.core.dispatch(Action::OpenSearch);
    assert_results_kept(&harness.core.snapshot());
}

#[test]
fn closing_search_closes_a_chosen_result_with_it() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    // Details open before Search stay under it (ruling R45) until a result replaces them.
    harness.core.dispatch(Action::SelectScore {
        selection_id: library.rows[1].selection_id.clone(),
    });
    choose_ave_maria(&harness);
    let closed = close_search_and_wait(&harness, 2);
    assert_eq!(closed.selection, None);
    assert!(!closed.details_over_search);
}

/// One Back from Search whose chosen result left the hits closes Search, and the result does
/// not reappear beside the library.
fn assert_one_back_closes_search(harness: &Harness) {
    let gone = harness.core.snapshot();
    assert_eq!(gone.screen, Screen::Search);
    assert!(!gone.details_over_search, "the result left the hits");
    assert!(harness.core.back(), "closes search");
    let library = harness.listener.wait_for("the library", is_library);
    assert_eq!(library.selection, None);
    assert!(!library.details_over_search);
}

#[test]
fn back_closes_search_when_an_edit_drops_the_chosen_result_from_the_hits() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let save_composer = |composer: &str| {
        let note_key = library.rows[0].note_key.clone();
        harness.core.dispatch(Action::EditMetadata {
            note_key: note_key.clone(),
        });
        harness.core.dispatch(Action::SaveMetadata {
            note_key,
            number: String::new(),
            title: library.rows[0].title.clone(),
            composer: composer.to_owned(),
            tags: String::new(),
        });
    };
    save_composer("Schubert");
    harness
        .listener
        .wait_for("the composer section", |snapshot| {
            !snapshot.composers.is_empty()
        });

    // A composer search, as file names would still match a title search.
    harness.core.dispatch(Action::OpenSearch);
    harness.core.dispatch(Action::SearchScopeChanged {
        scope: SearchScope::Composers,
    });
    search_for(&harness, "Schubert", &["Ave Maria"]);
    let hit = harness.core.snapshot().rows[0].note_key.clone();
    harness
        .core
        .dispatch(Action::SearchResultChosen { note_key: hit });
    assert!(harness.core.snapshot().details_over_search);

    save_composer("Gounod");
    harness
        .listener
        .wait_for("the search without hits", |snapshot| {
            snapshot.rows.is_empty() && snapshot.metadata_editor.is_none()
        });
    assert_one_back_closes_search(&harness);
}

#[test]
fn back_closes_search_when_a_scan_removes_the_chosen_result() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    open_and_scan(&harness);

    choose_ave_maria(&harness);
    platform.set_entries(Ok(vec![readable("Barka.pdf", b"Barka")]));
    harness.core.dispatch(Action::AcknowledgeOperation);
    harness.core.dispatch(Action::Rescan);
    harness
        .listener
        .wait_for("the scan without Ave Maria", |snapshot| {
            is_finished(snapshot) && snapshot.rows.is_empty()
        });
    assert_one_back_closes_search(&harness);
}

fn entry_ids(snapshot: &Snapshot) -> Vec<String> {
    snapshot
        .set_entries
        .iter()
        .map(|entry| match entry {
            SetEntry::Piece { row } => row.item_id.clone().unwrap_or_default(),
            SetEntry::Note { item_id, .. } => item_id.clone(),
        })
        .collect()
}

#[test]
fn reorder_moves_items_keeps_the_layout_and_persists() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(
        dir.path(),
        library_platform(&["Ave Maria", "Barka", "Credo"]),
    );
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::OpenAddPicker);
    for row in &library.rows[1..] {
        harness.core.dispatch(Action::ToggleAddPickerPiece {
            note_key: row.note_key.clone(),
        });
    }
    harness.core.dispatch(Action::CloseAddPicker);
    let in_set = harness.core.snapshot();
    let LibrarySetKey(set_id) = open_set_key(&in_set);
    let ids = entry_ids(&in_set);
    assert_eq!(ids.len(), 3);
    let view = in_set.layout.library_view;
    assert!(!in_set.reordering);

    // Starting reorder mode closes the details beside the set.
    harness.core.dispatch(Action::SelectScore {
        selection_id: ids[0].clone(),
    });
    harness.core.dispatch(Action::ReorderStarted);
    let started = harness.core.snapshot();
    assert!(started.reordering);
    assert!(started.selection.is_none());

    harness.core.dispatch(Action::MoveSetItem {
        item_id: ids[0].clone(),
        delta: 1,
    });
    assert_eq!(
        entry_ids(&harness.core.snapshot()),
        [ids[1].clone(), ids[0].clone(), ids[2].clone()]
    );
    harness.core.dispatch(Action::MoveSetItemTo {
        item_id: ids[2].clone(),
        index: 0,
    });
    let moved = harness.core.snapshot();
    let order = vec![ids[2].clone(), ids[1].clone(), ids[0].clone()];
    assert_eq!(entry_ids(&moved), order);
    assert_eq!(moved.layout.library_view, view, "the layout choice is kept");

    harness.core.dispatch(Action::ReorderFinished);
    let done = harness.core.snapshot();
    assert!(!done.reordering);
    assert_eq!(done.layout.library_view, view);

    // Leaving the set ends reorder mode.
    harness.core.dispatch(Action::ReorderStarted);
    harness.core.dispatch(Action::SelectSection {
        key: "sets".to_owned(),
    });
    assert!(!harness.core.snapshot().reordering);
    harness.core.dispatch(Action::OpenSet {
        set_id: set_id.clone(),
    });
    assert!(!harness.core.snapshot().reordering);
    // Reorder mode needs an open set.
    harness.core.dispatch(Action::SelectSection {
        key: "sets".to_owned(),
    });
    harness.core.dispatch(Action::ReorderStarted);
    assert!(!harness.core.snapshot().reordering);
    drop(harness);

    // The order is saved: a new core reads it back.
    let harness = start(
        dir.path(),
        library_platform(&["Ave Maria", "Barka", "Credo"]),
    );
    open_and_scan(&harness);
    harness.core.dispatch(Action::OpenSet { set_id });
    assert_eq!(entry_ids(&harness.core.snapshot()), order);
}

fn notes(snapshot: &Snapshot) -> Vec<(u32, &str)> {
    snapshot
        .set_entries
        .iter()
        .filter_map(|entry| match entry {
            SetEntry::Note { position, text, .. } => Some((*position, text.as_str())),
            SetEntry::Piece { .. } => None,
        })
        .collect()
}

#[test]
fn add_note_appends_at_the_end_and_closes_the_picker() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::AddNote {
        text: "  Psalm 23\n".to_owned(),
    });
    let added = harness.core.snapshot();
    assert!(added.add_picker.is_none(), "Add note closes the picker");
    assert_eq!(notes(&added), [(2, "Psalm 23")], "at the end, trimmed");
    assert_eq!(
        added.subtitle,
        Subtitle::Set {
            date: None,
            pieces: 1,
            notes: 1
        }
    );
    assert_eq!(added.rows.len(), 1, "a note is not a score row");
    let ids = entry_ids(&added);
    let LibrarySetKey(set_id) = open_set_key(&added);

    harness.core.dispatch(Action::EditNote {
        item_id: ids[1].clone(),
        text: "Psalm 23, verses 1-3 ".to_owned(),
    });
    assert_eq!(
        notes(&harness.core.snapshot()),
        [(2, "Psalm 23, verses 1-3")]
    );
    // A new piece goes after the note.
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::ToggleAddPickerPiece {
        note_key: library.rows[1].note_key.clone(),
    });
    harness.core.dispatch(Action::CloseAddPicker);
    assert_eq!(entry_ids(&harness.core.snapshot())[..2], ids[..]);
    harness.core.dispatch(Action::RemoveSetItem {
        item_id: ids[1].clone(),
    });
    assert!(notes(&harness.core.snapshot()).is_empty(), "removed");
    harness.core.dispatch(Action::AddNote {
        text: "Homily".to_owned(),
    });
    drop(harness);

    // Notes are saved with the set.
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    open_and_scan(&harness);
    harness.core.dispatch(Action::OpenSet { set_id });
    assert_eq!(notes(&harness.core.snapshot()), [(3, "Homily")]);
}

#[test]
fn empty_note_cannot_be_added() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::AddNote {
        text: "Psalm".to_owned(),
    });
    let before = harness.core.snapshot();
    let note_id = entry_ids(&before)[1].clone();
    harness.core.dispatch(Action::OpenAddPicker);
    for blank in ["", " ", " \n\t "] {
        harness.core.dispatch(Action::AddNote {
            text: blank.to_owned(),
        });
        harness.core.dispatch(Action::EditNote {
            item_id: note_id.clone(),
            text: blank.to_owned(),
        });
    }
    let after = harness.core.snapshot();
    assert_eq!(entry_ids(&after), entry_ids(&before), "nothing added");
    assert_eq!(notes(&after), [(2, "Psalm")], "the note keeps its text");
    assert!(
        after.add_picker.is_some(),
        "a blank note leaves the picker open"
    );
}

#[test]
fn details_previous_next_skip_notes() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::AddNote {
        text: "Psalm".to_owned(),
    });
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::ToggleAddPickerPiece {
        note_key: library.rows[1].note_key.clone(),
    });
    harness.core.dispatch(Action::CloseAddPicker);
    let ids = entry_ids(&harness.core.snapshot());
    assert_eq!(ids.len(), 3);

    harness.core.dispatch(Action::SelectScore {
        selection_id: ids[0].clone(),
    });
    let first = harness.core.snapshot().selection.expect("details open");
    assert_eq!(first.previous, None);
    assert_eq!(
        first.next.as_deref(),
        Some(ids[2].as_str()),
        "over the note"
    );
    let place = first.position.expect("in the set");
    assert_eq!(
        (place.position, place.total),
        (1, 2),
        "notes are not counted"
    );

    harness.core.dispatch(Action::SelectScore {
        selection_id: ids[2].clone(),
    });
    let last = harness.core.snapshot().selection.expect("details open");
    assert_eq!(
        last.previous.as_deref(),
        Some(ids[0].as_str()),
        "over the note"
    );
    assert_eq!(last.next, None);
    let place = last.position.expect("in the set");
    assert_eq!((place.position, place.total), (2, 2));
    assert_eq!(
        last.row.position,
        Some(3),
        "the badge still counts the note"
    );

    // A note has no details.
    harness.core.dispatch(Action::SelectScore {
        selection_id: ids[1].clone(),
    });
    assert!(harness.core.snapshot().selection.is_none());
}

struct LibrarySetKey(String);

fn open_set_key(snapshot: &Snapshot) -> LibrarySetKey {
    LibrarySetKey(
        snapshot
            .section_key
            .strip_prefix("set:")
            .unwrap_or_else(|| panic!("a set is open: {}", snapshot.section_key))
            .to_owned(),
    )
}

#[test]
fn revoked_root_snapshot_is_permission_lost() {
    let lost = Screen::Setup {
        setup: SetupScreen::PermissionLost {
            folder: "Scores".to_owned(),
        },
    };

    // At open: the folder picked is not readable.
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria"]);
    platform.set_root(Err(PlatformError::PermissionLost));
    let harness = start(dir.path(), Arc::clone(&platform));
    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    harness
        .listener
        .wait_for("permission lost at open", |snapshot| {
            snapshot.screen == lost
        });
    assert!(!harness.core.back());
    drop(harness);

    // At reopen: a later launch finds the saved folder revoked.
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria"]);
    let first = start(dir.path(), Arc::clone(&platform));
    open_and_scan(&first);
    drop(first);
    platform.set_root(Err(PlatformError::PermissionLost));
    let relaunched = start(dir.path(), Arc::clone(&platform));
    let first_frame = relaunched.core.snapshot().screen;
    assert!(
        first_frame == Screen::Loading || first_frame == lost,
        "the first frame waits for the saved folder: {first_frame:?}"
    );
    relaunched
        .listener
        .wait_for("permission lost at reopen", |snapshot| {
            snapshot.screen == lost
        });
    let welcome = Screen::Setup {
        setup: SetupScreen::Unconfigured,
    };
    assert!(
        relaunched
            .listener
            .lock()
            .snapshots
            .iter()
            .all(|snapshot| snapshot.screen != welcome),
        "never the Welcome screen for a saved folder"
    );
    relaunched.core.dispatch(Action::PickLibraryRoot);
    assert_eq!(
        relaunched.listener.effects(),
        vec![Effect::PickLibraryRoot {
            initial_uri: Some(ROOT.to_owned())
        }],
        "Reconnect starts the picker at the saved folder"
    );

    // During a scan: the grant goes while the library is open.
    platform.set_root(Ok(()));
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), Arc::clone(&platform));
    open_and_scan(&harness);
    harness.core.dispatch(Action::AcknowledgeOperation);
    platform.set_entries(Err(PlatformError::PermissionLost));
    harness.core.dispatch(Action::Rescan);
    let revoked = harness
        .listener
        .wait_for("permission lost mid-scan", |snapshot| {
            snapshot.screen == lost
        });
    assert_eq!(revoked.banner.message, None, "no stale failure banner");

    // Picking the folder again reconnects it.
    platform.set_entries(Ok(vec![readable("Ave Maria.pdf", b"Ave Maria")]));
    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    let reconnected = harness.listener.wait_for("the library again", is_library);
    assert_eq!(titles(&reconnected), vec!["Ave Maria"]);
}

#[test]
fn platform_error_becomes_file_failure() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = Arc::new(FakePlatform::default());
    platform.set_entries(Ok(vec![
        readable("Ave Maria.pdf", b"Ave Maria"),
        entry("Broken.pdf", DocumentContent::Unreadable, 10),
    ]));
    // A Kotlin exception inside the text call reaches the core as `Unavailable`.
    platform.set_text(Err(PlatformError::Unavailable {
        detail: "java.io.IOException: stream closed".to_owned(),
    }));
    let harness = start(dir.path(), platform);

    let scanned = open_and_scan(&harness);

    let Some(StatusMessage::Finished { summary }) = scanned.banner.message else {
        unreachable!("is_finished matched");
    };
    assert_eq!(summary.failures, 2, "{summary:?}");
    assert!(!scanned.banner.busy);
    assert!(scanned.banner.acknowledge_enabled);
    assert!(titles(&scanned).contains(&"Ave Maria"));
    assert_eq!(scanned.screen, Screen::Library);
}

#[test]
fn opening_a_set_piece_in_the_system_app_emits_open_pdf_with_item_id() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::SetOpenScoresIn {
        choice: OpenScoresIn::SystemApp,
    });
    let in_set = set_with_first_piece(&harness, &library);
    let row = in_set.rows[0].clone();
    let item_id = row.item_id.clone().expect("a set row has an item id");
    assert_eq!(row.selection_id, item_id);

    harness.core.dispatch(Action::OpenPdf {
        relative_path: row.relative_path.clone(),
        note_key: row.note_key.clone(),
        item_id: Some(item_id.clone()),
    });

    assert_eq!(
        harness.listener.effects().last(),
        Some(&Effect::OpenPdf {
            uri: ROOT.to_owned(),
            relative_path: "Ave Maria.pdf".to_owned(),
            note_key: row.note_key.clone(),
            item_id: Some(item_id),
        })
    );
    assert_eq!(
        harness.core.snapshot().sections[1].count,
        0,
        "not opened yet"
    );
    harness.core.pdf_opened(None);
    let opened = harness.core.snapshot();
    assert_eq!(opened.sections[1].count, 1, "Recent holds the piece");
    assert_eq!(opened.pdf_open_error, None);
}

#[test]
fn snapshot_of_2000_rows_is_built() {
    const ROWS: usize = 2000;
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = Arc::new(FakePlatform::default());
    let entries: Vec<_> = (0..ROWS)
        .map(|index| {
            readable(
                &format!("Choir/Score {index:04}.pdf"),
                format!("score {index}").as_bytes(),
            )
        })
        .collect();
    // Every score has a rendered thumbnail, so each row carries its path.
    let thumbnails = dir.path().join("thumbnails");
    std::fs::create_dir_all(&thumbnails).expect("thumbnail directory");
    for entry in &entries {
        let DocumentContent::Sha256 { hex } = &entry.content else {
            unreachable!("readable entries carry a hash");
        };
        std::fs::write(thumbnails.join(format!("{hex}.png")), b"png").expect("thumbnail");
    }
    platform.set_entries(Ok(entries));
    let harness = start(dir.path(), platform);
    let scanned = open_and_scan(&harness);
    assert_eq!(scanned.rows.len(), ROWS);

    let started = Instant::now();
    let snapshot = harness.core.snapshot();
    let built = started.elapsed();
    let started = Instant::now();
    harness.core.dispatch(Action::SelectScore {
        selection_id: snapshot.rows[1000].selection_id.clone(),
    });
    let dispatched = started.elapsed();
    assert!(snapshot.rows.iter().all(|row| row.thumbnail.is_some()));
    let started = Instant::now();
    let lowered = <Snapshot as uniffi::Lower<notae_app_core::UniFfiTag>>::lower(snapshot);
    let serialized = started.elapsed();
    let bytes = lowered.len();
    lowered.destroy();
    eprintln!(
        "snapshot of {ROWS} rows: built in {built:?}, dispatch round trip {dispatched:?}, \
         serialized to {bytes} bytes in {serialized:?}"
    );
}

#[test]
fn a_thumbnail_rendered_after_a_snapshot_shows_in_the_next() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    assert_eq!(library.rows[0].thumbnail, None);

    let path = dir
        .path()
        .join("thumbnails")
        .join(format!("{}.png", library.rows[0].note_key));
    std::fs::write(&path, b"png").expect("thumbnail");
    let next = harness.core.snapshot();
    assert_eq!(
        next.rows[0].thumbnail.as_deref(),
        Some(path.to_string_lossy().as_ref())
    );
}

#[test]
fn set_card_previews_use_rendered_thumbnails() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::ToggleAddPickerPiece {
        note_key: library.rows[1].note_key.clone(),
    });
    harness.core.dispatch(Action::CloseAddPicker);

    let path = dir
        .path()
        .join("thumbnails")
        .join(format!("{}.png", library.rows[0].note_key));
    std::fs::create_dir_all(path.parent().expect("thumbnail directory")).expect("directory");
    std::fs::write(&path, b"png").expect("thumbnail");
    assert_eq!(
        harness.core.snapshot().set_cards[0].previews,
        [Some(path.to_string_lossy().into_owned()), None]
    );
}

#[test]
fn set_choice_previews_match_the_set_card() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::ToggleAddPickerPiece {
        note_key: library.rows[1].note_key.clone(),
    });
    harness.core.dispatch(Action::CloseAddPicker);

    let path = dir
        .path()
        .join("thumbnails")
        .join(format!("{}.png", library.rows[0].note_key));
    std::fs::create_dir_all(path.parent().expect("thumbnail directory")).expect("directory");
    std::fs::write(&path, b"png").expect("thumbnail");
    harness.core.dispatch(Action::AddToSet {
        note_key: library.rows[1].note_key.clone(),
    });
    let snapshot = harness.core.snapshot();
    let sheet = snapshot.add_to_set.expect("checklist");
    assert_eq!(
        sheet.choices[0].previews,
        [Some(path.to_string_lossy().into_owned()), None]
    );
    assert_eq!(sheet.choices[0].previews, snapshot.set_cards[0].previews);

    // From a search result, Ave Maria is outside the hits but still in the library.
    harness.core.dispatch(Action::CloseAddToSet);
    harness.core.dispatch(Action::OpenSearch);
    search_for(&harness, "Barka", &["Barka"]);
    harness.core.dispatch(Action::AddToSet {
        note_key: library.rows[1].note_key.clone(),
    });
    let sheet = harness.core.snapshot().add_to_set.expect("checklist");
    assert_eq!(
        sheet.choices[0].previews,
        [Some(path.to_string_lossy().into_owned()), None]
    );
}

#[test]
fn set_choice_previews_during_a_search_show_a_piece_gone_from_the_library_as_missing() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka", "Credo"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    let library = open_and_scan(&harness);
    assert_eq!(titles(&library), ["Ave Maria", "Barka", "Credo"]);
    set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::ToggleAddPickerPiece {
        note_key: library.rows[1].note_key.clone(),
    });
    harness.core.dispatch(Action::CloseAddPicker);

    // Barka leaves the library; a thumbnail of it is still in the cache.
    platform.set_entries(Ok(vec![
        readable("Ave Maria.pdf", b"Ave Maria"),
        readable("Credo.pdf", b"Credo"),
    ]));
    harness.core.dispatch(Action::AcknowledgeOperation);
    harness.core.dispatch(Action::Rescan);
    harness
        .listener
        .wait_for("the scan without Barka", is_finished);
    let thumbnail = |row: &Snapshot, index: usize| {
        let path = dir
            .path()
            .join("thumbnails")
            .join(format!("{}.png", row.rows[index].note_key));
        std::fs::create_dir_all(path.parent().expect("thumbnail directory")).expect("directory");
        std::fs::write(&path, b"png").expect("thumbnail");
        path.to_string_lossy().into_owned()
    };
    let (ave, _) = (thumbnail(&library, 0), thumbnail(&library, 1));

    harness.core.dispatch(Action::OpenSearch);
    search_for(&harness, "Ave", &["Ave Maria"]);
    harness.core.dispatch(Action::AddToSet {
        note_key: library.rows[0].note_key.clone(),
    });
    let sheet = harness.core.snapshot().add_to_set.expect("checklist");
    assert_eq!(sheet.choices[0].previews, [Some(ave), None]);
}

/// Runs `calls` on another thread and fails, instead of hanging, if it does not return soon.
fn returns_promptly<T: Send + 'static>(
    what: &str,
    calls: impl FnOnce() -> T + Send + 'static,
) -> T {
    let (done, finished) = mpsc::channel();
    thread::spawn(move || {
        let _ = done.send(calls());
    });
    finished
        .recv_timeout(Duration::from_secs(5))
        .unwrap_or_else(|_| panic!("{what} did not return while the platform call was blocked"))
}

#[test]
fn dispatch_never_waits_for_a_platform_call() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::AcknowledgeOperation);
    // Dropping `release` (also on a failed assertion) lets the scan finish.
    let release = harness.platform.hold_enumerate();
    // The worker may already be enumerating when this dispatch builds its snapshot.
    let core = Arc::clone(&harness.core);
    returns_promptly("dispatch(Rescan)", move || core.dispatch(Action::Rescan));
    let deadline = Instant::now() + Duration::from_secs(10);
    while harness
        .platform
        .calls()
        .iter()
        .filter(|call| call.starts_with("enumerate"))
        .count()
        < 2
    {
        assert!(
            Instant::now() < deadline,
            "the second scan never enumerated"
        );
        thread::sleep(Duration::from_millis(5));
    }

    harness.core.dispatch(Action::SetOpenScoresIn {
        choice: OpenScoresIn::SystemApp,
    });
    let core = Arc::clone(&harness.core);
    let row = library.rows[0].clone();
    let (during, closed) = returns_promptly("dispatch, snapshot and back", move || {
        core.dispatch(Action::SelectScore {
            selection_id: row.selection_id.clone(),
        });
        core.dispatch(Action::OpenPdf {
            relative_path: row.relative_path.clone(),
            note_key: row.note_key.clone(),
            item_id: None,
        });
        let during = core.snapshot();
        (during, core.back())
    });

    assert!(during.banner.busy, "the scan is still enumerating");
    assert!(during.selection.is_some());
    assert_eq!(during.settings.library_name.as_deref(), Some("Scores"));
    assert!(closed, "back closed the details");
    assert!(matches!(
        harness.listener.effects().last(),
        Some(Effect::OpenPdf { .. })
    ));
    drop(release);
    harness.listener.wait_for("the second scan", is_finished);
}

#[test]
fn a_stopped_worker_is_reported_without_spinning() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    open_and_scan(&harness);
    harness.core.dispatch(Action::AcknowledgeOperation);
    harness.platform.panic_on_enumerate();

    harness.core.dispatch(Action::Rescan);

    let stopped = |snapshot: &Snapshot| {
        matches!(
            &snapshot.banner.message,
            Some(StatusMessage::Failed {
                failure: Failure::WorkerStopped
            })
        )
    };
    let reported = harness
        .listener
        .wait_for("the stopped worker in the banner", stopped);
    assert!(!reported.banner.busy, "no banner stuck on scanning");
    // The core keeps answering: a new scan fails at once instead of waiting on a dead worker.
    let core = Arc::clone(&harness.core);
    let retried = returns_promptly("a second scan", move || {
        core.dispatch(Action::AcknowledgeOperation);
        core.dispatch(Action::Rescan);
        core.snapshot()
    });
    assert!(stopped(&retried), "{:?}", retried.banner);
}

#[test]
fn export_failure_keeps_the_platform_reason() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), Arc::new(FakePlatform::default()));

    harness.core.dispatch(Action::ExportSets);
    let Some(Effect::WriteExport { suggested_name, .. }) = harness.listener.effects().pop() else {
        panic!("export asks Kotlin to write the file");
    };
    assert!(
        suggested_name.starts_with("notae-sets-"),
        "{suggested_name}"
    );

    harness
        .core
        .file_written(Some("No space left on device".to_owned()));
    assert_eq!(
        harness.core.snapshot().settings.export,
        Some(ExportStatus::Failed {
            detail: "No space left on device".to_owned()
        })
    );
    harness.core.file_written(None);
    assert_eq!(
        harness.core.snapshot().settings.export,
        Some(ExportStatus::Exported)
    );
}

#[test]
fn the_last_export_date_is_kept_on_the_device() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), Arc::new(FakePlatform::default()));
    assert_eq!(harness.core.snapshot().settings.last_export, None);

    harness.core.dispatch(Action::ExportSets);
    harness
        .core
        .file_written(Some("No space left on device".to_owned()));
    assert_eq!(harness.core.snapshot().settings.last_export, None);

    let before = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .expect("clock after 1970")
        .as_millis();
    harness.core.file_written(None);
    let saved = harness
        .core
        .snapshot()
        .settings
        .last_export
        .expect("an export's date");
    assert!(i128::from(saved) >= before as i128, "{saved} < {before}");
    drop(harness);

    let harness = start(dir.path(), Arc::new(FakePlatform::default()));
    assert_eq!(harness.core.snapshot().settings.last_export, Some(saved));
}

#[test]
fn a_new_core_restores_the_open_set_and_selection() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let section_key = in_set.section_key.clone();
    let piece = in_set.rows[0].selection_id.clone();
    harness.core.dispatch(Action::SelectScore {
        selection_id: piece.clone(),
    });
    assert!(harness.core.snapshot().selection.is_some());
    // Android ends the process while the PDF app is in front.
    drop(harness);

    let restarted = start(dir.path(), platform);
    let restored = restarted
        .listener
        .wait_for("the restored rows", |snapshot| {
            is_library(snapshot) && !snapshot.rows.is_empty()
        });

    assert_eq!(restored.section_key, section_key);
    assert_eq!(
        restored
            .selection
            .map(|selection| selection.row.selection_id),
        Some(piece)
    );
}

#[test]
fn dropping_the_core_cancels_a_running_scan() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    let release = pick_with_blocked_scan(&harness);

    // The drop waits for the worker, which is inside the platform call until this releases it.
    let releaser = thread::spawn(move || {
        thread::sleep(Duration::from_millis(200));
        let _ = release.send(());
    });
    drop(harness);
    releaser.join().expect("releaser thread");

    // The restarted core scans too; hold that scan so the rows are what the index kept.
    // Declared first, `restarted` drops last: a failed assertion releases the hold before
    // the drop waits for the held worker.
    let restarted;
    let hold = platform.hold_enumerate();
    restarted = start(dir.path(), platform);
    let reopened = restarted
        .listener
        .wait_for("the reopened library", is_library);
    assert!(
        reopened.rows.is_empty(),
        "the scan did not finish: {reopened:#?}"
    );
    drop(hold);
}

#[test]
fn failed_folder_picker_shows_a_setup_error_and_import_is_offered() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), Arc::new(FakePlatform::default()));
    let before = harness.core.snapshot();
    assert!(before.import_available);

    harness
        .core
        .library_root_pick_failed("no folder picker app".to_owned());

    let failed = harness.core.snapshot();
    assert_eq!(
        failed.screen,
        Screen::Setup {
            setup: SetupScreen::Error {
                error: SetupError::Other {
                    detail: "no folder picker app".to_owned()
                }
            }
        }
    );
    assert!(failed.revision > before.revision);
}

#[test]
fn failed_folder_picker_with_a_library_open_shows_the_setup_error() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);

    harness
        .core
        .library_root_pick_failed("Change failed".to_owned());

    let failed = harness.core.snapshot();
    assert_eq!(
        failed.screen,
        Screen::Setup {
            setup: SetupScreen::Error {
                error: SetupError::Other {
                    detail: "Change failed".to_owned()
                }
            }
        }
    );
    assert!(failed.revision > library.revision);
}

#[test]
fn import_is_offered_only_without_favorites_and_sets() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    assert!(library.import_available);

    harness.core.dispatch(Action::ToggleFavorite {
        note_key: library.rows[0].note_key.clone(),
    });

    assert!(!harness.core.snapshot().import_available);
}

#[test]
fn score_note_survives_rescan_and_rename() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    let library = open_and_scan(&harness);
    let key = library.rows[0].note_key.clone();
    harness.core.dispatch(Action::SaveScoreNote {
        note_key: key.clone(),
        text: "  slow start ".to_owned(),
    });
    let file = dir.path().join("score-notes.json");
    assert_eq!(
        ScoreNotes::load(&StoreFile::fs(&file).expect("store file")).get(&key),
        Some("slow start")
    );

    harness.core.dispatch(Action::AcknowledgeOperation);
    platform.set_entries(Ok(vec![readable("Renamed.pdf", b"Ave Maria")]));
    harness.core.dispatch(Action::Rescan);
    let rescanned = harness.listener.wait_for("the second scan", is_finished);
    assert_eq!(rescanned.rows[0].relative_path, "Renamed.pdf");

    let notes = ScoreNotes::load(&StoreFile::fs(&file).expect("store file"));
    assert_eq!(notes.get(&key), Some("slow start"));
}

#[test]
fn opening_item_marks_just_opened_without_bumping_modified() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    // A repeat, so only the copy opened is marked.
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::ToggleAddPickerPiece {
        note_key: library.rows[0].note_key.clone(),
    });
    harness.core.dispatch(Action::CloseAddPicker);
    assert_eq!(harness.core.snapshot().rows.len(), 2);
    let sets_file = dir.path().join("sets.json");
    let before = SetStore::load(&StoreFile::fs(&sets_file).expect("store file")).sets()[0].clone();
    assert!(
        harness
            .core
            .snapshot()
            .rows
            .iter()
            .all(|row| !row.just_opened)
    );

    let second = harness.core.snapshot().rows[1].clone();
    harness.core.dispatch(Action::OpenPdf {
        relative_path: second.relative_path.clone(),
        note_key: second.note_key.clone(),
        item_id: second.item_id.clone(),
    });

    let opened = harness.core.snapshot();
    assert_eq!(
        opened
            .rows
            .iter()
            .map(|row| row.just_opened)
            .collect::<Vec<_>>(),
        vec![false, true]
    );
    let Some(SetEntry::Piece { row }) = opened.set_entries.get(1) else {
        panic!("the second entry is the piece: {:?}", opened.set_entries);
    };
    assert!(row.just_opened);
    let after = SetStore::load(&StoreFile::fs(&sets_file).expect("store file")).sets()[0].clone();
    assert_eq!(
        after.last_opened_item, second.item_id,
        "saved for the next launch"
    );
    assert_eq!(after.modified, before.modified, "opening is not an edit");

    // Outside the set no row is marked.
    harness.core.dispatch(Action::SelectSection {
        key: "all".to_owned(),
    });
    assert!(
        harness
            .core
            .snapshot()
            .rows
            .iter()
            .all(|row| !row.just_opened)
    );
}

/// Creates the set "Mass", exports it, renames it "Evening Mass" and stars a piece; returns the
/// export file's text.
fn export_then_change(harness: &Harness, library: &Snapshot) -> String {
    set_with_first_piece(harness, library);
    harness.core.dispatch(Action::ExportSets);
    let Some(Effect::WriteExport { json, .. }) = harness.listener.effects().pop() else {
        panic!("export asks Kotlin to write the file");
    };
    let set_id = harness.core.snapshot().set_cards[0].id.clone();
    harness.core.dispatch(Action::EditSet { set_id });
    harness.core.dispatch(Action::SaveSetDialog {
        name: "Evening Mass".to_owned(),
        date: None,
        notes: None,
    });
    harness.core.dispatch(Action::ToggleFavorite {
        note_key: library.rows[1].note_key.clone(),
    });
    json
}

#[test]
fn privacy_policy_opens_the_published_policy_in_the_browser() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    open_and_scan(&harness);

    harness.core.dispatch(Action::OpenSettings);
    harness.core.dispatch(Action::OpenPrivacyPolicy);

    assert_eq!(
        harness.listener.effects().last(),
        Some(&Effect::OpenUrl {
            url: "https://notae.c2yz.com/privacy/".to_owned(),
        })
    );
    assert!(matches!(harness.core.snapshot().screen, Screen::Settings));
}

#[test]
fn licenses_open_over_settings_and_back_returns_to_settings() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    open_and_scan(&harness);

    // Only Settings opens them.
    harness.core.dispatch(Action::OpenLicenses);
    assert_eq!(harness.core.snapshot().screen, Screen::Library);

    harness.core.dispatch(Action::OpenSettings);
    harness.core.dispatch(Action::OpenLicenses);
    assert_eq!(harness.core.snapshot().screen, Screen::Licenses);
    assert!(harness.core.back(), "closes the licenses");
    assert_eq!(harness.core.snapshot().screen, Screen::Settings);

    harness.core.dispatch(Action::OpenLicenses);
    harness.core.dispatch(Action::CloseLicenses);
    assert_eq!(harness.core.snapshot().screen, Screen::Settings);
    assert!(harness.core.back(), "closes settings");
    assert_eq!(harness.core.snapshot().screen, Screen::Library);
}

#[test]
fn import_cancel_changes_nothing() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let json = export_then_change(&harness, &library);
    let sets_before = std::fs::read(dir.path().join("sets.json")).expect("sets saved");
    let favorites_before =
        std::fs::read(dir.path().join("favorites.json")).expect("favorites saved");

    harness.core.dispatch(Action::ImportRequested);
    assert_eq!(
        harness.listener.effects().last(),
        Some(&Effect::PickImportFile)
    );
    harness.core.import_file_read(json);
    assert_eq!(
        harness.core.snapshot().import_confirmation,
        Some(ImportConfirmation {
            sets: 1,
            replaced: vec!["Evening Mass".to_owned()],
            shared: None,
        })
    );
    harness.core.dispatch(Action::ImportCancelled);

    let cancelled = harness.core.snapshot();
    assert_eq!(cancelled.import_confirmation, None);
    assert_eq!(cancelled.settings.import_status, None);
    assert_eq!(cancelled.set_cards[0].name, "Evening Mass");
    assert_eq!(
        std::fs::read(dir.path().join("sets.json")).ok(),
        Some(sets_before)
    );
    assert_eq!(
        std::fs::read(dir.path().join("favorites.json")).ok(),
        Some(favorites_before)
    );
    // Confirming after a cancel has nothing to apply.
    harness.core.dispatch(Action::ImportConfirmed);
    assert_eq!(harness.core.snapshot().set_cards[0].name, "Evening Mass");
}

#[test]
fn import_confirmed_replaces_named_sets_and_merges_favorites() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let json = export_then_change(&harness, &library);
    harness.core.dispatch(Action::ImportRequested);
    harness.core.import_file_read(json);

    harness.core.dispatch(Action::ImportConfirmed);

    let imported = harness.core.snapshot();
    assert_eq!(imported.import_confirmation, None);
    assert_eq!(
        imported.settings.import_status,
        Some(ImportStatus::Imported)
    );
    assert_eq!(imported.set_cards.len(), 1);
    assert_eq!(
        imported.set_cards[0].name, "Mass",
        "the file's set replaced it"
    );
    assert_eq!(
        imported.sections[2].count, 1,
        "the star made after the export stays"
    );
    let saved = SetStore::load(&StoreFile::fs(&dir.path().join("sets.json")).expect("store file"));
    assert_eq!(saved.sets()[0].name, "Mass");
}

#[test]
fn import_of_a_wrong_file_says_why_and_back_closes_the_confirmation() {
    let dir = tempfile::tempdir().expect("temporary directory");
    // On the setup screen, before any folder: the first-launch offer.
    let harness = start(dir.path(), Arc::new(FakePlatform::default()));
    harness.core.dispatch(Action::ImportRequested);

    harness
        .core
        .import_file_read(r#"{"app":"other"}"#.to_owned());
    assert_eq!(
        harness.core.snapshot().settings.import_status,
        Some(ImportStatus::Failed {
            error: ImportError::NotNotae
        })
    );
    harness
        .core
        .import_file_read(r#"{"app":"notae","schema_version":6}"#.to_owned());
    assert_eq!(
        harness.core.snapshot().settings.import_status,
        Some(ImportStatus::Failed {
            error: ImportError::UnsupportedVersion
        })
    );
    harness.core.import_file_read("not json".to_owned());
    assert_eq!(
        harness.core.snapshot().settings.import_status,
        Some(ImportStatus::Failed {
            error: ImportError::Invalid
        })
    );
    harness.core.import_file_failed("no file picker".to_owned());
    assert_eq!(
        harness.core.snapshot().settings.import_status,
        Some(ImportStatus::Failed {
            error: ImportError::Unreadable {
                detail: "no file picker".to_owned()
            }
        })
    );

    harness.core.import_file_read(
        r#"{"schema_version":1,"app":"notae","favorites":[],"sets":[]}"#.to_owned(),
    );
    let asking = harness.core.snapshot();
    assert_eq!(
        asking.import_confirmation,
        Some(ImportConfirmation {
            sets: 0,
            replaced: Vec::new(),
            shared: None,
        })
    );
    assert_eq!(asking.settings.import_status, None);
    assert!(
        harness.core.back(),
        "Back closes the confirmation over the setup screen"
    );
    assert_eq!(harness.core.snapshot().import_confirmation, None);
    assert!(!harness.core.back());
}

#[test]
fn rows_carry_score_and_set_notes() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let key = library.rows[0].note_key.clone();
    let in_set = set_with_first_piece(&harness, &library);
    let item_id = in_set.rows[0].item_id.clone().expect("a set row");
    harness.core.dispatch(Action::SaveScoreNote {
        note_key: key.clone(),
        text: "Slowly".to_owned(),
    });
    harness.core.dispatch(Action::SaveSetNote {
        item_id: item_id.clone(),
        text: "Repeat twice".to_owned(),
    });

    harness.core.dispatch(Action::SelectScore {
        selection_id: item_id,
    });
    let row = harness.core.snapshot().selection.expect("details open").row;
    assert_eq!(row.score_note.as_deref(), Some("Slowly"));
    assert_eq!(row.set_note.as_deref(), Some("Repeat twice"));

    harness.core.dispatch(Action::SelectSection {
        key: "all".to_owned(),
    });
    harness
        .core
        .dispatch(Action::SelectScore { selection_id: key });
    let row = harness.core.snapshot().selection.expect("details open").row;
    assert_eq!(row.score_note.as_deref(), Some("Slowly"));
    assert_eq!(row.set_note, None);
}

#[test]
fn share_set_returns_the_file_and_text_and_ignores_unknown_sets() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    let set_id = harness.core.snapshot().set_cards[0].id.clone();

    harness.core.dispatch(Action::ShareSet {
        set_id: "missing".to_owned(),
        with_notes: true,
        with_drawings: false,
    });
    assert!(
        !harness
            .listener
            .effects()
            .iter()
            .any(|effect| matches!(effect, Effect::ShareSet { .. }))
    );

    harness.core.dispatch(Action::ShareSet {
        set_id: set_id.clone(),
        with_notes: false,
        with_drawings: false,
    });
    let Some(Effect::ShareSet {
        file_name,
        json,
        text,
    }) = harness.listener.effects().pop()
    else {
        panic!("sharing asks Kotlin to send the set");
    };
    assert_eq!(file_name, "Mass.notae-set");
    assert!(json.contains(r#""kind":"set""#), "{json}");
    assert!(text.starts_with("Mass\n1. "), "{text}");
    assert!(text.contains("Ave Maria"), "{text}");

    // A search's hits lack Ave Maria's title, so the set is not shared from them.
    harness.core.dispatch(Action::OpenSearch);
    search_for(&harness, "Barka", &["Barka"]);
    let shared = harness.listener.effects().len();
    harness.core.dispatch(Action::ShareSet {
        set_id,
        with_notes: false,
        with_drawings: false,
    });
    assert_eq!(harness.listener.effects().len(), shared);
}

/// A shared set file: "Ave Maria" under another key but the library's path, then "Lost" (9), which no library
/// holds.
fn shared_set_file(id: &str, name: &str) -> String {
    let (other, lost) = ("f".repeat(64), "e".repeat(64));
    format!(
        r#"{{"schema_version":2,"app":"notae","kind":"set","set":{{"id":"{id}","name":"{name}","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{{"id":"i1","kind":"piece","key":"{other}","path":"Ave Maria.pdf","title":"Ave Maria"}},{{"id":"i2","kind":"piece","key":"{lost}","path":"Lost.pdf","number":"9","title":"Lost"}}]}}}}"#
    )
}

fn review(name: &str, exists: bool) -> SharedSetReview {
    SharedSetReview {
        name: name.to_owned(),
        matched: 1,
        unmatched: vec![UnmatchedPiece {
            number: Some("9".to_owned()),
            title: "Lost".to_owned(),
        }],
        exists,
    }
}

#[test]
fn shared_set_waits_for_the_library() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    assert!(matches!(
        harness.core.snapshot().screen,
        Screen::Setup { .. }
    ));

    harness.core.import_file_read(shared_set_file("s1", "Mass"));
    let waiting = harness.core.snapshot();
    assert_eq!(waiting.import_confirmation, None);
    assert_eq!(waiting.settings.import_status, None);
    assert!(!harness.core.back(), "Back does not drop the waiting set");

    open_and_scan(&harness);
    assert_eq!(
        harness.core.snapshot().import_confirmation,
        Some(ImportConfirmation {
            sets: 1,
            replaced: Vec::new(),
            shared: Some(review("Mass", false)),
        })
    );
}

#[test]
fn shared_set_replace_and_keep_both() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let ave = library
        .rows
        .iter()
        .find(|row| row.title == "Ave Maria")
        .expect("Ave Maria")
        .note_key
        .clone();
    let in_set = set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::SaveSetNote {
        item_id: in_set.rows[0].selection_id.clone(),
        text: "breathe".to_owned(),
    });
    let set_id = harness.core.snapshot().set_cards[0].id.clone();
    let file = shared_set_file(&set_id, "Choir Mass");
    let before_import = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .expect("clock after 1970")
        .as_secs();

    harness.core.import_file_read(file.clone());
    assert_eq!(
        harness.core.snapshot().import_confirmation,
        Some(ImportConfirmation {
            sets: 1,
            replaced: vec!["Mass".to_owned()],
            shared: Some(review("Choir Mass", true)),
        })
    );
    harness.core.dispatch(Action::ImportConfirmed);
    let replaced = harness.core.snapshot();
    assert_eq!(replaced.import_confirmation, None);
    assert_eq!(
        replaced.settings.import_status,
        Some(ImportStatus::Imported)
    );
    assert_eq!(replaced.set_cards.len(), 1);
    assert_eq!(replaced.set_cards[0].name, "Choir Mass");
    let saved = SetStore::load(&StoreFile::fs(&dir.path().join("sets.json")).expect("store file"));
    let set = saved.get(&set_id).expect("the replaced set is saved");
    let notae_app_core::sets::ItemKind::Piece(first) = &set.items[0].kind else {
        panic!("a piece");
    };
    assert_eq!(first.key, ave, "the matched piece takes the library's key");
    assert_eq!(
        set.items[0].set_note.as_deref(),
        Some("breathe"),
        "the file has no set note there, so the local one stays"
    );
    let notae_app_core::sets::ItemKind::Piece(lost) = &set.items[1].kind else {
        panic!("a piece");
    };
    assert_eq!(
        lost.path, "Lost.pdf",
        "the unmatched piece is a placeholder"
    );
    assert!(
        set.modified >= before_import,
        "a received set is edited now, not at the sender's time (1)"
    );

    harness.core.import_file_read(file);
    harness.core.dispatch(Action::ImportKeepBoth);
    let both = harness.core.snapshot();
    assert_eq!(both.import_confirmation, None);
    let mut names: Vec<&str> = both
        .set_cards
        .iter()
        .map(|card| card.name.as_str())
        .collect();
    names.sort_unstable();
    assert_eq!(names, vec!["Choir Mass", "Choir Mass (2)"]);
    let saved = SetStore::load(&StoreFile::fs(&dir.path().join("sets.json")).expect("store file"));
    assert_eq!(saved.sets().len(), 2);
    assert_ne!(saved.sets()[0].id, saved.sets()[1].id);
    assert!(saved.sets().iter().all(|set| set.modified >= before_import));
}

#[test]
fn shared_set_received_during_a_search_matches_the_whole_library() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = Arc::new(FakePlatform::default());
    platform.set_entries(Ok(vec![
        readable("Ave Maria.pdf", b"Ave Maria"),
        readable("12 - Barka.pdf", b"Barka"),
    ]));
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    let barka = library
        .rows
        .iter()
        .find(|row| row.title == "Barka")
        .expect("Barka")
        .note_key
        .clone();
    harness.core.dispatch(Action::OpenSearch);
    search_for(&harness, "Ave", &["Ave Maria"]);

    // Barka under another key and path: only its number and title can match it.
    let other = "f".repeat(64);
    harness.core.import_file_read(format!(
        r#"{{"schema_version":2,"app":"notae","kind":"set","set":{{"id":"s1","name":"Mass","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{{"id":"i1","kind":"piece","key":"{other}","path":"Old/Barka.pdf","number":"12","title":"Barka"}}]}}}}"#
    ));
    let review = harness.listener.wait_for("the review", |snapshot| {
        snapshot.import_confirmation.is_some()
    });
    let screen = review.screen.clone();
    let shared = review
        .import_confirmation
        .and_then(|confirmation| confirmation.shared)
        .expect("a shared set review");
    assert_eq!((shared.matched, shared.unmatched.len()), (1, 0));
    assert_eq!(screen, Screen::Library, "the file closes Search");

    harness.core.dispatch(Action::ImportConfirmed);
    let saved = SetStore::load(&StoreFile::fs(&dir.path().join("sets.json")).expect("store file"));
    let set = saved.get("s1").expect("the imported set is saved");
    let notae_app_core::sets::ItemKind::Piece(piece) = &set.items[0].kind else {
        panic!("a piece");
    };
    assert_eq!(piece.key, barka, "matched by number and title");
}

#[test]
fn a_shared_set_waiting_for_the_confirmation_survives_a_new_core() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria", "Barka"]);
    let expected = Some(ImportConfirmation {
        sets: 1,
        replaced: Vec::new(),
        shared: Some(review("Mass", false)),
    });

    // Received before any library: it waits for one (D12), across the restart too.
    let harness = start(dir.path(), Arc::clone(&platform));
    harness.core.import_file_read(shared_set_file("s1", "Mass"));
    drop(harness);
    let harness = start(dir.path(), Arc::clone(&platform));
    open_and_scan(&harness);
    assert_eq!(harness.core.snapshot().import_confirmation, expected);

    // Shown and not answered yet.
    drop(harness);
    let harness = start(dir.path(), Arc::clone(&platform));
    let shown = harness.listener.wait_for("the review", |snapshot| {
        snapshot.import_confirmation.is_some()
    });
    assert_eq!(shown.import_confirmation, expected);

    // Answered, it is gone for good.
    harness.core.dispatch(Action::ImportCancelled);
    drop(harness);
    let harness = start(dir.path(), Arc::clone(&platform));
    harness.listener.wait_for("the library", is_library);
    assert_eq!(harness.core.snapshot().import_confirmation, None);
}

#[test]
fn set_open_scores_in_is_saved_and_shown() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    harness.core.dispatch(Action::SetOpenScoresIn {
        choice: OpenScoresIn::SystemApp,
    });
    assert_eq!(
        harness.core.snapshot().layout.open_scores_in,
        OpenScoresIn::SystemApp
    );
    let saved = std::fs::read_to_string(dir.path().join("ui-prefs.txt")).expect("prefs");
    assert!(saved.contains("open_scores_in=system"), "{saved}");
}

#[test]
fn set_viewer_look_is_saved_and_shown() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    harness.core.dispatch(Action::SetViewerLook {
        layout: ViewerLayout::Scroll,
        pages: ViewerPages::One,
        scale: ViewerScale::FitHeight,
    });
    let layout = harness.core.snapshot().layout;
    assert_eq!(layout.viewer_layout, ViewerLayout::Scroll);
    assert_eq!(layout.viewer_pages, ViewerPages::One);
    assert_eq!(layout.viewer_scale, ViewerScale::FitHeight);
    let saved = std::fs::read_to_string(dir.path().join("ui-prefs.txt")).expect("prefs");
    assert!(saved.contains("viewer_layout=scroll"), "{saved}");
    assert!(saved.contains("viewer_scale=fit_height"), "{saved}");
}

/// Opens a set of Ave Maria, a note, Barka, Credo (then gone from the library) and Dona, and
/// returns the set's piece rows in order.
fn set_with_a_note_and_a_missing_piece(harness: &Harness) -> Vec<notae_app_core::api::Row> {
    let platform = Arc::clone(&harness.platform);
    let library = open_and_scan(harness);
    set_with_first_piece(harness, &library);
    harness.core.dispatch(Action::OpenAddPicker);
    harness.core.dispatch(Action::AddNote {
        text: "Psalm".to_owned(),
    });
    harness.core.dispatch(Action::OpenAddPicker);
    for index in 1..4 {
        harness.core.dispatch(Action::ToggleAddPickerPiece {
            note_key: library.rows[index].note_key.clone(),
        });
    }
    harness.core.dispatch(Action::CloseAddPicker);
    platform.set_entries(Ok(vec![
        readable("Ave Maria.pdf", b"Ave Maria"),
        readable("Barka.pdf", b"Barka"),
        readable("Dona.pdf", b"Dona"),
    ]));
    harness.core.dispatch(Action::AcknowledgeOperation);
    harness.core.dispatch(Action::Rescan);
    harness
        .listener
        .wait_for("the scan without Credo", is_finished);
    let rows = harness.core.snapshot().rows;
    assert_eq!(titles_of(&rows), ["Ave Maria", "Barka", "Credo", "Dona"]);
    assert!(rows[2].missing);
    rows
}

fn titles_of(rows: &[notae_app_core::api::Row]) -> Vec<&str> {
    rows.iter().map(|row| row.title.as_str()).collect()
}

fn open(harness: &Harness, row: &notae_app_core::api::Row) -> Vec<Effect> {
    let before = harness.listener.effects().len();
    harness.core.dispatch(Action::OpenPdf {
        relative_path: row.relative_path.clone(),
        note_key: row.note_key.clone(),
        item_id: row.item_id.clone(),
    });
    harness.listener.effects()[before..].to_vec()
}

#[test]
fn open_pdf_opens_the_viewer_and_counts_as_opened() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let effects = open(&harness, &library.rows[1]);
    assert_eq!(effects, [], "Notae's viewer needs no other app");
    let snapshot = harness.core.snapshot();
    let viewer = snapshot.viewer.expect("the viewer is open");
    assert_eq!(viewer.uri, ROOT);
    assert_eq!(viewer.row.note_key, library.rows[1].note_key);
    assert_eq!(viewer.row.title, "Barka");
    assert_eq!(viewer.set_id, None);
    assert!(!viewer.has_previous && !viewer.has_next);
    assert_eq!(
        viewer.set_position, None,
        "a score outside a set has no place in one"
    );
    assert_eq!(snapshot.sections[1].count, 1, "Recent holds the score");
    assert_eq!(snapshot.screen, Screen::Library, "the screen below stays");
}

#[test]
fn system_app_setting_keeps_the_0_7_effect() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::SetOpenScoresIn {
        choice: OpenScoresIn::SystemApp,
    });
    let effects = open(&harness, &library.rows[0]);
    assert!(matches!(effects.as_slice(), [Effect::OpenPdf { .. }]));
    assert_eq!(harness.core.snapshot().viewer, None);
}

#[test]
fn back_closes_the_viewer_first() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::SelectScore {
        selection_id: library.rows[1].selection_id.clone(),
    });
    open(&harness, &library.rows[1]);
    assert!(harness.core.back());
    let after = harness.core.snapshot();
    assert_eq!(after.viewer, None);
    assert_eq!(
        after.selection.map(|selection| selection.row.title),
        Some("Barka".to_owned()),
        "the details it was opened from stay"
    );
}

#[test]
fn the_viewer_gets_the_pieces_near_it_and_follows_a_scroll_into_one() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(
        dir.path(),
        library_platform(&["Ave Maria", "Barka", "Credo", "Dona"]),
    );
    let rows = set_with_a_note_and_a_missing_piece(&harness);
    open(&harness, &rows[0]);
    let near = |harness: &Harness| {
        harness
            .core
            .snapshot()
            .viewer_near
            .into_iter()
            .map(|viewer| {
                let place = viewer.set_position.expect("place");
                (viewer.row.title, place.position)
            })
            .collect::<Vec<_>>()
    };
    let all = [("Ave Maria", 1), ("Barka", 2), ("Dona", 3)]
        .map(|(title, place)| (title.to_owned(), place));
    assert_eq!(
        near(&harness),
        all,
        "without the note and the missing piece"
    );

    let item_id = rows[1].item_id.clone().expect("item");
    harness.core.dispatch(Action::ViewerShow { item_id });
    let shown = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(shown.row.title, "Barka");
    assert_eq!(near(&harness), all);
    harness.core.dispatch(Action::ViewerShow {
        item_id: "none".to_owned(),
    });
    let kept = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(kept.row.title, "Barka", "an unknown piece changes nothing");
}

#[test]
fn next_skips_notes_and_missing_pieces() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(
        dir.path(),
        library_platform(&["Ave Maria", "Barka", "Credo", "Dona"]),
    );
    let rows = set_with_a_note_and_a_missing_piece(&harness);
    open(&harness, &rows[0]);
    let first = harness.core.snapshot().viewer.expect("viewer");
    assert!(first.set_id.is_some());
    assert!(!first.has_previous && first.has_next);
    let place = |position, total| Some(PositionOf { position, total });
    assert_eq!(
        first.set_position,
        place(1, 3),
        "counted among the pieces it can show"
    );

    harness.core.dispatch(Action::ViewerNext);
    let second = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(second.row.title, "Barka", "the note is skipped");
    assert_eq!(second.row.item_id, rows[1].item_id);
    assert!(second.has_previous && second.has_next);
    assert_eq!(second.set_position, place(2, 3));

    harness.core.dispatch(Action::ViewerNext);
    let last = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(last.row.title, "Dona", "the missing piece is skipped");
    assert!(last.has_previous && !last.has_next);
    assert_eq!(last.set_position, place(3, 3));
    harness.core.dispatch(Action::ViewerNext);
    assert_eq!(
        harness
            .core
            .snapshot()
            .viewer
            .map(|viewer| viewer.row.title),
        Some("Dona".to_owned()),
        "Next at the end stays"
    );

    harness.core.dispatch(Action::ViewerPrevious);
    let back = harness.core.snapshot();
    assert_eq!(
        back.viewer.map(|viewer| viewer.row.title),
        Some("Barka".to_owned())
    );
    assert_eq!(back.sections[1].count, 3, "each piece shown joins Recent");
    assert!(
        back.rows
            .iter()
            .find(|row| row.title == "Barka")
            .expect("Barka")
            .just_opened,
        "the piece shown is the set's last opened"
    );
}

#[test]
fn previous_and_next_do_not_grow_the_back_stack() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(
        dir.path(),
        library_platform(&["Ave Maria", "Barka", "Credo", "Dona"]),
    );
    let rows = set_with_a_note_and_a_missing_piece(&harness);
    open(&harness, &rows[0]);
    harness.core.dispatch(Action::ViewerNext);
    harness.core.dispatch(Action::ViewerNext);
    assert!(harness.core.back());
    let after = harness.core.snapshot();
    assert_eq!(after.viewer, None);
    assert!(after.section_key.starts_with("set:"), "back to the set");
}

#[test]
fn hint_shows_once_after_an_update() {
    let dir = tempfile::tempdir().expect("temporary directory");
    std::fs::write(dir.path().join("ui-prefs.txt"), "section=all\n").expect("0.7 prefs");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    assert!(harness.core.snapshot().viewer.expect("viewer").show_hint);
    harness.core.dispatch(Action::ViewerHintSeen);
    assert!(!harness.core.snapshot().viewer.expect("viewer").show_hint);
    let saved = std::fs::read_to_string(dir.path().join("ui-prefs.txt")).expect("prefs");
    assert!(saved.contains("viewer_hint_shown=true"), "{saved}");
}

#[test]
fn a_new_install_never_sees_the_hint() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    assert!(!harness.core.snapshot().viewer.expect("viewer").show_hint);
}

#[test]
fn notes_show_score_note_then_set_note() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let row = in_set.rows[0].clone();
    harness.core.dispatch(Action::SaveScoreNote {
        note_key: row.note_key.clone(),
        text: "Capo 2".to_owned(),
    });
    harness.core.dispatch(Action::SaveSetNote {
        item_id: row.item_id.clone().expect("item"),
        text: "Slow".to_owned(),
    });
    open(&harness, &row);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(viewer.row.score_note.as_deref(), Some("Capo 2"));
    assert_eq!(viewer.row.set_note.as_deref(), Some("Slow"));
    assert_eq!(viewer.set_name.as_deref(), Some("Mass"));
}

fn a_stroke(content_key: &str) -> notae_app_core::overlays::Overlay {
    use notae_app_core::overlays::{Overlay, PageOverlay, Stroke, Tool};
    Overlay {
        content_key: content_key.to_owned(),
        pages: vec![PageOverlay {
            page: 0,
            strokes: vec![Stroke {
                tool: Tool::Pen,
                color: 0xFF00_0000,
                width: 0.003,
                points: vec![0.1, 0.1, 0.2, 0.2],
            }],
            texts: Vec::new(),
        }],
        modified: 0,
    }
}

/// Draws on the open set's first piece and returns (set id, item id).
fn draw_on_first_piece(harness: &Harness, in_set: &Snapshot) -> (String, String) {
    let set_id = in_set
        .section_key
        .strip_prefix("set:")
        .expect("a set is open")
        .to_owned();
    let row = &in_set.rows[0];
    let item_id = row.item_id.clone().expect("item");
    harness.core.dispatch(Action::SaveOverlay {
        set_id: set_id.clone(),
        item_id: item_id.clone(),
        overlay: a_stroke(&row.note_key),
    });
    (set_id, item_id)
}

#[test]
fn a_saved_overlay_shows_in_the_viewer() {
    use notae_app_core::overlays::Overlay;
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let (set_id, item_id) = draw_on_first_piece(&harness, &in_set);
    assert!(
        dir.path()
            .join("overlays")
            .join(&set_id)
            .join(format!("{item_id}.json"))
            .exists()
    );
    open(&harness, &in_set.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    let overlay = viewer.overlay.expect("the drawings");
    assert!(overlay.modified > 0, "the core stamps the saved drawings");
    assert_eq!(
        Overlay {
            modified: 0,
            ..overlay
        },
        a_stroke(&in_set.rows[0].note_key)
    );
    assert!(!viewer.content_changed);
}

#[test]
fn removing_an_item_deletes_its_overlay() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let (set_id, item_id) = draw_on_first_piece(&harness, &in_set);
    harness.core.dispatch(Action::RemoveSetItem {
        item_id: item_id.clone(),
    });
    confirm_removal_if_asked(&harness);
    assert!(
        !dir.path()
            .join("overlays")
            .join(&set_id)
            .join(format!("{item_id}.json"))
            .exists()
    );
}

/// A piece with drawings is removed only once the user confirms.
fn confirm_removal_if_asked(harness: &Harness) {
    if harness.core.snapshot().remove_item.is_some() {
        harness.core.dispatch(Action::ConfirmRemoveSetItem);
    }
}

#[test]
fn deleting_a_set_deletes_its_overlays() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let (set_id, _) = draw_on_first_piece(&harness, &in_set);
    harness.core.dispatch(Action::DeleteSet {
        set_id: set_id.clone(),
    });
    harness.core.dispatch(Action::ConfirmDeleteSet);
    assert!(!dir.path().join("overlays").join(&set_id).exists());
}

#[test]
fn a_changed_pdf_keeps_the_overlay_and_warns() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let row = &in_set.rows[0];
    let set_id = in_set
        .section_key
        .strip_prefix("set:")
        .expect("set")
        .to_owned();
    harness.core.dispatch(Action::SaveOverlay {
        set_id,
        item_id: row.item_id.clone().expect("item"),
        overlay: a_stroke("an older content key"),
    });
    open(&harness, row);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert!(viewer.overlay.is_some());
    assert!(viewer.content_changed);
}

#[test]
fn removing_a_piece_with_drawings_asks_first() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let (set_id, item_id) = draw_on_first_piece(&harness, &in_set);
    harness.core.dispatch(Action::RemoveSetItem {
        item_id: item_id.clone(),
    });
    let asked = harness.core.snapshot();
    assert_eq!(asked.rows.len(), 1, "nothing is removed yet");
    let confirmation = asked.remove_item.expect("asks first");
    assert_eq!(confirmation.item_id, item_id);
    assert_eq!(confirmation.title, "Ave Maria");
    harness.core.dispatch(Action::ConfirmRemoveSetItem);
    let removed = harness.core.snapshot();
    assert!(removed.rows.is_empty());
    assert_eq!(removed.remove_item, None);
    let file = dir
        .path()
        .join("overlays")
        .join(set_id)
        .join(format!("{item_id}.json"));
    assert!(!file.exists());
}

#[test]
fn removing_a_piece_without_drawings_is_immediate() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::RemoveSetItem {
        item_id: in_set.rows[0].item_id.clone().expect("item"),
    });
    let removed = harness.core.snapshot();
    assert!(removed.rows.is_empty());
    assert_eq!(removed.remove_item, None);
}

#[test]
fn back_cancels_the_removal() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let (_, item_id) = draw_on_first_piece(&harness, &in_set);
    harness.core.dispatch(Action::RemoveSetItem { item_id });
    assert!(harness.core.back());
    let kept = harness.core.snapshot();
    assert_eq!(kept.remove_item, None);
    assert_eq!(kept.rows.len(), 1, "the piece stays");
    assert!(
        kept.section_key.starts_with("set:"),
        "back only closed the question"
    );
}

#[test]
fn unchecking_a_set_with_drawings_on_the_piece_asks_first() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let (set_id, _) = draw_on_first_piece(&harness, &in_set);
    harness.core.dispatch(Action::AddToSet {
        note_key: library.rows[0].note_key.clone(),
    });
    harness.core.dispatch(Action::ToggleSetMembership {
        set_id: set_id.clone(),
        note_key: library.rows[0].note_key.clone(),
    });
    let asked = harness.core.snapshot();
    assert!(asked.remove_item.is_some(), "asks first");
    assert_eq!(asked.rows.len(), 1);
    harness.core.dispatch(Action::CancelRemoveSetItem);
    let kept = harness.core.snapshot();
    assert_eq!(kept.remove_item, None);
    assert_eq!(kept.rows.len(), 1);
    assert!(kept.add_to_set.is_some(), "the checklist stays open");
}

fn shared_json(harness: &Harness, set_id: &str, with_drawings: bool) -> String {
    harness.core.dispatch(Action::ShareSet {
        set_id: set_id.to_owned(),
        with_notes: false,
        with_drawings,
    });
    let Some(Effect::ShareSet { json, .. }) = harness.listener.effects().pop() else {
        panic!("sharing asks Kotlin to send the set");
    };
    json
}

#[test]
fn share_includes_drawings_only_when_asked() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let set_id = in_set
        .section_key
        .strip_prefix("set:")
        .expect("set")
        .to_owned();
    assert!(!harness.core.snapshot().set_cards[0].has_drawings);
    draw_on_first_piece(&harness, &in_set);
    assert!(harness.core.snapshot().set_cards[0].has_drawings);

    let plain = shared_json(&harness, &set_id, false);
    assert!(plain.contains(r#""schema_version":2"#), "{plain}");
    assert!(!plain.contains("overlays"));
    let drawn = shared_json(&harness, &set_id, true);
    assert!(drawn.contains(r#""schema_version":3"#), "{drawn}");
    assert!(drawn.contains(r#""overlays""#));
}

#[test]
fn keep_both_gives_the_drawings_to_the_copy() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let set_id = in_set
        .section_key
        .strip_prefix("set:")
        .expect("set")
        .to_owned();
    let (_, item_id) = draw_on_first_piece(&harness, &in_set);
    let file = shared_json(&harness, &set_id, true);
    // The recipient's own copy has no drawings.
    harness.core.dispatch(Action::SetOverlaySetOnly {
        set_id: set_id.clone(),
        item_id: item_id.clone(),
        set_only: false,
    });

    harness.core.import_file_read(file);
    harness.core.dispatch(Action::ImportKeepBoth);
    let cards = harness.core.snapshot().set_cards;
    assert_eq!(cards.len(), 2);
    let copy = cards
        .iter()
        .find(|card| card.id != set_id)
        .expect("the copy");
    assert!(copy.has_drawings, "the copy has the file's drawings");
    assert!(
        !cards
            .iter()
            .find(|card| card.id == set_id)
            .expect("own")
            .has_drawings,
        "the recipient's set is untouched"
    );
}

#[test]
fn replacing_from_a_file_without_drawings_keeps_local_drawings() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let set_id = in_set
        .section_key
        .strip_prefix("set:")
        .expect("set")
        .to_owned();
    draw_on_first_piece(&harness, &in_set);
    let file = shared_json(&harness, &set_id, false);
    harness.core.import_file_read(file);
    harness.core.dispatch(Action::ImportConfirmed);
    assert!(harness.core.snapshot().set_cards[0].has_drawings);
}

#[test]
fn close_viewer_closes_only_the_viewer() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::SelectScore {
        selection_id: library.rows[0].selection_id.clone(),
    });
    open(&harness, &library.rows[0]);
    harness.core.dispatch(Action::CloseViewer);
    let after = harness.core.snapshot();
    assert_eq!(after.viewer, None);
    assert!(after.selection.is_some(), "the details stay");
}

#[test]
fn a_blank_add_picker_lists_the_recently_opened_scores_first() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(
        dir.path(),
        library_platform(&["Ave Maria", "Barka", "Gloria"]),
    );
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::SetOpenScoresIn {
        choice: OpenScoresIn::SystemApp,
    });
    let gloria = library.rows[2].clone();
    harness.core.dispatch(Action::OpenPdf {
        relative_path: gloria.relative_path.clone(),
        note_key: gloria.note_key.clone(),
        item_id: None,
    });
    harness.core.pdf_opened(None);

    harness.core.dispatch(Action::NewSet);
    harness.core.dispatch(Action::SaveSetDialog {
        name: "Mass".to_owned(),
        date: None,
        notes: None,
    });
    harness.core.dispatch(Action::OpenAddPicker);

    let picker = harness
        .core
        .snapshot()
        .add_picker
        .expect("the picker is open");
    let titles: Vec<&str> = picker.rows.iter().map(|row| row.title.as_str()).collect();
    assert_eq!(titles, ["Gloria", "Ave Maria", "Barka"]);
}

#[test]
fn set_viewer_version_persists() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    assert_eq!(harness.core.snapshot().layout.viewer_version, None);
    let skan = VersionChoice::Named {
        name: "Skan".to_owned(),
    };
    harness.core.dispatch(Action::SetViewerVersion {
        choice: skan.clone(),
    });
    assert_eq!(
        harness.core.snapshot().layout.viewer_version,
        Some(skan.clone())
    );
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let harness = start(dir.path(), platform);
    harness.listener.wait_for("the library", is_library);
    assert_eq!(
        harness.core.snapshot().layout.viewer_version,
        Some(skan),
        "the choice survives a restart"
    );
}

/// Serves a sidecar with one entry for `Ave.pdf` (content `Ave`).
fn serve_ave_sidecar(platform: &FakePlatform, title: &str, modern_from_page: Option<u32>) {
    serve_sidecar(platform, ave_entry(title, modern_from_page), None);
}

fn ave_entry(title: &str, modern_from_page: Option<u32>) -> SidecarEntry {
    let bytes = b"Ave";
    SidecarEntry {
        path: "Ave.pdf".to_owned(),
        size: u64::try_from(bytes.len()).expect("fixture fits in u64"),
        sha256: sha256_hex(bytes),
        number: None,
        title: Some(title.to_owned()),
        composer: None,
        tags: Vec::new(),
        text: Some("Ave maria gratia plena".to_owned()),
        modern_from_page,
        chant_pages: None,
        modern_pages: None,
        notation: None,
        versions: None,
    }
}

fn serve_sidecar(platform: &FakePlatform, entry: SidecarEntry, layout: Option<serde_json::Value>) {
    let file = serde_json::to_vec(&SidecarFile {
        version: SIDECAR_VERSION,
        generator: "test".to_owned(),
        scores: vec![entry],
        layout,
    })
    .expect("sidecar serializes");
    platform.set_files(std::iter::once((SIDECAR_FILE.to_owned(), file)).collect());
}

#[test]
fn sidecar_split_reaches_viewer() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    serve_ave_sidecar(&platform, "Ave Maria", Some(3));
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    assert_eq!(viewer.modern_from_page, Some(3));
}

#[test]
fn sidecar_without_split_clears_it() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    serve_ave_sidecar(&platform, "Ave Maria", Some(3));
    let harness = start(dir.path(), Arc::clone(&platform));
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    assert_eq!(viewer.modern_from_page, Some(3));
    harness.core.dispatch(Action::CloseViewer);
    serve_ave_sidecar(&platform, "Ave Maria gratia plena", None);
    harness.core.dispatch(Action::AcknowledgeOperation);
    harness.core.dispatch(Action::Rescan);
    let rescanned = harness.listener.wait_for("the retitled score", |snapshot| {
        is_finished(snapshot) && titles(snapshot) == ["Ave Maria gratia plena"]
    });
    open(&harness, &rescanned.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    assert_eq!(viewer.modern_from_page, None);
}

#[test]
fn sidecar_page_sets_reach_the_viewer() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let mut entry = ave_entry("Ave Maria", None);
    entry.chant_pages = Some(vec![(1, 2), (5, 5)]);
    entry.modern_pages = Some(vec![(3, 4)]);
    serve_sidecar(&platform, entry, None);
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    assert_eq!(
        viewer.versions,
        [
            ViewerVersion {
                name: VersionName::Chant,
                pages: vec![PageSpan { from: 1, to: 2 }, PageSpan { from: 5, to: 5 }],
            },
            ViewerVersion {
                name: VersionName::Modern,
                pages: vec![PageSpan { from: 3, to: 4 }],
            },
        ]
    );
    assert_eq!(viewer.modern_from_page, None);
}

#[test]
fn sidecar_versions_reach_the_viewer_before_page_sets() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let mut entry = ave_entry("Ave Maria", None);
    entry.chant_pages = Some(vec![(1, 2)]);
    entry.modern_pages = Some(vec![(3, 4)]);
    entry.versions = Some(vec![
        Version {
            name: "Cyfrowa".to_owned(),
            pages: vec![(1, 2)],
        },
        Version {
            name: "Skan".to_owned(),
            pages: vec![(3, 3)],
        },
    ]);
    serve_sidecar(&platform, entry, None);
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    let named = |name: &str| VersionName::Named {
        name: name.to_owned(),
    };
    assert_eq!(
        viewer.versions,
        [
            ViewerVersion {
                name: named("Cyfrowa"),
                pages: vec![PageSpan { from: 1, to: 2 }],
            },
            ViewerVersion {
                name: named("Skan"),
                pages: vec![PageSpan { from: 3, to: 3 }],
            },
        ]
    );
}

#[test]
fn a_row_counts_the_versions_the_viewer_offers() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let mut entry = ave_entry("Ave Maria", None);
    entry.chant_pages = Some(vec![(1, 2)]);
    entry.modern_pages = Some(vec![(3, 4)]);
    serve_sidecar(&platform, entry, None);
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    // The old page sets count as Chant and Modern, as in the viewer.
    assert_eq!(library.rows[0].versions, 2);
    harness.core.dispatch(Action::SelectScore {
        selection_id: library.rows[0].selection_id.clone(),
    });
    let selection = harness
        .core
        .snapshot()
        .selection
        .expect("the score is selected");
    assert_eq!(selection.row.versions, 2);
}

#[test]
fn a_bad_version_list_is_a_package_problem_and_no_versions() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let mut entry = ave_entry("Ave Maria", None);
    entry.versions = Some(vec![
        Version {
            name: "A".to_owned(),
            pages: vec![(1, 2)],
        },
        Version {
            name: "A".to_owned(),
            pages: vec![(3, 3)],
        },
    ]);
    serve_sidecar(&platform, entry, None);
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    assert_eq!(viewer.versions, []);
}

#[test]
fn notes_paths_come_from_the_sidecar() {
    let digest = |drawn: bool| drawn.then(|| "ab".repeat(32));
    for (chant, modern) in [(true, true), (true, false), (false, true), (false, false)] {
        let dir = tempfile::tempdir().expect("temporary directory");
        let platform = library_platform(&["Ave"]);
        let mut entry = ave_entry("Ave Maria", None);
        entry.notation = Some(Notation {
            chant: digest(chant),
            modern: digest(modern),
            widths: Vec::new(),
            bars: false,
        });
        serve_sidecar(&platform, entry, None);
        let harness = start(dir.path(), platform);
        let library = open_and_scan(&harness);
        open(&harness, &library.rows[0]);
        let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
        let file = |name| LineFile {
            width_mm: None,
            path: format!(".notae/notation/{}/{name}.pdf", sha256_hex(b"Ave")),
            bars: None,
            first_page: if name == "chant" {
                200_000_000
            } else {
                400_000_000
            },
        };
        // Version 1 is the chant and version 2 the modern; with one drawing, version 1 only.
        let by_version: Vec<Vec<LineFile>> = [chant.then_some("chant"), modern.then_some("modern")]
            .into_iter()
            .flatten()
            .map(|kind| vec![file(kind)])
            .collect();
        let expected = (chant || modern).then_some(ViewerNotes { by_version });
        assert_eq!(viewer.notes, expected);
    }
}

#[test]
fn a_piece_knows_whether_its_set_has_any_lines() {
    for drawn in [true, false] {
        let dir = tempfile::tempdir().expect("temporary directory");
        let platform = library_platform(&["Ave", "Barka"]);
        let mut entry = ave_entry("Ave Maria", None);
        entry.notation = drawn.then(|| Notation {
            chant: None,
            modern: Some("ab".repeat(32)),
            widths: vec![60],
            bars: false,
        });
        serve_sidecar(&platform, entry, None);
        let harness = start(dir.path(), platform);
        let library = open_and_scan(&harness);
        open(&harness, &library.rows[1]);
        let alone = harness.core.snapshot().viewer.expect("viewer");
        assert!(!alone.set_has_lines, "opened from the library");
        assert!(harness.core.back());

        set_with_first_piece(&harness, &library);
        harness.core.dispatch(Action::OpenAddPicker);
        harness.core.dispatch(Action::ToggleAddPickerPiece {
            note_key: library.rows[1].note_key.clone(),
        });
        harness.core.dispatch(Action::CloseAddPicker);
        open(&harness, &harness.core.snapshot().rows[1]);
        let text = harness.core.snapshot().viewer.expect("viewer");
        assert_eq!(text.row.title, "Barka");
        assert_eq!(text.notes, None);
        assert_eq!(text.set_has_lines, drawn);
    }
}

#[test]
fn bar_maps_and_bar_notes_reach_the_viewer() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let mut entry = ave_entry("Ave Maria", None);
    entry.notation = Some(Notation {
        chant: Some("cd".repeat(32)),
        modern: Some("ab".repeat(32)),
        widths: vec![60, 120],
        bars: true,
    });
    serve_sidecar(&platform, entry, None);
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    let folder = format!(".notae/notation/{}", sha256_hex(b"Ave"));
    let by_version = viewer.notes.expect("notes").by_version;
    // The chant has no bars; each modern width has its bar map.
    assert!(by_version[0].iter().all(|file| file.bars.is_none()));
    let maps: Vec<Option<String>> = by_version[1].iter().map(|f| f.bars.clone()).collect();
    assert_eq!(
        maps,
        [60, 120].map(|w| Some(format!("{folder}/modern-{w}.bars.json")))
    );
    // Marks on the lines of one drawing are kept apart from every other's.
    let pages: Vec<u32> = by_version.iter().flatten().map(|f| f.first_page).collect();
    assert_eq!(pages, [206_000_000, 212_000_000, 406_000_000, 412_000_000]);
    assert!(viewer.bar_notes.is_empty());

    let note_key = viewer.row.note_key.clone();
    let save = |bar: u32, text: &str| {
        harness.core.dispatch(Action::SaveBarNote {
            note_key: note_key.clone(),
            bar,
            text: text.to_owned(),
        });
    };
    save(11, "Tenors from Venite adoremus");
    save(5, "  Breathe before Venite ");
    let notes = harness.core.snapshot().viewer.expect("open").bar_notes;
    let listed: Vec<(u32, &str)> = notes.iter().map(|n| (n.bar, n.text.as_str())).collect();
    assert_eq!(
        listed,
        [
            (5, "Breathe before Venite"),
            (11, "Tenors from Venite adoremus")
        ]
    );
    assert!(notes.iter().all(|note| note.modified > 0));

    save(5, " ");
    harness.core.dispatch(Action::DeleteBarNote {
        note_key: note_key.clone(),
        bar: 11,
    });
    assert!(
        harness
            .core
            .snapshot()
            .viewer
            .expect("open")
            .bar_notes
            .is_empty()
    );
}

#[test]
fn notes_of_every_width_reach_the_viewer_narrowest_first() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let mut entry = ave_entry("Ave Maria", None);
    entry.notation = Some(Notation {
        chant: None,
        modern: Some("ab".repeat(32)),
        widths: vec![60, 120, 180, 270],
        bars: false,
    });
    serve_sidecar(&platform, entry, None);
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("the viewer is open");
    let mut notes = viewer.notes.expect("notes").by_version;
    assert_eq!(notes.len(), 1, "the only drawing is version 1's");
    let folder = format!(".notae/notation/{}", sha256_hex(b"Ave"));
    let modern: Vec<(Option<u32>, String)> = notes
        .remove(0)
        .into_iter()
        .map(|f| (f.width_mm, f.path))
        .collect();
    assert_eq!(
        modern,
        [60, 120, 180, 270].map(|w| (Some(w), format!("{folder}/modern-{w}.pdf")))
    );
}

#[test]
fn set_native_notation_persists() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    assert!(
        !harness.core.snapshot().layout.native_notation,
        "off at first"
    );
    harness
        .core
        .dispatch(Action::SetNativeNotation { on: true });
    assert!(harness.core.snapshot().layout.native_notation);
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let harness = start(dir.path(), platform);
    harness.listener.wait_for("the library", is_library);
    assert!(
        harness.core.snapshot().layout.native_notation,
        "the choice survives a restart"
    );
}

#[test]
fn set_notation_size_persists_within_its_range() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    assert_eq!(
        harness.core.snapshot().layout.notation_size,
        65,
        "65% at first"
    );
    harness
        .core
        .dispatch(Action::SetNotationSize { percent: 0 });
    assert_eq!(
        harness.core.snapshot().layout.notation_size,
        65,
        "0% is ignored"
    );
    harness
        .core
        .dispatch(Action::SetNotationSize { percent: 93 });
    assert_eq!(harness.core.snapshot().layout.notation_size, 93);
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let harness = start(dir.path(), platform);
    harness.listener.wait_for("the library", is_library);
    assert_eq!(
        harness.core.snapshot().layout.notation_size,
        93,
        "the choice survives a restart"
    );
}

#[test]
fn set_draw_color_keeps_one_per_tool_over_a_restart() {
    use notae_app_core::overlays::Tool;

    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    harness.core.dispatch(Action::SetDrawColor {
        tool: Tool::Pen,
        color: 0xFF1E_5FD8,
    });
    harness.core.dispatch(Action::SetDrawColor {
        tool: Tool::Highlighter,
        color: 0x668B_E28F,
    });
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let harness = start(dir.path(), platform);
    harness.listener.wait_for("the library", is_library);
    let layout = harness.core.snapshot().layout;
    assert_eq!(layout.pen_color, 0xFF1E_5FD8);
    assert_eq!(layout.highlighter_color, 0x668B_E28F);
}

#[test]
fn set_edge_taps_persists() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    assert!(harness.core.snapshot().layout.edge_taps, "on at first");
    harness.core.dispatch(Action::SetEdgeTaps { on: false });
    assert!(!harness.core.snapshot().layout.edge_taps);
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let harness = start(dir.path(), platform);
    harness.listener.wait_for("the library", is_library);
    assert!(
        !harness.core.snapshot().layout.edge_taps,
        "the choice survives a restart"
    );
}

#[test]
fn set_white_paper_persists() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave"]));
    open_and_scan(&harness);
    assert!(!harness.core.snapshot().layout.white_paper, "off at first");
    harness.core.dispatch(Action::SetWhitePaper { on: true });
    assert!(harness.core.snapshot().layout.white_paper);
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let harness = start(dir.path(), platform);
    harness.listener.wait_for("the library", is_library);
    assert!(
        harness.core.snapshot().layout.white_paper,
        "the choice survives a restart"
    );
}

fn package_layout() -> LibraryLayout {
    LibraryLayout {
        release: None,
        scrollbar_step: 10,
        sections: vec![
            LibrarySection {
                from: 400,
                to: 499,
                name: "Wielkanoc".to_owned(),
            },
            LibrarySection {
                from: 500,
                to: 599,
                name: "Adwent".to_owned(),
            },
        ],
    }
}

fn package_layout_json() -> serde_json::Value {
    serde_json::json!({"name": "Schola", "sections": [
        {"from": 400, "to": 499, "name": "Wielkanoc"},
        {"from": 500, "to": 599, "name": "Adwent"},
    ]})
}

#[test]
fn layout_survives_a_restart_and_goes_with_the_library() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    serve_sidecar(
        &platform,
        ave_entry("Ave", None),
        Some(package_layout_json()),
    );
    let harness = start(dir.path(), platform);
    let library = open_and_scan(&harness);
    assert_eq!(library.library_layout, Some(package_layout()));

    // Restarted, with its first scan held: the layout is there with the stored rows.
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let release = platform.hold_enumerate();
    let harness = start(dir.path(), platform);
    let stored = harness.listener.wait_for("the stored rows", is_library);
    assert_eq!(titles(&stored), ["Ave"]);
    assert_eq!(stored.library_layout, Some(package_layout()));

    // Another library, without a sidecar.
    harness.platform.set_files(Default::default());
    harness
        .core
        .library_root_picked("Other".to_owned(), "content://tree/other".to_owned());
    wait_for_calls(&harness.platform, "check_root", 3);
    drop(release);
    harness
        .listener
        .wait_for("the other library without a layout", |snapshot| {
            is_library(snapshot) && !snapshot.banner.busy && snapshot.library_layout.is_none()
        });
}

#[test]
fn section_and_tag_names_follow_the_apps_language() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let mut entry = ave_entry("Ave", None);
    entry.number = Some(450);
    entry.tags = vec!["Z katalogu".to_owned(), "Inne".to_owned()];
    serve_sidecar(
        &platform,
        entry,
        Some(serde_json::json!({"sections": [
            {"from": 400, "to": 499, "name": "Wielkanoc", "name_en": "Easter"},
            {"from": 500, "to": 599, "name": "Adwent"},
        ], "tags_en": {"Z katalogu": "From the catalogue"}})),
    );
    let harness = start(dir.path(), platform);
    open_and_scan(&harness);
    let shown = |harness: &Harness| {
        let snapshot = harness.core.snapshot();
        let names: Vec<String> = snapshot
            .library_layout
            .expect("a layout")
            .sections
            .into_iter()
            .map(|section| section.name)
            .collect();
        (names, snapshot.rows[0].tags.clone())
    };
    let polish = (
        vec!["Wielkanoc".to_owned(), "Adwent".to_owned()],
        vec!["Inne".to_owned(), "Z katalogu".to_owned()],
    );
    let english = (
        vec!["Easter".to_owned(), "Adwent".to_owned()],
        vec!["Inne".to_owned(), "From the catalogue".to_owned()],
    );
    // Nothing said about the language yet: the names as the library gives them.
    assert_eq!(shown(&harness), polish);

    harness.core.dispatch(Action::SetLanguage {
        tag: "en".to_owned(),
        chosen: true,
    });
    assert_eq!(shown(&harness), english);
    harness.core.dispatch(Action::SetLanguage {
        tag: "pl".to_owned(),
        chosen: true,
    });
    assert_eq!(shown(&harness), polish);

    // Following the system: the app reports the language it shows.
    harness.core.dispatch(Action::SetLanguage {
        tag: String::new(),
        chosen: false,
    });
    for (system, expected) in [("en", &english), ("pl-PL", &polish), ("de", &english)] {
        harness.core.dispatch(Action::SetSystemLanguage {
            tag: system.to_owned(),
        });
        assert_eq!(&shown(&harness), expected, "{system}");
    }
    // A chosen language beats the system's.
    harness.core.dispatch(Action::SetLanguage {
        tag: "pl".to_owned(),
        chosen: true,
    });
    assert_eq!(shown(&harness), polish);
    // Filtering still goes by index.
    harness
        .core
        .dispatch(Action::SelectLibrarySection { index: Some(0) });
    assert_eq!(harness.core.snapshot().library_section, Some(0));
}

#[test]
fn a_changed_layout_alone_reaches_the_snapshot() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    serve_sidecar(
        &platform,
        ave_entry("Ave", None),
        Some(package_layout_json()),
    );
    let harness = start(dir.path(), platform);
    open_and_scan(&harness);

    let layout = serde_json::json!({"release": 2_026_123_001_u32, "scrollbar_step": 25});
    serve_sidecar(&harness.platform, ave_entry("Ave", None), Some(layout));
    harness.core.dispatch(Action::AcknowledgeOperation);
    harness.core.dispatch(Action::Rescan);
    harness.listener.wait_for("the new layout", |snapshot| {
        snapshot.library_layout
            == Some(LibraryLayout {
                release: Some(2_026_123_001),
                scrollbar_step: 25,
                sections: Vec::new(),
            })
    });
}

#[test]
fn a_changed_layout_comes_with_the_rows_in_its_order() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave", "450 - Beta", "470 - Gamma", "510 - Delta"]);
    let harness = start(dir.path(), platform);
    assert_eq!(
        titles(&open_and_scan(&harness)),
        ["Beta", "Gamma", "Delta", "Ave"]
    );

    let layout = serde_json::json!({"sections": [
        {"from": 460, "to": 499, "name": "Wielkanoc"},
        {"from": 500, "to": 599, "name": "Adwent"},
    ]});
    serve_sidecar(&harness.platform, ave_entry("Ave", None), Some(layout));
    harness.core.dispatch(Action::AcknowledgeOperation);
    harness.core.dispatch(Action::Rescan);
    let sectioned = harness
        .listener
        .wait_for("the layout", |snapshot| snapshot.library_layout.is_some());
    assert_eq!(titles(&sectioned), ["Gamma", "Delta", "Beta", "Ave"]);
}

#[test]
fn a_library_that_does_not_open_shows_no_layout() {
    for error in [
        PlatformError::PermissionLost,
        PlatformError::Unavailable {
            detail: "gone".to_owned(),
        },
    ] {
        let dir = tempfile::tempdir().expect("temporary directory");
        let platform = library_platform(&["Ave"]);
        serve_sidecar(
            &platform,
            ave_entry("Ave", None),
            Some(package_layout_json()),
        );
        let harness = start(dir.path(), platform);
        assert!(open_and_scan(&harness).library_layout.is_some());

        harness.platform.set_root(Err(error.clone()));
        harness
            .core
            .library_root_picked("Scores".to_owned(), ROOT.to_owned());
        let setup = harness.listener.wait_for("the setup screen", |snapshot| {
            matches!(snapshot.screen, Screen::Setup { .. })
        });
        assert_eq!(setup.library_layout, None, "{error:?}");
    }
}

/// The package problems of the last finished scan, once no scan runs.
fn scanned_problems(snapshot: &Snapshot) -> Option<u32> {
    (!snapshot.banner.busy)
        .then_some(snapshot.settings.latest_scan)
        .flatten()
        .map(|scan| scan.package_problems)
}

#[test]
fn package_problems_alone_show_after_an_import_but_not_at_startup() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    let layout = serde_json::json!("not a layout");
    serve_sidecar(&platform, ave_entry("Ave", None), Some(layout));
    let harness = start(dir.path(), platform);
    open_and_scan(&harness);
    let platform = Arc::clone(&harness.platform);
    drop(harness);

    let harness = start(dir.path(), platform);
    let restored = harness.listener.wait_for("the startup scan", |snapshot| {
        scanned_problems(snapshot).is_some()
    });
    assert_eq!(scanned_problems(&restored), Some(1), "still in the summary");
    assert_eq!(restored.banner.message, None);

    // A ZIP import or a link download opens the library again, here with the same scores.
    harness
        .core
        .library_root_picked("Scores".to_owned(), ROOT.to_owned());
    let imported = harness
        .listener
        .wait_for("the import's banner", is_finished);
    assert_eq!(scanned_problems(&imported), Some(1));
}

#[test]
fn share_scores_effect_lists_paths() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria", "Barka"]));
    let library = open_and_scan(&harness);
    let key_of = |title: &str| {
        library
            .rows
            .iter()
            .find(|row| row.title == title)
            .map(|row| row.note_key.clone())
            .expect("the score")
    };

    harness.core.dispatch(Action::ShareScores {
        note_keys: vec![key_of("Barka"), "f".repeat(64), key_of("Ave Maria")],
    });

    assert_eq!(
        harness.listener.effects().last(),
        Some(&Effect::ShareScores {
            uri: ROOT.to_owned(),
            relative_paths: vec!["Barka.pdf".to_owned(), "Ave Maria.pdf".to_owned()],
        }),
        "in the given order, the unknown key skipped"
    );
}

#[test]
fn share_scores_unknown_only_gives_nothing() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    open_and_scan(&harness);
    let before = harness.listener.effects().len();

    harness.core.dispatch(Action::ShareScores {
        note_keys: vec!["f".repeat(64)],
    });
    harness.core.dispatch(Action::ShareScores {
        note_keys: Vec::new(),
    });

    assert_eq!(harness.listener.effects().len(), before);
}

#[test]
fn a_new_library_forgets_the_section_filter() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    serve_sidecar(
        &platform,
        ave_entry("Ave", None),
        Some(package_layout_json()),
    );
    let harness = start(dir.path(), platform);
    open_and_scan(&harness);
    harness
        .core
        .dispatch(Action::SelectLibrarySection { index: Some(1) });
    assert_eq!(harness.core.snapshot().library_section, Some(1));

    // Restarted, the same library keeps it.
    let platform = Arc::clone(&harness.platform);
    drop(harness);
    let harness = start(dir.path(), platform);
    let restored = harness
        .listener
        .wait_for("the restored library", |snapshot| {
            is_library(snapshot) && snapshot.library_layout.is_some()
        });
    assert_eq!(restored.library_section, Some(1));

    // Another library, with the same layout, starts unfiltered.
    harness
        .core
        .library_root_picked("Other".to_owned(), "content://tree/other".to_owned());
    wait_for_calls(&harness.platform, "check_root", 3);
    // The section shows only with a layout, so only a snapshot with one tells.
    harness
        .listener
        .wait_for("the other library without the filter", |snapshot| {
            is_library(snapshot)
                && snapshot.library_layout.is_some()
                && snapshot.library_section.is_none()
        });
}

/// Draws on the score of `row` (outside any set).
fn draw_on_score(harness: &Harness, row: &notae_app_core::api::Row) {
    harness.core.dispatch(Action::SaveScoreOverlay {
        note_key: row.note_key.clone(),
        overlay: a_stroke(&row.note_key),
    });
}

fn unstamped(
    overlay: Option<notae_app_core::overlays::Overlay>,
) -> Option<notae_app_core::overlays::Overlay> {
    overlay.map(|overlay| notae_app_core::overlays::Overlay {
        modified: 0,
        ..overlay
    })
}

#[test]
fn viewer_from_library_shows_score_overlay() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let row = &library.rows[0];
    draw_on_score(&harness, row);
    assert!(
        dir.path()
            .join("score-overlays")
            .join(format!("{}.json", row.note_key))
            .exists()
    );
    open(&harness, row);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    let overlay = viewer.overlay.clone().expect("the score's marks");
    assert!(overlay.modified > 0, "the core stamps the saved marks");
    assert_eq!(unstamped(Some(overlay)), Some(a_stroke(&row.note_key)));
    assert!(!viewer.overlay_set_only);
    assert!(!viewer.content_changed);
}

#[test]
fn viewer_in_set_without_item_overlay_shows_score_overlay() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    draw_on_score(&harness, &library.rows[0]);
    let in_set = set_with_first_piece(&harness, &library);
    open(&harness, &in_set.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(
        unstamped(viewer.overlay),
        Some(a_stroke(&library.rows[0].note_key))
    );
    assert!(!viewer.overlay_set_only);
}

#[test]
fn viewer_in_set_prefers_item_overlay() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    harness.core.dispatch(Action::SaveScoreOverlay {
        note_key: library.rows[0].note_key.clone(),
        overlay: a_stroke("the score's"),
    });
    let in_set = set_with_first_piece(&harness, &library);
    draw_on_first_piece(&harness, &in_set);
    open(&harness, &in_set.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(
        unstamped(viewer.overlay),
        Some(a_stroke(&in_set.rows[0].note_key))
    );
    assert!(viewer.overlay_set_only);
    // The library viewer still shows the score's own marks.
    harness.core.dispatch(Action::CloseViewer);
    open(&harness, &library.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(unstamped(viewer.overlay), Some(a_stroke("the score's")));
}

#[test]
fn set_only_on_copies_the_score_marks_and_off_deletes_the_items() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    draw_on_score(&harness, &library.rows[0]);
    let in_set = set_with_first_piece(&harness, &library);
    let set_id = in_set
        .section_key
        .strip_prefix("set:")
        .expect("a set is open")
        .to_owned();
    let item_id = in_set.rows[0].item_id.clone().expect("item");
    let item_file = dir
        .path()
        .join("overlays")
        .join(&set_id)
        .join(format!("{item_id}.json"));

    harness.core.dispatch(Action::SetOverlaySetOnly {
        set_id: set_id.clone(),
        item_id: item_id.clone(),
        set_only: true,
    });
    assert!(item_file.exists(), "the item has its own copy");
    open(&harness, &in_set.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert!(viewer.overlay_set_only);
    assert_eq!(
        unstamped(viewer.overlay),
        Some(a_stroke(&library.rows[0].note_key))
    );

    harness.core.dispatch(Action::SetOverlaySetOnly {
        set_id,
        item_id,
        set_only: false,
    });
    assert!(!item_file.exists(), "the item's own marks are deleted");
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert!(!viewer.overlay_set_only);
    assert!(
        dir.path()
            .join("score-overlays")
            .join(format!("{}.json", library.rows[0].note_key))
            .exists(),
        "the score keeps its marks"
    );
}

#[test]
fn removing_set_item_keeps_score_overlay() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    draw_on_score(&harness, &library.rows[0]);
    let in_set = set_with_first_piece(&harness, &library);
    harness.core.dispatch(Action::RemoveSetItem {
        item_id: in_set.rows[0].item_id.clone().expect("item"),
    });
    confirm_removal_if_asked(&harness);
    assert!(harness.core.snapshot().rows.is_empty());
    assert!(
        dir.path()
            .join("score-overlays")
            .join(format!("{}.json", library.rows[0].note_key))
            .exists()
    );
}

#[test]
fn rescan_moves_score_overlay_to_new_key() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave Maria"]);
    let harness = start(dir.path(), Arc::clone(&platform));
    let library = open_and_scan(&harness);
    let old_key = library.rows[0].note_key.clone();
    draw_on_score(&harness, &library.rows[0]);

    harness.core.dispatch(Action::AcknowledgeOperation);
    platform.set_entries(Ok(vec![readable("Ave Maria.pdf", b"Ave Maria, revised")]));
    harness.core.dispatch(Action::Rescan);
    let rescanned = harness.listener.wait_for("the second scan", is_finished);
    let new_key = rescanned.rows[0].note_key.clone();
    assert_ne!(new_key, old_key);
    assert!(
        dir.path()
            .join("score-overlays")
            .join(format!("{new_key}.json"))
            .exists()
    );
    assert!(
        !dir.path()
            .join("score-overlays")
            .join(format!("{old_key}.json"))
            .exists()
    );
    open(&harness, &rescanned.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert_eq!(unstamped(viewer.overlay), Some(a_stroke(&old_key)));
    assert!(viewer.content_changed);
}

#[test]
fn set_card_has_drawings_counts_score_marks() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    set_with_first_piece(&harness, &library);
    assert!(!harness.core.snapshot().set_cards[0].has_drawings);
    draw_on_score(&harness, &library.rows[0]);
    assert!(harness.core.snapshot().set_cards[0].has_drawings);
}

#[test]
fn set_only_on_without_marks_persists() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    let in_set = set_with_first_piece(&harness, &library);
    let set_id = in_set
        .section_key
        .strip_prefix("set:")
        .expect("a set is open")
        .to_owned();
    let item_id = in_set.rows[0].item_id.clone().expect("item");
    harness.core.dispatch(Action::SetOverlaySetOnly {
        set_id: set_id.clone(),
        item_id: item_id.clone(),
        set_only: true,
    });
    open(&harness, &in_set.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert!(viewer.overlay_set_only, "the switch stays on with no marks");
    assert!(
        viewer
            .overlay
            .as_ref()
            .is_some_and(|overlay| overlay.is_empty())
    );

    draw_on_first_piece(&harness, &in_set);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert!(viewer.overlay_set_only);
    assert_eq!(
        unstamped(viewer.overlay),
        Some(a_stroke(&in_set.rows[0].note_key))
    );
    assert!(
        !dir.path()
            .join("score-overlays")
            .join(format!("{}.json", library.rows[0].note_key))
            .exists()
    );

    // Erasing every mark keeps the item set-only.
    harness.core.dispatch(Action::SaveOverlay {
        set_id,
        item_id,
        overlay: notae_app_core::overlays::Overlay {
            pages: Vec::new(),
            ..a_stroke(&in_set.rows[0].note_key)
        },
    });
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert!(viewer.overlay_set_only);
}

#[test]
fn unreadable_item_overlay_keeps_set_only() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let harness = start(dir.path(), library_platform(&["Ave Maria"]));
    let library = open_and_scan(&harness);
    draw_on_score(&harness, &library.rows[0]);
    let in_set = set_with_first_piece(&harness, &library);
    let (set_id, item_id) = draw_on_first_piece(&harness, &in_set);
    std::fs::write(
        dir.path()
            .join("overlays")
            .join(&set_id)
            .join(format!("{item_id}.json")),
        "{damaged",
    )
    .expect("write");
    open(&harness, &in_set.rows[0]);
    let viewer = harness.core.snapshot().viewer.expect("viewer");
    assert!(
        viewer.overlay_set_only,
        "never falls back to the score's marks"
    );
    assert_eq!(viewer.overlay, None);
}

#[test]
fn the_filter_lists_follow_the_view() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let platform = library_platform(&["Ave"]);
    serve_sidecar(
        &platform,
        ave_entry("Ave", None),
        Some(package_layout_json()),
    );
    let harness = start(dir.path(), platform);
    open_and_scan(&harness);
    let all = harness
        .listener
        .wait_for("the layout", |snapshot| snapshot.library_layout.is_some());
    assert_eq!(all.filter_sections, vec![0, 1], "All offers every section");
    assert_eq!(all.composer_filter, None);

    harness.core.dispatch(Action::SelectComposerFilter {
        name: Some("Bach".to_owned()),
    });
    let composer = harness.core.snapshot();
    assert_eq!(composer.section_key, "composer:Bach");
    assert_eq!(composer.composer_filter.as_deref(), Some("Bach"));

    harness.core.dispatch(Action::SelectSection {
        key: "recent".to_owned(),
    });
    let recent = harness.core.snapshot();
    assert!(recent.filter_sections.is_empty(), "nothing opened yet");
    assert!(recent.filter_composers.is_empty());
    assert_eq!(recent.composer_filter, None);
}
