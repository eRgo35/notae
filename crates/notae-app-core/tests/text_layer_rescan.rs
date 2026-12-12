//! Text-layer extraction and the text status a rescan stores.

use std::sync::{Arc, Condvar, Mutex, mpsc};
use std::time::Duration;

use notae_app_core::operations::events::OperationEvent;
use notae_app_core::operations::rescan::OperationController;
use notae_app_core::pdf_intent::ContentUri;
use notae_app_core::pdf_pages::{
    AndroidPdfDocument, PdfDocumentMetadata, PdfError, PdfPageBackend, classify_text_layer,
};
use notae_app_core::storage::LibraryCatalog;
use notae_app_core::text::RowStatus;
use notae_domain::{IndexStatus, PdfFingerprint, RelativePdfPath, Sha256Digest};
use notae_index::{CatalogError, IndexStore, OcrText, PdfCatalog, PdfFile};
use sha2::{Digest, Sha256};

struct TextCatalog {
    file: PdfFile,
    extracted: Result<Option<String>, PdfError>,
}

impl PdfCatalog for TextCatalog {
    fn enumerate(&self) -> Result<Vec<PdfFile>, CatalogError> {
        Ok(vec![self.file.clone()])
    }
}

impl LibraryCatalog for TextCatalog {
    fn extract_text_layer(&self, _path: &RelativePdfPath) -> Result<Option<String>, PdfError> {
        self.extracted.clone()
    }
}

struct BlockingTextCatalog {
    file: PdfFile,
    entered: mpsc::Sender<()>,
    release: Arc<(Mutex<bool>, Condvar)>,
}

impl PdfCatalog for BlockingTextCatalog {
    fn enumerate(&self) -> Result<Vec<PdfFile>, CatalogError> {
        Ok(vec![self.file.clone()])
    }
}

impl LibraryCatalog for BlockingTextCatalog {
    fn extract_text_layer(&self, _path: &RelativePdfPath) -> Result<Option<String>, PdfError> {
        self.entered.send(()).expect("test receiver is alive");
        let (lock, ready) = &*self.release;
        let mut released = lock.lock().expect("release lock is healthy");
        while !*released {
            released = ready.wait(released).expect("release lock is healthy");
        }
        Ok(None)
    }
}

struct FakePdfBackend {
    metadata: Result<PdfDocumentMetadata, PdfError>,
}

impl PdfPageBackend for FakePdfBackend {
    fn inspect(&mut self, _uri: &ContentUri) -> Result<PdfDocumentMetadata, PdfError> {
        self.metadata.clone()
    }
}

fn document(text_layer: Option<&str>) -> AndroidPdfDocument {
    AndroidPdfDocument::open_with_backend(
        ContentUri::new("content://provider/tree/document/score.pdf").expect("content URI"),
        Box::new(FakePdfBackend {
            metadata: Ok(PdfDocumentMetadata {
                page_count: 1,
                text_layer: text_layer.map(str::to_owned),
            }),
        }),
    )
    .expect("one-page PDF opens")
}

#[test]
fn android_pdf_document_exposes_normalized_searchable_text() {
    let document = document(Some(" Etude \n\t in C "));

    assert_eq!(document.extract_text(), Some("Etude in C"));
}

#[test]
fn blank_or_unavailable_text_layer_is_not_searchable_text() {
    for text in [None, Some(" \n\t ")] {
        let document = document(text);
        assert_eq!(document.extract_text(), None);
    }
}

#[test]
fn zero_page_pdf_is_rejected_during_open() {
    let result = AndroidPdfDocument::open_with_backend(
        ContentUri::new("content://provider/tree/document/empty.pdf").expect("content URI"),
        Box::new(FakePdfBackend {
            metadata: Ok(PdfDocumentMetadata {
                page_count: 0,
                text_layer: None,
            }),
        }),
    );
    let error = match result {
        Err(error) => error,
        Ok(_) => panic!("a PDF without pages is invalid"),
    };
    assert_eq!(error, PdfError::EmptyDocument);
}

#[test]
fn missing_text_layer_stays_ocr_pending_without_existing_searchable_text() {
    let outcome = classify_text_layer(Ok(None), false);

    assert_eq!(outcome.status, IndexStatus::OcrPending);
    assert_eq!(outcome.text, None);
    assert_eq!(outcome.failure, None);
}

#[test]
fn missing_text_layer_preserves_existing_stored_ocr() {
    let outcome = classify_text_layer(Ok(Some(" \n ".to_owned())), true);

    assert_eq!(outcome.status, IndexStatus::Ready);
    assert_eq!(outcome.text, None);
    assert_eq!(outcome.failure, None);
}

#[test]
fn text_layer_failure_is_visible_as_ocr_incomplete() {
    let outcome = classify_text_layer(
        Err(PdfError::Platform("PDF text extraction failed".to_owned())),
        false,
    );

    assert_eq!(outcome.status, IndexStatus::OcrIncomplete);
    assert_eq!(outcome.text, None);
    assert_eq!(
        outcome.failure,
        Some(PdfError::Platform("PDF text extraction failed".to_owned()))
    );
}

/// LilyPond's Cairo backend maps its music font into the private use area (#96): U+E0FE, U+E0D6.
const NOTATION: &str =
    "Mund \u{E0FE}und\u{E0D6}Hände \u{F0001} Zażółć gęślą jaźń, Müller\u{10FFFD}";

#[test]
fn private_use_symbols_are_dropped_without_joining_words() {
    let outcome = classify_text_layer(Ok(Some(NOTATION.to_owned())), false);

    assert_eq!(outcome.status, IndexStatus::Ready);
    assert_eq!(
        outcome.text.as_deref(),
        Some("Mund und Hände Zażółć gęślą jaźń, Müller")
    );
}

#[test]
fn text_layer_of_only_private_use_symbols_counts_as_no_text() {
    let symbols = Ok(Some(" \u{E0FE} \u{E0D6}\u{F8FF}\u{E000} ".to_owned()));

    let outcome = classify_text_layer(symbols.clone(), false);
    assert_eq!(outcome.status, IndexStatus::OcrPending);
    assert_eq!(outcome.text, None);
    let outcome = classify_text_layer(symbols, true);
    assert_eq!(outcome.status, IndexStatus::Ready);
    assert_eq!(outcome.text, None);
}

#[test]
fn ordinary_text_is_unchanged_by_symbol_cleaning() {
    let text = "Zażółć gęślą jaźń, Müller Crüger \u{2019}Ä\u{D7FF}\u{F900}";
    let outcome = classify_text_layer(Ok(Some(text.to_owned())), false);

    assert_eq!(outcome.text.as_deref(), Some(text));
    assert_eq!(
        document(Some("Crüger ü")).extract_text().map(str::as_bytes),
        Some("Crüger ü".as_bytes())
    );
}

#[test]
fn android_document_drops_private_use_symbols() {
    assert_eq!(
        document(Some(NOTATION)).extract_text(),
        Some("Mund und Hände Zażółć gęślą jaźń, Müller")
    );
    assert_eq!(document(Some("\u{E0FE}\u{E0D6}")).extract_text(), None);
}

#[test]
fn rescan_indexes_text_layer_without_private_use_symbols() {
    let directory = tempfile::tempdir().expect("temporary database directory");
    let database = directory.path().join("index.sqlite");
    let file = readable_pdf("13 - Nun danket.pdf", b"%PDF-1.4\nnotation");
    drop(IndexStore::open(&database).expect("create test index"));

    let controller = OperationController::new(
        IndexStore::open(&database).expect("open index"),
        Box::new(TextCatalog {
            file: file.clone(),
            extracted: Ok(Some(NOTATION.to_owned())),
        }),
    )
    .expect("start test worker");
    let rows = wait_for_scan(&controller);

    assert_eq!(rows.len(), 1);
    drop(controller);
    let store = IndexStore::open(&database).expect("reopen index");
    let hash = file.fingerprint().expect("fingerprint").sha256();
    let stored = store
        .ocr_text(&hash)
        .expect("read text")
        .expect("text stored");
    assert_eq!(stored.text(), "Mund und Hände Zażółć gęślą jaźń, Müller");
}

fn readable_pdf(path: &str, bytes: &[u8]) -> PdfFile {
    PdfFile::new(
        RelativePdfPath::new(path).expect("valid library-relative path"),
        PdfFingerprint::new(
            Sha256Digest::from_bytes(Sha256::digest(bytes).into()),
            u64::try_from(bytes.len()).expect("fixture size fits u64"),
            None,
        ),
        path.to_owned(),
    )
}

fn wait_for_scan(controller: &OperationController) -> Vec<notae_app_core::ui::search::SearchRow> {
    controller.start_rescan().expect("start explicit rescan");
    loop {
        match controller.recv_event_timeout(Duration::from_secs(2)) {
            Some(OperationEvent::Completed { rows, .. }) => return rows,
            Some(OperationEvent::Failed { failure }) => panic!("rescan failed: {failure:?}"),
            Some(_) => {}
            None => panic!("rescan did not finish"),
        }
    }
}

#[test]
fn rescan_marks_image_only_pdf_pending_without_overwriting_search_state() {
    let directory = tempfile::tempdir().expect("temporary database directory");
    let database = directory.path().join("index.sqlite");
    let bytes = b"%PDF-1.4\nimage only";
    let file = readable_pdf("12 - Image Only.pdf", bytes);
    drop(IndexStore::open(&database).expect("create test index"));

    let controller = OperationController::new(
        IndexStore::open(&database).expect("open index"),
        Box::new(TextCatalog {
            file,
            extracted: Ok(None),
        }),
    )
    .expect("start test worker");
    let rows = wait_for_scan(&controller);

    assert_eq!(rows.len(), 1);
    assert_eq!(rows[0].status, RowStatus::TextPending);
    drop(controller);
    let store = IndexStore::open(&database).expect("reopen index");
    assert!(
        store
            .search("visible song lyric", 10)
            .expect("search OCR")
            .is_empty()
    );
}

#[test]
fn rescan_preserves_stored_ocr_when_platform_has_no_text_layer() {
    let directory = tempfile::tempdir().expect("temporary database directory");
    let database = directory.path().join("index.sqlite");
    let bytes = b"%PDF-1.4\nimage only";
    let file = readable_pdf("12 - Image Only.pdf", bytes);
    let hash = file.fingerprint().expect("readable PDF").sha256();
    let note = notae_domain::IndexedNote::new(
        file.path().clone(),
        file.fingerprint().expect("readable PDF").clone(),
        notae_domain::NoteMetadata::new("Image Only", None, []).expect("metadata"),
    );
    let store = IndexStore::open(&database).expect("open test index");
    store
        .reindex_note_with_ocr(&note, Some(&OcrText::new("stored searchable text")))
        .expect("seed stored text");
    drop(store);

    let controller = OperationController::new(
        IndexStore::open(&database).expect("reopen index for worker"),
        Box::new(TextCatalog {
            file,
            extracted: Ok(None),
        }),
    )
    .expect("start test worker");
    let rows = wait_for_scan(&controller);

    assert_eq!(rows[0].status, RowStatus::Ready);
    drop(controller);
    let store = IndexStore::open(&database).expect("reopen index after scan");
    assert_eq!(
        store
            .search("stored searchable text", 10)
            .expect("search imported OCR")
            .len(),
        1
    );
    assert_eq!(
        store.ocr_text(&hash).expect("read OCR text"),
        Some(OcrText::new("stored searchable text"))
    );
}

#[test]
fn rescan_reports_pdf_text_extraction_failure_and_marks_record_incomplete() {
    let directory = tempfile::tempdir().expect("temporary database directory");
    let database = directory.path().join("index.sqlite");
    let file = readable_pdf(
        "13 - Broken Text Layer.pdf",
        b"%PDF-1.4\ntext extraction fails",
    );
    let controller = OperationController::new(
        IndexStore::open(&database).expect("open index"),
        Box::new(TextCatalog {
            file,
            extracted: Err(PdfError::Platform("text layer unavailable".to_owned())),
        }),
    )
    .expect("start test worker");
    controller.start_rescan().expect("start explicit rescan");

    let mut saw_file_failure = false;
    loop {
        match controller.recv_event_timeout(Duration::from_secs(2)) {
            Some(OperationEvent::FileFailed { path, reason }) => {
                assert_eq!(path, "13 - Broken Text Layer.pdf");
                assert_eq!(
                    reason,
                    "PDF platform operation failed: text layer unavailable"
                );
                saw_file_failure = true;
            }
            Some(OperationEvent::Completed { summary, rows, .. }) => {
                assert!(saw_file_failure);
                assert_eq!(summary.failures, 1);
                assert_eq!(rows.len(), 1);
                assert_eq!(rows[0].status, RowStatus::TextPending);
                break;
            }
            Some(OperationEvent::Failed { failure }) => panic!("rescan failed: {failure:?}"),
            Some(_) => {}
            None => panic!("rescan did not finish"),
        }
    }
}

#[test]
fn rescan_cannot_be_canceled_after_reconciliation_commits() {
    let directory = tempfile::tempdir().expect("temporary database directory");
    let (entered_tx, entered_rx) = std::sync::mpsc::channel();
    let release = Arc::new((Mutex::new(false), Condvar::new()));
    let controller = OperationController::new(
        IndexStore::open(directory.path().join("index.sqlite")).expect("open index"),
        Box::new(BlockingTextCatalog {
            file: readable_pdf("14 - Finalizing.pdf", b"%PDF-1.4\ntext extraction"),
            entered: entered_tx,
            release: Arc::clone(&release),
        }),
    )
    .expect("start test worker");
    controller.start_rescan().expect("start explicit rescan");

    let mut saw_finalizing = false;
    loop {
        match controller.recv_event_timeout(Duration::from_secs(2)) {
            Some(OperationEvent::RescanFinalizing { total }) => {
                assert_eq!(total, 1);
                entered_rx
                    .recv_timeout(Duration::from_secs(2))
                    .expect("text extraction is running");
                assert!(controller.cancel().is_err());
                saw_finalizing = true;
                let (lock, ready) = &*release;
                *lock.lock().expect("release lock is healthy") = true;
                ready.notify_all();
            }
            Some(OperationEvent::Completed { rows, .. }) => {
                assert!(saw_finalizing);
                assert_eq!(rows.len(), 1);
                assert_eq!(rows[0].status, RowStatus::TextPending);
                break;
            }
            Some(OperationEvent::Canceled) => panic!("committed rescan cannot be canceled"),
            Some(OperationEvent::Failed { failure }) => panic!("rescan failed: {failure:?}"),
            Some(_) => {}
            None => panic!("rescan did not finish"),
        }
    }
}

/// How often `token` occurs in `bytes` as a whole PDF name (not followed by a letter or digit).
fn count_pdf_name(bytes: &[u8], token: &[u8]) -> usize {
    bytes
        .windows(token.len())
        .enumerate()
        .filter(|(at, window)| {
            *window == token
                && !bytes
                    .get(at + token.len())
                    .is_some_and(u8::is_ascii_alphanumeric)
        })
        .count()
}

/// Android's PDF engine decodes a font without a Unicode map by guesswork ("Cr¸ger" for "Crüger",
/// #96), so every font in the store samples must carry /ToUnicode. A CID descendant font takes its
/// map from its Type0 parent. LilyPond's Cairo backend writes font dictionaries uncompressed.
#[test]
fn store_samples_give_every_font_a_unicode_map() {
    let samples = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../../docs/store/samples");
    let mut checked = 0;
    for entry in std::fs::read_dir(&samples).expect("samples folder") {
        let path = entry.expect("sample entry").path();
        if path.extension().is_none_or(|ext| ext != "pdf") {
            continue;
        }
        let bytes = std::fs::read(&path).expect("sample PDF");
        let fonts = count_pdf_name(&bytes, b"/Type /Font");
        let descendants = count_pdf_name(&bytes, b"/Subtype /CIDFontType0")
            + count_pdf_name(&bytes, b"/Subtype /CIDFontType2");
        let maps = count_pdf_name(&bytes, b"/ToUnicode");
        assert!(
            fonts > 0 && fonts - descendants == maps,
            "{}: a font has no Unicode map; rebuild it with lilypond -dbackend=cairo (docs/store/README.md)",
            path.display()
        );
        checked += 1;
    }
    assert_eq!(checked, 12, "expected the 12 store samples");
}
