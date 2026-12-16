//! Drawings on set pieces: one file per set item in Notae's private storage.

use std::io;
use std::path::{Path, PathBuf};
use std::sync::Arc;

use notae_app_core::data_files::{DataFiles, FsDataFiles};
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
fn an_empty_item_overlay_is_kept_as_set_only() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    store.put("set1", "item1", &drawing("aa")).expect("saved");
    let empty = Overlay {
        content_key: "aa".to_owned(),
        pages: Vec::new(),
        modified: 0,
    };
    store.put("set1", "item1", &empty).expect("kept");
    assert!(dir.path().join("overlays/set1/item1.json").exists());
    assert_eq!(
        store.get("set1", "item1"),
        Some(empty),
        "set-only with no marks"
    );
    store.remove_item("set1", "item1");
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
    store.remove_score(&other).expect("removed");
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
    assert!(store.remove_score("../keep").is_err());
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

#[test]
fn relink_score_merges_on_collision() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    let (old, new) = (content_key('a'), content_key('b'));
    let older = Overlay {
        modified: 100,
        ..drawing(&old)
    };
    let mut newer = Overlay {
        modified: 200,
        ..drawing(&new)
    };
    newer.pages[0].strokes[0].points = vec![0.9, 0.9, 0.8, 0.8];
    newer.pages[0].texts[0].text = "f".to_owned();
    newer.pages.push(PageOverlay {
        page: 1,
        strokes: Vec::new(),
        texts: vec![TextBox {
            x: 0.1,
            y: 0.1,
            text: "f".to_owned(),
            size: 0.02,
        }],
    });
    store.put_score(&old, "Ave.pdf", &older).expect("saved");
    store.put_score(&new, "Ave.pdf", &newer).expect("saved");
    assert!(store.relink_score(&old, &new));
    let merged = store.get_score(&new).expect("merged");
    assert_eq!(merged.content_key, new, "the target keeps its content key");
    assert_eq!(merged.modified, 200, "the later time");
    assert_eq!(merged.pages.len(), 2);
    assert_eq!(
        merged.pages[0].strokes,
        vec![
            newer.pages[0].strokes[0].clone(),
            older.pages[0].strokes[0].clone()
        ]
    );
    assert_eq!(merged.pages[0].texts.len(), 2);
    assert_eq!(merged.pages[1], newer.pages[1]);
    assert_eq!(store.get_score(&old), None);
    assert!(!store.relink_score(&old, &new), "nothing left to move");
}

#[test]
fn relink_score_twice_does_not_duplicate_marks() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = store(dir.path());
    let (old, new) = (content_key('a'), content_key('b'));
    // Another device relinked first: the target already holds the same marks.
    store
        .put_score(&old, "Ave.pdf", &drawing(&old))
        .expect("saved");
    store
        .put_score(&new, "Ave.pdf", &drawing(&new))
        .expect("saved");
    assert!(store.relink_score(&old, &new));
    let once = store.get_score(&new).expect("merged");
    assert_eq!(once.pages[0].strokes.len(), 1, "no duplicate stroke");
    assert_eq!(once.pages[0].texts.len(), 1, "no duplicate text");

    // The old file comes back (a failed remove, or sync): a second relink changes nothing.
    store
        .put_score(&old, "Ave.pdf", &drawing(&old))
        .expect("saved");
    assert!(store.relink_score(&old, &new));
    assert_eq!(store.get_score(&new), Some(once));
}

/// Data files whose `remove` always fails.
#[derive(Debug)]
struct NoRemove(FsDataFiles);

impl DataFiles for NoRemove {
    fn read(&self, name: &str) -> io::Result<Option<Vec<u8>>> {
        self.0.read(name)
    }
    fn write(&self, name: &str, bytes: &[u8]) -> io::Result<()> {
        self.0.write(name, bytes)
    }
    fn exists(&self, name: &str) -> io::Result<bool> {
        self.0.exists(name)
    }
    fn remove(&self, _name: &str) -> io::Result<()> {
        Err(io::Error::other("read-only"))
    }
    fn remove_all(&self, prefix: &str) -> io::Result<()> {
        self.0.remove_all(prefix)
    }
    fn list(&self, prefix: &str) -> io::Result<Vec<String>> {
        self.0.list(prefix)
    }
    fn locator(&self, name: &str) -> String {
        self.0.locator(name)
    }
    fn path(&self, name: &str) -> Option<PathBuf> {
        self.0.path(name)
    }
}

#[test]
fn relink_score_with_a_failed_remove_is_not_a_move() {
    let dir = tempfile::tempdir().expect("temporary directory");
    let store = OverlayStore::new(Arc::new(NoRemove(
        FsDataFiles::new(dir.path().to_path_buf()).expect("data files"),
    )));
    let (old, new) = (content_key('a'), content_key('b'));
    store
        .put_score(&old, "Ave.pdf", &drawing(&old))
        .expect("saved");
    assert!(store.remove_score(&old).is_err());
    assert!(
        !store.relink_score(&old, &new),
        "the old marks are still there, so no tombstone"
    );
    assert!(!store.relink_score(&old, &new), "a retry stays false");
    let target = store.get_score(&new).expect("copied");
    assert_eq!(target.pages[0].strokes.len(), 1, "a retry does not double");
}
