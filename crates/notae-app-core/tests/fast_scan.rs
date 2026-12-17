//! The fast scan: unchanged files are not read again, and the PC sidecar stands in for reading.
#![allow(clippy::disallowed_methods, reason = "tests read the native clock")]

#[path = "support/fake_platform.rs"]
mod fake_platform;

use std::collections::HashMap;
use std::path::Path;
use std::sync::Arc;
use std::time::Duration;

use fake_platform::{FakePlatform, Listed, readable, sha256_hex};
use notae_app_core::data_files::FsDataFiles;
use notae_app_core::operations::events::{OperationEvent, RescanSummary};
use notae_app_core::operations::rescan::OperationController;
use notae_app_core::platform::{PlatformCatalog, PlatformError};
use notae_app_core::text::Failure;
use notae_app_core::thumbnails::ThumbnailCache;
use notae_app_core::ui::metadata_editor::EditableMetadata;
use notae_domain::{
    IndexStatus, IndexedNote, MetadataField, Notation, PageSets, RelativePdfPath, SIDECAR_FILE,
    SIDECAR_VERSION, SidecarEntry, SidecarFile,
};
use notae_index::IndexStore;

const HANDLE: &str = "content://tree/library";

const ALPHA: &[u8] = b"%PDF-1.4\nalpha";
const BETA: &[u8] = b"%PDF-1.4\nbeta!";
const GAMMA: &[u8] = b"%PDF-1.4\ngamma";

/// A test library: the fake platform, the worker over it, and where its state lives.
struct Library {
    platform: Arc<FakePlatform>,
    controller: Option<OperationController>,
    database: std::path::PathBuf,
    thumbnails: std::path::PathBuf,
    _directory: tempfile::TempDir,
}

impl Library {
    fn new() -> Self {
        let directory = tempfile::tempdir().expect("temporary directory");
        let database = directory.path().join("index.sqlite");
        let thumbnails = directory.path().join("thumbnails");
        let platform = Arc::new(FakePlatform::default());
        platform.set_thumbnail(Ok(true));
        let controller = start(&platform, &database, &thumbnails);
        Self {
            platform,
            controller: Some(controller),
            database,
            thumbnails,
            _directory: directory,
        }
    }

    /// Stops the worker, lets `edit` change its index, and starts a new worker over it.
    fn restart(&mut self, edit: impl FnOnce(&IndexStore)) {
        drop(self.controller.take());
        edit(&IndexStore::open(&self.database).expect("reopen index"));
        self.controller = Some(start(&self.platform, &self.database, &self.thumbnails));
    }

    fn controller(&self) -> &OperationController {
        self.controller.as_ref().expect("worker is running")
    }

    /// Runs one scan; returns its summary and the platform calls it made.
    fn scan(&self) -> (RescanSummary, Vec<String>) {
        match self.scan_outcome() {
            (OperationEvent::Completed { summary, .. }, calls) => (summary, calls),
            (other, _) => panic!("rescan did not complete: {other:?}"),
        }
    }

    /// Runs one scan; returns its last event and the platform calls it made.
    fn scan_outcome(&self) -> (OperationEvent, Vec<String>) {
        let before = self.platform.calls().len();
        self.controller().start_rescan().expect("start rescan");
        (self.last_event(), self.platform.calls()[before..].to_vec())
    }

    /// Waits for the running scan's last event.
    fn last_event(&self) -> OperationEvent {
        loop {
            match self.controller().recv_event_timeout(Duration::from_secs(5)) {
                Some(
                    last @ (OperationEvent::Completed { .. }
                    | OperationEvent::Failed { .. }
                    | OperationEvent::Canceled),
                ) => return last,
                Some(_) => {}
                None => panic!("rescan did not finish"),
            }
        }
    }

    fn save_metadata(&self, metadata: EditableMetadata) {
        self.controller()
            .save_metadata(metadata)
            .expect("send metadata");
        loop {
            match self.controller().recv_event_timeout(Duration::from_secs(5)) {
                Some(OperationEvent::MetadataSaved { .. }) => return,
                Some(OperationEvent::MetadataFailed { failure }) => {
                    panic!("metadata save failed: {failure:?}")
                }
                Some(_) => {}
                None => panic!("metadata save did not finish"),
            }
        }
    }

    /// Stops the worker and opens its index.
    fn into_store(mut self) -> (IndexStore, Self) {
        drop(self.controller.take());
        (
            IndexStore::open(&self.database).expect("reopen index"),
            self,
        )
    }
}

fn start(platform: &Arc<FakePlatform>, database: &Path, thumbnails: &Path) -> OperationController {
    OperationController::with_thumbnails(
        IndexStore::open(database).expect("open index"),
        Box::new(PlatformCatalog::new(
            Arc::clone(platform) as _,
            HANDLE.to_owned(),
        )),
        ThumbnailCache::new(Arc::new(
            FsDataFiles::new(thumbnails.parent().expect("data directory").to_path_buf())
                .expect("data files"),
        )),
    )
    .expect("start worker")
}

fn listed(path: &str, bytes: &[u8], millis: Option<i64>) -> Listed {
    let mut item = readable(path, bytes);
    item.entry.modified_millis = millis;
    item
}

fn three_files() -> Vec<Listed> {
    vec![
        listed("1 - Alpha.pdf", ALPHA, Some(1_700_000_000_000)),
        listed("2 - Beta.pdf", BETA, Some(1_700_000_001_000)),
        listed("3 - Gamma.pdf", GAMMA, Some(1_700_000_002_000)),
    ]
}

fn count(calls: &[String], method: &str) -> usize {
    let prefix = format!("{method} ");
    calls
        .iter()
        .filter(|call| call.starts_with(&prefix))
        .count()
}

fn sidecar_entry(path: &str, bytes: &[u8]) -> SidecarEntry {
    SidecarEntry {
        path: path.to_owned(),
        size: u64::try_from(bytes.len()).expect("fixture fits in u64"),
        sha256: sha256_hex(bytes),
        number: None,
        title: None,
        composer: None,
        tags: Vec::new(),
        text: Some(format!("sidecar text of {path}")),
        modern_from_page: None,
        chant_pages: None,
        modern_pages: None,
        notation: None,
        versions: None,
    }
}

fn sidecar(entries: Vec<SidecarEntry>) -> Vec<u8> {
    serde_json::to_vec(&SidecarFile {
        version: SIDECAR_VERSION,
        generator: "test".to_owned(),
        scores: entries,
        layout: None,
    })
    .expect("sidecar serializes")
}

fn serve(platform: &FakePlatform, files: Vec<(String, Vec<u8>)>) {
    platform.set_files(files.into_iter().collect::<HashMap<_, _>>());
}

fn note_at(store: &IndexStore, path: &str) -> IndexedNote {
    store
        .list_all()
        .expect("list notes")
        .into_iter()
        .find(|note| note.path().as_str() == path)
        .expect("note is indexed")
}

fn tags(note: &IndexedNote) -> Vec<String> {
    note.metadata().tags().iter().cloned().collect()
}

#[test]
fn first_scan_hashes_each_file_once() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));

    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "hash"), 3);
    assert_eq!(count(&calls, "text"), 3);
    assert_eq!(count(&calls, "thumbnail"), 3);
}

#[test]
fn second_scan_reads_nothing() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    library.scan();

    library.platform.set_entries(Ok(three_files()));
    let (summary, calls) = library.scan();

    assert_eq!(count(&calls, "hash"), 0);
    assert_eq!(count(&calls, "text"), 0);
    assert_eq!(count(&calls, "thumbnail"), 0);
    assert_eq!(summary, RescanSummary::default());
}

#[test]
fn changed_size_or_time_is_hashed() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    library.scan();

    library.platform.set_entries(Ok(vec![
        listed(
            "1 - Alpha.pdf",
            b"%PDF-1.4\nalpha, longer",
            Some(1_700_000_000_000),
        ),
        listed("2 - Beta.pdf", BETA, Some(1_700_000_009_000)),
        listed("3 - Gamma.pdf", GAMMA, Some(1_700_000_002_000)),
    ]));
    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "hash"), 2);
    assert!(!calls.iter().any(|call| call.contains("3 - Gamma.pdf")));
}

#[test]
fn missing_time_is_always_hashed() {
    let library = Library::new();
    let files = || vec![listed("1 - Alpha.pdf", ALPHA, None)];
    library.platform.set_entries(Ok(files()));
    let (_, first) = library.scan();
    library.platform.set_entries(Ok(files()));
    let (_, second) = library.scan();

    assert_eq!(count(&first, "hash"), 1);
    assert_eq!(count(&second, "hash"), 1);
}

#[test]
fn sidecar_match_reads_no_pdf() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    let mut alpha = sidecar_entry("1 - Alpha.pdf", ALPHA);
    alpha.number = Some(101);
    alpha.title = Some("Adeste Fideles".to_owned());
    alpha.composer = Some("Wade".to_owned());
    alpha.tags = vec!["Z katalogu".to_owned()];
    alpha.text = Some("Adeste fideles laeti triumphantes".to_owned());
    let beta = sidecar_entry("2 - Beta.pdf", BETA);
    let thumbnail = b"\x89PNG alpha thumbnail".to_vec();
    serve(
        &library.platform,
        vec![
            (SIDECAR_FILE.to_owned(), sidecar(vec![alpha, beta])),
            (
                format!(".notae/thumbnails/{}.png", sha256_hex(ALPHA)),
                thumbnail.clone(),
            ),
            (
                format!(".notae/thumbnails/{}.png", sha256_hex(BETA)),
                b"\x89PNG beta thumbnail".to_vec(),
            ),
        ],
    );

    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "hash"), 1);
    assert_eq!(count(&calls, "text"), 1);
    assert_eq!(count(&calls, "thumbnail"), 1);
    assert!(
        calls
            .iter()
            .filter(|call| call.starts_with("hash ") || call.starts_with("text "))
            .all(|call| call.ends_with("3 - Gamma.pdf"))
    );
    let (store, library) = library.into_store();
    let hits = store.search("triumphantes", 10).expect("search");
    assert_eq!(hits.len(), 1);
    assert_eq!(hits[0].note.path().as_str(), "1 - Alpha.pdf");
    let note = note_at(&store, "1 - Alpha.pdf");
    assert_eq!(note.title(), "Adeste Fideles");
    assert_eq!(note.id().map(|id| id.get()), Some(101));
    assert_eq!(note.metadata().composer_or_artist(), Some("Wade"));
    assert_eq!(tags(&note), ["Z katalogu"]);
    let cached = library
        .thumbnails
        .join(format!("{}.png", sha256_hex(ALPHA)));
    assert_eq!(std::fs::read(cached).expect("thumbnail cached"), thumbnail);
}

#[test]
fn size_mismatch_ignores_the_entry() {
    let library = Library::new();
    let bytes = b"%PDF-1.4\nxy"; // 11 bytes
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", bytes, Some(1))]));
    let mut entry = sidecar_entry("1 - Alpha.pdf", bytes);
    entry.size = 10;
    entry.title = Some("From the sidecar".to_owned());
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry]))],
    );

    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "hash"), 1);
    let (store, _library) = library.into_store();
    assert_eq!(note_at(&store, "1 - Alpha.pdf").title(), "Alpha");
}

#[test]
fn changed_entry_is_reapplied_to_an_unchanged_file() {
    let library = Library::new();
    let mut entry = sidecar_entry("1 - Alpha.pdf", ALPHA);
    entry.tags = vec!["Z katalogu".to_owned()];
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry.clone()]))],
    );
    library.scan();

    entry.tags.push("Komunia".to_owned());
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry]))],
    );
    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "hash"), 0);
    assert_eq!(count(&calls, "text"), 0);
    let (store, _library) = library.into_store();
    assert!(tags(&note_at(&store, "1 - Alpha.pdf")).contains(&"Komunia".to_owned()));
}

#[test]
fn manual_edit_survives_a_changed_entry() {
    let library = Library::new();
    let mut entry = sidecar_entry("1 - Alpha.pdf", ALPHA);
    entry.composer = Some("Bach".to_owned());
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry.clone()]))],
    );
    library.scan();
    library.save_metadata(EditableMetadata {
        note_key: sha256_hex(ALPHA),
        id: "1".to_owned(),
        title: "Alpha".to_owned(),
        composer_or_artist: "Ja".to_owned(),
        tags: Vec::new(),
    });

    entry.composer = Some("Mozart".to_owned());
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry]))],
    );
    library.scan();

    let (store, _library) = library.into_store();
    assert_eq!(
        note_at(&store, "1 - Alpha.pdf")
            .metadata()
            .composer_or_artist(),
        Some("Ja")
    );
}

#[test]
fn broken_sidecar_is_ignored_and_reported() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), b"{".to_vec())],
    );

    let (summary, calls) = library.scan();

    assert!(summary.sidecar_ignored);
    assert_eq!(summary.added, 3);
    assert_eq!(count(&calls, "hash"), 3);
}

#[test]
fn empty_sidecar_text_falls_back_to_the_text_layer() {
    let library = Library::new();
    let mut entry = sidecar_entry("1 - Alpha.pdf", ALPHA);
    entry.text = None;
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry]))],
    );

    let (summary, calls) = library.scan();

    assert!(!summary.sidecar_ignored);
    assert_eq!(count(&calls, "hash"), 0);
    assert_eq!(count(&calls, "text"), 1);
}

#[test]
fn sidecar_is_read_after_the_listing() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));

    let (_, calls) = library.scan();

    let listing = calls
        .iter()
        .position(|call| call.starts_with("enumerate "))
        .expect("listed");
    let read = calls
        .iter()
        .position(|call| *call == format!("read {HANDLE} {SIDECAR_FILE}"))
        .expect("sidecar read");
    assert!(listing < read);
}

#[test]
fn an_interrupted_note_is_finished_by_the_next_scan() {
    let mut library = Library::new();
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    library.scan();
    // A scan killed after reconciliation committed leaves the note as it was added.
    library.restart(|store| {
        let note = note_at(store, "1 - Alpha.pdf");
        store
            .reindex_note(&note.with_status(IndexStatus::Discovered))
            .expect("reset status");
    });

    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "text"), 1);
    let (store, _library) = library.into_store();
    assert_eq!(
        note_at(&store, "1 - Alpha.pdf").status(),
        IndexStatus::OcrPending
    );
}

#[test]
fn a_missing_cached_thumbnail_is_rendered_again() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    library.scan();
    std::fs::remove_file(
        library
            .thumbnails
            .join(format!("{}.png", sha256_hex(ALPHA))),
    )
    .expect("thumbnail was cached");

    library.platform.set_entries(Ok(three_files()));
    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "hash"), 0);
    assert_eq!(count(&calls, "text"), 0);
    let rendered: Vec<_> = calls
        .iter()
        .filter(|call| call.starts_with("thumbnail "))
        .collect();
    assert_eq!(rendered.len(), 1);
    assert!(rendered[0].contains("1 - Alpha.pdf"));
}

#[test]
fn an_entry_for_other_content_is_not_applied_to_an_unchanged_file() {
    let library = Library::new();
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    library.scan();

    let mut entry = sidecar_entry("1 - Alpha.pdf", ALPHA);
    entry.sha256 = sha256_hex(BETA);
    entry.title = Some("Wrong".to_owned());
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(
        &library.platform,
        vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry]))],
    );
    let (_, calls) = library.scan();

    // The file is read once, because the entry says that it changed; it did not.
    assert_eq!(count(&calls, "hash"), 1);
    assert_eq!(count(&calls, "text"), 0);
    let (store, _library) = library.into_store();
    assert_eq!(note_at(&store, "1 - Alpha.pdf").title(), "Alpha");
    let path = RelativePdfPath::new("1 - Alpha.pdf").expect("valid path");
    assert_eq!(store.sidecar_digest(&path).expect("read digest"), None);
}

/// Scans `1 - Alpha.pdf` with a sidecar entry once at `first`, then again at `second`.
fn rescan_sidecar_file(first: Option<i64>, second: Option<i64>) -> Vec<String> {
    let library = Library::new();
    library
        .platform
        .set_text(Ok(Some("pdf text layer".to_owned())));
    let mut entry = sidecar_entry("1 - Alpha.pdf", ALPHA);
    entry.text = Some("Adeste fideles laeti triumphantes".to_owned());
    let files = vec![(SIDECAR_FILE.to_owned(), sidecar(vec![entry]))];
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, first)]));
    serve(&library.platform, files.clone());
    library.scan();

    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, second)]));
    serve(&library.platform, files);
    let (_, calls) = library.scan();

    let (store, _library) = library.into_store();
    let hits = store.search("triumphantes", 10).expect("search");
    assert_eq!(hits.len(), 1, "the sidecar text is still searchable");
    calls
}

#[test]
fn sidecar_text_survives_a_changed_time() {
    let calls = rescan_sidecar_file(Some(1), Some(2));

    assert_eq!(count(&calls, "hash"), 0);
    assert_eq!(count(&calls, "text"), 0);
}

#[test]
fn sidecar_text_survives_a_provider_without_times() {
    let calls = rescan_sidecar_file(None, None);

    assert_eq!(count(&calls, "hash"), 0);
    assert_eq!(count(&calls, "text"), 0);
}

#[test]
fn a_missing_cached_thumbnail_is_copied_from_an_applied_sidecar() {
    let library = Library::new();
    let thumbnail = b"\x89PNG alpha thumbnail".to_vec();
    let files = vec![
        (
            SIDECAR_FILE.to_owned(),
            sidecar(vec![sidecar_entry("1 - Alpha.pdf", ALPHA)]),
        ),
        (
            format!(".notae/thumbnails/{}.png", sha256_hex(ALPHA)),
            thumbnail.clone(),
        ),
    ];
    let cached = library
        .thumbnails
        .join(format!("{}.png", sha256_hex(ALPHA)));
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(&library.platform, files.clone());
    library.scan();

    // A changed time, then an unchanged file: both copy the applied entry's thumbnail.
    for millis in [2, 2] {
        std::fs::remove_file(&cached).expect("thumbnail was cached");
        library
            .platform
            .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(millis))]));
        serve(&library.platform, files.clone());
        let (_, calls) = library.scan();

        assert_eq!(count(&calls, "thumbnail"), 0);
        assert_eq!(std::fs::read(&cached).expect("thumbnail cached"), thumbnail);
    }
}

#[test]
fn an_interrupted_sidecar_note_is_finished_from_its_entry() {
    let mut library = Library::new();
    let files = vec![(
        SIDECAR_FILE.to_owned(),
        sidecar(vec![sidecar_entry("1 - Alpha.pdf", ALPHA)]),
    )];
    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]));
    serve(&library.platform, files.clone());
    library.scan();
    library.restart(|store| {
        let note = note_at(store, "1 - Alpha.pdf");
        store
            .reindex_note(&note.with_status(IndexStatus::Discovered))
            .expect("reset status");
    });

    library
        .platform
        .set_entries(Ok(vec![listed("1 - Alpha.pdf", ALPHA, Some(2))]));
    serve(&library.platform, files);
    let (_, calls) = library.scan();

    assert_eq!(count(&calls, "text"), 0);
    let (store, _library) = library.into_store();
    assert_eq!(
        note_at(&store, "1 - Alpha.pdf").status(),
        IndexStatus::Ready
    );
}

#[test]
fn an_unreadable_sidecar_is_ignored_and_reported() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    library.platform.fail_read(
        SIDECAR_FILE,
        PlatformError::Unavailable {
            detail: "I/O error".to_owned(),
        },
    );

    let (summary, calls) = library.scan();

    assert!(summary.sidecar_ignored);
    assert_eq!(summary.added, 3);
    assert_eq!(count(&calls, "hash"), 3);
}

#[test]
fn a_sidecar_read_without_permission_fails_the_scan() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    library
        .platform
        .fail_read(SIDECAR_FILE, PlatformError::PermissionLost);

    let (last, _) = library.scan_outcome();

    assert!(
        matches!(
            last,
            OperationEvent::Failed {
                failure: Failure::LibraryPermissionLost
            }
        ),
        "{last:?}"
    );
}

#[test]
fn cancel_stops_hashing() {
    let library = Library::new();
    library.platform.set_entries(Ok(vec![
        listed("1 - Alpha.pdf", ALPHA, None),
        listed("2 - Beta.pdf", BETA, None),
        listed("3 - Gamma.pdf", GAMMA, None),
    ]));
    let release = library.platform.hold_hash();
    library.controller().start_rescan().expect("start rescan");
    let deadline = std::time::Instant::now() + Duration::from_secs(10);
    while count(&library.platform.calls(), "hash") == 0 {
        assert!(
            std::time::Instant::now() < deadline,
            "the scan never hashed"
        );
        std::thread::sleep(Duration::from_millis(5));
    }

    library.controller().cancel().expect("cancel");
    drop(release);
    let last = library.last_event();

    assert!(matches!(last, OperationEvent::Canceled), "{last:?}");
    assert_eq!(count(&library.platform.calls(), "hash"), 1);
}

/// `1 - Alpha.pdf` and its entry with page sets `chant` and `modern`.
fn entry_with_sets(
    chant: Option<Vec<(u32, u32)>>,
    modern: Option<Vec<(u32, u32)>>,
) -> SidecarEntry {
    SidecarEntry {
        chant_pages: chant,
        modern_pages: modern,
        notation: None,
        versions: None,
        ..sidecar_entry("1 - Alpha.pdf", ALPHA)
    }
}

fn serve_json(platform: &FakePlatform, sidecar: Vec<u8>) {
    serve(platform, vec![(SIDECAR_FILE.to_owned(), sidecar)]);
}

/// A sidecar over `entries` with `layout` as it stands in the file.
fn sidecar_with_layout(entries: Vec<SidecarEntry>, layout: serde_json::Value) -> Vec<u8> {
    serde_json::to_vec(&SidecarFile {
        version: SIDECAR_VERSION,
        generator: "test".to_owned(),
        scores: entries,
        layout: Some(layout),
    })
    .expect("sidecar serializes")
}

fn alpha_only() -> Vec<Listed> {
    vec![listed("1 - Alpha.pdf", ALPHA, Some(1))]
}

fn stored_sets(library: Library) -> Option<PageSets> {
    let (store, _library) = library.into_store();
    let note = note_at(&store, "1 - Alpha.pdf");
    store
        .page_sets(&note.fingerprint().sha256())
        .expect("read page sets")
}

#[test]
fn an_invalid_layout_counts_as_one_problem() {
    for layout in [
        serde_json::json!({"scrollbar_step": 0, "sections": [{"from": 9, "to": 1, "name": "A"}]}),
        serde_json::json!("not a layout"),
    ] {
        let library = Library::new();
        library.platform.set_entries(Ok(alpha_only()));
        let mut entry = sidecar_entry("1 - Alpha.pdf", ALPHA);
        entry.title = Some("Adeste Fideles".to_owned());
        serve_json(&library.platform, sidecar_with_layout(vec![entry], layout));

        let (summary, _) = library.scan();

        assert_eq!(summary.package_problems, 1);
        assert!(!summary.sidecar_ignored);
        let (store, _library) = library.into_store();
        assert_eq!(store.library_layout().expect("read layout"), None);
        assert_eq!(note_at(&store, "1 - Alpha.pdf").title(), "Adeste Fideles");
    }
}

#[test]
fn an_invalid_page_set_counts_as_one_problem_for_its_score() {
    for (chant, modern) in [
        (Some(vec![(0, 2)]), Some(vec![(4, 3)])),
        (Some(vec![(1, 2)]), None),
    ] {
        let library = Library::new();
        library.platform.set_entries(Ok(alpha_only()));
        let mut entry = entry_with_sets(chant, modern);
        entry.title = Some("Adeste Fideles".to_owned());
        serve_json(&library.platform, sidecar(vec![entry]));

        let (summary, _) = library.scan();
        assert_eq!(summary.package_problems, 1);
        library.platform.set_entries(Ok(alpha_only()));
        let (again, _) = library.scan();
        assert_eq!(again.package_problems, 1, "still there on the next scan");

        let (store, _library) = library.into_store();
        let note = note_at(&store, "1 - Alpha.pdf");
        assert_eq!(note.title(), "Adeste Fideles");
        let stored = store.page_sets(&note.fingerprint().sha256());
        assert_eq!(stored.expect("read page sets"), None);
    }
}

#[test]
fn entries_that_do_not_match_their_files_count_as_problems() {
    let library = Library::new();
    library.platform.set_entries(Ok(three_files()));
    let (summary, _) = library.scan();
    assert_eq!(summary.package_problems, 0, "no sidecar, no problems");

    let mut resized = sidecar_entry("2 - Beta.pdf", BETA);
    resized.size += 1;
    let mut rehashed = sidecar_entry("3 - Gamma.pdf", GAMMA);
    rehashed.sha256 = sha256_hex(ALPHA);
    serve_json(
        &library.platform,
        sidecar(vec![
            sidecar_entry("1 - Alpha.pdf", ALPHA),
            resized,
            rehashed,
            sidecar_entry("4 - Gone.pdf", b"gone"),
        ]),
    );
    library.platform.set_entries(Ok(three_files()));
    let (summary, _) = library.scan();

    assert_eq!(summary.package_problems, 3);
}

#[test]
fn a_rescan_without_changes_keeps_the_layout_and_the_page_sets() {
    let library = Library::new();
    let layout = serde_json::json!({"sections": [{"from": 1, "to": 9, "name": "Advent"}]});
    let entry = entry_with_sets(Some(vec![(1, 2)]), Some(vec![(3, 4)]));
    serve_json(&library.platform, sidecar_with_layout(vec![entry], layout));
    library.platform.set_entries(Ok(alpha_only()));
    library.scan();
    library.platform.set_entries(Ok(alpha_only()));
    let (summary, _) = library.scan();
    assert_eq!(summary, RescanSummary::default());

    let (store, library) = library.into_store();
    let layout = store.library_layout().expect("read layout");
    assert!(layout.is_some_and(|text| text.contains("Advent")));
    drop(store);
    assert_eq!(
        stored_sets(library),
        Some(PageSets {
            chant: vec![(1, 2)],
            modern: vec![(3, 4)],
        })
    );
}

#[test]
fn page_sets_go_when_the_sidecar_drops_them() {
    let library = Library::new();
    let entry = entry_with_sets(Some(vec![(1, 2)]), Some(vec![(3, 4)]));
    serve_json(&library.platform, sidecar(vec![entry]));
    library.platform.set_entries(Ok(alpha_only()));
    library.scan();
    serve_json(
        &library.platform,
        sidecar(vec![entry_with_sets(None, None)]),
    );
    library.platform.set_entries(Ok(alpha_only()));
    library.scan();

    assert_eq!(stored_sets(library), None);
}

/// Scans with `1 - Alpha.pdf`'s entry holding each of `steps` in turn; the notation stored after each.
fn notation_after(steps: &[Option<Notation>]) -> Vec<Option<Notation>> {
    let library = Library::new();
    steps
        .iter()
        .map(|notation| {
            let entry = SidecarEntry {
                notation: notation.clone(),
                ..sidecar_entry("1 - Alpha.pdf", ALPHA)
            };
            serve_json(&library.platform, sidecar(vec![entry]));
            library.platform.set_entries(Ok(alpha_only()));
            library.scan();
            let store = IndexStore::open(&library.database).expect("open index");
            let note = note_at(&store, "1 - Alpha.pdf");
            store
                .notation(&note.fingerprint().sha256())
                .expect("read notation")
        })
        .collect()
}

fn chant_from(source: &str) -> Option<Notation> {
    Some(Notation {
        chant: Some(source.to_owned()),
        modern: None,
        widths: Vec::new(),
        bars: false,
    })
}

#[test]
fn notes_go_when_the_sidecar_drops_them() {
    let steps = [chant_from("aa"), None];
    assert_eq!(notation_after(&steps), steps);
}

/// What the index holds from the sidecar for one score: its split, page sets and notation.
type FromSidecar = (Option<u32>, Option<PageSets>, Option<Notation>);

/// Scans `1 - Alpha.pdf` with each of `sidecars` as the library's `library.json` (`None` is no
/// file) in turn; what the index holds for it after each.
fn held_after(sidecars: &[Option<Vec<u8>>]) -> Vec<FromSidecar> {
    let library = Library::new();
    sidecars
        .iter()
        .map(|bytes| {
            let files = bytes.iter().map(|b| (SIDECAR_FILE.to_owned(), b.clone()));
            serve(&library.platform, files.collect());
            library.platform.set_entries(Ok(alpha_only()));
            library.scan();
            let store = IndexStore::open(&library.database).expect("open index");
            let sha256 = note_at(&store, "1 - Alpha.pdf").fingerprint().sha256();
            (
                store.modern_from_page(&sha256).expect("read split"),
                store.page_sets(&sha256).expect("read page sets"),
                store.notation(&sha256).expect("read notation"),
            )
        })
        .collect()
}

/// A sidecar whose entry for `1 - Alpha.pdf` has a split, page sets and notation.
fn full_sidecar() -> Option<Vec<u8>> {
    let mut entry = entry_with_sets(Some(vec![(1, 2)]), Some(vec![(3, 4)]));
    entry.modern_from_page = Some(3);
    entry.notation = chant_from("aa");
    Some(sidecar(vec![entry]))
}

fn full() -> FromSidecar {
    let sets = PageSets {
        chant: vec![(1, 2)],
        modern: vec![(3, 4)],
    };
    (Some(3), Some(sets), chant_from("aa"))
}

#[test]
fn a_dropped_entry_takes_its_notation_and_comes_back_with_it() {
    let others = Some(sidecar(vec![sidecar_entry("2 - Beta.pdf", BETA)]));
    assert_eq!(
        held_after(&[full_sidecar(), others, full_sidecar()]),
        [full(), (None, None, None), full()]
    );
}

#[test]
fn a_missing_sidecar_takes_its_notation_and_comes_back_with_it() {
    assert_eq!(
        held_after(&[full_sidecar(), None, full_sidecar()]),
        [full(), (None, None, None), full()]
    );
}

#[test]
fn an_unreadable_sidecar_keeps_the_notation() {
    assert_eq!(
        held_after(&[full_sidecar(), Some(b"{".to_vec())]),
        [full(), full()]
    );
}

/// Scans `entries` with a readable `library.json` that has sections, then `then` with an unreadable
/// one; whether the sections are still stored, and shown.
fn sections_after_unreadable(entries: Vec<Listed>, then: Vec<Listed>) -> (bool, bool) {
    let library = Library::new();
    let layout = serde_json::json!({"sections": [{"from": 1, "to": 9, "name": "Advent"}]});
    serve_json(&library.platform, sidecar_with_layout(Vec::new(), layout));
    library.platform.set_entries(Ok(entries));
    library.scan();
    serve_json(&library.platform, b"{".to_vec());
    library.platform.set_entries(Ok(then));
    let controller = library.controller();
    controller.start_rescan().expect("start rescan");
    let mut shown = false;
    loop {
        match controller.recv_event_timeout(Duration::from_secs(5)) {
            Some(OperationEvent::LibraryLayout(layout)) => shown = layout.is_some(),
            Some(OperationEvent::Completed { summary, .. }) => {
                assert!(summary.sidecar_ignored);
                break;
            }
            Some(_) => {}
            None => panic!("rescan did not finish"),
        }
    }
    let store = IndexStore::open(&library.database).expect("open index");
    let stored = store.library_layout().expect("read layout").is_some();
    (stored, shown)
}

#[test]
fn an_unreadable_sidecar_keeps_the_sections() {
    assert_eq!(
        sections_after_unreadable(alpha_only(), alpha_only()),
        (true, true)
    );
}

/// Every library shares one index, so the sections stored may be those of the library before.
#[test]
fn an_unreadable_sidecar_of_another_library_keeps_no_sections() {
    let other = vec![listed("2 - Beta.pdf", BETA, Some(1))];
    assert_eq!(
        sections_after_unreadable(alpha_only(), other),
        (false, false)
    );
}

#[test]
fn an_invalid_notation_or_split_is_left_out_and_counts_as_one_problem() {
    let library = Library::new();
    let full: serde_json::Value =
        serde_json::from_slice(&full_sidecar().expect("sidecar")).expect("json");
    for (field, bad) in [
        ("notation", serde_json::json!("chant")),
        ("notation", serde_json::json!({"chant": 5})),
        ("notation", serde_json::json!({})),
        ("modern_from_page", serde_json::json!(-1)),
        ("modern_from_page", serde_json::json!("3")),
        ("modern_from_page", serde_json::json!(0)),
    ] {
        let mut value = full.clone();
        value["scores"][0][field] = bad.clone();
        value["scores"][0]["title"] = serde_json::json!("Adeste Fideles");
        serve_json(&library.platform, value.to_string().into_bytes());
        library.platform.set_entries(Ok(alpha_only()));
        let (summary, _) = library.scan();

        assert!(!summary.sidecar_ignored, "{field}: {bad}");
        assert_eq!(summary.package_problems, 1, "{field}: {bad}");
        let store = IndexStore::open(&library.database).expect("open index");
        let note = note_at(&store, "1 - Alpha.pdf");
        assert_eq!(note.title(), "Adeste Fideles");
        let sha256 = note.fingerprint().sha256();
        let split = store.modern_from_page(&sha256).expect("read split");
        let notation = store.notation(&sha256).expect("read notation");
        let expected = if field == "notation" {
            (Some(3), None)
        } else {
            (None, chant_from("aa"))
        };
        assert_eq!((split, notation), expected, "{field}: {bad}");
        assert!(store.page_sets(&sha256).expect("read page sets").is_some());
    }
}

#[test]
fn notation_drawn_again_replaces_the_old() {
    let steps = [None, chant_from("aa"), chant_from("aa"), chant_from("bb")];
    assert_eq!(notation_after(&steps), steps);
}

#[test]
fn the_layout_is_stored_with_the_rows_before_the_texts_are_read() {
    let library = Library::new();
    library.platform.set_entries(Ok(alpha_only()));
    let layout = serde_json::json!({"sections": [{"from": 1, "to": 9, "name": "Advent"}]});
    serve_json(&library.platform, sidecar_with_layout(Vec::new(), layout));
    let release = library.platform.hold_text();
    library.controller().start_rescan().expect("start rescan");
    let deadline = std::time::Instant::now() + Duration::from_secs(5);
    while count(&library.platform.calls(), "text") == 0 {
        assert!(std::time::Instant::now() < deadline, "no text was read");
        std::thread::sleep(Duration::from_millis(5));
    }

    // What a process killed here leaves behind.
    let store = IndexStore::open(&library.database).expect("open index");
    let rows = store.note_count().expect("count");
    let layout = store.library_layout().expect("read layout");
    drop(store);
    drop(release);
    library.last_event();

    assert_eq!(rows, 1);
    assert!(
        layout
            .as_deref()
            .is_some_and(|text| text.contains("Advent")),
        "{layout:?}"
    );
}

/// A score of a renumbering test: its path, its bytes and its number in `library.json`, or `None`
/// when `library.json` does not name it.
type Numbered<'a> = (&'a str, &'a [u8], Option<u32>);

/// Serves `scores` as the library, listed in the given order.
fn serve_numbers(library: &Library, scores: &[Numbered<'_>]) {
    let entries = scores.iter().filter_map(|(path, bytes, number)| {
        let mut entry = sidecar_entry(path, bytes);
        entry.number = Some((*number)?);
        entry.title = Some(format!("Title of {path}"));
        Some(entry)
    });
    serve_json(&library.platform, sidecar(entries.collect()));
    let files = scores
        .iter()
        .map(|(path, bytes, _)| listed(path, bytes, Some(1)));
    library.platform.set_entries(Ok(files.collect()));
}

fn scan_numbers(library: &Library, scores: &[Numbered<'_>]) -> (RescanSummary, Vec<String>) {
    serve_numbers(library, scores);
    library.scan()
}

/// The number the index holds for each of `scores`, in that order.
fn numbers(library: &Library, scores: &[Numbered<'_>]) -> Vec<Option<u32>> {
    let store = IndexStore::open(&library.database).expect("open index");
    scores
        .iter()
        .map(|(path, ..)| note_at(&store, path).id().map(|id| id.get()))
        .collect()
}

/// The number `library.json` gives each of `scores`.
fn given(scores: &[Numbered<'_>]) -> Vec<Option<u32>> {
    scores.iter().map(|(_, _, number)| *number).collect()
}

/// Scans each of `steps` in turn, listed forwards and then, in another library, backwards; each
/// scan must end with the numbers of `library.json` and no failure or conflict.
fn assert_numbers_apply(steps: &[&[Numbered<'_>]]) {
    for backwards in [false, true] {
        let library = Library::new();
        for step in steps {
            let mut step = step.to_vec();
            if backwards {
                step.reverse();
            }
            let (summary, _) = scan_numbers(&library, &step);
            assert_eq!(numbers(&library, &step), given(&step), "{step:?}");
            assert_eq!((summary.failures, summary.conflicts), (0, 0), "{step:?}");
            // The search index has the new numbers too.
            let store = IndexStore::open(&library.database).expect("open index");
            for (path, _, number) in &step {
                let number = number.expect("every score has an entry").to_string();
                let hits = store.search(&number, 10).expect("search");
                assert!(hits.iter().any(|hit| hit.note.path().as_str() == *path));
                assert_eq!(note_at(&store, path).status(), IndexStatus::Ready);
            }
        }
    }
}

const LOBE: &str = "08 - Lobe den Herren.pdf";
const PUER: &str = "12 - Puer natus in Bethlehem.pdf";
const GAUDETE: &str = "15 - Gaudete.pdf";

#[test]
fn a_chain_of_new_numbers_applies_on_a_first_import() {
    assert_numbers_apply(&[&[(LOBE, ALPHA, Some(12)), (PUER, BETA, Some(700))]]);
}

#[test]
fn swapped_numbers_apply_on_an_update() {
    assert_numbers_apply(&[
        &[(LOBE, ALPHA, Some(8)), (PUER, BETA, Some(12))],
        &[(LOBE, ALPHA, Some(12)), (PUER, BETA, Some(8))],
    ]);
}

#[test]
fn a_cycle_of_three_numbers_applies() {
    let cycle: &[Numbered<'_>] = &[
        (LOBE, ALPHA, Some(12)),
        (PUER, BETA, Some(15)),
        (GAUDETE, GAMMA, Some(8)),
    ];
    assert_numbers_apply(&[cycle]);
    assert_numbers_apply(&[
        &[
            (LOBE, ALPHA, Some(8)),
            (PUER, BETA, Some(12)),
            (GAUDETE, GAMMA, Some(15)),
        ],
        cycle,
    ]);
}

#[test]
fn a_new_score_named_after_a_number_given_away_takes_its_own() {
    assert_numbers_apply(&[
        &[(LOBE, ALPHA, Some(12))],
        &[(LOBE, ALPHA, Some(12)), (PUER, BETA, Some(700))],
    ]);
}

#[test]
fn files_named_with_one_number_take_the_numbers_of_the_library() {
    assert_numbers_apply(&[&[(LOBE, ALPHA, Some(8)), ("08 - Other.pdf", BETA, Some(9))]]);
}

/// What a number conflict must not cost the score at `path`: its title, text and thumbnail.
fn assert_rest_of_entry_applied(library: &Library, path: &str, bytes: &[u8]) {
    let store = IndexStore::open(&library.database).expect("open index");
    let note = note_at(&store, path);
    assert_eq!(note.title(), format!("Title of {path}"));
    let text = store.ocr_text(&note.fingerprint().sha256()).expect("text");
    assert_eq!(
        text.map(|text| text.text().to_owned()),
        Some(format!("sidecar text of {path}"))
    );
    let thumbnail = format!("{}.png", sha256_hex(bytes));
    assert!(library.thumbnails.join(thumbnail).exists());
}

#[test]
fn a_number_given_twice_goes_to_one_score_and_the_other_keeps_its_own() {
    for backwards in [false, true] {
        let library = Library::new();
        let mut twice = vec![(LOBE, ALPHA, Some(5)), (PUER, BETA, Some(5))];
        let mut kept = vec![Some(5), Some(12)];
        if backwards {
            twice.reverse();
            kept.reverse();
        }
        let (summary, _) = scan_numbers(&library, &twice);
        assert_eq!(numbers(&library, &twice), kept);
        assert_eq!((summary.failures, summary.conflicts), (0, 1));
        assert_rest_of_entry_applied(&library, LOBE, ALPHA);
        assert_rest_of_entry_applied(&library, PUER, BETA);

        // Still reported on the next scan, which reads no PDF.
        let (summary, calls) = scan_numbers(&library, &twice);
        assert_eq!(numbers(&library, &twice), kept);
        assert_eq!((summary.failures, summary.conflicts), (0, 1));
        assert_eq!(count(&calls, "hash") + count(&calls, "text"), 0);

        // The waiting number applies once it is free, though its own entry did not change.
        let resolved = [(LOBE, ALPHA, Some(6)), (PUER, BETA, Some(5))];
        let (summary, _) = scan_numbers(&library, &resolved);
        assert_eq!(numbers(&library, &resolved), given(&resolved));
        assert_eq!(summary.conflicts, 0);
    }
}

#[test]
fn two_files_and_entries_with_one_number_keep_their_texts() {
    let library = Library::new();
    let other = "08 - Other.pdf";
    let scores = [(LOBE, ALPHA, Some(8)), (other, BETA, Some(8))];
    let (summary, _) = scan_numbers(&library, &scores);

    assert_eq!(numbers(&library, &scores), [Some(8), None]);
    assert_eq!((summary.failures, summary.conflicts), (0, 1));
    assert_rest_of_entry_applied(&library, LOBE, ALPHA);
    assert_rest_of_entry_applied(&library, other, BETA);
    let store = IndexStore::open(&library.database).expect("open index");
    for path in [LOBE, other] {
        assert_eq!(
            note_at(&store, path).status(),
            IndexStatus::DuplicateIdConflict
        );
    }
}

#[test]
fn a_number_in_the_file_name_of_a_score_outside_the_library_data_stays() {
    let library = Library::new();
    // Gaudete wants the number that Lobe den Herren cannot leave.
    let scores = [
        (GAUDETE, GAMMA, Some(8)),
        (LOBE, ALPHA, Some(12)),
        (PUER, BETA, None),
    ];
    let (summary, _) = scan_numbers(&library, &scores);

    assert_eq!(numbers(&library, &scores), [Some(15), Some(8), Some(12)]);
    assert_eq!((summary.failures, summary.conflicts), (0, 2));
    assert_rest_of_entry_applied(&library, LOBE, ALPHA);
}

#[test]
fn a_number_set_by_hand_stays_in_the_way() {
    let library = Library::new();
    let before = [(LOBE, ALPHA, Some(8)), (PUER, BETA, Some(12))];
    scan_numbers(&library, &before);
    library.save_metadata(EditableMetadata {
        note_key: sha256_hex(BETA),
        id: "20".to_owned(),
        title: format!("Title of {PUER}"),
        composer_or_artist: String::new(),
        tags: Vec::new(),
    });

    let after = [(LOBE, ALPHA, Some(20)), (PUER, BETA, Some(8))];
    let (summary, _) = scan_numbers(&library, &after);

    assert_eq!(numbers(&library, &after), [Some(8), Some(20)]);
    assert_eq!((summary.failures, summary.conflicts), (0, 1));
    assert_rest_of_entry_applied(&library, LOBE, ALPHA);
    let store = IndexStore::open(&library.database).expect("open index");
    let by_hand = note_at(&store, PUER);
    assert!(by_hand.metadata().provenance().is_manual(MetadataField::Id));
    assert_eq!(by_hand.status(), IndexStatus::Ready);
}

fn wait_for_call(library: &Library, method: &str, calls: usize) {
    let deadline = std::time::Instant::now() + Duration::from_secs(10);
    while count(&library.platform.calls(), method) <= calls {
        assert!(std::time::Instant::now() < deadline, "no {method} call");
        std::thread::sleep(Duration::from_millis(5));
    }
}

#[test]
fn a_scan_cancelled_in_the_middle_keeps_every_number_and_the_next_one_applies_them() {
    let library = Library::new();
    let before = [(LOBE, ALPHA, Some(8)), (PUER, BETA, Some(12))];
    scan_numbers(&library, &before);

    // A new score without an entry is hashed, where the scan is held and cancelled.
    let after = [
        (LOBE, ALPHA, Some(12)),
        (PUER, BETA, Some(8)),
        (GAUDETE, GAMMA, None),
    ];
    serve_numbers(&library, &after);
    let release = library.platform.hold_hash();
    library.controller().start_rescan().expect("start rescan");
    wait_for_call(&library, "hash", 0);
    library.controller().cancel().expect("cancel");
    drop(release);
    assert!(matches!(library.last_event(), OperationEvent::Canceled));
    assert_eq!(numbers(&library, &before), given(&before));

    let (summary, _) = scan_numbers(&library, &after);
    assert_eq!(numbers(&library, &after), [Some(12), Some(8), Some(15)]);
    assert_eq!((summary.failures, summary.conflicts), (0, 0));
}

#[test]
fn every_new_number_is_stored_before_the_texts_are_read() {
    let library = Library::new();
    let before = [(LOBE, ALPHA, Some(8)), (PUER, BETA, Some(12))];
    scan_numbers(&library, &before);

    let after = [
        (GAUDETE, GAMMA, None),
        (LOBE, ALPHA, Some(12)),
        (PUER, BETA, Some(8)),
    ];
    serve_numbers(&library, &after);
    let release = library.platform.hold_text();
    library.controller().start_rescan().expect("start rescan");
    wait_for_call(&library, "text", 0);
    // What a process killed here leaves behind.
    let held = numbers(&library, &after);
    drop(release);
    library.last_event();

    assert_eq!(held, [Some(15), Some(12), Some(8)]);
}

/// `notae pack` gives every file the same time, so only the entry says that this one changed.
#[test]
fn a_changed_score_of_the_same_size_and_time_is_read_again() {
    let library = Library::new();
    let path = "1 - Alpha.pdf";
    assert_eq!(ALPHA.len(), BETA.len());
    let packed = |bytes: &[u8], title: &str| {
        let mut entry = sidecar_entry(path, bytes);
        entry.title = Some(title.to_owned());
        entry.text = Some(format!("text of {title}"));
        library
            .platform
            .set_entries(Ok(vec![listed(path, bytes, Some(1))]));
        let thumbnail = format!(".notae/thumbnails/{}.png", sha256_hex(bytes));
        serve(
            &library.platform,
            vec![
                (SIDECAR_FILE.to_owned(), sidecar(vec![entry])),
                (thumbnail, title.as_bytes().to_vec()),
            ],
        );
        library.scan()
    };
    packed(ALPHA, "Old");
    let (summary, calls) = packed(BETA, "New");

    assert_eq!(count(&calls, "hash"), 1);
    assert_eq!((summary.updated, summary.package_problems), (1, 0));
    let store = IndexStore::open(&library.database).expect("open index");
    let note = note_at(&store, path);
    assert_eq!(note.fingerprint().sha256().to_string(), sha256_hex(BETA));
    assert_eq!(note.title(), "New");
    let text = store.ocr_text(&note.fingerprint().sha256()).expect("text");
    assert_eq!(
        text.map(|text| text.text().to_owned()).as_deref(),
        Some("text of New")
    );
    let cached = library.thumbnails.join(format!("{}.png", sha256_hex(BETA)));
    assert_eq!(std::fs::read(cached).expect("thumbnail cached"), b"New");

    let (summary, calls) = packed(BETA, "New");
    assert_eq!(summary, RescanSummary::default());
    assert_eq!(count(&calls, "hash") + count(&calls, "text"), 0);
}
