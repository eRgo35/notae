//! Tests of `notae ocr` over small libraries and a fake page reader.

use std::cell::RefCell;
use std::fs;
use std::path::Path;

use notae_cli::{PageReader, ocr};

/// A PDF whose content holds `hastext` has text; the text of a PDF is the rest of its content,
/// or an error when the content holds `broken`.
struct FakeReader {
    asked: RefCell<Vec<String>>,
    lang_missing: bool,
}

impl FakeReader {
    fn new() -> Self {
        Self {
            asked: RefCell::new(Vec::new()),
            lang_missing: false,
        }
    }
}

impl PageReader for FakeReader {
    fn check_lang(&self, lang: &str) -> Result<(), String> {
        if self.lang_missing {
            Err(format!("Tesseract has no `{lang}` language"))
        } else {
            Ok(())
        }
    }

    fn has_text(&self, pdf: &Path) -> Result<bool, String> {
        let content = fs::read_to_string(pdf).map_err(|e| e.to_string())?;
        Ok(content.contains("hastext"))
    }

    fn text(&self, pdf: &Path, _lang: &str) -> Result<String, String> {
        let name = pdf.file_name().map(|n| n.to_string_lossy().into_owned());
        self.asked.borrow_mut().extend(name);
        let content = fs::read_to_string(pdf).map_err(|e| e.to_string())?;
        if content.contains("broken") {
            Err("page 2 failed".to_owned())
        } else {
            Ok(content)
        }
    }
}

fn library(csv: &[u8], pdfs: &[(&str, &str)]) -> tempfile::TempDir {
    let dir = tempfile::tempdir().expect("tmp");
    fs::write(dir.path().join("Indeks.csv"), csv).expect("csv");
    for (name, content) in pdfs {
        fs::write(dir.path().join(name), content).expect("pdf");
    }
    dir
}

fn csv_bytes(dir: &Path) -> Vec<u8> {
    fs::read(dir.join("Indeks.csv")).expect("csv")
}

#[test]
fn fills_only_empty_cells_of_pdfs_without_text() {
    let dir = library(
        b"Nazwa pliku,Tekst OCR\nempty.pdf,\nfilled.pdf,old\ntexty.pdf,\n",
        &[
            ("empty.pdf", "Salve  Regina\n mater"),
            ("filled.pdf", "x"),
            ("texty.pdf", "hastext"),
        ],
    );
    let reader = FakeReader::new();
    let report = ocr(dir.path(), "pol", &reader).expect("ocr");
    assert!(report.errors.is_empty() && report.warnings.is_empty());
    assert_eq!(
        csv_bytes(dir.path()),
        b"Nazwa pliku,Tekst OCR\nempty.pdf,Salve Regina mater\nfilled.pdf,old\ntexty.pdf,\n"
    );
    assert_eq!(*reader.asked.borrow(), ["empty.pdf"]);
    let last = report.notes.last().expect("a closing note");
    assert!(last.contains("notae build"), "{last}");
}

#[test]
fn every_other_byte_of_the_csv_stays() {
    // Reordered columns: the cell is the first column, the file name the second.
    let head = "\u{feff}Tekst OCR,Nazwa pliku,Autor\r\n";
    let rows =
        "\"\",one.pdf,\"A, \"\"B\"\"\"\r\n  ,two.pdf,x\r\n\r\n,three.pdf,no newline at the end";
    let dir = library(
        format!("{head}{rows}").as_bytes(),
        &[
            ("one.pdf", "Hello, \"world\""),
            ("two.pdf", "plain"),
            ("three.pdf", "tre"),
        ],
    );
    let report = ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert!(report.errors.is_empty(), "{:?}", report.errors);
    let expected = format!(
        "{head}\"Hello, \"\"world\"\"\",one.pdf,\"A, \"\"B\"\"\"\r\nplain,two.pdf,x\r\n\r\ntre,three.pdf,no newline at the end"
    );
    assert_eq!(csv_bytes(dir.path()), expected.as_bytes());
}

#[test]
fn a_failed_page_is_a_warning_and_changes_nothing_for_that_score() {
    let dir = library(
        b"Nazwa pliku,Tekst OCR\nbad.pdf,\ngood.pdf,\n",
        &[("bad.pdf", "broken"), ("good.pdf", "fine")],
    );
    let report = ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert!(report.errors.is_empty());
    assert_eq!(report.warnings.len(), 1);
    assert!(report.warnings[0].contains("bad.pdf") && report.warnings[0].contains("page 2"));
    assert_eq!(
        csv_bytes(dir.path()),
        b"Nazwa pliku,Tekst OCR\nbad.pdf,\ngood.pdf,fine\n"
    );
}

#[test]
fn text_that_is_only_whitespace_is_a_warning_and_leaves_the_cell_empty() {
    let before = b"Nazwa pliku,Tekst OCR\nblank.pdf,\n";
    let dir = library(before, &[("blank.pdf", " \n ")]);
    let report = ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert_eq!(report.warnings.len(), 1);
    assert!(report.notes.is_empty());
    assert_eq!(csv_bytes(dir.path()), before);
}

#[test]
fn a_missing_language_stops_before_anything_is_read() {
    let before = b"Nazwa pliku,Tekst OCR\na.pdf,\n";
    let dir = library(before, &[("a.pdf", "x")]);
    let reader = FakeReader {
        lang_missing: true,
        ..FakeReader::new()
    };
    let err = ocr(dir.path(), "xyz", &reader).expect_err("no language");
    assert!(err.to_string().contains("xyz"), "{err}");
    assert!(reader.asked.borrow().is_empty());
    assert_eq!(csv_bytes(dir.path()), before);
}

#[test]
fn no_text_column_or_no_index_is_an_error_that_names_it() {
    let dir = library(b"Nazwa pliku,Autor\na.pdf,x\n", &[("a.pdf", "x")]);
    let err = ocr(dir.path(), "pol", &FakeReader::new()).expect_err("no column");
    assert!(err.to_string().contains("Tekst OCR"), "{err}");

    let empty = tempfile::tempdir().expect("tmp");
    let err = ocr(empty.path(), "pol", &FakeReader::new()).expect_err("no index");
    assert!(err.to_string().contains("Indeks.csv"), "{err}");
}

/// Changes the index while a page is being read.
struct MeddlingReader<'a>(&'a Path);

impl PageReader for MeddlingReader<'_> {
    fn check_lang(&self, _lang: &str) -> Result<(), String> {
        Ok(())
    }
    fn has_text(&self, _pdf: &Path) -> Result<bool, String> {
        Ok(false)
    }
    fn text(&self, _pdf: &Path, _lang: &str) -> Result<String, String> {
        fs::write(self.0, b"Nazwa pliku,Tekst OCR\na.pdf,someone else\n")
            .map_err(|e| e.to_string())?;
        Ok("mine".to_owned())
    }
}

#[test]
fn a_file_changed_during_the_run_is_not_overwritten() {
    let dir = library(b"Nazwa pliku,Tekst OCR\na.pdf,\n", &[("a.pdf", "x")]);
    let csv = dir.path().join("Indeks.csv");
    let err = ocr(dir.path(), "pol", &MeddlingReader(&csv)).expect_err("changed");
    assert!(err.to_string().contains("Indeks.csv"), "{err}");
    assert_eq!(
        csv_bytes(dir.path()),
        b"Nazwa pliku,Tekst OCR\na.pdf,someone else\n"
    );
}
