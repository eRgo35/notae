//! Checking a library folder, ZIP or package.

use std::collections::{BTreeMap, BTreeSet, HashMap};
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

use notae_domain::{
    NOTATION_WIDTHS, Notation, NotationKind, PageRanges, SIDECAR_DIR, SIDECAR_FILE,
    SIDECAR_NOTATION, SIDECAR_THUMBNAILS, SIDECAR_VERSION, SidecarEntry, SidecarFile, Version,
    notation_file, validate_page_ranges, validate_versions,
};
use sha2::{Digest, Sha256};
use zip::ZipArchive;

use crate::build::{
    CSV_NAME, LAYOUT_NAME, PageSets, collect_pdfs, entry, hex, is_hidden, is_skipped_root,
    parse_layout, plain_split, require_library, score_number,
};
use crate::doctor::PDFFONTS;
use crate::index_csv::{CsvRow, VERSIONS, read_index};
use crate::notation::{SLACK, SOURCES_DIR, outdated};
use crate::pages::PageCounter;
use crate::{Report, ToolError};

/// Metadata files read into memory may declare at most this many bytes.
pub(crate) const MAX_METADATA: u64 = 64 << 20;
/// An archive may hold at most this many entries.
pub(crate) const MAX_ENTRIES: usize = 100_000;
/// An archive entry may declare at most this many bytes.
pub(crate) const MAX_ENTRY: u64 = 1 << 30;
/// An archive may declare at most this many bytes in all.
pub(crate) const MAX_TOTAL: u64 = 8 << 30;

/// Text from a program on one line, with no control characters.
pub(crate) fn one_line(text: &str) -> String {
    text.chars()
        .map(|c| if c.is_control() { ' ' } else { c })
        .collect::<String>()
        .split_whitespace()
        .collect::<Vec<_>>()
        .join(" ")
}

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
        let output = PDFFONTS.command().arg(pdf).output().map_err(|e| {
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
                one_line(&String::from_utf8_lossy(&output.stderr))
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
    if name.chars().any(char::is_control) {
        return Some("has a control character");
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

/// Problems that make a whole archive unsafe to read or extract: limits, names, symlinks, conflicts and duplicates.
pub(crate) fn archive_problems(archive: &mut ZipArchive<File>) -> Vec<String> {
    let mut problems = Vec::new();
    if archive.len() > MAX_ENTRIES {
        problems.push(format!(
            "the archive has {} entries, over the limit of {MAX_ENTRIES}",
            archive.len()
        ));
        return problems;
    }
    let mut total = 0u64;
    // (name without a trailing slash, is a folder)
    let mut names: Vec<(String, bool)> = Vec::new();
    for i in 0..archive.len() {
        let entry = match archive.by_index_raw(i) {
            Ok(entry) => entry,
            Err(e) => {
                problems.push(format!("entry {i}: {}", one_line(&e.to_string())));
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
            continue;
        }
        if entry.is_symlink() {
            problems.push(format!("unsafe entry {name:?}: a symbolic link"));
        }
        if entry.size() > MAX_ENTRY {
            problems.push(format!(
                "{name:?} declares {} bytes, over the limit of {MAX_ENTRY}",
                entry.size()
            ));
        }
        total = total.saturating_add(entry.size());
        let is_dir = name.ends_with('/');
        names.push((name.trim_end_matches('/').to_owned(), is_dir));
    }
    if total > MAX_TOTAL {
        problems.push(format!(
            "the archive declares {total} bytes in all, over the limit of {MAX_TOTAL}"
        ));
    }
    if archive.has_duplicate_names() {
        problems.push("the archive lists a name twice".to_owned());
    }
    problems.extend(name_conflicts(&names));
    problems
}

/// Entries in `sources/`, in any case for file systems that ignore it. `notae build --notation`
/// runs what is in there, so a package must not bring any.
pub(crate) fn source_problems(archive: &ZipArchive<File>) -> Vec<String> {
    archive
        .file_names()
        .filter_map(Result::ok)
        .filter(|name| {
            let first = name.split('/').next().unwrap_or_default();
            // Windows drops the dots and spaces at the end of a name.
            first.trim_end_matches(['.', ' ']).to_lowercase() == SOURCES_DIR
        })
        .map(|name| format!("unsafe name {name:?}: a package must not bring {SOURCES_DIR}/"))
        .collect()
}

/// A file that is also a folder, and names that differ only in case.
fn name_conflicts(names: &[(String, bool)]) -> Vec<String> {
    let mut problems = Vec::new();
    // Folders, in lower case: a file and a folder that differ only in case clash too.
    let mut folders: BTreeSet<String> = BTreeSet::new();
    for (name, is_dir) in names {
        for (at, _) in name.match_indices('/') {
            folders.insert(name[..at].to_lowercase());
        }
        if *is_dir {
            folders.insert(name.to_lowercase());
        }
    }
    let mut lower: HashMap<String, &str> = HashMap::new();
    for (name, is_dir) in names {
        if !is_dir && folders.contains(&name.to_lowercase()) {
            problems.push(format!("{name:?} is both a file and a folder"));
        }
        if let Some(first) = lower.insert(name.to_lowercase(), name)
            && first != name
        {
            problems.push(format!("{first:?} and {name:?} differ only in case"));
        }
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
pub(crate) enum Source {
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
        // Only a bounded archive is walked; `archive_problems` refuses the rest.
        if archive.len() <= MAX_ENTRIES {
            for i in 0..archive.len() {
                if let Ok(entry) = archive.by_index_raw(i)
                    && let Ok(name) = entry.name()
                {
                    names.insert(name.into_owned());
                }
            }
        }
        Ok(Self::Zip { archive, names })
    }

    /// Whether a file of this name is there.
    pub(crate) fn has(&self, name: &str) -> bool {
        match self {
            Self::Dir(root) => root.join(name).is_file(),
            Self::Zip { names, .. } => names.contains(name),
        }
    }

    /// Whether this is a symbolic link in a folder (an archive's are refused when it is opened).
    fn is_symlink(&self, name: &str) -> bool {
        match self {
            Self::Dir(root) => {
                fs::symlink_metadata(root.join(name)).is_ok_and(|m| m.file_type().is_symlink())
            }
            Self::Zip { .. } => false,
        }
    }

    /// The size the file declares, before any of it is read.
    pub(crate) fn declared_size(&mut self, name: &str) -> Result<u64, String> {
        match self {
            Self::Dir(root) => fs::metadata(root.join(name))
                .map(|m| m.len())
                .map_err(|e| e.to_string()),
            Self::Zip { archive, .. } => archive
                .by_name(name)
                .map(|e| e.size())
                .map_err(|e| e.to_string()),
        }
    }

    /// The scores, found the way `build` finds them.
    fn pdfs(&self) -> Result<(Vec<String>, Vec<String>), ToolError> {
        let mut pdfs = Vec::new();
        let mut links = Vec::new();
        match self {
            Self::Dir(root) => collect_pdfs(root, root, &mut pdfs, &mut links)?,
            Self::Zip { names, .. } => {
                for name in names {
                    let first = name.split('/').next().unwrap_or_default();
                    let skipped = (name.contains('/') && is_skipped_root(first))
                        || name.split('/').any(is_hidden);
                    if !skipped && name.to_lowercase().ends_with(".pdf") {
                        pdfs.push(name.clone());
                    }
                }
            }
        }
        pdfs.sort();
        links.sort();
        Ok((pdfs, links))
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

    /// Reads a metadata file into memory, if it declares no more than [`MAX_METADATA`].
    fn read(&mut self, name: &str) -> Result<Vec<u8>, String> {
        self.within_metadata_limit(name)?;
        let mut bytes = Vec::new();
        self.stream(name, &mut |chunk| {
            bytes.extend_from_slice(chunk);
            Ok(())
        })?;
        Ok(bytes)
    }

    fn within_metadata_limit(&mut self, name: &str) -> Result<(), String> {
        let size = self.declared_size(name)?;
        if size > MAX_METADATA {
            return Err(format!(
                "declares {size} bytes, over the limit of {MAX_METADATA}"
            ));
        }
        Ok(())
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

/// Adds `message` unless it is already there: the index and library.json can both say the same thing.
fn add(list: &mut Vec<String>, message: String) {
    if !list.contains(&message) {
        list.push(message);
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

/// What is known about the PDFs while a source is checked.
struct Scores {
    /// Library-relative paths of the scores, sorted.
    pdfs: Vec<String>,
    /// Page counts already asked for.
    counts: HashMap<String, u32>,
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
    let mut found = inspect(source, pages)?;
    if let Some(contents) = &found.contents {
        check_fonts(&mut found.src, &contents.pdfs, fonts, &mut found.report);
    }
    Ok(found.report)
}

/// Whether the file is a ZIP that is safe to read and holds a library.json.
pub(crate) fn is_package(path: &Path) -> bool {
    let Ok(Source::Zip { mut archive, names }) = Source::open(path) else {
        return false;
    };
    archive_problems(&mut archive).is_empty()
        && read_sidecar(&mut Source::Zip { archive, names }, &mut Report::default()).is_some()
}

/// A source that was checked, all but its fonts.
pub(crate) struct Inspected {
    pub(crate) src: Source,
    pub(crate) report: Report,
    /// `None` when the archive is not safe to read.
    pub(crate) contents: Option<Contents>,
}

/// What a source holds, as far as it could be read.
pub(crate) struct Contents {
    /// Paths of the scores, sorted.
    pub(crate) pdfs: Vec<String>,
    /// `notae.json`.
    pub(crate) layout: Option<notae_domain::Layout>,
    /// `Indeks.csv`.
    pub(crate) rows: Option<Rows>,
    /// Why `Indeks.csv` could not be read, if it is there.
    pub(crate) index_error: Option<String>,
    /// `.notae/library.json`.
    pub(crate) sidecar: Option<SidecarFile>,
    /// The warnings that another build would clear.
    pub(crate) stale: usize,
}

/// Reads and checks a source, all but its fonts.
pub(crate) fn inspect(source: &Path, pages: &dyn PageCounter) -> Result<Inspected, ToolError> {
    let mut src = Source::open(source)?;
    let mut report = Report::default();
    if matches!(src, Source::Dir(_)) {
        require_library(source)?;
    }
    if let Source::Zip { archive, .. } = &mut src {
        report.errors = archive_problems(archive);
        if !report.errors.is_empty() {
            return Ok(Inspected {
                src,
                report,
                contents: None,
            });
        }
        report.errors = source_problems(archive);
    }
    let (pdfs, links) = src.pdfs()?;
    for rel in &links {
        report
            .warnings
            .push(format!("{rel:?}: is a link, not packed"));
    }
    let mut scores = Scores {
        pdfs,
        counts: HashMap::new(),
    };
    if matches!(src, Source::Dir(_)) {
        for rel in &scores.pdfs {
            if let Some(why) = unsafe_name(rel) {
                report.errors.push(format!("unsafe name {rel:?}: {why}"));
            }
        }
    }

    let layout = read_layout_file(&mut src, &mut report);
    let before = report.errors.len();
    let rows = read_rows(&mut src, &scores.pdfs, &mut report);
    let index_error = match rows {
        Some(_) => None,
        None => report.errors.get(before).cloned(),
    };
    let sidecar = read_sidecar(&mut src, &mut report);

    // What `build` would write for each score's page sets and versions now; left out when they
    // are bad.
    let mut expected: HashMap<String, Expected> = HashMap::new();
    if let Some(rows) = &rows {
        let pdfs = scores.pdfs.clone();
        for rel in &pdfs {
            if let Some(versions) = rows.get(rel).and_then(|row| row.versions.as_ref()) {
                if check_versions(&mut src, rel, versions, pages, &mut scores, &mut report) {
                    expected.insert(rel.clone(), (None, Some(versions.clone())));
                }
                continue;
            }
            let sets = rows
                .get(rel)
                .and_then(|row| row.chant_pages.as_ref().zip(row.modern_pages.as_ref()));
            match sets {
                None => {
                    if let Some(from) = rows.get(rel).and_then(|row| row.modern_from_page) {
                        check_split(&mut src, rel, from, pages, &mut scores, &mut report);
                    }
                    expected.insert(rel.clone(), (None, None));
                }
                Some((chant, modern)) => {
                    if let Some(ok) = check_sets(
                        &mut src,
                        rel,
                        chant,
                        modern,
                        pages,
                        &mut scores,
                        &mut report,
                    ) {
                        expected.insert(rel.clone(), (Some(ok), None));
                    }
                }
            }
        }
        let numbers = pdfs
            .iter()
            .map(|rel| (rel.as_str(), score_number(rel, rows.get(rel))));
        duplicate_numbers(numbers, &mut report);
    } else if sidecar.is_none() {
        let numbers = scores
            .pdfs
            .iter()
            .map(|rel| (rel.as_str(), score_number(rel, None)));
        duplicate_numbers(numbers, &mut report);
    }

    let mut stale = 0;
    if let Some(file) = &sidecar {
        stale = check_sidecar(
            &mut src,
            file,
            rows.as_ref().map(|r| (r, &expected)),
            layout.as_ref(),
            pages,
            &mut scores,
            &mut report,
        );
    }
    Ok(Inspected {
        src,
        report,
        contents: Some(Contents {
            pdfs: scores.pdfs,
            layout,
            rows,
            index_error,
            sidecar,
            stale,
        }),
    })
}

fn duplicate_numbers<'a>(
    numbers: impl Iterator<Item = (&'a str, Option<u32>)>,
    report: &mut Report,
) {
    let mut used: BTreeMap<u32, &str> = BTreeMap::new();
    for (path, number) in numbers {
        if let Some(n) = number
            && let Some(first) = used.insert(n, path)
        {
            add(
                &mut report.errors,
                format!("number {n} used by {first:?} and {path:?}"),
            );
        }
    }
}

/// Reads and validates `notae.json` where there is one.
fn read_layout_file(src: &mut Source, report: &mut Report) -> Option<notae_domain::Layout> {
    if !src.has(LAYOUT_NAME) {
        return None;
    }
    match src.read(LAYOUT_NAME) {
        Ok(bytes) => match parse_layout(&bytes) {
            Ok(layout) => Some(layout),
            Err(e) => {
                report.errors.push(one_line(&e.to_string()));
                None
            }
        },
        Err(e) => {
            report.errors.push(format!("{LAYOUT_NAME}: {e}"));
            None
        }
    }
}

pub(crate) type Rows = HashMap<String, CsvRow>;

/// Reads `Indeks.csv` where there is one, and compares its rows with the PDFs.
fn read_rows(src: &mut Source, pdfs: &[String], report: &mut Report) -> Option<Rows> {
    if !src.has(CSV_NAME) {
        return None;
    }
    if let Err(e) = src.within_metadata_limit(CSV_NAME) {
        report.errors.push(format!("{CSV_NAME}: {e}"));
        return None;
    }
    let rows = src.with_path(CSV_NAME, |path| {
        // The path may be a temporary copy: name the file, not the copy.
        read_index(path)
            .map_err(|e| one_line(&e.to_string()).replace(&path.display().to_string(), CSV_NAME))
    });
    let rows = match rows {
        Ok(Ok(rows)) => rows,
        Ok(Err(e)) | Err(e) => {
            report.errors.push(e);
            return None;
        }
    };
    let known: BTreeSet<&str> = pdfs.iter().map(String::as_str).collect();
    for rel in pdfs {
        if !rows.contains_key(rel) {
            report
                .warnings
                .push(format!("{rel:?}: no row in {CSV_NAME}"));
        }
    }
    let mut orphans: Vec<_> = rows
        .keys()
        .filter(|k| !known.contains(k.as_str()))
        .collect();
    orphans.sort();
    for name in orphans {
        report
            .errors
            .push(format!("{CSV_NAME} row without a PDF: {name:?}"));
    }
    Some(rows)
}

/// Reads `.notae/library.json` where there is one.
fn read_sidecar(src: &mut Source, report: &mut Report) -> Option<SidecarFile> {
    if !src.has(SIDECAR_FILE) {
        return None;
    }
    if src.is_symlink(SIDECAR_FILE) {
        report
            .errors
            .push(format!("{SIDECAR_FILE} is a symbolic link"));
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
            report
                .errors
                .push(format!("{SIDECAR_FILE}: {}", one_line(&e.to_string())));
            return None;
        }
    };
    if file.version != SIDECAR_VERSION {
        report.errors.push(format!(
            "{SIDECAR_FILE}: version {} is not the {SIDECAR_VERSION} this tool reads",
            file.version
        ));
    }
    if let Err(e) = file.layout() {
        report.errors.push(format!(
            "{SIDECAR_FILE}: layout: {}",
            one_line(&e.to_string())
        ));
    }
    Some(file)
}

/// Folders and files of `.notae/` that must not be symbolic links, because they are packed.
fn check_links(src: &Source, file: &SidecarFile, report: &mut Report) {
    for dir in [
        SIDECAR_DIR.to_owned(),
        SIDECAR_THUMBNAILS.to_owned(),
        SIDECAR_NOTATION.to_owned(),
    ] {
        if src.is_symlink(&dir) {
            report.errors.push(format!("{dir} is a symbolic link"));
        }
    }
    for entry in &file.scores {
        let folder = format!("{SIDECAR_NOTATION}/{}", entry.sha256);
        if src.is_symlink(&folder) {
            add(&mut report.errors, format!("{folder} is a symbolic link"));
        }
        let mut packed = vec![format!("{SIDECAR_THUMBNAILS}/{}.png", entry.sha256)];
        // What it lists, and what a build may write there.
        let mut names = entry
            .notation
            .as_ref()
            .map(Notation::all_files)
            .unwrap_or_default();
        for kind in NotationKind::ALL {
            names.push(format!("{}.pdf", kind.name()));
            names.extend(NOTATION_WIDTHS.map(|width| notation_file(kind, width)));
        }
        for name in names {
            packed.push(format!("{SIDECAR_NOTATION}/{}/{name}", entry.sha256));
        }
        for path in packed {
            if src.is_symlink(&path) {
                add(&mut report.errors, format!("{path} is a symbolic link"));
            }
        }
    }
}

/// The page sets and versions `build` would write for a score.
type Expected = (Option<PageSets>, Option<Vec<Version>>);

/// Compares `library.json` with the files, the index and the layout it was built from. Returns
/// how many of its warnings another build would clear.
fn check_sidecar(
    src: &mut Source,
    file: &SidecarFile,
    index: Option<(&Rows, &HashMap<String, Expected>)>,
    layout: Option<&notae_domain::Layout>,
    pages: &dyn PageCounter,
    scores: &mut Scores,
    report: &mut Report,
) -> usize {
    check_links(src, file, report);
    let mut stale = 0;
    let found: BTreeSet<String> = scores.pdfs.iter().cloned().collect();
    let mut listed = BTreeSet::new();
    let mut thumbnails = BTreeSet::new();
    let mut numbers = Vec::new();
    for entry in &file.scores {
        let path = entry.path.as_str();
        numbers.push((path, entry.number));
        if let Some(why) = unsafe_name(path) {
            report
                .errors
                .push(format!("{SIDECAR_FILE}: unsafe name {path:?}: {why}"));
            continue;
        }
        if !listed.insert(path) {
            report
                .errors
                .push(format!("{path:?}: listed twice in library.json"));
            continue;
        }
        if !src.has(path) {
            report
                .errors
                .push(format!("{path:?}: listed in library.json but missing"));
            continue;
        }
        if !found.contains(path) {
            report.errors.push(format!(
                "{path:?}: listed in library.json but not a score of this library"
            ));
            continue;
        }
        let matches = match src.digest(path) {
            Ok((size, sha)) if size == entry.size && sha == entry.sha256 => true,
            Ok(_) => {
                report.errors.push(format!(
                    "{path:?}: does not match library.json (size or SHA-256)"
                ));
                false
            }
            Err(e) => {
                report.errors.push(format!("{path:?}: {e}"));
                false
            }
        };
        if thumbnails.insert(entry.sha256.as_str())
            && !src.has(&format!("{SIDECAR_THUMBNAILS}/{}.png", entry.sha256))
        {
            report.warnings.push(format!("{path:?}: no thumbnail"));
            stale += 1;
        }
        let notation = entry.notation.clone().unwrap_or_default();
        for (width, name) in NotationKind::ALL
            .into_iter()
            .flat_map(|k| notation.files(k))
        {
            let file = format!("{SIDECAR_NOTATION}/{}/{name}", entry.sha256);
            if !src.has(&file) {
                report
                    .warnings
                    .push(format!("{path:?}: no {name} notation"));
                stale += 1;
            } else if let Some(width) = width {
                report.warnings.extend(
                    too_wide(src, &file, width, pages).map(|why| format!("{path:?}: {name} {why}")),
                );
            }
        }
        match (&entry.chant_pages, &entry.modern_pages) {
            (Some(chant), Some(modern)) => {
                check_sets(src, path, chant, modern, pages, scores, report);
            }
            (None, None) => {
                if let Some(from) = entry.modern_from_page {
                    check_split(src, path, from, pages, scores, report);
                }
            }
            _ => report.errors.push(format!(
                "{path:?}: only one of chant_pages and modern_pages is set"
            )),
        }
        if let Some(versions) = &entry.versions
            && entry.versions().is_ok()
        {
            check_versions(src, path, versions, pages, scores, report);
        }
        for error in [
            entry.split().err(),
            entry.notation().err(),
            entry.versions().err(),
        ]
        .into_iter()
        .flatten()
        {
            report.errors.push(format!("{path:?}: {error}"));
        }
        if let Some((rows, sets)) = index
            && matches
            && let Some(sets) = sets.get(path)
            && entry_now(path, entry, rows.get(path), sets.clone()) != *entry
        {
            report.errors.push(format!(
                "{path:?}: library.json does not match {CSV_NAME} any more; run `notae build`"
            ));
        }
    }
    duplicate_numbers(numbers.into_iter(), report);
    if let Source::Dir(root) = src {
        let outdated = outdated(root, &file.scores);
        stale += outdated.len();
        report.warnings.extend(outdated);
    }
    for rel in scores
        .pdfs
        .iter()
        .filter(|rel| !listed.contains(rel.as_str()))
    {
        report.errors.push(format!("{rel:?}: not in library.json"));
    }
    if src.has(LAYOUT_NAME) && layout.is_some() {
        // The release number is only in library.json.
        let built = file
            .layout()
            .ok()
            .flatten()
            .map(|built| notae_domain::Layout {
                release: layout.and_then(|l| l.release),
                ..built
            });
        if layout != built.as_ref() {
            report.errors.push(format!(
                "library.json does not match {LAYOUT_NAME} any more; run `notae build`"
            ));
        }
    }
    stale
}

/// What `build` would write now for a score whose bytes are the ones listed. Its notation is
/// taken as listed: an archive has no sources to compare it with.
fn entry_now(
    path: &str,
    listed: &SidecarEntry,
    row: Option<&CsvRow>,
    (sets, versions): Expected,
) -> SidecarEntry {
    SidecarEntry {
        notation: listed.notation.clone(),
        versions,
        ..entry(path, listed.size, listed.sha256.clone(), row, sets)
    }
}

/// Why a drawing at `width` is too wide for the apps, if it is: a page wider than the width and
/// its margins.
fn too_wide(src: &mut Source, file: &str, width: u32, pages: &dyn PageCounter) -> Option<String> {
    match src.with_path(file, |pdf| pages.page_widths(pdf)) {
        Ok(Ok(widths)) => {
            let widest = widths.into_iter().reduce(f64::max)?;
            (widest > f64::from(width) + SLACK).then(|| {
                format!(
                    "is {widest:.0} mm wide, too wide for {width} mm lines; run `notae build --notation`"
                )
            })
        }
        Ok(Err(e)) | Err(e) => Some(format!("cannot be measured: {e}")),
    }
}

/// The page count of a score, asked of the counter once.
fn page_count(
    src: &mut Source,
    rel: &str,
    pages: &dyn PageCounter,
    scores: &mut Scores,
) -> Result<u32, String> {
    if let Some(&count) = scores.counts.get(rel) {
        return Ok(count);
    }
    let count = src.with_path(rel, |pdf| pages.pages(pdf))??;
    scores.counts.insert(rel.to_owned(), count);
    Ok(count)
}

/// Checks that a page is left on both sides of where the modern notation starts: the viewer
/// ignores any other start.
fn check_split(
    src: &mut Source,
    rel: &str,
    from: u32,
    pages: &dyn PageCounter,
    scores: &mut Scores,
    report: &mut Report,
) {
    match page_count(src, rel, pages, scores) {
        Ok(count) if (2..=count).contains(&from) => {}
        Ok(count) => add(
            &mut report.errors,
            format!(
                "{rel:?}: Zapis współczesny od strony: page {from} is not from 2 to the last ({count} pages)"
            ),
        ),
        Err(e) => add(&mut report.errors, format!("{rel:?}: {}", one_line(&e))),
    }
}

/// The most pages of one page set, repeats counted: `MAX_SET_PAGES` of the viewers, in Android's
/// `PageRenderer.kt` and the web's `viewer-math.ts`. Over it they ignore the sets.
const MAX_SET_PAGES: u64 = 10_000;

/// Checks both sets against the PDF's page count, and warns about pages in neither.
/// Returns the sets, with where modern notation starts when they are a plain split.
fn check_sets(
    src: &mut Source,
    rel: &str,
    chant: &PageRanges,
    modern: &PageRanges,
    pages: &dyn PageCounter,
    scores: &mut Scores,
    report: &mut Report,
) -> Option<PageSets> {
    let count = match page_count(src, rel, pages, scores) {
        Ok(count) => count,
        Err(e) => {
            add(&mut report.errors, format!("{rel:?}: {}", one_line(&e)));
            return None;
        }
    };
    let mut valid = true;
    for (name, ranges) in [("Strony chorałowe", chant), ("Strony współczesne", modern)] {
        if let Err(e) = validate_page_ranges(ranges, Some(count)) {
            add(
                &mut report.errors,
                format!("{rel:?}: {name}: {e} ({count} pages)"),
            );
            valid = false;
        } else if ranges
            .iter()
            .map(|&(a, b)| u64::from(b - a) + 1)
            .sum::<u64>()
            > MAX_SET_PAGES
        {
            add(
                &mut report.errors,
                format!("{rel:?}: {name}: over {MAX_SET_PAGES} pages, repeats counted"),
            );
            valid = false;
        }
    }
    if !valid {
        return None;
    }
    let shown = |page: u32| {
        chant
            .iter()
            .chain(modern)
            .any(|&(a, b)| (a..=b).contains(&page))
    };
    let hidden: Vec<u32> = (1..=count).filter(|&p| !shown(p)).collect();
    if !hidden.is_empty() {
        add(
            &mut report.warnings,
            format!("{rel:?}: pages in neither set: {}", spans(&hidden)),
        );
    }
    Some((
        chant.clone(),
        modern.clone(),
        plain_split(chant, modern, count),
    ))
}

/// Checks versions against the PDF's page count, and warns about pages in none. Returns whether
/// they are valid.
fn check_versions(
    src: &mut Source,
    rel: &str,
    versions: &[Version],
    pages: &dyn PageCounter,
    scores: &mut Scores,
    report: &mut Report,
) -> bool {
    let count = match page_count(src, rel, pages, scores) {
        Ok(count) => count,
        Err(e) => {
            add(&mut report.errors, format!("{rel:?}: {}", one_line(&e)));
            return false;
        }
    };
    if let Err(e) = validate_versions(versions, Some(count)) {
        add(
            &mut report.errors,
            format!("{rel:?}: {VERSIONS}: {e} ({count} pages)"),
        );
        return false;
    }
    // Valid ranges lie inside the PDF, so one pass marks every page shown.
    let mut shown = vec![false; count as usize];
    for &(a, b) in versions.iter().flat_map(|v| &v.pages) {
        for page in a..=b {
            shown[page as usize - 1] = true;
        }
    }
    let hidden: Vec<u32> = (1..=count).filter(|&p| !shown[p as usize - 1]).collect();
    if !hidden.is_empty() {
        add(
            &mut report.warnings,
            format!("{rel:?}: pages in no version: {}", spans(&hidden)),
        );
    }
    true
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

/// Sums up the scores with fonts that have no Unicode map in one warning; a missing `pdffonts` is one warning too.
fn check_fonts(src: &mut Source, pdfs: &[String], fonts: &dyn FontChecker, report: &mut Report) {
    let mut affected: Vec<&str> = Vec::new();
    for rel in pdfs {
        if unsafe_name(rel).is_some() {
            continue;
        }
        match src.with_path(rel, |pdf| fonts.without_unicode(pdf)) {
            Ok(Ok(names)) => {
                if !names.is_empty() {
                    affected.push(rel);
                }
            }
            Ok(Err(FontsError::Missing(e))) => {
                report
                    .warnings
                    .push(format!("fonts were not checked: {}", one_line(&e)));
                return;
            }
            Ok(Err(FontsError::Failed(e))) => {
                report.warnings.push(format!("{rel:?}: {}", one_line(&e)))
            }
            Err(e) => report.errors.push(format!("{rel:?}: {}", one_line(&e))),
        }
    }
    if !affected.is_empty() {
        let first: Vec<String> = affected
            .iter()
            .take(3)
            .map(|rel| format!("{rel:?}"))
            .collect();
        report.warnings.push(format!(
            "{} {} fonts with no Unicode map; some letters may be wrong in search; first: {}",
            affected.len(),
            if affected.len() == 1 {
                "score has"
            } else {
                "scores have"
            },
            first.join(", ")
        ));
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
    fn program_output_becomes_one_line_without_control_characters() {
        assert_eq!(
            one_line("Syntax Error\n  (12): \u{1b}[31mbad\r\n"),
            "Syntax Error (12): [31mbad"
        );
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
