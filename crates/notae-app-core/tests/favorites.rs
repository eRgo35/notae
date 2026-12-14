//! Favorite scores: loading, saving and repairing the favorites file.

use notae_app_core::data_files::{DataFiles, SqliteDataFiles};
use notae_app_core::favorites::{Favorites, PieceRef};
use notae_app_core::store_file::StoreFile;

fn key(c: char) -> String {
    c.to_string().repeat(64)
}

fn piece(c: char, path: &str) -> PieceRef {
    PieceRef {
        key: key(c),
        path: path.to_owned(),
    }
}

#[test]
fn toggle_adds_newest_first() {
    let mut favorites = Favorites::default();
    assert!(favorites.toggle(piece('a', "a.pdf"), 1));
    assert!(favorites.toggle(piece('b', "b.pdf"), 1));
    assert_eq!(
        favorites.items(),
        [piece('b', "b.pdf"), piece('a', "a.pdf")]
    );
    assert!(favorites.contains(&key('a')));
}

#[test]
fn toggle_twice_removes() {
    let mut favorites = Favorites::default();
    assert!(favorites.toggle(piece('a', "a.pdf"), 1));
    assert!(!favorites.toggle(piece('a', "a.pdf"), 1));
    assert!(favorites.items().is_empty());
    assert!(!favorites.contains(&key('a')));
}

#[test]
fn json_round_trip() {
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "Psalmy/005.pdf"), 1);
    favorites.toggle(piece('b', "b.pdf"), 1);
    let json = favorites.to_json();
    assert!(json.contains("\"schema_version\":1"));
    assert_eq!(Favorites::from_json(&json), favorites);
}

#[test]
fn invalid_keys_and_repeats_are_dropped_on_load() {
    let json = format!(
        r#"{{"schema_version":1,"items":[
            {{"key":"{a}","path":"a.pdf"}},
            {{"key":"short","path":"x.pdf"}},
            {{"key":"{upper}","path":"y.pdf"}},
            {{"key":"{a}","path":"again.pdf"}},
            {{"key":"{b}","path":"b.pdf"}}]}}"#,
        a = key('a'),
        b = key('b'),
        upper = "A".repeat(64),
    );
    let favorites = Favorites::from_json(&json);
    assert_eq!(
        favorites.items(),
        [piece('a', "a.pdf"), piece('b', "b.pdf")]
    );
}

#[test]
fn corrupt_json_loads_empty() {
    assert!(Favorites::from_json("not json {").items().is_empty());
    assert!(Favorites::from_json("").items().is_empty());
}

#[test]
fn future_schema_version_loads_empty() {
    let json = format!(
        r#"{{"schema_version":2,"items":[{{"key":"{}","path":"a.pdf"}}]}}"#,
        key('a')
    );
    assert!(Favorites::from_json(&json).items().is_empty());
}

#[test]
fn save_writes_through_tmp_and_leaves_no_tmp() {
    let dir = tempfile::tempdir().unwrap();
    let path = dir.path().join("favorites.json");
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "a.pdf"), 1);
    favorites
        .save(&StoreFile::fs(&path).expect("store file"))
        .unwrap();
    assert_eq!(
        Favorites::load(&StoreFile::fs(&path).expect("store file")),
        favorites
    );
    let names: Vec<_> = std::fs::read_dir(dir.path())
        .unwrap()
        .map(|entry| entry.unwrap().file_name())
        .collect();
    assert_eq!(names, ["favorites.json"]);
    assert!(
        Favorites::load(&StoreFile::fs(&dir.path().join("missing.json")).expect("store file"))
            .items()
            .is_empty()
    );
}

#[test]
fn merge_keeps_order_and_adds_missing_at_end() {
    let mut mine = Favorites::default();
    mine.toggle(piece('a', "a.pdf"), 1);
    mine.toggle(piece('b', "b.pdf"), 1);
    let mut theirs = Favorites::default();
    theirs.toggle(piece('c', "c.pdf"), 1);
    theirs.toggle(piece('a', "other.pdf"), 1);
    mine.merge(&theirs);
    assert_eq!(
        mine.items(),
        [
            piece('b', "b.pdf"),
            piece('a', "a.pdf"),
            piece('c', "c.pdf")
        ]
    );
}

#[test]
fn relink_by_path_when_key_changes() {
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "a.pdf"), 1);
    let library = [(key('b'), "a.pdf".to_owned())];
    assert!(favorites.relink(&library));
    assert_eq!(favorites.items(), [piece('b', "a.pdf")]);
    assert!(!favorites.relink(&library));
}

#[test]
fn relink_leaves_missing_entries_in_place() {
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "a.pdf"), 1);
    favorites.toggle(piece('c', "c.pdf"), 1);
    let library = [(key('c'), "c.pdf".to_owned())];
    assert!(!favorites.relink(&library));
    assert_eq!(
        favorites.items(),
        [piece('c', "c.pdf"), piece('a', "a.pdf")]
    );
}

#[test]
fn relink_dedupes_keys() {
    // Two stale favorites at one path both take that path's new key.
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "x.pdf"), 1);
    favorites.toggle(piece('b', "x.pdf"), 1);
    let library = [(key('d'), "x.pdf".to_owned())];
    assert!(favorites.relink(&library));
    assert_eq!(favorites.items(), [piece('d', "x.pdf")]);

    // A stale favorite whose path belongs to a favorite still in the library.
    let mut favorites = Favorites::default();
    favorites.toggle(piece('e', "y.pdf"), 1);
    favorites.toggle(piece('a', "y.pdf"), 1);
    favorites.toggle(piece('c', "c.pdf"), 1);
    let library = [
        (key('e'), "y.pdf".to_owned()),
        (key('c'), "c.pdf".to_owned()),
    ];
    assert!(favorites.relink(&library));
    assert_eq!(
        favorites.items(),
        [piece('c', "c.pdf"), piece('e', "y.pdf")]
    );
    assert!(!favorites.relink(&library));
}

#[test]
fn a_damaged_store_in_sqlite_is_kept_as_corrupt_before_it_is_replaced() {
    let dir = tempfile::tempdir().unwrap();
    let database = dir.path().join("data.sqlite");
    let files: std::sync::Arc<dyn DataFiles> =
        std::sync::Arc::new(SqliteDataFiles::open(database.to_str().unwrap()).unwrap());
    files.write("favorites.json", b"{not json").unwrap();
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "a.pdf"), 1);
    let file = StoreFile::new(files.clone(), "favorites.json");
    favorites.save(&file).unwrap();
    assert_eq!(
        files.read("favorites.json.corrupt").unwrap().as_deref(),
        Some(b"{not json".as_slice())
    );
    assert_eq!(Favorites::load(&file), favorites);
}

#[test]
fn old_file_reads_times_as_zero() {
    let json = format!(
        r#"{{"schema_version":1,"items":[{{"key":"{}","path":"a.pdf"}}]}}"#,
        key('a')
    );
    let favorites = Favorites::from_json(&json);
    assert_eq!(favorites.items(), [piece('a', "a.pdf")]);
    assert_eq!(favorites.starred(&key('a')), Some(0));
    assert_eq!(favorites.starred(&key('b')), None);
}

#[test]
fn toggle_stamps_starred() {
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "a.pdf"), 1_700_000_000_123);
    favorites.toggle(piece('b', "b.pdf"), 1_700_000_000_456);
    assert_eq!(favorites.starred(&key('a')), Some(1_700_000_000_123));
    let json = favorites.to_json();
    assert!(json.contains("\"starred\":1700000000456"), "{json}");
    let reloaded = Favorites::from_json(&json);
    assert_eq!(reloaded, favorites);
    assert_eq!(reloaded.starred(&key('b')), Some(1_700_000_000_456));

    favorites.toggle(piece('a', "a.pdf"), 1_700_000_000_789);
    assert_eq!(favorites.starred(&key('a')), None);
}

#[test]
fn relink_keeps_the_starred_time() {
    let mut favorites = Favorites::default();
    favorites.toggle(piece('a', "a.pdf"), 42);
    assert!(favorites.relink(&[(key('b'), "a.pdf".to_owned())]));
    assert_eq!(favorites.starred(&key('b')), Some(42));
    assert_eq!(favorites.starred(&key('a')), None);
}
