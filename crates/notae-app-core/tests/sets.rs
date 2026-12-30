//! Singing sets: the store, its file and the set actions on the UI model.

use notae_app_core::favorites::PieceRef;
use notae_app_core::operations::events::{OperationEvent, RescanSummary};
use notae_app_core::sets::{ItemKind, SetFieldError, SetFields, SetStore, new_id};
use notae_app_core::store_file::StoreFile;
use notae_app_core::ui::search::SearchRow;
use notae_app_core::ui::{SetMove, UiModel};
use notae_app_core::ui_prefs::{ScoreSort, SetsSort};

fn fields(name: &str) -> SetFields {
    SetFields {
        name: name.to_owned(),
        date: None,
        notes: None,
    }
}

fn piece(c: char) -> PieceRef {
    PieceRef {
        key: c.to_string().repeat(64),
        path: format!("{c}.pdf"),
    }
}

/// The library row for `Kyrie.pdf`, whose content key is `c` repeated.
fn kyrie_row(c: char) -> SearchRow {
    SearchRow {
        id: None,
        title: "Kyrie".to_owned(),
        composer_or_artist: None,
        tags: Vec::new(),
        status: notae_app_core::text::RowStatus::Ready,
        relative_path: "Kyrie.pdf".to_owned(),
        note_key: c.to_string().repeat(64),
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

/// The worker's rescan result carrying `rows`.
fn completed(rows: Vec<SearchRow>) -> OperationEvent {
    OperationEvent::Completed {
        query: String::new(),
        summary: RescanSummary::default(),
        rows,
    }
}

fn item_ids(store: &SetStore, set: &str) -> Vec<String> {
    store
        .get(set)
        .unwrap()
        .items
        .iter()
        .map(|i| i.id.clone())
        .collect()
}

#[test]
fn create_validates_name_and_date() {
    let blank = fields("  ").validate();
    assert_eq!(blank, Err(SetFieldError::EmptyName));
    let bad = SetFields {
        date: Some("2026-02-30".to_owned()),
        ..fields("Mass")
    };
    assert_eq!(bad.validate(), Err(SetFieldError::InvalidDate));
    for date in [
        "2026-13-01",
        "2026-1-01",
        "2027-02-29",
        "abcd-ef-gh",
        "2026-04-31",
        "2026-00-10",
        "é026-01-01",
    ] {
        let f = SetFields {
            date: Some(date.to_owned()),
            ..fields("Mass")
        };
        assert_eq!(f.validate(), Err(SetFieldError::InvalidDate), "{date}");
    }
    let leap = SetFields {
        name: "  Mass ".to_owned(),
        date: Some("2028-02-29".to_owned()),
        notes: Some("  ".to_owned()),
    };
    let ok = leap.validate().unwrap();
    assert_eq!(ok.name, "Mass");
    assert_eq!(ok.date.as_deref(), Some("2028-02-29"));
    assert_eq!(ok.notes, None);
    let empty_date = SetFields {
        date: Some(String::new()),
        ..fields("Mass")
    };
    assert_eq!(empty_date.validate().unwrap().date, None);
}

#[test]
fn sets_order_most_recently_edited_first() {
    let mut store = SetStore::default();
    let a = store.create(fields("A"), 10);
    let b = store.create(fields("B"), 20);
    let c = store.create(fields("C"), 20);
    let order: Vec<&str> = store
        .sets_by_modified()
        .iter()
        .map(|s| s.id.as_str())
        .collect();
    assert_eq!(order, [b.as_str(), c.as_str(), a.as_str()]);
    assert!(store.update(&a, fields("A"), 30));
    assert_eq!(store.sets_by_modified()[0].id, a);
    assert!(!store.update("nope", fields("X"), 40));
}

#[test]
fn add_piece_appends_and_allows_repeats() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let first = store.add_piece(&set, piece('a'), 2).unwrap();
    let second = store.add_piece(&set, piece('a'), 3).unwrap();
    let note = store.add_note(&set, "Intro".to_owned(), 4).unwrap();
    assert_ne!(first, second);
    assert_eq!(item_ids(&store, &set), [first, second, note]);
    assert_eq!(store.get(&set).unwrap().modified, 4);
    assert_eq!(store.add_piece("nope", piece('a'), 5), None);
    assert_eq!(store.add_note("nope", "x".to_owned(), 5), None);
}

#[test]
fn remove_and_move_bump_modified() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let a = store.add_piece(&set, piece('a'), 1).unwrap();
    let b = store.add_piece(&set, piece('b'), 1).unwrap();
    assert!(store.move_item(&set, &b, -1, 5));
    assert_eq!(item_ids(&store, &set), [b.clone(), a.clone()]);
    assert_eq!(store.get(&set).unwrap().modified, 5);
    assert!(store.remove_item(&set, &b, 9));
    assert_eq!(item_ids(&store, &set), [a]);
    assert_eq!(store.get(&set).unwrap().modified, 9);
    assert!(!store.remove_item(&set, &b, 12));
    assert_eq!(store.get(&set).unwrap().modified, 9);
}

#[test]
fn move_item_stops_at_edges() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let a = store.add_piece(&set, piece('a'), 1).unwrap();
    let b = store.add_piece(&set, piece('b'), 1).unwrap();
    let c = store.add_piece(&set, piece('c'), 1).unwrap();
    assert!(!store.move_item(&set, &a, -1, 7));
    assert!(!store.move_item(&set, &c, 1, 7));
    assert!(!store.move_item(&set, &b, 0, 7));
    assert!(!store.move_item(&set, "nope", 1, 7));
    assert_eq!(store.get(&set).unwrap().modified, 1);
    assert!(store.move_item(&set, &a, 5, 8));
    assert_eq!(item_ids(&store, &set), [b, c, a]);
}

#[test]
fn move_item_to_clamps() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let a = store.add_piece(&set, piece('a'), 1).unwrap();
    let b = store.add_piece(&set, piece('b'), 1).unwrap();
    let c = store.add_note(&set, "Psalm".to_owned(), 1).unwrap();
    assert!(
        store.move_item_to(&set, &a, 99, 2),
        "past the end is the last place"
    );
    assert_eq!(item_ids(&store, &set), [b.clone(), c.clone(), a.clone()]);
    assert!(store.move_item_to(&set, &a, 0, 3));
    assert_eq!(item_ids(&store, &set), [a.clone(), b.clone(), c.clone()]);
    assert!(
        store.move_item_to(&set, &a, 1, 4),
        "the index is the place after the move"
    );
    assert_eq!(item_ids(&store, &set), [b.clone(), a.clone(), c.clone()]);
    assert!(!store.move_item_to(&set, &a, 1, 5), "already there");
    assert!(!store.move_item_to(&set, &c, usize::MAX, 5), "already last");
    assert!(!store.move_item_to(&set, "nope", 0, 5));
    assert!(!store.move_item_to("nope", &a, 0, 5));
    assert_eq!(item_ids(&store, &set), [b, a, c]);
}

#[test]
fn move_item_to_bumps_modified() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let a = store.add_piece(&set, piece('a'), 1).unwrap();
    store.add_piece(&set, piece('b'), 1).unwrap();
    assert!(store.move_item_to(&set, &a, 1, 7));
    assert_eq!(store.get(&set).unwrap().modified, 7);
    assert!(!store.move_item_to(&set, &a, 1, 9), "no move, no change");
    assert_eq!(store.get(&set).unwrap().modified, 7);
}

#[test]
fn edit_note_bumps_modified() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let a = store.add_piece(&set, piece('a'), 1).unwrap();
    let note = store.add_note(&set, "Psalm".to_owned(), 1).unwrap();
    assert!(store.edit_note(&set, &note, "Psalm 23".to_owned(), 7));
    let stored = store.get(&set).unwrap();
    assert_eq!(stored.modified, 7);
    assert_eq!(
        stored.items[1].kind,
        ItemKind::Note {
            text: "Psalm 23".to_owned()
        }
    );
    assert!(
        !store.edit_note(&set, &note, "Psalm 23".to_owned(), 9),
        "unchanged text"
    );
    assert!(!store.edit_note(&set, &a, "x".to_owned(), 9), "a piece");
    assert!(!store.edit_note(&set, "nope", "x".to_owned(), 9));
    assert!(!store.edit_note("nope", &note, "x".to_owned(), 9));
    assert_eq!(store.get(&set).unwrap().modified, 7);
}

#[test]
fn mark_opened_keeps_modified() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let a = store.add_piece(&set, piece('a'), 2).unwrap();
    assert!(store.mark_opened(&set, &a));
    assert_eq!(
        store.get(&set).unwrap().last_opened_item.as_deref(),
        Some(a.as_str())
    );
    assert_eq!(store.get(&set).unwrap().modified, 2);
    assert!(!store.mark_opened(&set, "nope"));
    assert!(store.remove_item(&set, &a, 3));
    assert_eq!(store.get(&set).unwrap().last_opened_item, None);
}

#[test]
fn delete_removes_set() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    assert!(store.delete(&set));
    assert!(store.get(&set).is_none());
    assert!(!store.delete(&set));
}

#[test]
fn sets_containing_finds_pieces_by_key() {
    let mut store = SetStore::default();
    let one = store.create(fields("One"), 1);
    let two = store.create(fields("Two"), 1);
    store.add_piece(&one, piece('a'), 2);
    store.add_piece(&one, piece('a'), 2);
    store.add_note(&two, "a".repeat(64), 2);
    assert_eq!(store.sets_containing(&"a".repeat(64)), [one]);
    assert!(store.sets_containing(&"b".repeat(64)).is_empty());
}

#[test]
fn json_round_trip_with_notes_and_pieces() {
    let mut store = SetStore::default();
    let set = store.create(
        SetFields {
            name: "Mass".to_owned(),
            date: Some("2026-11-01".to_owned()),
            notes: Some("Bring candles".to_owned()),
        },
        1_793_000_000,
    );
    store.add_piece(&set, piece('a'), 1_793_000_001);
    let note = store
        .add_note(&set, "Pause".to_owned(), 1_793_000_002)
        .unwrap();
    store.mark_opened(&set, &note);
    let json = store.to_json();
    assert!(json.contains(r#""schema_version":2"#));
    assert!(json.contains(r#""kind":"piece""#));
    assert!(json.contains(r#""kind":"note","text":"Pause""#));
    assert_eq!(SetStore::from_json(&json), store);
    assert!(matches!(
        store.get(&set).unwrap().items[0].kind,
        ItemKind::Piece(_)
    ));
}

#[test]
fn corrupt_and_future_version_json_load_empty() {
    assert_eq!(SetStore::from_json("not json"), SetStore::default());
    assert_eq!(SetStore::from_json(""), SetStore::default());
    let future = r#"{"schema_version":3,"sets":[{"id":"a","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[]}]}"#;
    assert_eq!(SetStore::from_json(future), SetStore::default());
}

#[test]
fn invalid_piece_keys_are_dropped_on_load() {
    let json = r#"{"schema_version":1,"sets":[{"id":"s","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{"id":"i1","kind":"piece","key":"BAD","path":"a.pdf"},{"id":"i2","kind":"note","text":"keep"}]}]}"#;
    let store = SetStore::from_json(json);
    assert_eq!(item_ids(&store, "s"), ["i2"]);
}

#[test]
fn a_sets_file_without_placeholder_names_loads() {
    // Before 0.7.0 a piece item held only its key and path; a note never holds a number or title.
    let key = "a".repeat(64);
    let json = format!(
        r#"{{"schema_version":2,"sets":[{{"id":"s","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{{"id":"i1","kind":"piece","key":"{key}","path":"a.pdf"}},{{"id":"i2","kind":"note","text":"keep","number":"1","title":"t"}}]}}]}}"#
    );
    let store = SetStore::from_json(&json);
    let items = &store.sets()[0].items;
    assert_eq!(item_ids(&store, "s"), ["i1", "i2"]);
    assert!(
        items
            .iter()
            .all(|item| item.number.is_none() && item.title.is_none())
    );
    assert!(!store.to_json().contains("title"), "omitted when absent");
}

#[test]
fn repeated_item_ids_keep_the_first_on_load() {
    // The app keys its lists by item id, so a repeat would crash every launch.
    let key = "a".repeat(64);
    let json = format!(
        r#"{{"schema_version":1,"sets":[{{"id":"s","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{{"id":"i1","kind":"note","text":"first"}},{{"id":"i2","kind":"piece","key":"{key}","path":"a.pdf"}},{{"id":"i1","kind":"piece","key":"{key}","path":"a.pdf"}}]}}]}}"#
    );
    let store = SetStore::from_json(&json);
    assert_eq!(item_ids(&store, "s"), ["i1", "i2"]);
    assert!(matches!(
        &store.get("s").unwrap().items[0].kind,
        ItemKind::Note { text } if text == "first"
    ));
}

#[test]
fn repeated_set_ids_keep_the_first_on_load() {
    let json = r#"{"schema_version":1,"sets":[{"id":"s","name":"first","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[]},{"id":"s","name":"second","date":null,"notes":null,"modified":2,"last_opened_item":null,"items":[]}]}"#;
    let store = SetStore::from_json(json);
    assert_eq!(store.sets().len(), 1);
    assert_eq!(store.get("s").unwrap().name, "first");
}

#[test]
fn load_and_save_use_the_file_without_writing_on_load() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("sets.json");
    assert_eq!(
        SetStore::load(&StoreFile::fs(&path).expect("store file")),
        SetStore::default()
    );
    assert!(!path.exists());
    std::fs::write(&path, r#"{"schema_version":9,"sets":[]}"#).unwrap();
    assert_eq!(
        SetStore::load(&StoreFile::fs(&path).expect("store file")),
        SetStore::default()
    );
    assert_eq!(
        std::fs::read_to_string(&path).unwrap(),
        r#"{"schema_version":9,"sets":[]}"#
    );
    let mut store = SetStore::default();
    store.create(fields("Mass"), 1);
    store
        .save(&StoreFile::fs(&path).expect("store file"))
        .unwrap();
    assert_eq!(
        SetStore::load(&StoreFile::fs(&path).expect("store file")),
        store
    );
}

#[test]
fn item_ids_are_unique_within_a_set() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    for _ in 0..100 {
        store.add_piece(&set, piece('a'), 2);
    }
    let mut ids = item_ids(&store, &set);
    ids.sort();
    ids.dedup();
    assert_eq!(ids.len(), 100);
}

#[test]
fn new_id_is_sixteen_lowercase_hex() {
    let id = new_id("seed");
    assert_eq!(id.len(), 16);
    assert!(
        id.bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
    );
    assert_ne!(id, new_id("seed"));
}

#[test]
fn relink_by_path_when_key_changes() {
    let mut store = SetStore::default();
    let id = store.create(fields("Mass"), 10);
    store.add_piece(&id, piece('a'), 10);
    store.add_note(&id, "Amen".to_owned(), 10);
    let library = [("b".repeat(64), "a.pdf".to_owned())];
    assert!(store.relink(&library));
    let set = store.get(&id).unwrap();
    assert_eq!(
        set.items[0].kind,
        ItemKind::Piece(PieceRef {
            key: "b".repeat(64),
            path: "a.pdf".to_owned()
        })
    );
    assert!(matches!(set.items[1].kind, ItemKind::Note { .. }));
    assert!(!store.relink(&library));
}

#[test]
fn relink_leaves_missing_entries_in_place() {
    let mut store = SetStore::default();
    let id = store.create(fields("Mass"), 10);
    store.add_piece(&id, piece('a'), 10);
    store.add_piece(&id, piece('c'), 10);
    let before = store.clone();
    let library = [("c".repeat(64), "c.pdf".to_owned())];
    assert!(!store.relink(&library));
    assert_eq!(store, before);
}

#[test]
fn relink_does_not_change_modified() {
    let mut store = SetStore::default();
    let id = store.create(fields("Mass"), 10);
    store.add_piece(&id, piece('a'), 10);
    assert!(store.relink(&[("b".repeat(64), "a.pdf".to_owned())]));
    assert_eq!(store.get(&id).unwrap().modified, 10);
}

#[test]
fn rescan_with_new_key_at_same_path_rewrites_both_files() {
    let row = kyrie_row;
    let saved_keys = |favorites_path: &std::path::Path, sets_path: &std::path::Path, id: &str| {
        let favorites = notae_app_core::favorites::Favorites::load(
            &StoreFile::fs(favorites_path).expect("store file"),
        );
        let saved = SetStore::load(&StoreFile::fs(sets_path).expect("store file"));
        let set = saved.get(id).unwrap();
        let ItemKind::Piece(piece) = &set.items[0].kind else {
            panic!("a piece")
        };
        (
            favorites.items()[0].key.clone(),
            piece.key.clone(),
            set.modified,
        )
    };
    let dir = tempfile::tempdir().unwrap();
    let favorites_path = dir.path().join("favorites.json");
    let sets_path = dir.path().join("sets.json");
    let mut model = UiModel::new();
    model.set_favorites_path(favorites_path.clone());
    model.set_sets_path(sets_path.clone());
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![row('a')],
        })
        .unwrap();
    model.toggle_favorite(&"a".repeat(64)).unwrap();
    let id = model.create_set(fields("Mass")).unwrap();
    let mut store = SetStore::load(&StoreFile::fs(&sets_path).expect("store file"));
    store.add_piece(
        &id,
        PieceRef {
            key: "a".repeat(64),
            path: "Kyrie.pdf".to_owned(),
        },
        1,
    );
    store
        .save(&StoreFile::fs(&sets_path).expect("store file"))
        .unwrap();
    model.set_sets_path(sets_path.clone());

    // A rescan replaces the PDF: the worker delivers the new key at the same path.
    model
        .apply_operation_event(completed(vec![row('b')]))
        .unwrap();
    assert_eq!(
        saved_keys(&favorites_path, &sets_path, &id),
        ("b".repeat(64), "b".repeat(64), 1),
        "a rescan re-links both files without touching the set's modified time"
    );

    // A search after another replacement re-links the same way.
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![row('c')],
        })
        .unwrap();
    assert_eq!(
        saved_keys(&favorites_path, &sets_path, &id),
        ("c".repeat(64), "c".repeat(64), 1),
        "search rows re-link both files without touching the set's modified time"
    );
}

#[test]
fn future_version_sets_survive_favorite_changes_and_relink() {
    let dir = tempfile::tempdir().unwrap();
    let favorites_path = dir.path().join("favorites.json");
    let sets_path = dir.path().join("sets.json");
    let future_sets = format!(
        r#"{{"schema_version":3,"sets":[{{"id":"s","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{{"id":"i1","kind":"piece","key":"{}","path":"Kyrie.pdf"}}]}}]}}"#,
        "a".repeat(64)
    );
    std::fs::write(&sets_path, &future_sets).unwrap();
    std::fs::write(&favorites_path, "not json {").unwrap();
    let mut model = UiModel::new();
    model.set_favorites_path(favorites_path.clone());
    model.set_sets_path(sets_path.clone());
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![kyrie_row('a')],
        })
        .unwrap();

    // Starring is a change to favorites, so the corrupt favorites file is replaced (and kept
    // as favorites.json.corrupt).
    model.toggle_favorite(&"a".repeat(64)).unwrap();
    // A rescan that replaces the PDF re-links favorites only.
    model
        .apply_operation_event(completed(vec![kyrie_row('b')]))
        .unwrap();

    let favorites = notae_app_core::favorites::Favorites::load(
        &StoreFile::fs(&favorites_path).expect("store file"),
    );
    assert_eq!(favorites.items()[0].key, "b".repeat(64));
    assert_eq!(std::fs::read_to_string(&sets_path).unwrap(), future_sets);
}

#[test]
fn future_version_favorites_survive_set_changes_and_relink() {
    let dir = tempfile::tempdir().unwrap();
    let favorites_path = dir.path().join("favorites.json");
    let sets_path = dir.path().join("sets.json");
    let future_favorites = format!(
        r#"{{"schema_version":2,"items":[{{"key":"{}","path":"Kyrie.pdf"}}]}}"#,
        "a".repeat(64)
    );
    std::fs::write(&favorites_path, &future_favorites).unwrap();
    let mut model = UiModel::new();
    model.set_favorites_path(favorites_path.clone());
    model.set_sets_path(sets_path.clone());
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![kyrie_row('a')],
        })
        .unwrap();

    let id = model.create_set(fields("Mass")).unwrap();
    model.set_membership_toggled(&id, &"a".repeat(64));
    // A rescan that replaces the PDF re-links the set only.
    model
        .apply_operation_event(completed(vec![kyrie_row('b')]))
        .unwrap();

    let saved = SetStore::load(&StoreFile::fs(&sets_path).expect("store file"));
    let ItemKind::Piece(piece) = &saved.get(&id).unwrap().items[0].kind else {
        panic!("a piece")
    };
    assert_eq!(piece.key, "b".repeat(64));
    assert_eq!(
        std::fs::read_to_string(&favorites_path).unwrap(),
        future_favorites
    );
}

const V1_SET: &str = r#"{"schema_version":1,"sets":[{"id":"s","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{"id":"i1","kind":"piece","key":"KEY","path":"a.pdf"}]}]}"#;

fn store_with_two_of_a_kind() -> (SetStore, String, String, String) {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let first = store.add_piece(&set, piece('a'), 2).unwrap();
    let second = store.add_piece(&set, piece('a'), 3).unwrap();
    (store, set, first, second)
}

fn set_note(store: &SetStore, set: &str, item: &str) -> Option<String> {
    store
        .get(set)
        .unwrap()
        .items
        .iter()
        .find(|i| i.id == item)
        .unwrap()
        .set_note
        .clone()
}

#[test]
fn loads_v1_and_saves_v2() {
    let store = SetStore::from_json(&V1_SET.replace("KEY", &"a".repeat(64)));
    assert_eq!(item_ids(&store, "s"), ["i1"]);
    assert_eq!(set_note(&store, "s", "i1"), None);
    let json = store.to_json();
    assert!(json.contains(r#""schema_version":2"#));
    assert!(!json.contains("set_note"));
}

#[test]
fn set_note_round_trips() {
    let (mut store, set, first, _) = store_with_two_of_a_kind();
    assert!(store.edit_set_note(&set, &first, "  Slower  ", 9));
    assert_eq!(set_note(&store, &set, &first).as_deref(), Some("Slower"));
    assert_eq!(store.get(&set).unwrap().modified, 9);
    let reloaded = SetStore::from_json(&store.to_json());
    assert_eq!(reloaded, store);
}

#[test]
fn blank_set_note_clears() {
    let (mut store, set, first, _) = store_with_two_of_a_kind();
    assert!(store.edit_set_note(&set, &first, "Slower", 9));
    assert!(store.edit_set_note(&set, &first, "   ", 10));
    assert_eq!(set_note(&store, &set, &first), None);
    assert!(!store.edit_set_note(&set, &first, "", 11), "already clear");
}

#[test]
fn set_note_is_per_occurrence() {
    let (mut store, set, first, second) = store_with_two_of_a_kind();
    assert!(store.edit_set_note(&set, &first, "Slower", 9));
    assert_eq!(set_note(&store, &set, &second), None);
}

#[test]
fn note_items_never_hold_a_set_note() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    let note = store.add_note(&set, "Pause".to_owned(), 2).unwrap();
    assert!(!store.edit_set_note(&set, &note, "x", 3));
    assert!(!store.edit_set_note(&set, "nope", "x", 3));
    let json = r#"{"schema_version":2,"sets":[{"id":"s","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[{"id":"i1","kind":"note","text":"Pause","set_note":"stray"}]}]}"#;
    let loaded = SetStore::from_json(json);
    assert_eq!(set_note(&loaded, "s", "i1"), None);
}

#[test]
fn unknown_version_3_is_empty() {
    let json = r#"{"schema_version":3,"sets":[{"id":"s","name":"x","date":null,"notes":null,"modified":1,"last_opened_item":null,"items":[]}]}"#;
    assert_eq!(SetStore::from_json(json), SetStore::default());
}

#[test]
fn save_set_note_edits_the_open_set() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("sets.json");
    let mut model = UiModel::new();
    model.set_sets_path(path.clone());
    let set = model.create_set(fields("Mass")).unwrap();
    let mut store = SetStore::load(&StoreFile::fs(&path).expect("store file"));
    let item = store.add_piece(&set, piece('a'), 1).unwrap();
    store
        .save(&StoreFile::fs(&path).expect("store file"))
        .unwrap();
    model.set_sets_path(path.clone());
    model.save_set_note(&item, " Slower ");
    assert_eq!(
        set_note(
            &SetStore::load(&StoreFile::fs(&path).expect("store file")),
            &set,
            &item
        )
        .as_deref(),
        Some("Slower")
    );
}

#[test]
fn a_save_keeps_a_file_that_did_not_load_beside_the_new_one() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("sets.json");
    let aside = dir.path().join("sets.json.corrupt");
    std::fs::write(&path, "not json {").unwrap();
    let mut store = SetStore::load(&StoreFile::fs(&path).expect("store file"));
    assert_eq!(store, SetStore::default());
    store.create(fields("Mass"), 1);
    store
        .save(&StoreFile::fs(&path).expect("store file"))
        .unwrap();
    assert_eq!(std::fs::read_to_string(&aside).unwrap(), "not json {");
    assert_eq!(
        SetStore::load(&StoreFile::fs(&path).expect("store file")),
        store
    );
    // A good file is replaced as before, and the kept one stays.
    store.create(fields("Vespers"), 2);
    store
        .save(&StoreFile::fs(&path).expect("store file"))
        .unwrap();
    assert_eq!(std::fs::read_to_string(&aside).unwrap(), "not json {");
    assert_eq!(
        SetStore::load(&StoreFile::fs(&path).expect("store file")),
        store
    );
}

#[test]
fn old_file_reads_times_as_zero() {
    let json = r#"{"schema_version":2,"sets":[{"id":"s1","name":"Mass","date":null,"notes":null,"modified":5,"items":[],"last_opened_item":null}]}"#;
    let store = SetStore::from_json(json);
    assert_eq!(store.sets()[0].modified_ms, 0);
}

#[test]
fn set_mutations_stamp_modified_ms() {
    let start = notae_app_core::clock::unix_now_ms();
    let mut store = SetStore::default();
    let id = store.create(fields("Mass"), 1);
    let stamped = |store: &SetStore| store.get(&id).expect("the set").modified_ms;
    assert!(stamped(&store) >= start);
    let reset = |store: &mut SetStore| {
        let mut set = store.get(&id).expect("the set").clone();
        set.modified_ms = 0;
        store.put(set);
    };

    reset(&mut store);
    assert_eq!(stamped(&store), 0, "put keeps the time it is given");
    assert!(store.update(&id, fields("Vespers"), 2));
    assert!(stamped(&store) >= start);

    reset(&mut store);
    let first = store.add_piece(&id, piece('a'), 3).expect("added");
    assert!(stamped(&store) >= start);

    reset(&mut store);
    let note = store.add_note(&id, "Psalm".to_owned(), 4).expect("added");
    assert!(stamped(&store) >= start);

    reset(&mut store);
    assert!(store.edit_note(&id, &note, "Gloria".to_owned(), 5));
    assert!(stamped(&store) >= start);

    reset(&mut store);
    assert!(store.edit_set_note(&id, &first, "capo", 6));
    assert!(stamped(&store) >= start);

    reset(&mut store);
    assert!(store.move_item(&id, &first, 1, 7));
    assert!(stamped(&store) >= start);

    reset(&mut store);
    assert!(store.move_item_to(&id, &first, 0, 8));
    assert!(stamped(&store) >= start);

    reset(&mut store);
    assert!(store.mark_opened(&id, &first));
    assert_eq!(stamped(&store), 0, "opening an item is not a change");
    assert!(store.remove_item(&id, &note, 9));
    assert!(stamped(&store) >= start);

    let reloaded = SetStore::from_json(&store.to_json());
    assert_eq!(reloaded, store);
}

/// Remembers every deletion the model reports.
#[derive(Default)]
struct RecordingLog(std::sync::Mutex<Vec<(notae_sync::Kind, String)>>);

impl notae_app_core::ui::DeletionLog for RecordingLog {
    fn deleted(&self, kind: notae_sync::Kind, natural_key: &str, now_ms: i64) {
        assert!(now_ms > 0, "a deletion has a time");
        self.0
            .lock()
            .expect("the log")
            .push((kind, natural_key.to_owned()));
    }
}

impl RecordingLog {
    fn take(&self) -> Vec<(notae_sync::Kind, String)> {
        std::mem::take(&mut *self.0.lock().expect("the log"))
    }
}

fn drawn(key: &str) -> notae_app_core::overlays::Overlay {
    use notae_app_core::overlays::{Overlay, PageOverlay, Stroke, Tool};
    Overlay {
        content_key: key.to_owned(),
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
    }
}

#[test]
fn user_deletions_reach_the_log() {
    use notae_sync::Kind;
    let dir = tempfile::tempdir().expect("temporary directory");
    let mut model = UiModel::new();
    model.set_data_files(std::sync::Arc::new(
        notae_app_core::data_files::FsDataFiles::new(dir.path().to_path_buf()).expect("data files"),
    ));
    let log = std::sync::Arc::new(RecordingLog::default());
    model.set_deletion_log(log.clone());
    let a = "a".repeat(64);
    let b = "b".repeat(64);
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: vec![
                kyrie_row('a'),
                SearchRow {
                    relative_path: "Gloria.pdf".to_owned(),
                    ..kyrie_row('b')
                },
            ],
        })
        .expect("rows");

    // Unfavorite; starring is not a deletion.
    model.toggle_favorite(&a).expect("starred");
    assert!(log.take().is_empty());
    model.toggle_favorite(&a).expect("unstarred");
    assert_eq!(log.take(), [(Kind::Favorite, a.clone())]);

    // Delete a set with two drawings.
    let set = model.create_set(fields("Mass")).expect("created");
    model.set_membership_toggled(&set, &a);
    model.set_membership_toggled(&set, &b);
    let items: Vec<String> = model
        .sets()
        .get(&set)
        .expect("the set")
        .items
        .iter()
        .map(|item| item.id.clone())
        .collect();
    for item in &items {
        model.save_overlay(&set, item, &drawn(&a));
    }
    assert!(log.take().is_empty());
    model.delete_set(&set);
    let mut logged = log.take();
    logged.sort();
    let mut expected = vec![
        (Kind::Set, set.clone()),
        (Kind::Drawing, format!("{set}/{}", items[0])),
        (Kind::Drawing, format!("{set}/{}", items[1])),
    ];
    expected.sort();
    assert_eq!(logged, expected);

    // Erasing a drawing to empty keeps the item set-only; turning that off deletes its
    // drawings; and remove an item with drawings.
    let set = model.create_set(fields("Vespers")).expect("created");
    model.set_membership_toggled(&set, &a);
    model.set_membership_toggled(&set, &b);
    let items: Vec<String> = model
        .sets()
        .get(&set)
        .expect("the set")
        .items
        .iter()
        .map(|item| item.id.clone())
        .collect();
    model.save_overlay(&set, &items[0], &drawn(&a));
    let mut erased = drawn(&a);
    erased.pages.clear();
    model.save_overlay(&set, &items[0], &erased);
    assert!(
        log.take().is_empty(),
        "an erased set-only item is not a deletion"
    );
    model.set_overlay_set_only(&set, &items[0], false);
    assert_eq!(log.take(), [(Kind::Drawing, format!("{set}/{}", items[0]))]);
    model.set_overlay_set_only(&set, &items[0], false);
    assert!(log.take().is_empty(), "nothing left to delete");
    model.save_overlay(&set, &items[1], &drawn(&b));
    model.set_membership_toggled(&set, &b);
    model.confirm_remove_item();
    assert_eq!(log.take(), [(Kind::Drawing, format!("{set}/{}", items[1]))]);

    // Clear a score note.
    model.set_score_note(&a, "slowly");
    assert!(log.take().is_empty());
    model.set_score_note(&a, "  ");
    assert_eq!(log.take(), [(Kind::ScoreNote, a.clone())]);

    // The recent list drops its oldest score.
    for index in 0..=notae_app_core::recent::RECENT_LIMIT {
        model
            .record_opened(&format!("{index:064x}"))
            .expect("recorded");
    }
    assert_eq!(log.take(), [(Kind::Recent, format!("{:064x}", 0))]);
}

fn dated(name: &str, date: Option<&str>) -> SetFields {
    SetFields {
        name: name.to_owned(),
        date: date.map(str::to_owned),
        notes: None,
    }
}

fn names(sets: &[&notae_app_core::sets::Set]) -> Vec<String> {
    sets.iter().map(|set| set.name.clone()).collect()
}

#[test]
fn sets_sort_by_name() {
    let mut store = SetStore::default();
    store.create(fields("beta"), 30);
    store.create(fields("Alpha"), 10);
    store.create(fields("Gamma"), 20);
    assert_eq!(
        names(&store.sets_by(SetsSort::Name)),
        ["Alpha", "beta", "Gamma"],
        "case does not matter"
    );
    assert_eq!(
        names(&store.sets_by(SetsSort::Edited)),
        ["beta", "Gamma", "Alpha"]
    );
    let cards = notae_app_core::ui::browse::set_cards(&store, SetsSort::Name, &[], 40);
    let card_names: Vec<&str> = cards.iter().map(|card| card.name.as_str()).collect();
    assert_eq!(card_names, ["Alpha", "beta", "Gamma"], "the cards follow");
}

#[test]
fn sets_sort_by_date_undated_last() {
    let mut store = SetStore::default();
    store.create(dated("Undated", None), 50);
    store.create(dated("Advent", Some("2026-12-01")), 10);
    store.create(dated("christmas", Some("2026-12-24")), 20);
    store.create(dated("Carols", Some("2026-12-24")), 30);
    store.create(dated("Another", None), 40);
    assert_eq!(
        names(&store.sets_by(SetsSort::Date)),
        ["Carols", "christmas", "Advent", "Another", "Undated"],
        "newest first, the same day by name, undated last by name"
    );
}

fn numbered_row(c: char, number: Option<&str>, title: &str) -> SearchRow {
    SearchRow {
        id: number.map(str::to_owned),
        title: title.to_owned(),
        relative_path: format!("{title}.pdf"),
        ..kyrie_row(c)
    }
}

fn library() -> Vec<SearchRow> {
    vec![
        numbered_row('a', Some("12"), "Credo"),
        numbered_row('b', Some("3"), "Sanctus"),
        numbered_row('c', None, "beta"),
        numbered_row('d', None, "Alpha"),
        numbered_row('e', Some("1"), "Gone"),
    ]
}

fn key(c: char) -> String {
    c.to_string().repeat(64)
}

/// A model over [`library`] with a set holding, in order: e, a, a note, c, b, d. Then `e`
/// leaves the library, so it is a missing piece.
fn mixed_set(path: &std::path::Path) -> (UiModel, String) {
    let mut model = UiModel::new();
    model.set_sets_path(path.to_owned());
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: library(),
        })
        .unwrap();
    let set = model.create_set(fields("Mass")).unwrap();
    model.add_scores_to_set(&set, &[key('e'), key('a')]);
    model.add_note_requested("Intro");
    model.add_scores_to_set(&set, &[key('c'), key('b'), key('d')]);
    let mut rows = library();
    rows.pop();
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows,
        })
        .unwrap();
    (model, set)
}

/// The set's items as piece keys' first letters, and `#` for a note.
fn order(store: &SetStore, set: &str) -> String {
    store
        .get(set)
        .unwrap()
        .items
        .iter()
        .map(|item| match &item.kind {
            ItemKind::Piece(piece) => piece.key.chars().next().unwrap_or('?'),
            ItemKind::Note { .. } => '#',
        })
        .collect()
}

#[test]
fn sort_set_by_number_puts_unnumbered_last() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("sets.json");
    let (mut model, set) = mixed_set(&path);
    assert_eq!(order(model.sets(), &set), "ea#cbd");

    model.sort_set(&set, ScoreSort::Number);

    assert_eq!(
        order(model.sets(), &set),
        "badce#",
        "numbered ascending, unnumbered by title, the missing piece and the note as they were"
    );
    assert_eq!(
        order(
            &SetStore::load(&StoreFile::fs(&path).expect("store file")),
            &set
        ),
        "badce#",
        "saved"
    );
    model.sort_set("nope", ScoreSort::Number);
}

#[test]
fn sort_set_by_title() {
    let dir = tempfile::tempdir().unwrap();
    let (mut model, set) = mixed_set(&dir.path().join("sets.json"));
    model.sort_set(&set, ScoreSort::Title);
    assert_eq!(
        order(model.sets(), &set),
        "dcabe#",
        "Alpha, beta, Credo, Sanctus, ignoring case; the missing piece and the note last"
    );
}

#[test]
fn sort_set_waits_while_rows_are_search_hits() {
    let dir = tempfile::tempdir().unwrap();
    let (mut model, set) = mixed_set(&dir.path().join("sets.json"));
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: "credo".to_owned(),
            rows: vec![numbered_row('a', Some("12"), "Credo")],
        })
        .unwrap();
    model.sort_set(&set, ScoreSort::Title);
    assert_eq!(
        order(model.sets(), &set),
        "ea#cbd",
        "a search's hits lack the other pieces, so the order stays"
    );
}

#[test]
fn polish_titles_sort_after_their_base_letter() {
    let titles = [
        "Żal",
        "Zdrowaś",
        "Śpiew",
        "Serce",
        "Ósmy",
        "Ojcze",
        "Łaska",
        "Lux",
        "ćma",
        "Cisza",
        "Ave",
        "źródło",
    ];
    let mut sorted = titles.to_vec();
    sorted.sort_by_cached_key(|title| notae_app_core::ui::browse::title_key(title));
    assert_eq!(
        sorted,
        [
            "Ave",
            "Cisza",
            "ćma",
            "Lux",
            "Łaska",
            "Ojcze",
            "Ósmy",
            "Serce",
            "Śpiew",
            "Zdrowaś",
            "źródło",
            "Żal"
        ]
    );

    let mut store = SetStore::default();
    for (at, name) in titles.iter().enumerate() {
        store.create(fields(name), at as u64);
    }
    assert_eq!(
        names(&store.sets_by(SetsSort::Name)),
        sorted,
        "sets by name"
    );
}

#[test]
fn sort_set_by_title_follows_the_polish_alphabet() {
    let dir = tempfile::tempdir().unwrap();
    let mut model = UiModel::new();
    model.set_sets_path(dir.path().join("sets.json"));
    let rows = vec![
        numbered_row('a', None, "Żal"),
        numbered_row('b', None, "Zdrowaś"),
        numbered_row('c', None, "Łaska"),
        numbered_row('d', None, "Lux"),
    ];
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows,
        })
        .unwrap();
    let set = model.create_set(fields("Mass")).unwrap();
    model.add_scores_to_set(&set, &[key('a'), key('b'), key('c'), key('d')]);
    model.sort_set(&set, ScoreSort::Title);
    assert_eq!(order(model.sets(), &set), "dcba");
}

#[test]
fn add_scores_to_set_skips_members() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("sets.json");
    let mut model = UiModel::new();
    model.set_sets_path(path.clone());
    model
        .apply_operation_event(OperationEvent::SearchRows {
            query: String::new(),
            rows: library(),
        })
        .unwrap();
    let set = model.create_set(fields("Mass")).unwrap();
    model.add_scores_to_set(&set, &[key('a')]);
    model.add_scores_to_set(
        &set,
        &[key('c'), key('a'), "z".repeat(64), key('b'), key('c')],
    );
    assert_eq!(order(model.sets(), &set), "acb");
    assert_eq!(
        order(
            &SetStore::load(&StoreFile::fs(&path).expect("store file")),
            &set
        ),
        "acb",
        "saved"
    );
    model.add_scores_to_set("nope", &[key('d')]);
}

#[test]
fn sort_items_stamps_modified_only_when_the_order_changes() {
    let mut store = SetStore::default();
    let set = store.create(fields("Mass"), 1);
    store.add_piece(&set, piece('b'), 1).unwrap();
    store.add_piece(&set, piece('a'), 1).unwrap();
    let mut stale = store.get(&set).unwrap().clone();
    stale.modified_ms = 0;
    store.put(stale);
    let by_key = |item: &notae_app_core::sets::SetItem| match &item.kind {
        ItemKind::Piece(piece) => piece.key.clone(),
        ItemKind::Note { text } => text.clone(),
    };

    assert!(store.sort_items(&set, 5, by_key));
    assert_eq!(order(&store, &set), "ab");
    assert_eq!(store.get(&set).unwrap().modified, 5);
    assert!(
        store.get(&set).unwrap().modified_ms > 0,
        "a sort syncs like a move"
    );

    assert!(!store.sort_items(&set, 9, by_key), "already in order");
    assert_eq!(store.get(&set).unwrap().modified, 5);
    assert!(!store.sort_items("nope", 9, by_key));
}

/// The names of the set cards, in the order they show.
fn card_names(model: &UiModel) -> Vec<String> {
    let prefs = model.ui_prefs();
    notae_app_core::ui::browse::set_cards(model.sets(), prefs.sets_sort, &prefs.sets_order, 40)
        .into_iter()
        .map(|card| card.name)
        .collect()
}

/// A model with the sets A, B, C and D, sorted by name.
fn four_sets(name: &str) -> (UiModel, Vec<String>) {
    let mut store = SetStore::default();
    let ids = ["A", "B", "C", "D"].map(|name| store.create(fields(name), 1));
    let dir = std::env::temp_dir().join(format!("notae-four-sets-{name}-{}", std::process::id()));
    std::fs::create_dir_all(&dir).expect("dir");
    let path = dir.join("sets.json");
    std::fs::write(&path, store.to_json()).expect("written");
    let mut model = UiModel::new();
    model.set_sets_path(path);
    let _ = std::fs::remove_dir_all(dir);
    model.set_sets_sort(SetsSort::Name).expect("saved");
    (model, ids.to_vec())
}

#[test]
fn a_moved_set_keeps_the_order_on_show_as_the_users_own() {
    let (mut model, ids) = four_sets("move");
    model.move_set(&ids[0], SetMove::To(2));
    assert_eq!(card_names(&model), ["B", "C", "A", "D"]);
    assert_eq!(model.ui_prefs().sets_sort, SetsSort::Custom);
    model.move_set(&ids[3], SetMove::By(-9));
    assert_eq!(card_names(&model), ["D", "B", "C", "A"]);
    // Nowhere to go: nothing changes, and a sort chosen meanwhile stays.
    model.set_sets_sort(SetsSort::Name).expect("saved");
    model.move_set(&ids[0], SetMove::By(-1));
    model.move_set("gone", SetMove::To(0));
    assert_eq!(model.ui_prefs().sets_sort, SetsSort::Name);
}

#[test]
fn a_set_the_order_does_not_know_comes_first() {
    let (model, ids) = four_sets("unknown");
    let order = [ids[2].clone(), "gone".to_owned(), ids[0].clone()];
    let names: Vec<&str> = model
        .sets()
        .sets_in(&order)
        .iter()
        .map(|set| set.name.as_str())
        .collect();
    assert_eq!(names, ["B", "D", "C", "A"]);
}

#[test]
fn archived_sets_come_last_and_are_ordered_among_themselves() {
    let (mut model, ids) = four_sets("archive");
    let edited = model.sets().get(&ids[0]).expect("set").modified;
    model.archive_set(&ids[0], true);
    model.archive_set(&ids[2], true);
    assert_eq!(card_names(&model), ["B", "D", "A", "C"]);
    let set = model.sets().get(&ids[0]).expect("set");
    assert_eq!(set.modified, edited, "archiving is not an edit");
    assert!(set.modified_ms > 0, "but it syncs");

    model.move_set(&ids[2], SetMove::To(0));
    assert_eq!(card_names(&model), ["B", "D", "C", "A"]);
    // A move stops at its group's end.
    model.move_set(&ids[1], SetMove::To(3));
    assert_eq!(card_names(&model), ["D", "B", "C", "A"]);

    model.archive_set(&ids[2], false);
    assert_eq!(card_names(&model)[3], "A");
}

#[test]
fn the_archive_flag_is_written_only_when_set() {
    let mut store = SetStore::default();
    let id = store.create(fields("Advent"), 1);
    assert!(!store.to_json().contains("archived"));
    assert!(store.archive(&id, true));
    assert!(!store.archive(&id, true));
    let text = store.to_json();
    assert!(SetStore::from_json(&text).get(&id).expect("set").archived);
}
