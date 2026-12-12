//! `notae ocr`: fills empty `Tekst OCR` cells for scores that have no text.

use std::fs;
use std::io::Write;
use std::ops::Range;
use std::path::Path;
use std::process::Command;

use crate::build::{CSV_NAME, Report, collect_pdfs, require_index};
use crate::doctor::{PDFTOPPM, PDFTOTEXT, TESSERACT};
use crate::index_csv::read_index;
use crate::pack::create_temp;
use crate::{ToolError, say};

/// Why a PDF could not be read.
#[derive(Debug)]
pub enum ReadError {
    /// A program is not installed; the run stops.
    Missing(String),
    /// It ran and failed for this PDF.
    Failed(String),
}

impl std::fmt::Display for ReadError {
    fn fmt(&self, f: &mut std::fmt::Formatter<'_>) -> std::fmt::Result {
        let (Self::Missing(m) | Self::Failed(m)) = self;
        f.write_str(m)
    }
}

/// Reads the text of a score's pages.
pub trait PageReader {
    /// Fails when `lang` is not installed.
    ///
    /// # Errors
    /// Returns a message saying what is missing.
    fn check_lang(&self, lang: &str) -> Result<(), String>;

    /// True when `pdf` already carries text.
    ///
    /// # Errors
    /// Returns why the PDF could not be asked.
    fn has_text(&self, pdf: &Path) -> Result<bool, ReadError>;

    /// The recognised text of every page of `pdf`, in order.
    ///
    /// # Errors
    /// Returns why a page could not be read.
    fn text(&self, pdf: &Path, lang: &str) -> Result<String, ReadError>;
}

/// The real reader: `pdftotext` to see whether there is text, `pdftoppm` at 300 dpi and `tesseract` to read it.
pub struct Tesseract;

impl PageReader for Tesseract {
    fn check_lang(&self, lang: &str) -> Result<(), String> {
        let out = run(TESSERACT.name, TESSERACT.command().arg("--list-langs"))
            .map_err(|e| e.to_string())?;
        let installed: Vec<&str> = out.lines().map(str::trim).collect();
        match lang.split('+').find(|l| !installed.contains(l)) {
            None => Ok(()),
            Some(l) => Err(format!("Tesseract has no `{l}` language data installed")),
        }
    }

    fn has_text(&self, pdf: &Path) -> Result<bool, ReadError> {
        let out = run(PDFTOTEXT.name, PDFTOTEXT.command().arg(pdf).arg("-"))?;
        Ok(!out.trim().is_empty())
    }

    fn text(&self, pdf: &Path, lang: &str) -> Result<String, ReadError> {
        let pages = Scratch::new().map_err(ReadError::Failed)?;
        run(
            PDFTOPPM.name,
            PDFTOPPM
                .command()
                .args(["-r", "300", "-png"])
                .arg(pdf)
                .arg(pages.0.join("page")),
        )?;
        let mut images: Vec<_> = fs::read_dir(&pages.0)
            .map_err(|e| ReadError::Failed(e.to_string()))?
            .filter_map(|e| e.ok().map(|e| e.path()))
            .collect();
        images.sort();
        let mut text = Vec::new();
        for (i, image) in images.iter().enumerate() {
            let page = run(
                TESSERACT.name,
                TESSERACT
                    .command()
                    .arg(image)
                    .arg("stdout")
                    .args(["-l", lang]),
            )
            .map_err(|e| match e {
                ReadError::Failed(m) => ReadError::Failed(format!("page {}: {m}", i + 1)),
                missing @ ReadError::Missing(_) => missing,
            })?;
            text.push(page);
        }
        Ok(text.join(" "))
    }
}

/// Runs a program and returns its output, or a one-line reason.
fn run(program: &str, command: &mut Command) -> Result<String, ReadError> {
    let output = command.output().map_err(|e| {
        let message = format!("cannot run {program}: {e}");
        if e.kind() == std::io::ErrorKind::NotFound {
            ReadError::Missing(message)
        } else {
            ReadError::Failed(message)
        }
    })?;
    if output.status.success() {
        Ok(String::from_utf8_lossy(&output.stdout).into_owned())
    } else {
        let stderr = String::from_utf8_lossy(&output.stderr);
        Err(ReadError::Failed(format!(
            "{program} failed ({}): {}",
            output.status,
            stderr.split_whitespace().collect::<Vec<_>>().join(" ")
        )))
    }
}

/// A new folder for temporary files, removed when dropped.
pub(crate) struct Scratch(pub(crate) std::path::PathBuf);

impl Scratch {
    pub(crate) fn new() -> Result<Self, String> {
        static COUNTER: std::sync::atomic::AtomicU64 = std::sync::atomic::AtomicU64::new(0);
        let serial = COUNTER.fetch_add(1, std::sync::atomic::Ordering::Relaxed);
        let dir = std::env::temp_dir().join(format!("notae-{}-{serial}", std::process::id()));
        fs::create_dir(&dir).map_err(|e| format!("cannot create a temporary folder: {e}"))?;
        Ok(Self(dir))
    }
}

impl Drop for Scratch {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

/// Fills the empty `Tekst OCR` cells of `Indeks.csv`, for the scores whose PDF has no text.
///
/// Only the bytes of the filled cells change. The file is written once, at the end.
///
/// # Errors
/// Returns an error when the index is missing or lacks the column, the language is not installed,
/// or the index changed during the run or cannot be written.
pub fn ocr(library: &Path, lang: &str, reader: &dyn PageReader) -> Result<Report, ToolError> {
    require_index(library)?;
    let mut report = Report::default();
    let csv_path = library.join(CSV_NAME);
    let reading = |e| ToolError::new(&format!("reading {CSV_NAME}"), e);
    // A linked index is replaced where it really lies, so the link stays.
    let real = fs::canonicalize(&csv_path).map_err(reading)?;
    let permissions = fs::metadata(&real).map_err(reading)?.permissions();
    let bytes = fs::read(&real).map_err(reading)?;
    let rows = match read_index(&csv_path) {
        Ok(rows) => rows,
        Err(e) => {
            report.errors.push(e.to_string());
            return Ok(report);
        }
    };
    let cells = cells(&bytes)?;

    let mut pdfs = Vec::new();
    collect_pdfs(library, library, &mut pdfs, &mut Vec::new())?;
    pdfs.sort();
    let todo: Vec<_> = pdfs
        .iter()
        .filter(|pdf| rows.get(pdf.as_str()).is_some_and(|row| row.text.is_none()))
        .filter_map(|pdf| cells.iter().find(|c| &c.file == pdf).map(|c| (pdf, c)))
        .collect();

    let mut checked = false;
    let mut edits = Vec::new();
    for (i, (pdf, cell)) in todo.iter().enumerate() {
        let full = library.join(pdf);
        say(format_args!("[{}/{}] {pdf}", i + 1, todo.len()));
        match reader.has_text(&full) {
            Ok(false) => {}
            Ok(true) => continue,
            Err(e @ ReadError::Missing(_)) => return Err(ToolError::new("ocr", e)),
            Err(e) => {
                report.warnings.push(format!("{pdf}: {e}"));
                continue;
            }
        }
        if !checked {
            reader
                .check_lang(lang)
                .map_err(|e| ToolError::new("ocr", e))?;
            checked = true;
        }
        match reader.text(&full, lang) {
            Ok(text) => {
                let text = clean(&text);
                if text.is_empty() {
                    report.warnings.push(format!("{pdf}: no text found"));
                } else {
                    edits.push((cell.range.clone(), encode(&text, cell.quoted)));
                }
            }
            Err(e @ ReadError::Missing(_)) => return Err(ToolError::new("ocr", e)),
            Err(e) => report.warnings.push(format!("{pdf}: {e}")),
        }
    }
    if edits.is_empty() {
        return Ok(report);
    }

    edits.sort_by_key(|(range, _)| range.start);
    let mut out = Vec::with_capacity(bytes.len());
    let mut from = 0;
    for (range, value) in &edits {
        out.extend_from_slice(&bytes[from..range.start]);
        out.extend_from_slice(value.as_bytes());
        from = range.end;
    }
    out.extend_from_slice(&bytes[from..]);

    if fs::read(&real).ok().as_deref() != Some(&bytes) {
        return Err(ToolError::new(
            "ocr",
            format!("{CSV_NAME} changed while it ran; nothing was written"),
        ));
    }
    let ctx = format!("writing {CSV_NAME}");
    let (mut file, temp) = create_temp(&real).map_err(|e| ToolError::new(&ctx, e))?;
    let written = file
        .set_permissions(permissions)
        .and_then(|()| file.write_all(&out))
        .and_then(|()| file.sync_all())
        .and_then(|()| fs::rename(&temp, &real));
    if let Err(e) = written {
        // The temporary file is ours: create_temp made it new.
        let _ = fs::remove_file(&temp);
        return Err(ToolError::new(&ctx, e));
    }
    report.notes.push(format!(
        "Filled {} cell(s) in {CSV_NAME}. Run `notae build` to put the text into the library.",
        edits.len()
    ));
    Ok(report)
}

/// The text as one line for a search cell: no control characters, single spaces, and no leading
/// `=`, `+`, `-` or `@`, which a spreadsheet would read as a formula.
fn clean(text: &str) -> String {
    let text: String = text
        .chars()
        .filter(|c| c.is_whitespace() || !c.is_control())
        .collect();
    let text = text.split_whitespace().collect::<Vec<_>>().join(" ");
    text.trim_start_matches(|c: char| c.is_whitespace() || "=+-@".contains(c))
        .to_owned()
}

/// A row's `Nazwa pliku`, and where its `Tekst OCR` cell lies in the file.
struct Cell {
    file: String,
    range: Range<usize>,
    quoted: bool,
}

/// Finds the `Tekst OCR` cell of every record, by the byte range it has in `bytes`.
fn cells(bytes: &[u8]) -> Result<Vec<Cell>, ToolError> {
    let ctx = format!("reading {CSV_NAME}");
    let mut reader = csv::ReaderBuilder::new()
        .has_headers(false)
        .from_reader(bytes);
    let mut records = Vec::new();
    let mut record = csv::ByteRecord::new();
    while reader
        .read_byte_record(&mut record)
        .map_err(|e| ToolError::new(&ctx, e))?
    {
        // The reader may point at the line end that precedes the record; a record never starts with one.
        let mut start = record.position().map_or(0, |p| p.byte() as usize);
        while matches!(bytes.get(start), Some(b'\r' | b'\n')) {
            start += 1;
        }
        records.push((start, record.clone()));
    }
    let mut records = records.into_iter();
    let (_, header) = records
        .next()
        .ok_or_else(|| ToolError::new(&ctx, "the file is empty"))?;
    let column = |name: &str| {
        header
            .iter()
            .position(|h| String::from_utf8_lossy(h).trim() == name)
    };
    let text_col =
        column("Tekst OCR").ok_or_else(|| ToolError::new(&ctx, "missing column `Tekst OCR`"))?;
    let file_col = column("Nazwa pliku")
        .ok_or_else(|| ToolError::new(&ctx, "missing column `Nazwa pliku`"))?;

    let records: Vec<_> = records.collect();
    let mut cells = Vec::new();
    for (i, (start, record)) in records.iter().enumerate() {
        let end = records.get(i + 1).map_or(bytes.len(), |(next, _)| *next);
        let fields = field_ranges(&bytes[*start..end]);
        let (Some(range), Some(file)) = (fields.get(text_col), record.get(file_col)) else {
            continue;
        };
        cells.push(Cell {
            file: String::from_utf8_lossy(file).trim().to_owned(),
            range: start + range.start..start + range.end,
            quoted: bytes.get(start + range.start) == Some(&b'"'),
        });
    }
    Ok(cells)
}

/// The byte range of each field of one record, by the rules the CSV reader follows.
fn field_ranges(record: &[u8]) -> Vec<Range<usize>> {
    let mut ranges = Vec::new();
    let mut i = 0;
    loop {
        let start = i;
        if record.get(i) == Some(&b'"') {
            i += 1;
            while i < record.len() {
                if record[i] == b'"' {
                    if record.get(i + 1) == Some(&b'"') {
                        i += 2;
                        continue;
                    }
                    i += 1;
                    break;
                }
                i += 1;
            }
        }
        while i < record.len() && !matches!(record[i], b',' | b'\r' | b'\n') {
            i += 1;
        }
        ranges.push(start..i);
        if record.get(i) == Some(&b',') {
            i += 1;
        } else {
            return ranges;
        }
    }
}

/// `text` as a CSV field: quoted when it needs it, or when the cell it replaces was.
fn encode(text: &str, was_quoted: bool) -> String {
    if was_quoted || text.contains([',', '"']) {
        format!("\"{}\"", text.replace('"', "\"\""))
    } else {
        text.to_owned()
    }
}
