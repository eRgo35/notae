//! Mapping the core's stores to sync records and back, and `sync-state.json`.

use std::sync::Arc;

use notae_app_core::UiModel;
use notae_app_core::data_files::{DataFiles, FsDataFiles};
use notae_app_core::favorites::{Favorites, PieceRef};
use notae_app_core::operations::events::OperationEvent;
use notae_app_core::overlays::{Overlay, OverlayStore, PageOverlay, Stroke, Tool};
use notae_app_core::recent::RecentScores;
use notae_app_core::score_notes::ScoreNotes;
use notae_app_core::sets::{ItemKind, Set, SetItem, SetStore};
use notae_app_core::store_file::StoreFile;
use notae_app_core::sync::{
    Applied, Changed, LocalRecord, Seen, SyncKinds, SyncState, SyncStores, Tombstone, data_hash,
};
use notae_app_core::ui::search::SearchRow;
use notae_app_core::ui_prefs::{OpenScoresIn, UiPrefs, VersionChoice};
use notae_sync::{Envelope, Kind};
use serde_json::json;

fn key(c: char) -> String {
    c.to_string().repeat(64)
}

fn piece(c: char) -> PieceRef {
    PieceRef {
        key: key(c),
        path: format!("{c}.pdf"),
    }
}

/// The stores of one device, on a temporary folder.
struct Device {
    _dir: tempfile::TempDir,
    files: Arc<dyn DataFiles>,
    favorites: Favorites,
    sets: SetStore,
    notes: ScoreNotes,
    overlays: OverlayStore,
    recent: RecentScores,
    prefs: UiPrefs,
}

impl Device {
    fn new() -> Self {
        let dir = tempfile::tempdir().expect("temporary directory");
        let files: Arc<dyn DataFiles> =
            Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
        Self {
            _dir: dir,
            overlays: OverlayStore::new(Arc::clone(&files)),
            files,
            favorites: Favorites::default(),
            sets: SetStore::default(),
            notes: ScoreNotes::default(),
            recent: RecentScores::default(),
            prefs: UiPrefs::default(),
        }
    }

    fn stores(&mut self) -> SyncStores<'_> {
        SyncStores {
            favorites: &mut self.favorites,
            sets: &mut self.sets,
            notes: &mut self.notes,
            overlays: Some(&self.overlays),
            recent: &mut self.recent,
            prefs: &mut self.prefs,
        }
    }

    fn records(&mut self) -> Vec<LocalRecord> {
        self.stores().local_records(&SyncKinds::default())
    }

    fn record(&mut self, kind: Kind, key: &str) -> Option<LocalRecord> {
        self.records()
            .into_iter()
            .find(|record| record.kind == kind && record.key == key)
    }
}

fn drawing(content_key: &str, modified: i64) -> Overlay {
    Overlay {
        content_key: content_key.to_owned(),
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
        modified,
    }
}

fn set(id: &str, name: &str, modified_ms: i64) -> Set {
    Set {
        id: id.to_owned(),
        name: name.to_owned(),
        date: Some("2026-12-24".to_owned()),
        notes: Some("Midnight".to_owned()),
        modified: 1_700_000_000,
        modified_ms,
        items: vec![SetItem {
            id: "i1".to_owned(),
            kind: ItemKind::Piece(piece('a')),
            set_note: Some("slower".to_owned()),
            number: None,
            title: None,
        }],
        last_opened_item: None,
        archived: false,
    }
}

/// One item of every kind.
fn filled() -> Device {
    let mut device = Device::new();
    device.favorites.toggle(piece('a'), 100);
    device.sets.put(set("s1", "Advent", 200));
    device.notes.set(piece('b'), "breathe", 300);
    device
        .overlays
        .put("s1", "i1", &drawing(&key('a'), 400))
        .expect("drawing saved");
    device.recent.record_at(&key('c'), "c.pdf", 500);
    device.prefs.native_notation = true;
    device.prefs.viewer_version = Some(VersionChoice::Named {
        name: "Organ".to_owned(),
    });
    device.prefs.language = "pl".to_owned();
    device.prefs.open_scores_in = OpenScoresIn::SystemApp;
    device.prefs.settings_modified = 600;
    device
}

fn envelope(record: &LocalRecord) -> Envelope {
    Envelope::new(
        record.kind,
        &record.key,
        record.modified,
        record.data.clone(),
    )
}

#[test]
fn each_kind_maps_to_records_and_back() {
    let mut from = filled();
    let mut records = from.records();
    let mut kinds: Vec<Kind> = records.iter().map(|record| record.kind).collect();
    kinds.sort();
    assert_eq!(
        kinds,
        [
            Kind::Favorite,
            Kind::Set,
            Kind::ScoreNote,
            Kind::Drawing,
            Kind::Recent,
            Kind::Settings
        ]
    );
    let by_kind = |kind| {
        from_records(&records, kind)
            .expect("a record of the kind")
            .clone()
    };
    assert_eq!(by_kind(Kind::Favorite).key, key('a'));
    assert_eq!(by_kind(Kind::Favorite).modified, 100);
    assert_eq!(by_kind(Kind::Set).key, "s1");
    assert_eq!(by_kind(Kind::Set).modified, 200);
    assert_eq!(by_kind(Kind::ScoreNote).key, key('b'));
    assert_eq!(by_kind(Kind::Drawing).key, "s1/i1");
    assert_eq!(by_kind(Kind::Drawing).modified, 400);
    assert_eq!(by_kind(Kind::Recent).key, key('c'));
    assert_eq!(by_kind(Kind::Recent).modified, 500);
    assert_eq!(
        by_kind(Kind::Recent).data,
        json!({"key": key('c'), "path": "c.pdf", "opened": 500})
    );
    assert_eq!(by_kind(Kind::Settings).key, "settings");
    assert_eq!(by_kind(Kind::Settings).modified, 600);
    assert_eq!(
        by_kind(Kind::Settings).data,
        json!({
            "native_notation": true,
            "viewer_version": {"type": "Named", "name": "Organ"},
            "language": "pl",
            "open_scores_in": "SystemApp",
        })
    );
    assert!(
        by_kind(Kind::Set).data.get("last_opened_item").is_none(),
        "the last opened item stays on the device"
    );

    let mut to = Device::new();
    let mut changed = Changed::default();
    for record in &records {
        changed |= to.stores().apply(&envelope(record)).changed;
    }
    assert!(changed.contains(Changed::FAVORITES));
    assert!(changed.contains(Changed::SETS));
    assert!(changed.contains(Changed::NOTES));
    assert!(changed.contains(Changed::OVERLAYS));
    assert!(changed.contains(Changed::RECENT));
    assert!(changed.contains(Changed::PREFS));

    let mut back = to.records();
    records.sort_by(|a, b| (a.kind, &a.key).cmp(&(b.kind, &b.key)));
    back.sort_by(|a, b| (a.kind, &a.key).cmp(&(b.kind, &b.key)));
    assert_eq!(back, records);
    for (a, b) in back.iter().zip(&records) {
        assert_eq!(data_hash(&a.data), data_hash(&b.data));
    }
    assert_eq!(to.favorites.items(), [piece('a')]);
    assert_eq!(to.notes.get(&key('b')), Some("breathe"));
    assert_eq!(to.overlays.get("s1", "i1"), Some(drawing(&key('a'), 400)));
}

fn from_records(records: &[LocalRecord], kind: Kind) -> Option<&LocalRecord> {
    records.iter().find(|record| record.kind == kind)
}

#[test]
fn data_hash_is_hex_sha256_of_canonical_json() {
    let hash = data_hash(&json!({"b": 1, "a": [true, null]}));
    assert_eq!(hash.len(), 64);
    assert!(hash.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f')));
    // Key order does not matter.
    let other: serde_json::Value =
        serde_json::from_str(r#"{"a": [true, null], "b": 1}"#).expect("json");
    assert_eq!(data_hash(&other), hash);
    assert_ne!(data_hash(&json!({"b": 2, "a": [true, null]})), hash);
}

#[test]
fn newer_local_item_is_kept() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 2_000);
    device.sets.put(set("s1", "Mine", 2_000));
    let pulled_note = Envelope::new(
        Kind::ScoreNote,
        &key('a'),
        1_999,
        json!({"key": key('a'), "path": "a.pdf", "text": "theirs", "modified": 1_999}),
    );
    let applied = device.stores().apply(&pulled_note);
    assert_eq!(applied.changed, Changed::default());
    assert_eq!(device.notes.get(&key('a')), Some("mine"));

    let theirs = set("s1", "Theirs", 1_000);
    let pulled_set = Envelope::new(
        Kind::Set,
        "s1",
        1_000,
        serde_json::to_value(&theirs).expect("json"),
    );
    device.stores().apply(&pulled_set);
    assert_eq!(device.sets.get("s1").expect("the set").name, "Mine");

    // A tombstone older than the local item deletes nothing.
    let applied = device
        .stores()
        .apply(&Envelope::tombstone(Kind::ScoreNote, &key('a'), 1_000));
    assert_eq!(applied.changed, Changed::default());
    assert_eq!(device.notes.get(&key('a')), Some("mine"));
}

#[test]
fn newer_pulled_item_wins() {
    let mut device = Device::new();
    device.notes.set(piece('a'), "mine", 1_000);
    device
        .overlays
        .put("s1", "i1", &drawing(&key('a'), 1_000))
        .expect("drawing saved");
    let pulled = Envelope::new(
        Kind::ScoreNote,
        &key('a'),
        1_001,
        json!({"key": key('a'), "path": "a.pdf", "text": "theirs", "modified": 1_001}),
    );
    let applied = device.stores().apply(&pulled);
    assert!(applied.changed.contains(Changed::NOTES));
    assert_eq!(device.notes.get(&key('a')), Some("theirs"));
    assert_eq!(device.notes.items()[0].modified, 1_001);

    let mut theirs = drawing(&key('a'), 5_000);
    theirs.pages[0].strokes[0].color = 0xFFFF_0000;
    let pulled = Envelope::new(
        Kind::Drawing,
        "s1/i1",
        5_000,
        serde_json::to_value(&theirs).expect("json"),
    );
    let applied = device.stores().apply(&pulled);
    assert!(applied.changed.contains(Changed::OVERLAYS));
    assert_eq!(device.overlays.get("s1", "i1"), Some(theirs));
}

#[test]
fn tie_goes_to_the_server_copy() {
    let mut device = Device::new();
    // Items from before sync have time 0, and so do files a shared set brought in.
    device.favorites = Favorites::from_items(vec![PieceRef {
        key: key('a'),
        path: "old.pdf".to_owned(),
    }]);
    device.notes.set(piece('b'), "mine", 0);
    let pulled = Envelope::new(
        Kind::Favorite,
        &key('a'),
        0,
        json!({"key": key('a'), "path": "new.pdf"}),
    );
    let applied = device.stores().apply(&pulled);
    assert!(applied.changed.contains(Changed::FAVORITES));
    assert_eq!(device.favorites.items()[0].path, "new.pdf");

    let pulled = Envelope::new(
        Kind::ScoreNote,
        &key('b'),
        0,
        json!({"key": key('b'), "path": "b.pdf", "text": "theirs", "modified": 0}),
    );
    device.stores().apply(&pulled);
    assert_eq!(device.notes.get(&key('b')), Some("theirs"));

    device.prefs.settings_modified = 7;
    let pulled = Envelope::new(
        Kind::Settings,
        "settings",
        7,
        json!({"native_notation": true, "viewer_version": null, "language": "", "open_scores_in": "Notae"}),
    );
    device.stores().apply(&pulled);
    assert!(device.prefs.native_notation);
}

#[test]
fn tombstone_deletes_and_set_tombstone_drops_drawings() {
    let mut device = filled();
    device
        .overlays
        .put("s1", "i2", &drawing(&key('b'), 1))
        .expect("drawing saved");

    let applied = device
        .stores()
        .apply(&Envelope::tombstone(Kind::Favorite, &key('a'), 1_000));
    assert!(applied.changed.contains(Changed::FAVORITES));
    assert!(device.favorites.items().is_empty());

    device
        .stores()
        .apply(&Envelope::tombstone(Kind::ScoreNote, &key('b'), 1_000));
    assert_eq!(device.notes.get(&key('b')), None);

    device
        .stores()
        .apply(&Envelope::tombstone(Kind::Recent, &key('c'), 1_000));
    assert!(device.recent.keys().is_empty());

    device
        .stores()
        .apply(&Envelope::tombstone(Kind::Drawing, "s1/i2", 1_000));
    assert!(device.overlays.get("s1", "i2").is_none());
    assert!(device.overlays.get("s1", "i1").is_some());

    let applied = device
        .stores()
        .apply(&Envelope::tombstone(Kind::Set, "s1", 1_000));
    assert!(applied.changed.contains(Changed::SETS));
    assert!(applied.changed.contains(Changed::OVERLAYS));
    assert!(device.sets.get("s1").is_none());
    assert!(!device.overlays.has_any("s1"));

    // A tombstone for something this device never had changes nothing.
    let applied = device
        .stores()
        .apply(&Envelope::tombstone(Kind::Favorite, &key('z'), 1_000));
    assert_eq!(applied.changed, Changed::default());
    // Settings are never deleted.
    let before = device.prefs.clone();
    device
        .stores()
        .apply(&Envelope::tombstone(Kind::Settings, "settings", 9_999));
    assert_eq!(device.prefs, before);
}

#[test]
fn pulled_set_keeps_local_last_opened_item() {
    let mut device = Device::new();
    let mut mine = set("s1", "Advent", 100);
    mine.last_opened_item = Some("i1".to_owned());
    device.sets.put(mine);
    let mut theirs = set("s1", "Advent II", 200);
    theirs.last_opened_item = Some("elsewhere".to_owned());
    let pulled = Envelope::new(
        Kind::Set,
        "s1",
        200,
        serde_json::to_value(&theirs).expect("json"),
    );
    device.stores().apply(&pulled);
    let applied = device.sets.get("s1").expect("the set");
    assert_eq!(applied.name, "Advent II");
    assert_eq!(applied.modified_ms, 200);
    assert_eq!(applied.last_opened_item.as_deref(), Some("i1"));

    // A new set arrives with nothing opened yet.
    let pulled = Envelope::new(
        Kind::Set,
        "s2",
        300,
        serde_json::to_value(set("s2", "Lent", 300)).expect("json"),
    );
    device.stores().apply(&pulled);
    assert_eq!(
        device.sets.get("s2").expect("the set").last_opened_item,
        None
    );
}

#[test]
fn recent_merges_to_twenty_newest_and_reports_trimmed() {
    let mut device = Device::new();
    // 20 local scores opened at 10, 20, …, 200.
    let local: Vec<String> = (0..20).map(|i| format!("{:064x}", i + 1)).collect();
    for (i, key) in local.iter().enumerate() {
        device.recent.record_at(key, "", (i as i64 + 1) * 10);
    }
    let pulled_key = format!("{:064x}", 1000);
    let pulled = Envelope::new(
        Kind::Recent,
        &pulled_key,
        155,
        json!({"key": pulled_key, "path": "new.pdf", "opened": 155}),
    );
    let applied = device.stores().apply(&pulled);
    assert!(applied.changed.contains(Changed::RECENT));
    assert_eq!(applied.trimmed, [local[0].clone()], "the oldest drops out");
    let entries = device.recent.entries();
    assert_eq!(entries.len(), 20);
    let opened: Vec<i64> = entries.iter().map(|entry| entry.opened).collect();
    let mut sorted = opened.clone();
    sorted.sort_by(|a, b| b.cmp(a));
    assert_eq!(opened, sorted, "newest first");
    let new = entries
        .iter()
        .find(|entry| entry.key == pulled_key)
        .expect("the pulled score");
    assert_eq!((new.path.as_str(), new.opened), ("new.pdf", 155));

    // A score older than all twenty is not kept, and is reported.
    let old_key = format!("{:064x}", 2000);
    let pulled = Envelope::new(
        Kind::Recent,
        &old_key,
        1,
        json!({"key": old_key, "path": "", "opened": 1}),
    );
    let applied = device.stores().apply(&pulled);
    assert_eq!(applied.trimmed, std::slice::from_ref(&old_key));
    assert!(!device.recent.keys().contains(&old_key));

    // A score opened here more recently keeps its local time.
    let pulled = Envelope::new(
        Kind::Recent,
        &local[19],
        5,
        json!({"key": local[19], "path": "", "opened": 5}),
    );
    let applied = device.stores().apply(&pulled);
    assert_eq!(applied.changed, Changed::default());
    assert_eq!(device.recent.keys()[0], local[19]);
}

#[test]
fn settings_record_applies_whole_and_reports_language() {
    let mut device = Device::new();
    device.prefs.settings_modified = 10;
    device.prefs.language = "en".to_owned();
    let pulled = Envelope::new(
        Kind::Settings,
        "settings",
        20,
        json!({
            "native_notation": true,
            "viewer_version": {"type": "All"},
            "language": "pl",
            "open_scores_in": "SystemApp",
        }),
    );
    let applied = device.stores().apply(&pulled);
    assert!(applied.changed.contains(Changed::PREFS));
    assert_eq!(applied.language.as_deref(), Some("pl"));
    assert!(device.prefs.native_notation);
    assert_eq!(device.prefs.viewer_version, Some(VersionChoice::All));
    assert_eq!(device.prefs.language, "pl");
    assert_eq!(device.prefs.open_scores_in, OpenScoresIn::SystemApp);
    assert_eq!(device.prefs.settings_modified, 20);

    // The same language again is not reported.
    let pulled = Envelope::new(
        Kind::Settings,
        "settings",
        30,
        json!({"native_notation": false, "viewer_version": null, "language": "pl", "open_scores_in": "Notae"}),
    );
    let applied = device.stores().apply(&pulled);
    assert_eq!(applied.language, None);
    assert!(!device.prefs.native_notation);
    assert_eq!(device.prefs.viewer_version, None);
}

#[test]
fn kinds_switch_filters_local_records() {
    let mut device = filled();
    let kinds = SyncKinds {
        everything: false,
        favorites: false,
        ..SyncKinds::default()
    };
    let records = device.stores().local_records(&kinds);
    assert!(records.iter().all(|record| record.kind != Kind::Favorite));
    assert_eq!(records.len(), 5);
    assert!(kinds.allows(Kind::Set));
    assert!(!kinds.allows(Kind::Favorite));

    // Everything on covers a kind switched off.
    let kinds = SyncKinds {
        favorites: false,
        ..SyncKinds::default()
    };
    assert!(kinds.allows(Kind::Favorite));
    assert_eq!(device.stores().local_records(&kinds).len(), 6);

    let none = SyncKinds {
        everything: false,
        favorites: false,
        sets: false,
        score_notes: false,
        drawings: false,
        recent: false,
        settings: false,
    };
    assert!(device.stores().local_records(&none).is_empty());
}

#[derive(Default)]
struct RecordingLog(std::sync::Mutex<Vec<(Kind, String)>>);

impl notae_app_core::ui::DeletionLog for RecordingLog {
    fn deleted(&self, kind: Kind, natural_key: &str, _now_ms: i64) {
        self.0
            .lock()
            .expect("the log")
            .push((kind, natural_key.to_owned()));
    }
}

fn row(c: char, path: &str) -> SearchRow {
    SearchRow {
        id: None,
        title: "Kyrie".to_owned(),
        composer_or_artist: None,
        tags: Vec::new(),
        status: notae_app_core::text::RowStatus::Ready,
        relative_path: path.to_owned(),
        note_key: key(c),
        text_pending: false,
        title_origin: notae_domain::MetadataOrigin::Unset,
        composer_origin: notae_domain::MetadataOrigin::Unset,
        text_snippet: None,
        item_id: None,
        position: None,
        missing: false,
        set_note: None,
        modern_from_page: None,
        page_sets: None,
        notation: None,
        versions: None,
    }
}

#[test]
fn relink_pushes_new_key_without_tombstone() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let files: Arc<dyn DataFiles> =
        Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
    let mut model = UiModel::new();
    model.set_data_files(Arc::clone(&files));
    let log = Arc::new(RecordingLog::default());
    model.set_deletion_log(log.clone());
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![row('a', "Kyrie.pdf")],
        })
        .expect("rows");
    model.toggle_favorite(&key('a')).expect("starred");

    // The favorite under key A has been synced.
    let mut device = Device::new();
    device.favorites = Favorites::load(&StoreFile::new(Arc::clone(&files), "favorites.json"));
    let synced = device
        .record(Kind::Favorite, &key('a'))
        .expect("the favorite record");
    let mut state = SyncState::default();
    state.records.insert(
        "id-of-a".to_owned(),
        Seen {
            base: 1,
            hash: data_hash(&synced.data),
        },
    );

    // The PDF at the same path changes: the favorite follows it to key B.
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![row('b', "Kyrie.pdf")],
        })
        .expect("rows");
    assert_eq!(model.favorites()[0].key, key('b'));
    assert!(
        log.0.lock().expect("the log").is_empty(),
        "a relink is not a deletion"
    );

    device.favorites = Favorites::load(&StoreFile::new(Arc::clone(&files), "favorites.json"));
    let records = device.records();
    let favorites: Vec<&LocalRecord> = records
        .iter()
        .filter(|record| record.kind == Kind::Favorite)
        .collect();
    assert_eq!(favorites.len(), 1);
    assert_eq!(favorites[0].key, key('b'));
    assert!(state.tombstones.is_empty());
}

#[test]
fn sync_state_round_trips_and_old_absent_file_is_none() {
    let device = Device::new();
    assert_eq!(SyncState::load(device.files.as_ref()), None);

    let mut state = SyncState {
        chain: "ab".repeat(32),
        cursor: 42,
        kinds: SyncKinds {
            drawings: false,
            ..SyncKinds::default()
        },
        repull: true,
        last_success_ms: Some(1_700_000_000_000),
        last_foreground_ms: None,
        ..SyncState::default()
    };
    state.records.insert(
        "cd".repeat(32),
        Seen {
            base: 7,
            hash: "ef".repeat(32),
        },
    );
    state.tombstones.push(Tombstone {
        kind: Kind::Drawing,
        key: "s1/i1".to_owned(),
        modified: 99,
    });
    state.save(device.files.as_ref()).expect("saved");
    assert!(device.files.exists("sync-state.json").expect("exists"));
    assert_eq!(SyncState::load(device.files.as_ref()), Some(state.clone()));

    SyncState::remove(device.files.as_ref());
    assert_eq!(SyncState::load(device.files.as_ref()), None);

    // A corrupt file is no state.
    device
        .files
        .write("sync-state.json", b"{not json")
        .expect("written");
    assert_eq!(SyncState::load(device.files.as_ref()), None);
}

#[test]
fn sync_kinds_default_to_all_on() {
    let kinds = SyncKinds::default();
    for kind in [
        Kind::Favorite,
        Kind::Set,
        Kind::ScoreNote,
        Kind::Drawing,
        Kind::Recent,
        Kind::Settings,
    ] {
        assert!(kinds.allows(kind));
    }
    assert!(kinds.everything && kinds.favorites && kinds.settings);
}

#[test]
fn settings_record_equal_to_local_changes_nothing() {
    let mut device = Device::new();
    device.prefs.settings_modified = 40;
    device.prefs.native_notation = true;
    device.prefs.language = "pl".to_owned();
    let pulled = Envelope::new(
        Kind::Settings,
        "settings",
        40,
        json!({"native_notation": true, "viewer_version": null, "language": "pl", "open_scores_in": "Notae"}),
    );
    let before = device.prefs.clone();
    let applied = device.stores().apply(&pulled);
    assert_eq!(applied, notae_app_core::sync::Applied::default());
    assert_eq!(device.prefs, before);
}

#[test]
fn pulled_favorite_with_a_bad_key_is_refused() {
    let mut device = Device::new();
    let bad = PieceRef {
        key: "not-a-key".to_owned(),
        path: "x.pdf".to_owned(),
    };
    assert!(!device.favorites.put(bad.clone(), 1));
    let pulled = Envelope::new(
        Kind::Favorite,
        "not-a-key",
        1,
        serde_json::to_value(&bad).expect("json"),
    );
    let applied = device.stores().apply(&pulled);
    assert_eq!(applied.changed, Changed::default());
    assert!(device.favorites.items().is_empty());
}

#[test]
fn without_a_drawing_store_drawings_are_left_alone() {
    let mut device = filled();
    let mut stores = SyncStores {
        favorites: &mut device.favorites,
        sets: &mut device.sets,
        notes: &mut device.notes,
        overlays: None,
        recent: &mut device.recent,
        prefs: &mut device.prefs,
    };

    let records = stores.local_records(&SyncKinds::default());
    assert!(records.iter().all(|record| record.kind != Kind::Drawing));
    assert!(records.iter().any(|record| record.kind == Kind::Set));

    let pulled = Envelope::new(
        Kind::Drawing,
        "s1/i1",
        9_000,
        serde_json::to_value(drawing(&key('a'), 9_000)).expect("json"),
    );
    assert_eq!(stores.apply(&pulled), Applied::default());
    let applied = stores.apply(&Envelope::tombstone(Kind::Drawing, "s1/i1", 9_000));
    assert_eq!(applied, Applied::default());
    let applied = stores.apply(&Envelope::tombstone(Kind::Set, "s1", 9_000));
    assert_eq!(applied.changed, Changed::SETS);
    assert!(device.sets.get("s1").is_none());
}

fn score_key(c: char) -> String {
    format!("score:{}", key(c))
}

#[test]
fn score_drawing_pushes_with_score_key() {
    let mut device = Device::new();
    device
        .overlays
        .put_score(&key('a'), "a.pdf", &drawing(&key('a'), 700))
        .expect("saved");
    let record = device
        .record(Kind::Drawing, &score_key('a'))
        .expect("the score's marks are a drawing record");
    assert_eq!(record.modified, 700);
    assert_eq!(record.data["key"], json!(key('a')));
    assert_eq!(record.data["path"], json!("a.pdf"));
    assert_eq!(record.data["overlay"]["content_key"], json!(key('a')));
}

#[test]
fn pulled_score_drawing_applies() {
    let mut from = Device::new();
    from.overlays
        .put_score(&key('a'), "a.pdf", &drawing(&key('a'), 700))
        .expect("saved");
    let record = from.record(Kind::Drawing, &score_key('a')).expect("record");
    let mut to = Device::new();
    let applied = to.stores().apply(&envelope(&record));
    assert_eq!(applied.changed, Changed::OVERLAYS);
    assert_eq!(
        to.overlays.get_score(&key('a')),
        Some(drawing(&key('a'), 700))
    );
    assert_eq!(
        to.overlays.all_scores()[0].path,
        "a.pdf",
        "the path comes along for a later relink"
    );
    // The same record again changes nothing; an older one loses.
    assert!(to.stores().apply(&envelope(&record)).changed.is_empty());
    let older = LocalRecord {
        modified: 100,
        ..record
    };
    assert!(to.stores().apply(&envelope(&older)).changed.is_empty());
}

#[test]
fn score_drawing_tombstone_removes() {
    let mut device = Device::new();
    device
        .overlays
        .put_score(&key('a'), "a.pdf", &drawing(&key('a'), 700))
        .expect("saved");
    let applied =
        device
            .stores()
            .apply(&Envelope::tombstone(Kind::Drawing, &score_key('a'), 9_000));
    assert_eq!(applied.changed, Changed::OVERLAYS);
    assert_eq!(device.overlays.get_score(&key('a')), None);
}

#[test]
fn drawings_switch_off_skips_score_drawings() {
    let mut device = Device::new();
    device
        .overlays
        .put_score(&key('a'), "a.pdf", &drawing(&key('a'), 700))
        .expect("saved");
    let kinds = SyncKinds {
        everything: false,
        drawings: false,
        ..SyncKinds::default()
    };
    let records = device.stores().local_records(&kinds);
    assert!(records.iter().all(|record| record.kind != Kind::Drawing));
}

#[test]
fn mixed_chain_score_key_is_not_a_set_item() {
    let mut from = Device::new();
    from.sets.put(set("s1", "Advent", 200));
    from.overlays
        .put("s1", "i1", &drawing(&key('a'), 400))
        .expect("item drawing");
    from.overlays
        .put_score(&key('a'), "a.pdf", &drawing(&key('a'), 700))
        .expect("score drawing");
    let records: Vec<LocalRecord> = from
        .records()
        .into_iter()
        .filter(|record| record.kind == Kind::Drawing)
        .collect();
    assert_eq!(records.len(), 2);

    let mut to = Device::new();
    to.sets.put(set("s1", "Advent", 200));
    for record in &records {
        to.stores().apply(&envelope(record));
    }
    assert_eq!(to.overlays.get("s1", "i1"), Some(drawing(&key('a'), 400)));
    assert_eq!(
        to.overlays.get_score(&key('a')),
        Some(drawing(&key('a'), 700))
    );
    let under_overlays: Vec<String> = std::fs::read_dir(to._dir.path().join("overlays"))
        .expect("overlays folder")
        .map(|entry| {
            entry
                .expect("entry")
                .file_name()
                .to_string_lossy()
                .into_owned()
        })
        .collect();
    assert_eq!(
        under_overlays,
        vec!["s1"],
        "a score: record never writes under overlays/"
    );
    assert_eq!(
        to.files.list("overlays/s1").expect("listed"),
        vec!["i1.json"]
    );
    // A score record whose data is not a score's is ignored.
    let bad = Envelope::new(Kind::Drawing, &score_key('b'), 800, json!({"x": 1}));
    assert!(to.stores().apply(&bad).changed.is_empty());
    // A score record whose data names another key is ignored.
    let other = Envelope::new(
        Kind::Drawing,
        &score_key('b'),
        800,
        records
            .iter()
            .find(|record| record.key == score_key('a'))
            .expect("score record")
            .data
            .clone(),
    );
    assert!(to.stores().apply(&other).changed.is_empty());
    assert_eq!(to.overlays.get_score(&key('b')), None);
}

#[test]
fn pulled_score_drawing_with_a_bad_key_is_refused() {
    let mut from = Device::new();
    from.overlays
        .put_score("abc", "a.pdf", &drawing("abc", 700))
        .expect("saved");
    let record = from.record(Kind::Drawing, "score:abc").expect("record");
    let mut to = Device::new();
    assert!(to.stores().apply(&envelope(&record)).changed.is_empty());
    assert!(to.overlays.all_scores().is_empty());
}

#[test]
fn an_empty_set_only_item_syncs_as_its_overlay() {
    let mut from = Device::new();
    from.sets.put(set("s1", "Advent", 200));
    let empty = Overlay {
        pages: Vec::new(),
        ..drawing(&key('a'), 400)
    };
    from.overlays
        .put("s1", "i1", &empty)
        .expect("set-only marker");
    let record = from
        .record(Kind::Drawing, "s1/i1")
        .expect("a drawing record");
    let mut to = Device::new();
    to.sets.put(set("s1", "Advent", 200));
    assert_eq!(
        to.stores().apply(&envelope(&record)).changed,
        Changed::OVERLAYS
    );
    assert_eq!(to.overlays.get("s1", "i1"), Some(empty));
}

#[test]
fn relinking_score_marks_tombstones_the_old_key() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let files: Arc<dyn DataFiles> =
        Arc::new(FsDataFiles::new(dir.path().to_path_buf()).expect("data files"));
    let mut model = UiModel::new();
    model.set_data_files(Arc::clone(&files));
    let log = Arc::new(RecordingLog::default());
    model.set_deletion_log(log.clone());
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![row('a', "Kyrie.pdf")],
        })
        .expect("rows");
    model.save_score_overlay(&key('a'), &drawing(&key('a'), 0));
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![row('b', "Kyrie.pdf")],
        })
        .expect("rows");
    let store = model.overlays().expect("store");
    assert!(store.get_score(&key('b')).is_some());
    assert_eq!(store.get_score(&key('a')), None);
    assert_eq!(
        *log.0.lock().expect("the log"),
        vec![(Kind::Drawing, format!("score:{}", key('a')))]
    );
}

#[test]
fn the_order_of_the_sets_syncs_and_an_older_app_does_not_clear_it() {
    let mut device = Device::new();
    device.prefs.sets_order = vec!["b".to_owned(), "a".to_owned()];
    device.prefs.settings_modified = 10;
    let data = |device: &mut Device| {
        let records = device.stores().local_records(&SyncKinds::default());
        records
            .into_iter()
            .find(|record| record.kind == Kind::Settings)
            .expect("settings")
            .data
    };
    let sent = data(&mut device);

    let mut other = Device::new();
    let pulled = Envelope::new(Kind::Settings, "settings", 10, sent.clone());
    assert_eq!(other.stores().apply(&pulled).changed, Changed::PREFS);
    assert_eq!(other.prefs.sets_order, ["b", "a"]);

    let mut old = sent;
    old.as_object_mut().expect("object").remove("sets_order");
    let pulled = Envelope::new(Kind::Settings, "settings", 20, old);
    other.stores().apply(&pulled);
    assert_eq!(other.prefs.settings_modified, 20);
    assert_eq!(other.prefs.sets_order, ["b", "a"]);
}
