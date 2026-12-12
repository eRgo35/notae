//! `notae info`: what a library folder or a package holds.

use std::path::Path;

use notae_domain::{Layout, SIDECAR_FILE};

use crate::build::{LAYOUT_NAME, score_number};
use crate::check::{Contents, Source, inspect, one_line};
use crate::pages::PageCounter;
use crate::{ToolError, size_text};

/// Describes a library folder, `.zip` or `.ntz` and changes nothing. A package is read with the
/// safety checks and limits of `check`.
///
/// # Errors
/// Returns an error when the source cannot be opened, is not a library, or is not safe to read.
pub fn info(source: &Path, pages: &dyn PageCounter) -> Result<String, ToolError> {
    let reading = format!("reading {}", source.display());
    let mut found = inspect(source, pages)?;
    let Some(contents) = &found.contents else {
        return Err(ToolError::new(&reading, found.report.errors.join("; ")));
    };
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
    let scores = scores(contents);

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
    for (i, section) in sections(layout, &scores).into_iter().enumerate() {
        lines.push((if i == 0 { "Sections" } else { "" }, section));
    }
    if contents.rows.is_some() || contents.sidecar.is_some() {
        let count = scores.iter().filter(|score| !score.has_text).count();
        lines.push((
            "OCR text",
            format!("empty for {count} (a PDF may have text of its own)"),
        ));
    }
    if let Some(file) = &contents.sidecar {
        let notation = || file.scores.iter().filter_map(|e| e.notation.as_ref());
        let chant = notation().filter(|n| n.chant.is_some()).count();
        let modern = notation().filter(|n| n.modern.is_some()).count();
        lines.push(("Drawings", format!("{chant} chant, {modern} modern")));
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

/// What is counted of a score.
struct Score {
    number: Option<u32>,
    has_text: bool,
}

/// The scores as the index describes them now, or else as the last build listed them.
fn scores(contents: &Contents) -> Vec<Score> {
    if let (None, Some(file)) = (&contents.rows, &contents.sidecar) {
        let listed = file.scores.iter().map(|entry| Score {
            number: entry.number,
            has_text: entry.text.is_some(),
        });
        return listed.collect();
    }
    let now = contents.pdfs.iter().map(|rel| {
        let row = contents.rows.as_ref().and_then(|rows| rows.get(rel));
        Score {
            number: score_number(rel, row),
            has_text: row.is_some_and(|row| row.text.is_some()),
        }
    });
    now.collect()
}

/// A line for each section with its number of scores, and one for the scores in none.
fn sections(layout: Option<&Layout>, scores: &[Score]) -> Vec<String> {
    let Some(layout) = layout.filter(|l| !l.sections.is_empty()) else {
        return vec!["none".to_owned()];
    };
    let count = |wanted: Option<usize>| {
        let section = |score: &&Score| score.number.and_then(|n| layout.section_of(n)) == wanted;
        scores.iter().filter(section).count()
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
