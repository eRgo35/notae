//! The first-page thumbnail cache and the rescan pass that fills it.

use std::collections::HashSet;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

use notae_app_core::data_files::{FsDataFiles, SqliteDataFiles};
use notae_app_core::operations::events::OperationEvent;
use notae_app_core::operations::rescan::OperationController;
use notae_app_core::pdf_pages::PdfError;
use notae_app_core::storage::LibraryCatalog;
use notae_app_core::thumbnails::ThumbnailCache;
use notae_domain::{PdfFingerprint, RelativePdfPath, Sha256Digest};
use notae_index::{CatalogError, IndexStore, PdfCatalog, PdfFile};

const KEY: &str = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

fn cache() -> (tempfile::TempDir, ThumbnailCache) {
    let dir = tempfile::tempdir().expect("temp dir");
    let files = FsDataFiles::new(dir.path().to_path_buf()).expect("data files");
    (dir, ThumbnailCache::new(Arc::new(files)))
}

#[test]
fn only_content_keys_have_a_thumbnail() {
    let (_dir, cache) = cache();
    cache.store(KEY, b"png").expect("stored");
    assert!(cache.locator(KEY).is_some());
    assert!(cache.store("../escape", b"png").is_err());
    assert!(cache.locator("../escape").is_none());
    assert_eq!(cache.ensure("../escape", |_| Ok(true)), Ok(None));
}

#[test]
fn without_a_file_path_ensure_does_not_render_and_store_fills_in() {
    let dir = tempfile::tempdir().expect("temp dir");
    let database = dir.path().join("data.sqlite");
    let files = SqliteDataFiles::open(database.to_str().expect("utf-8")).expect("open");
    let cache = ThumbnailCache::new(Arc::new(files));
    assert_eq!(cache.ensure(KEY, |_| panic!("must not render")), Ok(None));
    assert_eq!(cache.locator(KEY), None);
    cache.store(KEY, b"png").expect("stored");
    assert_eq!(cache.locator(KEY), Some(format!("thumbnails/{KEY}.png")));
    assert!(cache.rendered_keys().contains(KEY));
}

#[test]
fn on_files_ensure_renders_to_a_path_as_before() {
    let (dir, cache) = cache();
    let locator = cache
        .ensure(KEY, |out: &Path| {
            std::fs::write(out, b"png").unwrap();
            Ok(true)
        })
        .expect("render")
        .expect("a locator");
    assert!(Path::new(&locator).is_absolute());
    assert!(locator.ends_with(&format!("{KEY}.png")));
    assert_eq!(
        Path::new(&locator),
        dir.path().join("thumbnails").join(format!("{KEY}.png"))
    );
}

#[test]
fn ensure_renders_once_and_reuses_the_file() {
    let (_dir, cache) = cache();
    let first = cache
        .ensure(KEY, |out: &Path| {
            std::fs::write(out, b"png").unwrap();
            Ok(true)
        })
        .expect("render");
    assert!(
        first
            .as_deref()
            .is_some_and(|path| Path::new(path).is_file())
    );
    let second = cache
        .ensure(KEY, |_out: &Path| panic!("must not render twice"))
        .expect("reuse");
    assert_eq!(first, second);
}

#[test]
fn failed_render_leaves_no_partial_file() {
    let (dir, cache) = cache();
    let result = cache.ensure(KEY, |out: &Path| {
        std::fs::write(out, b"half").unwrap();
        Err(PdfError::Platform("boom".to_owned()))
    });
    assert!(result.is_err());
    assert!(cache.locator(KEY).is_none());
    assert_eq!(
        std::fs::read_dir(dir.path().join("thumbnails"))
            .unwrap()
            .count(),
        0
    );
}

#[test]
fn declined_render_is_not_cached() {
    let (_dir, cache) = cache();
    assert_eq!(
        cache
            .ensure(KEY, |_out: &Path| Ok(false))
            .expect("declined"),
        None
    );
    assert!(cache.locator(KEY).is_none());
}

#[test]
fn prune_removes_thumbnails_of_deleted_scores() {
    let (_dir, cache) = cache();
    let other = "b".repeat(64);
    for key in [KEY, other.as_str()] {
        cache
            .ensure(key, |out: &Path| {
                std::fs::write(out, b"png").unwrap();
                Ok(true)
            })
            .unwrap();
    }
    let keep: HashSet<String> = [KEY.to_owned()].into();
    assert_eq!(cache.prune(&keep).expect("prune"), 1);
    assert!(cache.locator(KEY).is_some());
    assert!(cache.locator(&other).is_none());
}

#[test]
fn prune_removes_leftover_tmp_files() {
    let (dir, cache) = cache();
    std::fs::create_dir_all(dir.path().join("thumbnails")).unwrap();
    let stray = dir.path().join("thumbnails").join(format!("{KEY}.tmp"));
    std::fs::write(&stray, b"half").unwrap();
    cache.prune(&HashSet::new()).expect("prune");
    assert!(!stray.exists());
}

#[test]
fn rendered_keys_lists_finished_thumbnails_only() {
    let (root, cache) = cache();
    cache.store(KEY, b"png").expect("stored");
    let dir = root.path().join("thumbnails");
    let path = dir.join(format!("{KEY}.png"));
    assert!(path.is_file());
    std::fs::write(dir.join(format!("{}.png.part", "b".repeat(64))), b"half").unwrap();
    std::fs::write(dir.join("notes.png"), b"png").unwrap();
    std::fs::create_dir(dir.join(format!("{}.png", "c".repeat(64)))).unwrap();

    let keys: HashSet<String> = [KEY.to_owned()].into();
    assert_eq!(cache.rendered_keys(), keys);
}

struct ThumbnailCatalog {
    file: PdfFile,
}

impl PdfCatalog for ThumbnailCatalog {
    fn enumerate(&self) -> Result<Vec<PdfFile>, CatalogError> {
        Ok(vec![self.file.clone()])
    }
}

impl LibraryCatalog for ThumbnailCatalog {
    fn render_thumbnail(&self, _path: &RelativePdfPath, out: &Path) -> Result<bool, PdfError> {
        std::fs::write(out, b"png").expect("write thumbnail");
        Ok(true)
    }
}

#[test]
fn rescan_writes_a_thumbnail_for_each_indexed_score() {
    let (_dir, cache) = cache();
    let digest = Sha256Digest::from_bytes([0xaa; 32]);
    let file = PdfFile::new(
        RelativePdfPath::new("0012 - Clair de lune.pdf").expect("path"),
        PdfFingerprint::new(digest, 1_024, None),
        "0012 - Clair de lune.pdf".to_owned(),
    );
    let controller = OperationController::with_thumbnails(
        IndexStore::open(":memory:").expect("index"),
        Box::new(ThumbnailCatalog { file }),
        cache.clone(),
    )
    .expect("start test worker");
    controller.start_rescan().expect("rescan");
    loop {
        match controller
            .recv_event_timeout(Duration::from_secs(5))
            .expect("event")
        {
            OperationEvent::Completed { .. } => break,
            OperationEvent::Failed { failure } => panic!("{failure:?}"),
            _ => {}
        }
    }
    assert!(cache.locator(&digest.to_string()).is_some());
}
