//! `notae info`: what a library folder or a package holds.

use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::sync::{Mutex, PoisonError};

use notae_domain::{Layout, SIDECAR_FILE};

use crate::build::{LAYOUT_NAME, score_number};
use crate::check::{Contents, Source, inspect, one_line};
use crate::ocr::{PageReader, ReadError};
use crate::pages::PageCounter;
use crate::{ToolError, size_text};

/// Describes a library folder, `.zip` or `.ntz` and changes nothing. A package is read with the
/// safety checks and limits of `check`.
///
/// # Errors
/// Returns an error when the source cannot be opened, is not a library, or is not safe to read.
pub fn info(
    source: &Path,
    pages: &dyn PageCounter,
    reader: &(dyn PageReader + Sync),
) -> Result<String, ToolError> {
    let reading = format!("reading {}", source.display());
    let mut found = inspect(source, pages)?;
    let Some(contents) = &found.contents else {
        return Err(ToolError::new(&reading, found.report.errors.join("; ")));
    };
    if let Some(error) = &contents.index_error {
        return Err(ToolError(error.clone()));
    }
    let mut bytes = 0;
    for rel in &contents.pdfs {
        bytes += found
            .src
            .declared_size(rel)
            .map_err(|e| ToolError::new(&reading, format!("{rel:?}: {e}")))?;
    }
    let in_sidecar = contents
        .sidecar
        .as_ref()
        .and_then(|file| file.layout().ok().flatten());
    let layout = contents.layout.as_ref().or(in_sidecar.as_ref());
    let numbers = numbers(contents);

    let mut lines = vec![
        (
            "Name",
            layout
                .and_then(|l| l.name.as_deref())
                .map_or_else(|| "none".to_owned(), one_line),
        ),
        (
            "Scores",
            format!("{} ({} of PDFs)", contents.pdfs.len(), size_text(bytes)),
        ),
    ];
    for (i, section) in sections(layout, &numbers).into_iter().enumerate() {
        lines.push((if i == 0 { "Sections" } else { "" }, section));
    }
    if let (Source::Dir(library), Some(rows)) = (&found.src, &contents.rows) {
        // The scores `notae ocr` goes through.
        let empty = |rel: &&String| rows.get(*rel).is_some_and(|row| row.text.is_none());
        let pdfs = contents.pdfs.iter().filter(empty);
        let pdfs: Vec<PathBuf> = pdfs.map(|rel| library.join(rel)).collect();
        lines.push(("No text", no_text(&pdfs, reader)));
    } else if let Some(file) = &contents.sidecar {
        let count = file.scores.iter().filter(|e| e.text.is_none()).count();
        lines.push((
            "No text",
            format!("{count} without text in library.json; a PDF may have text of its own"),
        ));
    }
    if let Some(file) = &contents.sidecar {
        let notation = || file.scores.iter().filter_map(|e| e.notation.as_ref());
        let chant = notation().filter(|n| n.chant.is_some()).count();
        let modern = notation().filter(|n| n.modern.is_some()).count();
        lines.push(("Drawings", format!("{chant} chant, {modern} modern")));
        // Old page sets and splits are two versions in the apps.
        let versions = file.scores.iter().filter(|e| {
            e.versions.as_ref().is_some_and(|v| v.len() > 1)
                || e.chant_pages.is_some()
                || e.modern_from_page.is_some()
        });
        lines.push(("Versions", format!("{} scores", versions.count())));
    }

    let problems = found.report.errors.len() + contents.stale;
    let is_folder = matches!(found.src, Source::Dir(_));
    let state = if !found.src.has(SIDECAR_FILE) {
        if is_folder {
            "missing; run `notae build`".to_owned()
        } else {
            "missing".to_owned()
        }
    } else if problems > 0 {
        format!("not up to date; `notae check` says why ({problems})")
    } else if contents.rows.is_some() && contents.layout.is_none() && in_sidecar.is_some() {
        // `check` cannot tell: an unpacked package has no notae.json either.
        format!("not up to date; {LAYOUT_NAME} is gone since the last `notae build`")
    } else {
        "up to date".to_owned()
    };
    lines.push((".notae/", state));
    Ok(lines
        .iter()
        .map(|(label, value)| format!("{label:<10}{value}\n"))
        .collect())
}

/// How many of these PDFs have no text, asked on all cores.
fn no_text(pdfs: &[PathBuf], reader: &(dyn PageReader + Sync)) -> String {
    let workers = std::thread::available_parallelism().map_or(1, |n| n.get());
    let next = AtomicUsize::new(0);
    let without = AtomicUsize::new(0);
    let failed = AtomicUsize::new(0);
    let missing = Mutex::new(None);
    std::thread::scope(|scope| {
        for _ in 0..workers.min(pdfs.len()) {
            scope.spawn(|| {
                while let Some(pdf) = pdfs.get(next.fetch_add(1, Ordering::Relaxed)) {
                    match reader.has_text(pdf) {
                        Ok(true) => {}
                        Ok(false) => {
                            without.fetch_add(1, Ordering::Relaxed);
                        }
                        Err(ReadError::Failed(_)) => {
                            failed.fetch_add(1, Ordering::Relaxed);
                        }
                        Err(ReadError::Missing(why)) => {
                            *missing.lock().unwrap_or_else(PoisonError::into_inner) = Some(why);
                            return;
                        }
                    }
                }
            });
        }
    });
    if let Some(why) = missing.into_inner().unwrap_or_else(PoisonError::into_inner) {
        return format!("unknown: {why}");
    }
    let unread = match failed.into_inner() {
        0 => String::new(),
        1 => "; 1 PDF could not be read".to_owned(),
        n => format!("; {n} PDFs could not be read"),
    };
    format!("{}, for `notae ocr` to read{unread}", without.into_inner())
}

/// The scores' numbers as the index gives them now, or else as the last build listed them.
fn numbers(contents: &Contents) -> Vec<Option<u32>> {
    if let (None, Some(file)) = (&contents.rows, &contents.sidecar) {
        return file.scores.iter().map(|entry| entry.number).collect();
    }
    let row = |rel: &str| contents.rows.as_ref().and_then(|rows| rows.get(rel));
    let now = contents.pdfs.iter().map(|rel| score_number(rel, row(rel)));
    now.collect()
}

/// A line for each section with its number of scores, and one for the scores in none.
fn sections(layout: Option<&Layout>, numbers: &[Option<u32>]) -> Vec<String> {
    let Some(layout) = layout.filter(|l| !l.sections.is_empty()) else {
        return vec!["none".to_owned()];
    };
    let count = |wanted: Option<usize>| {
        let section = |number: &&Option<u32>| number.and_then(|n| layout.section_of(n)) == wanted;
        numbers.iter().filter(section).count()
    };
    let mut lines: Vec<String> = layout
        .sections
        .iter()
        .enumerate()
        .map(|(i, s)| {
            format!(
                "{}-{} {}: {}",
                s.from,
                s.to,
                one_line(&s.name),
                count(Some(i))
            )
        })
        .collect();
    lines.push(format!("outside them: {}", count(None)));
    lines
}
