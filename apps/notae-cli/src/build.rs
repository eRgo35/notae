//! Building `.notae/` for a library folder.

use std::collections::{BTreeMap, BTreeSet};
use std::fs;
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

use notae_domain::{
    Layout, PageRanges, SIDECAR_DIR, SIDECAR_FILE, SIDECAR_THUMBNAILS, SIDECAR_VERSION,
    SidecarEntry, SidecarFile, Version, civil_from_days, parse_filename, validate_page_ranges,
    validate_versions,
};
use sha2::{Digest, Sha256};

use crate::ToolError;
use crate::index_csv::{CsvRow, read_index};
use crate::notation::{self, Engraver};
use crate::pages::PageCounter;
use crate::thumbnails::Renderer;

pub(crate) const CSV_NAME: &str = "Indeks.csv";
pub(crate) const LAYOUT_NAME: &str = "notae.json";
/// Scratch directory for new thumbnails and notation, removed at the end of every run.
pub(crate) const STAGING_DIR: &str = ".notae-staging";

/// Fails for a folder that has no `Indeks.csv`, `notae.json`, `.notae/` or PDF: it is no library.
pub(crate) fn require_library(folder: &Path) -> Result<(), ToolError> {
    let has = |name: &&str| fs::symlink_metadata(folder.join(name)).is_ok();
    if [CSV_NAME, LAYOUT_NAME, SIDECAR_DIR].iter().any(has) {
        return Ok(());
    }
    if has_pdf(folder, true) {
        return Ok(());
    }
    Err(no_library(folder, "is not a library"))
}

/// Whether [`collect_pdfs`] would find a score, as far as the folders can be read.
fn has_pdf(dir: &Path, is_root: bool) -> bool {
    let items = fs::read_dir(dir).into_iter().flatten().flatten();
    let mut folders = Vec::new();
    for item in items {
        let name = item.file_name().to_string_lossy().into_owned();
        if is_hidden(&name) {
            continue;
        }
        match item.file_type() {
            Ok(kind) if kind.is_file() && name.to_lowercase().ends_with(".pdf") => return true,
            Ok(kind) if kind.is_dir() && !(is_root && is_skipped_root(&name)) => {
                folders.push(item.path());
            }
            _ => {}
        }
    }
    folders.iter().any(|folder| has_pdf(folder, false))
}

/// Fails for a folder that has no `Indeks.csv`.
pub(crate) fn require_index(folder: &Path) -> Result<(), ToolError> {
    if fs::symlink_metadata(folder.join(CSV_NAME)).is_ok() {
        return Ok(());
    }
    Err(no_library(folder, &format!("has no {CSV_NAME}")))
}

/// Names the folder in full, as it is often the current one, and says how to start a library.
pub(crate) fn no_library(folder: &Path, why: &str) -> ToolError {
    match fs::canonicalize(folder) {
        Ok(full) => ToolError(format!(
            "{} {why}; run `notae init` there to start one",
            full.display()
        )),
        Err(e) => ToolError::new(&folder.display().to_string(), e),
    }
}

/// The scratch directory, removed when this goes, also in a panic.
struct Staging(PathBuf);

impl Staging {
    /// Takes the place of what an interrupted run left.
    fn new(library: &Path) -> Result<Self, ToolError> {
        let dir = library.join(STAGING_DIR);
        match fs::remove_dir_all(&dir) {
            Err(e) if e.kind() != std::io::ErrorKind::NotFound => Err(ToolError::new(
                &format!("removing the old {STAGING_DIR}"),
                e,
            )),
            _ => Ok(Self(dir)),
        }
    }
}

impl Drop for Staging {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

/// What a run found. Nothing is written while `errors` is not empty.
#[derive(Debug, Default)]
pub struct Report {
    /// Problems that stop the tool from writing anything.
    pub errors: Vec<String>,
    /// Problems that do not: the sidecar is still written.
    pub warnings: Vec<String>,
    /// What to tell the user last, such as the next command to run.
    pub notes: Vec<String>,
}

/// Reads `notae.json` from the library folder: `None` when there is none.
///
/// # Errors
/// Returns an error when the file cannot be read, is not valid JSON, or its
/// layout is not valid.
pub fn read_layout(library: &Path) -> Result<Option<Layout>, ToolError> {
    match fs::read(library.join(LAYOUT_NAME)) {
        Ok(bytes) => parse_layout(&bytes).map(Some),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Ok(None),
        Err(e) => Err(ToolError::new(&format!("reading {LAYOUT_NAME}"), e)),
    }
}

/// Parses and validates the content of a `notae.json`.
pub(crate) fn parse_layout(bytes: &[u8]) -> Result<Layout, ToolError> {
    let layout: Layout = serde_json::from_slice(bytes)
        .map_err(|e| ToolError::new(&format!("reading {LAYOUT_NAME}"), e))?;
    layout
        .validate()
        .map_err(|e| ToolError::new(&format!("reading {LAYOUT_NAME}"), e))?;
    Ok(layout)
}

/// Writes `.notae/library.json` and the missing thumbnails for `library`. With an `engraver` it
/// also draws the native notation that is missing or out of date; without one, files that are
/// still current are kept.
///
/// # Errors
/// Returns an error only for failures outside the library's content, such as
/// an unreadable folder or an unwritable `.notae/`; problems with individual
/// files are collected in the [`Report`].
pub fn run(
    library: &Path,
    renderer: &dyn Renderer,
    page_counter: &dyn PageCounter,
    engraver: Option<&dyn Engraver>,
) -> Result<Report, ToolError> {
    let mut report = Report::default();
    if let Err(e) = require_index(library) {
        report.errors.push(e.to_string());
        return Ok(report);
    }
    let staging = Staging::new(library)?;

    let layout = match read_layout(library) {
        Ok(layout) => layout,
        Err(e) => {
            report.errors.push(e.to_string());
            return Ok(report);
        }
    };

    let csv_path = library.join(CSV_NAME);
    let mut rows = match read_index(&csv_path) {
        Ok(rows) => rows,
        Err(e) => {
            report.errors.push(e.to_string());
            return Ok(report);
        }
    };

    let mut pdfs = Vec::new();
    collect_pdfs(library, library, &mut pdfs, &mut Vec::new())?;
    pdfs.sort();

    let mut entries = Vec::new();
    for rel in &pdfs {
        let full = library.join(rel);
        let bytes = fs::read(&full).map_err(|e| ToolError::new(&format!("reading {rel}"), e))?;
        let row = rows.remove(rel.as_str());
        if row.is_none() {
            report.warnings.push(format!("{rel}: no row in {CSV_NAME}"));
        }
        let sets = match row
            .as_ref()
            .and_then(|r| r.chant_pages.as_ref().zip(r.modern_pages.as_ref()))
        {
            Some((chant, modern)) => {
                page_sets(rel, &full, chant, modern, page_counter, &mut report.errors)
            }
            None => None,
        };
        let versions = row
            .as_ref()
            .and_then(|r| r.versions.as_ref())
            .and_then(|versions| {
                checked_versions(rel, &full, versions, page_counter, &mut report.errors)
            });
        let mut entry = entry(
            rel,
            bytes.len() as u64,
            hex(&Sha256::digest(&bytes)),
            row.as_ref(),
            sets,
        );
        entry.versions = versions;
        entries.push(entry);
    }
    let mut orphans: Vec<_> = rows.keys().cloned().collect();
    orphans.sort();
    for name in orphans {
        report
            .errors
            .push(format!("{CSV_NAME} row without a PDF: {name}"));
    }
    let mut numbers: BTreeMap<u32, &str> = BTreeMap::new();
    for e in &entries {
        if let Some(n) = e.number
            && let Some(first) = numbers.insert(n, &e.path)
        {
            report
                .errors
                .push(format!("number {n} used by {first} and {}", e.path));
        }
    }
    if !report.errors.is_empty() {
        return Ok(report);
    }

    // Render what is missing into a staging directory; .notae/ is not touched
    // until every render has succeeded.
    let thumbs_dir = library.join(SIDECAR_THUMBNAILS);
    write_sidecar(
        library,
        &thumbs_dir,
        &staging.0,
        entries,
        layout,
        renderer,
        page_counter,
        engraver,
        &mut report,
    )?;
    Ok(report)
}

#[allow(clippy::too_many_arguments)]
fn write_sidecar(
    library: &Path,
    thumbs_dir: &Path,
    staging: &Path,
    mut entries: Vec<SidecarEntry>,
    layout: Option<Layout>,
    renderer: &dyn Renderer,
    page_counter: &dyn PageCounter,
    engraver: Option<&dyn Engraver>,
    report: &mut Report,
) -> Result<(), ToolError> {
    let mut staged: Vec<(PathBuf, PathBuf)> = Vec::new();
    for entry in &entries {
        let target = thumbs_dir.join(format!("{}.png", entry.sha256));
        let temp = staging.join(format!("{}.png", entry.sha256));
        if target.is_file() || staged.iter().any(|(t, _)| *t == temp) {
            continue;
        }
        if staged.is_empty() && !staging.exists() {
            fs::create_dir(staging).map_err(|e| ToolError::new("creating staging directory", e))?;
        }
        let rendered = renderer
            .render(&library.join(&entry.path), &temp)
            .and_then(|()| match fs::metadata(&temp) {
                Ok(m) if m.is_file() && m.len() > 0 => Ok(()),
                _ => Err("renderer produced no output file".to_owned()),
            });
        match rendered {
            Ok(()) => staged.push((temp, target)),
            Err(e) => report.errors.push(format!("{}: {e}", entry.path)),
        }
    }
    if report.errors.is_empty() {
        staged.extend(notation::draw(
            library,
            staging,
            &mut entries,
            engraver,
            page_counter,
            report,
        )?);
    }
    if !report.errors.is_empty() {
        return Ok(());
    }

    fs::create_dir_all(thumbs_dir).map_err(|e| ToolError::new("creating .notae", e))?;
    for (temp, target) in &staged {
        if let Some(folder) = target.parent() {
            fs::create_dir_all(folder).map_err(|e| ToolError::new("creating .notae", e))?;
        }
        fs::rename(temp, target).map_err(|e| ToolError::new("moving a new file", e))?;
    }
    let target = library.join(SIDECAR_FILE);
    let layout = layout.map(|layout| {
        let before = fs::read(&target)
            .ok()
            .and_then(|json| serde_json::from_slice::<SidecarFile>(&json).ok());
        let release = release(first_of_today(), before.as_ref(), &entries, &layout);
        Layout {
            release: Some(release),
            ..layout
        }
    });
    let file = SidecarFile {
        version: SIDECAR_VERSION,
        generator: format!("notae {}", env!("CARGO_PKG_VERSION")),
        scores: entries,
        layout: layout
            .map(serde_json::to_value)
            .transpose()
            .map_err(|e| ToolError::new("serializing the layout", e))?,
    };
    let mut json = serde_json::to_string_pretty(&file)
        .map_err(|e| ToolError::new("serializing library.json", e))?;
    json.push('\n');
    let tmp = library.join(SIDECAR_DIR).join("library.json.tmp");
    fs::write(&tmp, json).map_err(|e| ToolError::new("writing library.json", e))?;
    fs::rename(&tmp, &target).map_err(|e| ToolError::new("replacing library.json", e))?;
    // Only once library.json no longer refers to them.
    let wanted: BTreeSet<&str> = file.scores.iter().map(|e| e.sha256.as_str()).collect();
    remove_stale_thumbnails(thumbs_dir, &wanted)?;
    notation::remove_stale(library, &file.scores)
}

/// Today's first release number, `YYYYMMDD01` in UTC.
#[allow(
    clippy::disallowed_methods,
    reason = "the PC tool never runs on wasm32"
)]
fn first_of_today() -> u32 {
    let days = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map_or(0, |since| since.as_secs() / 86_400);
    let (year, month, day) = civil_from_days(days);
    u32::try_from(year).unwrap_or(0) * 1_000_000 + month * 10_000 + day * 100 + 1
}

/// The release number of a library with these `entries` and this `layout`: the one it had `before`
/// when nothing in it changed, else `today`'s first, or the next one when that is taken.
fn release(
    today: u32,
    before: Option<&SidecarFile>,
    entries: &[SidecarEntry],
    layout: &Layout,
) -> u32 {
    let Some((file, old)) = before.and_then(|file| Some((file, file.layout().ok().flatten()?)))
    else {
        return today;
    };
    let Some(number) = old.release else {
        return today;
    };
    let same = Layout {
        release: layout.release,
        ..old
    };
    if file.scores == entries && same == *layout {
        number
    } else {
        today.max(number.saturating_add(1))
    }
}

/// Folders at the library root that hold no library scores: transcription
/// sources, original scans and other material, and what macOS adds to a ZIP.
const SKIPPED_ROOT_DIRS: [&str; 4] = ["sources", "skany", "inne", "__MACOSX"];

/// Whether a folder at the library root holds no scores.
pub(crate) fn is_skipped_root(name: &str) -> bool {
    SKIPPED_ROOT_DIRS.contains(&name)
}

/// Whether a file or folder, at any depth, is left out, as in the apps. The tool's own folders are too.
pub(crate) fn is_hidden(name: &str) -> bool {
    name.starts_with('.')
}

/// Collects library-relative, `/`-separated paths of `*.pdf` files, skipping
/// the folders of [`is_skipped_root`] and what [`is_hidden`]. A `*.pdf` that is a
/// symbolic link is not a score; its path goes to `links`.
pub(crate) fn collect_pdfs(
    root: &Path,
    dir: &Path,
    out: &mut Vec<String>,
    links: &mut Vec<String>,
) -> Result<(), ToolError> {
    let list =
        fs::read_dir(dir).map_err(|e| ToolError::new(&format!("listing {}", dir.display()), e))?;
    for item in list {
        let item = item.map_err(|e| ToolError::new("listing library", e))?;
        let path: PathBuf = item.path();
        let name = item.file_name().to_string_lossy().into_owned();
        if is_hidden(&name) {
            continue;
        }
        let Ok(kind) = item.file_type() else { continue };
        let is_pdf = name.to_lowercase().ends_with(".pdf");
        let rel = || {
            let rel = path.strip_prefix(root).unwrap_or(&path);
            let parts: Vec<_> = rel.iter().map(|p| p.to_string_lossy()).collect();
            parts.join("/")
        };
        if kind.is_symlink() {
            if is_pdf {
                links.push(rel());
            }
            continue;
        }
        if kind.is_dir() {
            if dir == root && is_skipped_root(&name) {
                continue;
            }
            collect_pdfs(root, &path, out, links)?;
        } else if kind.is_file() && is_pdf {
            out.push(rel());
        }
    }
    Ok(())
}

/// A score's chant and modern page sets, and where modern starts when they are a plain split.
pub(crate) type PageSets = (PageRanges, PageRanges, Option<u32>);

/// Checks both sets against the PDF's page count; a problem goes to `errors`
/// and the score gets no sets.
fn page_sets(
    rel: &str,
    pdf: &Path,
    chant: &PageRanges,
    modern: &PageRanges,
    counter: &dyn PageCounter,
    errors: &mut Vec<String>,
) -> Option<PageSets> {
    let count = match counter.pages(pdf) {
        Ok(count) => count,
        Err(e) => {
            errors.push(format!("{rel}: {e}"));
            return None;
        }
    };
    let mut valid = true;
    for (name, ranges) in [("Strony chorałowe", chant), ("Strony współczesne", modern)] {
        if let Err(e) = validate_page_ranges(ranges, Some(count)) {
            errors.push(format!("{rel}: {name}: {e} ({count} pages)"));
            valid = false;
        }
    }
    valid.then(|| {
        (
            chant.clone(),
            modern.clone(),
            plain_split(chant, modern, count),
        )
    })
}

/// Checks the versions against the PDF's page count; a problem goes to `errors` and the score
/// gets no versions.
fn checked_versions(
    rel: &str,
    pdf: &Path,
    versions: &[Version],
    counter: &dyn PageCounter,
    errors: &mut Vec<String>,
) -> Option<Vec<Version>> {
    let checked = counter.pages(pdf).and_then(|count| {
        validate_versions(versions, Some(count))
            .map_err(|e| format!("{}: {e} ({count} pages)", crate::index_csv::VERSIONS))
    });
    match checked {
        Ok(()) => Some(versions.to_vec()),
        Err(e) => {
            errors.push(format!("{rel}: {e}"));
            None
        }
    }
}

/// The page where modern notation starts when the sets are a plain split of
/// the PDF: chant exactly `1-k`, modern exactly `k+1` to the last of `count` pages.
pub(crate) fn plain_split(chant: &PageRanges, modern: &PageRanges, count: u32) -> Option<u32> {
    match (chant.as_slice(), modern.as_slice()) {
        (&[(1, k)], &[(from, to)]) if from == k + 1 && to == count => Some(from),
        _ => None,
    }
}

/// A score's catalogue number: a row's empty `ID` stays null; only a PDF with no row takes its file name's number.
pub(crate) fn score_number(rel: &str, row: Option<&CsvRow>) -> Option<u32> {
    match row {
        Some(row) => row.id,
        None => parse_filename(rel.rsplit('/').next().unwrap_or(rel))
            .id()
            .map(|id| id.get()),
    }
}

/// Lowercase hex of a digest.
pub(crate) fn hex(digest: &[u8]) -> String {
    digest.iter().map(|b| format!("{b:02x}")).collect()
}

/// Whether `name` is written like the output of [`hex`] for a SHA-256.
pub(crate) fn is_sha256(name: &str) -> bool {
    name.len() == 64 && name.bytes().all(|b| matches!(b, b'0'..=b'9' | b'a'..=b'f'))
}

/// What `build` writes for one score, given its size, hash, catalogue row and page sets.
pub(crate) fn entry(
    rel: &str,
    size: u64,
    sha256: String,
    row: Option<&CsvRow>,
    sets: Option<PageSets>,
) -> SidecarEntry {
    let file_name = rel.rsplit('/').next().unwrap_or(rel);
    let parsed = parse_filename(file_name);
    let number = score_number(rel, row);
    let row = row.cloned().unwrap_or_default();
    let mut tags: Vec<String> = Vec::new();
    for tag in row.kind.into_iter().chain(row.tags) {
        if !tags.contains(&tag) {
            tags.push(tag);
        }
    }
    let (modern_from_page, chant_pages, modern_pages) = match sets {
        Some((chant, modern, split)) => (split, Some(chant), Some(modern)),
        None => (row.modern_from_page, None, None),
    };
    SidecarEntry {
        path: rel.to_owned(),
        size,
        sha256,
        number,
        title: row.title.or_else(|| Some(parsed.title().to_owned())),
        composer: row.author,
        tags,
        text: row.text,
        modern_from_page,
        chant_pages,
        modern_pages,
        notation: None,
        versions: None,
    }
}

/// Removes regular files named exactly `<64 lowercase hex>.png` whose hash is
/// no longer wanted; anything else in the directory is not ours.
fn remove_stale_thumbnails(dir: &Path, wanted: &BTreeSet<&str>) -> Result<(), ToolError> {
    let list = fs::read_dir(dir).map_err(|e| ToolError::new("listing thumbnails", e))?;
    for item in list {
        let item = item.map_err(|e| ToolError::new("listing thumbnails", e))?;
        let name = item.file_name().to_string_lossy().into_owned();
        let Some(hash) = name.strip_suffix(".png") else {
            continue;
        };
        let is_file = item.file_type().map(|t| t.is_file()).unwrap_or(false);
        if is_sha256(hash) && is_file && !wanted.contains(hash) {
            fs::remove_file(item.path())
                .map_err(|e| ToolError::new("removing a stale thumbnail", e))?;
        }
    }
    Ok(())
}
