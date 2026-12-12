//! Checking a library folder, ZIP or package.

use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::process::Command;
use std::sync::atomic::{AtomicU64, Ordering};

use notae_domain::{
    PageRanges, SIDECAR_DIR, SIDECAR_FILE, SIDECAR_THUMBNAILS, SidecarEntry, SidecarFile,
    validate_page_ranges,
};
use sha2::{Digest, Sha256};
use zip::ZipArchive;

use crate::build::{
    CSV_NAME, LAYOUT_NAME, SKIPPED_ROOT_DIRS, collect_pdfs, hex, parse_layout, score_number,
};
use crate::index_csv::{CsvRow, read_index};
use crate::pages::PageCounter;
use crate::{Report, ToolError};

/// Why `pdffonts` gave no answer.
#[derive(Debug)]
pub enum FontsError {
    /// The program is not installed.
    Missing(String),
    /// It ran and failed for this PDF.
    Failed(String),
}

/// Finds the fonts of a PDF that have no Unicode map.
pub trait FontChecker {
    /// Names of the fonts in `pdf` whose `uni` column is `no`.
    ///
    /// # Errors
    /// Returns why the fonts could not be listed.
    fn without_unicode(&self, pdf: &Path) -> Result<Vec<String>, FontsError>;
}

/// The real checker: the `pdffonts` command line tool.
pub struct Pdffonts;

impl FontChecker for Pdffonts {
    fn without_unicode(&self, pdf: &Path) -> Result<Vec<String>, FontsError> {
        let output = Command::new("pdffonts").arg(pdf).output().map_err(|e| {
            let message = format!("cannot run pdffonts: {e}");
            if e.kind() == std::io::ErrorKind::NotFound {
                FontsError::Missing(message)
            } else {
                FontsError::Failed(message)
            }
        })?;
        if !output.status.success() {
            return Err(FontsError::Failed(format!(
                "pdffonts failed ({}): {}",
                output.status,
                String::from_utf8_lossy(&output.stderr).trim()
            )));
        }
        Ok(fonts_without_unicode(&String::from_utf8_lossy(
            &output.stdout,
        )))
    }
}

/// Names of the fonts whose `uni` column is `no` in `pdffonts` output. The
/// columns are `name type encoding emb sub uni object ID`; the type can hold a
/// space, so `uni` is counted from the right (the object ID is two numbers).
fn fonts_without_unicode(output: &str) -> Vec<String> {
    output
        .lines()
        .skip(2)
        .filter_map(|line| {
            let columns: Vec<&str> = line.split_whitespace().collect();
            let uni = columns.len().checked_sub(3).and_then(|i| columns.get(i))?;
            (*uni == "no").then(|| columns[0].to_owned())
        })
        .collect()
}

/// Why `name` cannot be an entry of a package, if it cannot: every `/`-separated part is looked at.
pub(crate) fn unsafe_name(name: &str) -> Option<&'static str> {
    if name.is_empty() {
        return Some("empty");
    }
    if name.contains('\\') {
        return Some("has a backslash");
    }
    if name.starts_with('/') {
        return Some("is an absolute path");
    }
    // A directory entry may end in a slash.
    let parts = name.strip_suffix('/').unwrap_or(name);
    for part in parts.split('/') {
        let drive = matches!(part.as_bytes(), [d, b':', ..] if d.is_ascii_alphabetic());
        if part.is_empty() {
            return Some("has an empty part");
        } else if part == ".." {
            return Some("has `..`");
        } else if part == "." {
            return Some("has `.`");
        } else if drive {
            return Some("has a drive prefix");
        }
    }
    None
}

/// Problems that make a whole archive unsafe to read or extract: names, symlinks and duplicates.
pub(crate) fn archive_problems(archive: &mut ZipArchive<File>) -> Vec<String> {
    let mut problems = Vec::new();
    for i in 0..archive.len() {
        let entry = match archive.by_index_raw(i) {
            Ok(entry) => entry,
            Err(e) => {
                problems.push(format!("entry {i}: {e}"));
                continue;
            }
        };
        let name = match entry.name() {
            Ok(name) => name.into_owned(),
            Err(_) => {
                problems.push(format!("unsafe name in entry {i}: not UTF-8"));
                continue;
            }
        };
        if let Some(why) = unsafe_name(&name) {
            problems.push(format!("unsafe name {name:?}: {why}"));
        } else if entry.is_symlink() {
            problems.push(format!("unsafe entry {name:?}: a symbolic link"));
        }
    }
    if archive.has_duplicate_names() {
        problems.push("the archive lists a name twice".to_owned());
    }
    problems
}

/// Copies `reader` to `sink`, never passing on more than `declared` bytes.
///
/// # Errors
/// Fails when the reader holds more or fewer bytes than declared, or on a read or sink error.
pub(crate) fn copy_declared(
    reader: &mut impl Read,
    declared: u64,
    sink: &mut dyn FnMut(&[u8]) -> Result<(), String>,
) -> Result<(), String> {
    let mut buffer = [0u8; 8192];
    let mut left = declared;
    loop {
        let n = reader.read(&mut buffer).map_err(|e| e.to_string())?;
        if n == 0 {
            return if left == 0 {
                Ok(())
            } else {
                Err(format!("fewer bytes than the {declared} it declares"))
            };
        }
        if n as u64 > left {
            return Err(format!("more than the {declared} bytes it declares"));
        }
        sink(&buffer[..n])?;
        left -= n as u64;
    }
}

/// A temporary file that is removed when dropped.
struct TempFile(PathBuf);

impl TempFile {
    fn create(
        name: &str,
        writer: impl FnOnce(&mut File) -> Result<(), String>,
    ) -> Result<Self, String> {
        static COUNTER: AtomicU64 = AtomicU64::new(0);
        let serial = COUNTER.fetch_add(1, Ordering::Relaxed);
        let ext = Path::new(name)
            .extension()
            .map(|e| e.to_string_lossy().into_owned())
            .unwrap_or_default();
        let path =
            std::env::temp_dir().join(format!("notae-check-{}-{serial}.{ext}", std::process::id()));
        let mut file = File::options()
            .write(true)
            .create_new(true)
            .open(&path)
            .map_err(|e| format!("cannot create a temporary file: {e}"))?;
        let temp = Self(path);
        writer(&mut file)?;
        Ok(temp)
    }
}

impl Drop for TempFile {
    fn drop(&mut self) {
        let _ = fs::remove_file(&self.0);
    }
}

/// What `check` reads: a folder, or an archive that is read in place.
enum Source {
    Dir(PathBuf),
    Zip {
        archive: ZipArchive<File>,
        names: BTreeSet<String>,
    },
}

impl Source {
    fn open(path: &Path) -> Result<Self, ToolError> {
        let ctx = format!("opening {}", path.display());
        if path.is_dir() {
            return Ok(Self::Dir(path.to_owned()));
        }
        let file = File::open(path).map_err(|e| ToolError::new(&ctx, e))?;
        let mut archive = ZipArchive::new(file).map_err(|e| ToolError::new(&ctx, e))?;
        let mut names = BTreeSet::new();
        for i in 0..archive.len() {
            if let Ok(entry) = archive.by_index_raw(i)
                && let Ok(name) = entry.name()
            {
                names.insert(name.into_owned());
            }
        }
        Ok(Self::Zip { archive, names })
    }

    /// Whether a file of this name is there.
    fn has(&self, name: &str) -> bool {
        match self {
            Self::Dir(root) => root.join(name).is_file(),
            Self::Zip { names, .. } => names.contains(name),
        }
    }

    /// The scores, found the way `build` finds them.
    fn pdfs(&self) -> Result<Vec<String>, ToolError> {
        let mut pdfs = Vec::new();
        match self {
            Self::Dir(root) => collect_pdfs(root, root, &mut pdfs)?,
            Self::Zip { names, .. } => {
                for name in names {
                    let first = name.split('/').next().unwrap_or_default();
                    let skipped = name.contains('/')
                        && (first == SIDECAR_DIR || SKIPPED_ROOT_DIRS.contains(&first));
                    if !skipped && name.to_lowercase().ends_with(".pdf") {
                        pdfs.push(name.clone());
                    }
                }
            }
        }
        pdfs.sort();
        Ok(pdfs)
    }

    /// Feeds the file's bytes, at most as many as it declares, to `sink`.
    fn stream(
        &mut self,
        name: &str,
        sink: &mut dyn FnMut(&[u8]) -> Result<(), String>,
    ) -> Result<(), String> {
        match self {
            Self::Dir(root) => {
                let mut file = File::open(root.join(name)).map_err(|e| e.to_string())?;
                let size = file.metadata().map_err(|e| e.to_string())?.len();
                copy_declared(&mut file, size, sink)
            }
            Self::Zip { archive, .. } => {
                let mut entry = archive.by_name(name).map_err(|e| e.to_string())?;
                let size = entry.size();
                copy_declared(&mut entry, size, sink)
            }
        }
    }

    fn read(&mut self, name: &str) -> Result<Vec<u8>, String> {
        let mut bytes = Vec::new();
        self.stream(name, &mut |chunk| {
            bytes.extend_from_slice(chunk);
            Ok(())
        })?;
        Ok(bytes)
    }

    /// The size and lowercase hex SHA-256 of the file.
    fn digest(&mut self, name: &str) -> Result<(u64, String), String> {
        let mut hasher = Sha256::new();
        let mut size = 0u64;
        self.stream(name, &mut |chunk| {
            hasher.update(chunk);
            size += chunk.len() as u64;
            Ok(())
        })?;
        Ok((size, hex(&hasher.finalize())))
    }

    /// Runs `f` on a path that holds the file: its own in a folder, or one
    /// temporary copy of the entry that is removed afterwards.
    fn with_path<T>(&mut self, name: &str, f: impl FnOnce(&Path) -> T) -> Result<T, String> {
        if let Self::Dir(root) = self {
            return Ok(f(&root.join(name)));
        }
        let temp = TempFile::create(name, |file| {
            self.stream(name, &mut |chunk| {
                file.write_all(chunk).map_err(|e| e.to_string())
            })
        })?;
        Ok(f(&temp.0))
    }
}

/// Checks a folder, `.zip` or `.ntz` and changes nothing.
///
/// # Errors
/// Returns an error only when the source cannot be opened; what is wrong with
/// its content is collected in the [`Report`].
pub fn check(source: &Path) -> Result<Report, ToolError> {
    check_with(source, &Pdffonts, &crate::Pdfinfo)
}

/// [`check`] with the external programs given.
///
/// # Errors
/// As [`check`].
pub fn check_with(
    source: &Path,
    fonts: &dyn FontChecker,
    pages: &dyn PageCounter,
) -> Result<Report, ToolError> {
    let mut src = Source::open(source)?;
    let mut report = Report::default();
    if let Source::Zip { archive, .. } = &mut src {
        report.errors = archive_problems(archive);
        if !report.errors.is_empty() {
            return Ok(report);
        }
    }
    let pdfs = src.pdfs()?;

    if src.has(LAYOUT_NAME) {
        match src.read(LAYOUT_NAME) {
            Ok(bytes) => {
                if let Err(e) = parse_layout(&bytes) {
                    report.errors.push(e.to_string());
                }
            }
            Err(e) => report.errors.push(format!("{LAYOUT_NAME}: {e}")),
        }
    }

    let rows = read_rows(&mut src, &pdfs, &mut report);
    let sidecar = read_sidecar(&mut src, &mut report);

    // The numbers a library uses: what library.json says, or else what `build` would write.
    let numbers: Vec<(&str, Option<u32>)> = match &sidecar {
        Some(file) => file
            .scores
            .iter()
            .map(|e| (e.path.as_str(), e.number))
            .collect(),
        None => pdfs
            .iter()
            .map(|rel| {
                let row = rows.as_ref().and_then(|r| r.get(rel));
                (rel.as_str(), score_number(rel, row))
            })
            .collect(),
    };
    let mut used: BTreeMap<u32, &str> = BTreeMap::new();
    for (path, number) in numbers {
        if let Some(n) = number
            && let Some(first) = used.insert(n, path)
        {
            report
                .errors
                .push(format!("number {n} used by {first} and {path}"));
        }
    }

    match &sidecar {
        Some(file) => check_sidecar(&mut src, file, &pdfs, pages, &mut report),
        None => {
            for rel in &pdfs {
                let sets = rows
                    .as_ref()
                    .and_then(|r| r.get(rel))
                    .and_then(|row| row.chant_pages.as_ref().zip(row.modern_pages.as_ref()));
                if let Some((chant, modern)) = sets {
                    check_sets(&mut src, rel, chant, modern, pages, &mut report);
                }
            }
        }
    }

    check_fonts(&mut src, &pdfs, fonts, &mut report);
    Ok(report)
}

/// Reads `Indeks.csv` where there is one, and compares its rows with the PDFs.
fn read_rows(
    src: &mut Source,
    pdfs: &[String],
    report: &mut Report,
) -> Option<std::collections::HashMap<String, CsvRow>> {
    if !src.has(CSV_NAME) {
        return None;
    }
    let rows = match src.with_path(CSV_NAME, read_index) {
        Ok(Ok(rows)) => rows,
        Ok(Err(e)) => {
            report.errors.push(e.to_string());
            return None;
        }
        Err(e) => {
            report.errors.push(format!("{CSV_NAME}: {e}"));
            return None;
        }
    };
    for rel in pdfs {
        if !rows.contains_key(rel) {
            report.warnings.push(format!("{rel}: no row in {CSV_NAME}"));
        }
    }
    let mut orphans: Vec<_> = rows.keys().filter(|k| !pdfs.contains(k)).collect();
    orphans.sort();
    for name in orphans {
        report
            .errors
            .push(format!("{CSV_NAME} row without a PDF: {name}"));
    }
    Some(rows)
}

/// Reads `.notae/library.json` where there is one.
fn read_sidecar(src: &mut Source, report: &mut Report) -> Option<SidecarFile> {
    if !src.has(SIDECAR_FILE) {
        return None;
    }
    let bytes = match src.read(SIDECAR_FILE) {
        Ok(bytes) => bytes,
        Err(e) => {
            report.errors.push(format!("{SIDECAR_FILE}: {e}"));
            return None;
        }
    };
    let file: SidecarFile = match serde_json::from_slice(&bytes) {
        Ok(file) => file,
        Err(e) => {
            report.errors.push(format!("{SIDECAR_FILE}: {e}"));
            return None;
        }
    };
    if let Err(e) = file.layout() {
        report.errors.push(format!("{SIDECAR_FILE}: layout: {e}"));
    }
    Some(file)
}

/// Compares `library.json` with the files it describes.
fn check_sidecar(
    src: &mut Source,
    file: &SidecarFile,
    pdfs: &[String],
    pages: &dyn PageCounter,
    report: &mut Report,
) {
    let mut listed = BTreeSet::new();
    let mut thumbnails = BTreeSet::new();
    for entry in &file.scores {
        let path = entry.path.as_str();
        listed.insert(path);
        if let Some(why) = unsafe_name(path) {
            report
                .errors
                .push(format!("{SIDECAR_FILE}: unsafe name {path:?}: {why}"));
            continue;
        }
        if !src.has(path) {
            report
                .errors
                .push(format!("{path}: listed in library.json but missing"));
            continue;
        }
        match src.digest(path) {
            Ok((size, sha)) if size == entry.size && sha == entry.sha256 => {}
            Ok(_) => report.errors.push(format!(
                "{path}: does not match library.json (size or SHA-256)"
            )),
            Err(e) => report.errors.push(format!("{path}: {e}")),
        }
        if thumbnails.insert(entry.sha256.as_str())
            && !src.has(&format!("{SIDECAR_THUMBNAILS}/{}.png", entry.sha256))
        {
            report.warnings.push(format!("{path}: no thumbnail"));
        }
        check_entry_sets(src, entry, pages, report);
    }
    for rel in pdfs.iter().filter(|rel| !listed.contains(rel.as_str())) {
        report.errors.push(format!("{rel}: not in library.json"));
    }
}

fn check_entry_sets(
    src: &mut Source,
    entry: &SidecarEntry,
    pages: &dyn PageCounter,
    report: &mut Report,
) {
    match (&entry.chant_pages, &entry.modern_pages) {
        (Some(chant), Some(modern)) => {
            check_sets(src, &entry.path, chant, modern, pages, report);
        }
        (None, None) => {}
        _ => report.errors.push(format!(
            "{}: only one of chant_pages and modern_pages is set",
            entry.path
        )),
    }
}

/// Checks both sets against the PDF's page count, and warns about pages in neither.
fn check_sets(
    src: &mut Source,
    rel: &str,
    chant: &PageRanges,
    modern: &PageRanges,
    pages: &dyn PageCounter,
    report: &mut Report,
) {
    let counted = src.with_path(rel, |pdf| pages.pages(pdf));
    let count = match counted {
        Ok(Ok(count)) => count,
        Ok(Err(e)) | Err(e) => {
            report.errors.push(format!("{rel}: {e}"));
            return;
        }
    };
    let mut valid = true;
    for (name, ranges) in [("Strony chorałowe", chant), ("Strony współczesne", modern)] {
        if let Err(e) = validate_page_ranges(ranges, Some(count)) {
            report
                .errors
                .push(format!("{rel}: {name}: {e} ({count} pages)"));
            valid = false;
        }
    }
    if !valid {
        return;
    }
    let shown = |page: u32| {
        chant
            .iter()
            .chain(modern)
            .any(|&(a, b)| (a..=b).contains(&page))
    };
    let hidden: Vec<u32> = (1..=count).filter(|&p| !shown(p)).collect();
    if !hidden.is_empty() {
        report
            .warnings
            .push(format!("{rel}: pages in neither set: {}", spans(&hidden)));
    }
}

/// `[4, 5, 6, 9]` as `4-6, 9`.
fn spans(pages: &[u32]) -> String {
    let mut parts: Vec<String> = Vec::new();
    let mut i = 0;
    while i < pages.len() {
        let mut j = i;
        while j + 1 < pages.len() && pages[j + 1] == pages[j] + 1 {
            j += 1;
        }
        parts.push(if i == j {
            pages[i].to_string()
        } else {
            format!("{}-{}", pages[i], pages[j])
        });
        i = j + 1;
    }
    parts.join(", ")
}

/// Warns about fonts with no Unicode map; a missing `pdffonts` is one warning.
fn check_fonts(src: &mut Source, pdfs: &[String], fonts: &dyn FontChecker, report: &mut Report) {
    for rel in pdfs {
        match src.with_path(rel, |pdf| fonts.without_unicode(pdf)) {
            Ok(Ok(names)) => {
                for name in names {
                    report
                        .warnings
                        .push(format!("{rel}: font {name} has no Unicode map"));
                }
            }
            Ok(Err(FontsError::Missing(e))) => {
                report.warnings.push(format!("fonts were not checked: {e}"));
                return;
            }
            Ok(Err(FontsError::Failed(e))) => report.warnings.push(format!("{rel}: {e}")),
            Err(e) => report.errors.push(format!("{rel}: {e}")),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn pdffonts_output_is_read_from_the_right() {
        let output = "\
name                                 type              encoding         emb sub uni object ID
------------------------------------ ----------------- ---------------- --- --- --- ---------
ABCDEF+Good                          CID TrueType      Identity-H       yes yes yes      5  0
ABCDEF+Bad                           CID TrueType      Identity-H       yes yes no       6  0
[none]                               Type 3            Custom           yes no  no       7  0
";
        assert_eq!(
            fonts_without_unicode(output),
            ["ABCDEF+Bad".to_owned(), "[none]".to_owned()]
        );
        assert!(fonts_without_unicode("").is_empty());
    }

    #[test]
    fn page_numbers_are_listed_as_spans() {
        assert_eq!(spans(&[4, 5, 6, 9]), "4-6, 9");
        assert_eq!(spans(&[2]), "2");
    }

    #[test]
    fn copy_declared_stops_at_the_declared_size() {
        let mut got = Vec::new();
        let mut sink = |chunk: &[u8]| {
            got.extend_from_slice(chunk);
            Ok(())
        };
        assert!(copy_declared(&mut &b"abcde"[..], 5, &mut sink).is_ok());
        let err = copy_declared(&mut &[0u8; 20_000][..], 10, &mut sink)
            .err()
            .unwrap_or_default();
        assert!(err.contains("more than"), "{err}");
        let err = copy_declared(&mut &b"abc"[..], 5, &mut sink)
            .err()
            .unwrap_or_default();
        assert!(err.contains("fewer"), "{err}");
        assert_eq!(
            got.len(),
            5 + 3,
            "nothing past the declared size is passed on"
        );
    }
}
