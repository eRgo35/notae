//! `notae init`: starts a library in a folder of scores.

use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::{self, Write};
use std::path::Path;

use notae_domain::{Layout, parse_filename};

use crate::build::{CSV_NAME, LAYOUT_NAME, collect_pdfs, score_number};
use crate::index_csv::COLUMNS;
use crate::{Report, ToolError};

/// Writes `Indeks.csv`, with a row for each PDF, and `notae.json`. A file that exists stays as it is.
///
/// # Errors
/// Returns an error when the folder cannot be read or a file cannot be written.
pub fn init(folder: &Path) -> Result<Report, ToolError> {
    let mut report = Report::default();
    let mut pdfs = Vec::new();
    collect_pdfs(folder, folder, &mut pdfs, &mut Vec::new())?;
    pdfs.sort();

    let mut warnings = Vec::new();
    let index = index(&pdfs, &mut warnings).map_err(|e| ToolError::new(CSV_NAME, e))?;
    if write_new(folder, CSV_NAME, &index, &mut report)? {
        report.warnings = warnings;
    }

    let name = fs::canonicalize(folder)
        .map_err(|e| ToolError::new(&folder.display().to_string(), e))?
        .file_name()
        .map(|name| name.to_string_lossy().into_owned());
    let layout = Layout {
        name,
        release: None,
        scrollbar_step: Some(10),
        sections: Vec::new(),
        tags_en: Default::default(),
    };
    let mut json =
        serde_json::to_string_pretty(&layout).map_err(|e| ToolError::new(LAYOUT_NAME, e))?;
    json.push('\n');
    write_new(folder, LAYOUT_NAME, json.as_bytes(), &mut report)?;
    Ok(report)
}

/// The catalogue as a spreadsheet opens it: with a byte order mark, and a number and a title
/// from each file name.
fn index(pdfs: &[String], warnings: &mut Vec<String>) -> Result<Vec<u8>, csv::Error> {
    let mut writer = csv::Writer::from_writer(b"\xEF\xBB\xBF".to_vec());
    writer.write_record(COLUMNS)?;
    let mut numbers: BTreeMap<u32, &str> = BTreeMap::new();
    let number = |rel: &str| score_number(rel, None);
    let (left_out, listed): (Vec<_>, Vec<_>) = pdfs
        .iter()
        .map(|rel| (rel, why_no_row(rel)))
        .partition(|(_, why)| why.is_some());
    for (rel, why) in left_out {
        let why = why.unwrap_or_default();
        warnings.push(format!(
            "{rel:?}: no row in {CSV_NAME}, because its name {why}; rename it"
        ));
        // `build` gives a score without a row the number in its name.
        if let Some(n) = number(rel) {
            numbers.entry(n).or_insert(rel);
        }
    }
    for (rel, _) in listed {
        let mut number = number(rel);
        if let Some(n) = number {
            if let Some(first) = numbers.get(&n) {
                warnings.push(format!(
                    "number {n} is used by {first:?}, so {rel:?} gets none in {CSV_NAME}"
                ));
                number = None;
            } else {
                numbers.insert(n, rel);
            }
        }
        let parsed = parse_filename(rel.rsplit('/').next().unwrap_or(rel));
        let title = parsed
            .title()
            .trim_start_matches(|c: char| FORMULA.contains(&c) || c.is_whitespace());
        let number = number.map(|n| n.to_string()).unwrap_or_default();
        writer.write_record(COLUMNS.map(|column| match column {
            "ID" => number.as_str(),
            "Tytuł" => title,
            "Nazwa pliku" => rel,
            _ => "",
        }))?;
    }
    writer.into_inner().map_err(|e| e.into_error().into())
}

/// What a spreadsheet reads as the start of a formula.
const FORMULA: [char; 4] = ['=', '+', '-', '@'];

/// Why a score's path cannot be a cell of the index, if it cannot.
fn why_no_row(rel: &str) -> Option<&'static str> {
    if rel.chars().any(char::is_control) {
        Some("has a control character")
    } else if rel.trim() != rel {
        Some("starts with a space")
    } else if rel.starts_with(FORMULA) {
        Some("starts like a formula")
    } else {
        None
    }
}

/// Writes a file that does not exist yet. Returns whether it did, and says so in the notes.
fn write_new(
    folder: &Path,
    name: &str,
    content: &[u8],
    report: &mut Report,
) -> Result<bool, ToolError> {
    let path = folder.join(name);
    let ctx = format!("writing {name}");
    let mut file = match File::options().write(true).create_new(true).open(&path) {
        Ok(file) => file,
        Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {
            report
                .notes
                .push(format!("{name} exists and stays as it is."));
            return Ok(false);
        }
        Err(e) => return Err(ToolError::new(&ctx, e)),
    };
    if let Err(e) = file.write_all(content) {
        // The file is ours: it was just created.
        let _ = fs::remove_file(&path);
        return Err(ToolError::new(&ctx, e));
    }
    report.notes.push(format!("Wrote {name}."));
    Ok(true)
}
