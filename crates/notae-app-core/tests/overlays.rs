//! Drawings on set pieces: one file per set item in Notae's private storage.

use std::path::Path;
use std::sync::Arc;

use notae_app_core::data_files::FsDataFiles;
use notae_app_core::overlays::{Overlay, OverlayStore, PageOverlay, Stroke, TextBox, Tool};

fn store(root: &Path) -> OverlayStore {
    OverlayStore::new(Arc::new(
        FsDataFiles::new(root.to_path_buf()).expect("data files"),
    ))
}

fn drawing(content_key: &str) -> Overlay {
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
            texts: vec![TextBox {
                x: 0.5,
                y: 0.5,
                text: "p".to_owned(),
                size: 0.025,
            }],
        }],
        modified: 0,
    }
}

#[test]
fn overlay_round_trips_through_its_file() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    store.put("set1", "item1", &drawing("aa")).expect("saved");
    let file = dir.path().join("overlays").join("set1").join("item1.json");
    let text = std::fs::read_to_string(&file).expect("file");
    assert!(text.contains("\"schema_version\":1"), "{text}");
    assert_eq!(store.get("set1", "item1"), Some(drawing("aa")));
    assert!(store.has("set1", "item1"));
    assert_eq!(
        store.all_for("set1"),
        vec![("item1".to_owned(), drawing("aa"))]
    );
}

#[test]
fn an_empty_overlay_deletes_the_file() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    store.put("set1", "item1", &drawing("aa")).expect("saved");
    let empty = Overlay {
        content_key: "aa".to_owned(),
        pages: vec![PageOverlay {
            page: 0,
            strokes: Vec::new(),
            texts: Vec::new(),
        }],
        modified: 0,
    };
    store.put("set1", "item1", &empty).expect("removed");
    assert!(!dir.path().join("overlays/set1/item1.json").exists());
    assert!(!store.has("set1", "item1"));
}

#[test]
fn removing_an_item_or_a_set_deletes_its_files() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    store.put("set1", "item1", &drawing("aa")).expect("saved");
    store.put("set1", "item2", &drawing("bb")).expect("saved");
    store.remove_item("set1", "item1");
    assert_eq!(store.get("set1", "item1"), None);
    assert!(store.has("set1", "item2"));
    store.remove_set("set1");
    assert!(!dir.path().join("overlays/set1").exists());
}

#[test]
fn a_damaged_overlay_file_reads_as_none() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    std::fs::create_dir_all(dir.path().join("overlays/set1")).expect("dir");
    std::fs::write(dir.path().join("overlays/set1/item1.json"), "{not json").expect("write");
    assert_eq!(store.get("set1", "item1"), None);
}

#[test]
fn ids_cannot_reach_outside_the_overlay_folder() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    assert!(store.put("..", "x", &drawing("aa")).is_err());
    assert!(store.put("set1", "../x", &drawing("aa")).is_err());
    let outside = dir.path().join("keep.json");
    std::fs::write(&outside, "{}").expect("write");
    store.remove_set("..");
    store.remove_item("overlays/..", "keep");
    assert!(outside.exists(), "removal never leaves the folder");
    assert!(dir.path().exists());
}

#[test]
fn old_file_reads_times_as_zero() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    std::fs::create_dir_all(dir.path().join("overlays/set1")).expect("dir");
    std::fs::write(
        dir.path().join("overlays/set1/item1.json"),
        r#"{"schema_version":1,"content_key":"aa","pages":[{"page":0,"strokes":[],"texts":[{"x":0.5,"y":0.5,"text":"p","size":0.025}]}]}"#,
    )
    .expect("write");
    assert_eq!(
        store.get("set1", "item1").map(|overlay| overlay.modified),
        Some(0)
    );
}

#[test]
fn overlay_put_keeps_modified() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    let overlay = Overlay {
        modified: 1_700_000_000_123,
        ..drawing("aa")
    };
    store.put("set1", "item1", &overlay).expect("saved");
    assert_eq!(store.get("set1", "item1"), Some(overlay));
}

fn content_key(c: char) -> String {
    c.to_string().repeat(64)
}

#[test]
fn score_overlay_round_trip() {
    use notae_app_core::overlays::ScoreOverlay;
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    let key = content_key('a');
    store
        .put_score(&key, "Ave.pdf", &drawing(&key))
        .expect("saved");
    let file = dir
        .path()
        .join("score-overlays")
        .join(format!("{key}.json"));
    let text = std::fs::read_to_string(&file).expect("file");
    assert!(text.contains("\"schema_version\":1"), "{text}");
    assert!(text.contains("\"path\":\"Ave.pdf\""), "{text}");
    assert_eq!(store.get_score(&key), Some(drawing(&key)));
    assert_eq!(
        store.all_scores(),
        vec![ScoreOverlay {
            key: key.clone(),
            path: "Ave.pdf".to_owned(),
            overlay: drawing(&key),
        }]
    );
    assert_eq!(
        store.get("set1", "item1"),
        None,
        "a score mark is not an item's"
    );

    let other = content_key('b');
    store.relink_score(&key, &other);
    assert_eq!(store.get_score(&key), None);
    assert_eq!(
        store.get_score(&other),
        Some(drawing(&key)),
        "the marks keep the content key they were drawn on"
    );
    store.remove_score(&other);
    assert!(store.all_scores().is_empty());
}

#[test]
fn empty_score_overlay_deletes_file() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    let key = content_key('a');
    store
        .put_score(&key, "Ave.pdf", &drawing(&key))
        .expect("saved");
    let empty = Overlay {
        pages: Vec::new(),
        ..drawing(&key)
    };
    store.put_score(&key, "Ave.pdf", &empty).expect("removed");
    assert!(
        !dir.path()
            .join(format!("score-overlays/{key}.json"))
            .exists()
    );
    assert_eq!(store.get_score(&key), None);
}

#[test]
fn unsafe_key_is_refused() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    assert!(store.put_score("../x", "x.pdf", &drawing("aa")).is_err());
    assert!(store.put_score("a/b", "x.pdf", &drawing("aa")).is_err());
    assert!(store.put_score("..", "x.pdf", &drawing("aa")).is_err());
    let outside = dir.path().join("keep.json");
    std::fs::write(&outside, "{}").expect("write");
    store.remove_score("../keep");
    store.relink_score("../keep", &content_key('a'));
    assert!(outside.exists(), "removal never leaves the folder");
    assert_eq!(store.get_score("../keep"), None);
}

#[test]
fn old_set_only_overlays_still_load() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    std::fs::create_dir_all(dir.path().join("overlays/set1")).expect("dir");
    std::fs::write(
        dir.path().join("overlays/set1/item1.json"),
        r#"{"schema_version":1,"content_key":"aa","pages":[{"page":0,"strokes":[],"texts":[{"x":0.5,"y":0.5,"text":"p","size":0.025}]}],"modified":5}"#,
    )
    .expect("write");
    assert_eq!(store.get("set1", "item1").map(|o| o.modified), Some(5));
    assert!(
        store.all_scores().is_empty(),
        "an item's marks stay the item's"
    );
}
