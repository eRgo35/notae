//! Tests of `notae ocr` over small libraries and a fake page reader.

use std::cell::RefCell;
use std::fs;
use std::path::Path;

use notae_cli::{PageReader, ReadError, ocr};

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

    fn has_text(&self, pdf: &Path) -> Result<bool, ReadError> {
        let content = fs::read_to_string(pdf).map_err(|e| ReadError::Failed(e.to_string()))?;
        Ok(content.contains("hastext"))
    }

    fn text(&self, pdf: &Path, _lang: &str) -> Result<String, ReadError> {
        let name = pdf.file_name().map(|n| n.to_string_lossy().into_owned());
        self.asked.borrow_mut().extend(name);
        let content = fs::read_to_string(pdf).map_err(|e| ReadError::Failed(e.to_string()))?;
        if content.contains("missing") {
            Err(ReadError::Missing("pdftoppm".to_owned()))
        } else if content.contains("broken") {
            Err(ReadError::Failed("page 2 failed".to_owned()))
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
    fn has_text(&self, _pdf: &Path) -> Result<bool, ReadError> {
        Ok(false)
    }
    fn text(&self, _pdf: &Path, _lang: &str) -> Result<String, ReadError> {
        fs::write(self.0, b"Nazwa pliku,Tekst OCR\na.pdf,someone else\n")
            .map_err(|e| ReadError::Failed(e.to_string()))?;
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

#[cfg(unix)]
#[test]
fn the_index_keeps_its_file_mode() {
    use std::os::unix::fs::PermissionsExt;
    let dir = library(b"Nazwa pliku,Tekst OCR\na.pdf,\n", &[("a.pdf", "x")]);
    let csv = dir.path().join("Indeks.csv");
    fs::set_permissions(&csv, fs::Permissions::from_mode(0o600)).expect("chmod");
    ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    let mode = fs::metadata(&csv).expect("meta").permissions().mode() & 0o777;
    assert_eq!(mode, 0o600);
    assert!(csv_bytes(dir.path()).ends_with(b"a.pdf,x\n"));
}

#[cfg(unix)]
#[test]
fn a_symlinked_index_keeps_its_link_and_the_target_gets_the_text() {
    let dir = library(b"", &[("a.pdf", "x")]);
    let elsewhere = tempfile::tempdir().expect("tmp");
    let target = elsewhere.path().join("real.csv");
    fs::write(&target, b"Nazwa pliku,Tekst OCR\na.pdf,\n").expect("target");
    let link = dir.path().join("Indeks.csv");
    fs::remove_file(&link).expect("rm");
    std::os::unix::fs::symlink(&target, &link).expect("link");
    ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert!(
        fs::symlink_metadata(&link)
            .expect("meta")
            .file_type()
            .is_symlink()
    );
    assert_eq!(
        fs::read(&target).expect("read"),
        b"Nazwa pliku,Tekst OCR\na.pdf,x\n"
    );
    let leftovers = fs::read_dir(elsewhere.path()).expect("ls").count();
    assert_eq!(leftovers, 1);
}

#[cfg(unix)]
#[test]
fn a_planted_symlink_under_a_temporary_name_is_left_alone() {
    let dir = library(b"Nazwa pliku,Tekst OCR\na.pdf,\n", &[("a.pdf", "x")]);
    let victim = dir.path().join("victim.txt");
    fs::write(&victim, b"precious").expect("victim");
    let pid = std::process::id();
    for name in [
        ".Indeks.csv.notae-ocr".to_owned(),
        format!(".Indeks.csv.{pid}.tmp"),
    ] {
        std::os::unix::fs::symlink(&victim, dir.path().join(name)).expect("plant");
    }
    ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert_eq!(fs::read(&victim).expect("read"), b"precious");
    assert!(csv_bytes(dir.path()).ends_with(b"a.pdf,x\n"));
}

#[test]
fn control_characters_and_formula_starts_are_dropped() {
    let dir = library(
        b"Nazwa pliku,Tekst OCR\na.pdf,\n",
        &[("a.pdf", "= + - @ =cmd|' /C calc'!A0\u{7} and\u{0}more")],
    );
    ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert_eq!(
        csv_bytes(dir.path()),
        b"Nazwa pliku,Tekst OCR\na.pdf,cmd|' /C calc'!A0 andmore\n"
    );
}

#[test]
fn text_that_is_empty_after_cleaning_counts_as_no_text() {
    let before = b"Nazwa pliku,Tekst OCR\na.pdf,\n";
    let dir = library(before, &[("a.pdf", "-- = \u{7}")]);
    let report = ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert_eq!(report.warnings.len(), 1);
    assert!(report.warnings[0].contains("no text found"));
    assert_eq!(csv_bytes(dir.path()), before);
}

#[test]
fn a_missing_program_is_one_error_naming_it() {
    let before = b"Nazwa pliku,Tekst OCR\na.pdf,\nb.pdf,\n";
    let dir = library(before, &[("a.pdf", "missing"), ("b.pdf", "missing")]);
    let reader = FakeReader::new();
    let err = ocr(dir.path(), "pol", &reader).expect_err("missing program");
    assert!(err.to_string().contains("pdftoppm"), "{err}");
    assert_eq!(reader.asked.borrow().len(), 1);
    assert_eq!(csv_bytes(dir.path()), before);
}

#[test]
fn a_row_with_too_few_cells_is_an_error_naming_it_and_nothing_is_written() {
    let before = b"Nazwa pliku,Tekst OCR\na.pdf,\nshort.pdf\n";
    let dir = library(before, &[("a.pdf", "x"), ("short.pdf", "y")]);
    let report = ocr(dir.path(), "pol", &FakeReader::new()).expect("ocr");
    assert_eq!(report.errors.len(), 1);
    assert!(
        report.errors[0].contains("record 2") && report.errors[0].contains("line: 3"),
        "{:?}",
        report.errors
    );
    assert_eq!(csv_bytes(dir.path()), before);
}

#[cfg(unix)]
#[test]
fn a_closed_stderr_does_not_stop_the_run() {
    use std::process::Command;
    let dir = library(b"Nazwa pliku,Tekst OCR\na.pdf,\n", &[("a.pdf", "x")]);
    let (reader, writer) = std::io::pipe().expect("pipe");
    drop(reader);
    let status = Command::new(env!("CARGO_BIN_EXE_notae"))
        .arg("ocr")
        .arg(dir.path())
        // No programs: after the progress line, the run ends with an error of its own.
        .env("PATH", dir.path())
        .stderr(writer)
        .status()
        .expect("run");
    assert_eq!(status.code(), Some(1));
}
