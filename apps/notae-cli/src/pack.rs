//! Writing and reading `.ntz` packages.

use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::path::{Component, Path, PathBuf};

use notae_domain::{SIDECAR_FILE, SIDECAR_NOTATION, SIDECAR_THUMBNAILS, SidecarFile};
use sha2::{Digest, Sha256};
use zip::read::ZipFile;
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, DateTime, ZipArchive, ZipWriter};

use crate::build::{hex, require_library};
use crate::check::{
    FontChecker, NOTATION_FILES, archive_problems, check_with, copy_declared, is_package,
    source_problems,
};
use crate::notation::SOURCES_DIR;
use crate::pages::PageCounter;
use crate::{Report, ToolError};

/// The package `notae pack` writes when it is given no name: the library folder's, in the current folder.
///
/// # Errors
/// Returns an error when the folder cannot be found or has no name, or when something other than
/// a Notae package has the package's name.
pub fn default_output(library: &Path) -> Result<PathBuf, ToolError> {
    let ctx = library.display().to_string();
    let full = fs::canonicalize(library).map_err(|e| ToolError::new(&ctx, e))?;
    let mut name = full
        .file_name()
        .ok_or_else(|| ToolError::new(&ctx, "has no name; name the package with -o"))?
        .to_owned();
    name.push(".ntz");
    let out = PathBuf::from(name);
    if fs::symlink_metadata(&out).is_ok() && !(is_regular_file(&out) && is_package(&out)) {
        return Err(ToolError::new(
            &out.display().to_string(),
            "exists and is not a Notae package; name the package with -o",
        ));
    }
    Ok(out)
}

/// Checks `library`, then writes the package to `out`, leaving out the scores numbered in `exclude`.
///
/// # Errors
/// Returns an error for failures outside the library's content; problems with
/// it are collected in the [`Report`] and nothing is written.
pub fn pack(library: &Path, out: &Path, exclude: &[(u32, u32)]) -> Result<Report, ToolError> {
    pack_with(library, out, exclude, &crate::Pdffonts, &crate::Pdfinfo)
}

/// [`pack`] with the external programs given.
///
/// # Errors
/// As [`pack`].
pub fn pack_with(
    library: &Path,
    out: &Path,
    exclude: &[(u32, u32)],
    fonts: &dyn FontChecker,
    pages: &dyn PageCounter,
) -> Result<Report, ToolError> {
    let ctx = "packing";
    let root = fs::canonicalize(library).map_err(|e| ToolError::new(ctx, e))?;
    require_library(library)?;
    check_output(&root, out)?;
    if !library.join(SIDECAR_FILE).is_file() {
        return Ok(Report {
            errors: vec![format!("no {SIDECAR_FILE}: run `notae build` first")],
            warnings: Vec::new(),
            notes: Vec::new(),
        });
    }
    let report = check_with(library, fonts, pages)?;
    if !report.errors.is_empty() {
        return Ok(report);
    }

    let raw = fs::read(library.join(SIDECAR_FILE)).map_err(|e| ToolError::new(ctx, e))?;
    let mut file: SidecarFile = serde_json::from_slice(&raw).map_err(|e| ToolError::new(ctx, e))?;
    let json = if exclude.is_empty() {
        raw
    } else {
        exclude_numbers(&mut file, exclude)?;
        let mut json = serde_json::to_string_pretty(&file).map_err(|e| ToolError::new(ctx, e))?;
        json.push('\n');
        json.into_bytes()
    };

    // What goes in: the scores, what library.json refers to, and library.json itself.
    // `check` has refused links and any listed path that is not a score.
    let mut files: BTreeMap<String, Item> = BTreeMap::new();
    files.insert(SIDECAR_FILE.to_owned(), Item::default());
    for entry in &file.scores {
        files.insert(
            entry.path.clone(),
            Item {
                path: Some(library.join(&entry.path)),
                expect: Some((entry.size, entry.sha256.clone())),
            },
        );
        let thumbnail = format!("{SIDECAR_THUMBNAILS}/{}.png", entry.sha256);
        if is_regular_file(&library.join(&thumbnail)) {
            files.insert(
                thumbnail.clone(),
                Item {
                    path: Some(library.join(thumbnail)),
                    expect: None,
                },
            );
        }
        let folder = format!("{SIDECAR_NOTATION}/{}", entry.sha256);
        let listed = entry.notation.clone().unwrap_or_default();
        for (drawn_from, name) in [listed.chant, listed.modern].iter().zip(NOTATION_FILES) {
            let notation = format!("{folder}/{name}");
            if drawn_from.is_some()
                && is_regular_folder(&library.join(&folder))
                && is_regular_file(&library.join(&notation))
            {
                files.insert(
                    notation.clone(),
                    Item {
                        path: Some(library.join(notation)),
                        expect: None,
                    },
                );
            }
        }
    }
    let refused = write_package(out, &files, &json)?;
    if !refused.is_empty() {
        let mut report = report;
        report.errors = refused
            .into_iter()
            .map(|why| format!("the package would be refused by check and unpack: {why}"))
            .collect();
        return Ok(report);
    }
    Ok(report)
}

/// What goes into a package under one name: a file (with the size and hash it must still have), or library.json.
#[derive(Default)]
struct Item {
    path: Option<PathBuf>,
    expect: Option<(u64, String)>,
}

/// A folder that is not a symbolic link.
fn is_regular_folder(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.file_type().is_dir())
}

/// A regular file that is not a symbolic link.
fn is_regular_file(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.file_type().is_file())
}

/// Refuses an output path that would overwrite or be read as part of the library.
fn check_output(root: &Path, out: &Path) -> Result<(), ToolError> {
    let parent = match out.parent() {
        Some(p) if !p.as_os_str().is_empty() => p,
        _ => Path::new("."),
    };
    let parent = fs::canonicalize(parent).map_err(|e| ToolError::new("the output folder", e))?;
    let name = out
        .file_name()
        .ok_or_else(|| ToolError::new("the output", "has no file name"))?;
    let extension = Path::new(name)
        .extension()
        .map(|e| e.to_string_lossy().to_lowercase());
    let is_package = matches!(extension.as_deref(), Some("ntz" | "zip"));
    if parent.join(name).starts_with(root) && !is_package {
        return Err(ToolError::new(
            "the output",
            "is inside the library and would not be a .ntz or .zip: it could be read as a score or replace a library file",
        ));
    }
    Ok(())
}

/// Removes the scores numbered in `exclude`, and a section that held one of them and holds no kept one.
fn exclude_numbers(file: &mut SidecarFile, exclude: &[(u32, u32)]) -> Result<(), ToolError> {
    let excluded = |n: u32| exclude.iter().any(|&(a, b)| (a..=b).contains(&n));
    let dropped: Vec<u32> = file
        .scores
        .iter()
        .filter_map(|e| e.number)
        .filter(|&n| excluded(n))
        .collect();
    file.scores.retain(|e| !e.number.is_some_and(excluded));
    let layout = file
        .layout()
        .map_err(|e| ToolError::new("reading the layout", e))?;
    if let Some(mut layout) = layout {
        let kept: Vec<u32> = file.scores.iter().filter_map(|e| e.number).collect();
        layout.sections.retain(|s| {
            let range = s.from..=s.to;
            !(dropped.iter().any(|n| range.contains(n)) && !kept.iter().any(|n| range.contains(n)))
        });
        file.layout = Some(
            serde_json::to_value(layout)
                .map_err(|e| ToolError::new("serializing the layout", e))?,
        );
    }
    Ok(())
}

/// Writes the entries, sorted, to a temporary file beside `out`, runs the archive checks that
/// `check` and `unpack` run on it, and only then renames it over `out`. Returns the problems
/// found, in which case nothing is written under `out`.
fn write_package(
    out: &Path,
    files: &BTreeMap<String, Item>,
    library_json: &[u8],
) -> Result<Vec<String>, ToolError> {
    let ctx = "writing the package";
    let (file, temp) = create_temp(out).map_err(|e| ToolError::new(ctx, e))?;
    let result = write_entries(file, files, library_json).and_then(|()| {
        let written = File::open(&temp).map_err(|e| e.to_string())?;
        let mut archive = ZipArchive::new(written).map_err(|e| e.to_string())?;
        let mut problems = archive_problems(&mut archive);
        problems.extend(source_problems(&archive));
        if problems.is_empty() {
            fs::rename(&temp, out).map_err(|e| e.to_string())?;
        }
        Ok(problems)
    });
    match result {
        Ok(problems) => {
            if !problems.is_empty() {
                let _ = fs::remove_file(&temp);
            }
            Ok(problems)
        }
        Err(e) => {
            // The file is ours: it was just created.
            let _ = fs::remove_file(&temp);
            Err(ToolError::new(ctx, e))
        }
    }
}

/// Creates a new file beside `out` with a name nobody has taken.
pub(crate) fn create_temp(out: &Path) -> io::Result<(File, PathBuf)> {
    let name = out
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_default();
    let pid = std::process::id();
    for n in 0..1000 {
        let suffix = if n == 0 {
            String::new()
        } else {
            format!(".{n}")
        };
        let path = out.with_file_name(format!(".{name}.{pid}{suffix}.tmp"));
        match File::options().write(true).create_new(true).open(&path) {
            Ok(file) => return Ok((file, path)),
            Err(e) if e.kind() == io::ErrorKind::AlreadyExists => {}
            Err(e) => return Err(e),
        }
    }
    Err(io::Error::new(
        io::ErrorKind::AlreadyExists,
        "no free temporary file name",
    ))
}

fn write_entries(
    file: File,
    files: &BTreeMap<String, Item>,
    library_json: &[u8],
) -> Result<(), String> {
    let mut zip = ZipWriter::new(file);
    for (name, item) in files {
        // PDFs and PNGs are already compressed; JSON is not.
        let method = if name.ends_with(".json") {
            CompressionMethod::Deflated
        } else {
            CompressionMethod::Stored
        };
        let options = SimpleFileOptions::default()
            .compression_method(method)
            .last_modified_time(DateTime::default())
            .unix_permissions(0o644);
        zip.start_file(name, options).map_err(|e| e.to_string())?;
        match &item.path {
            Some(path) => {
                let mut input = File::open(path).map_err(|e| format!("{name:?}: {e}"))?;
                let (size, sha) =
                    copy_hashed(&mut input, &mut zip).map_err(|e| format!("{name:?}: {e}"))?;
                if item
                    .expect
                    .as_ref()
                    .is_some_and(|(s, h)| *s != size || *h != sha)
                {
                    return Err(format!("{name:?} changed since it was checked"));
                }
            }
            None => zip.write_all(library_json).map_err(|e| e.to_string())?,
        }
    }
    zip.finish().map_err(|e| e.to_string())?;
    Ok(())
}

/// Copies everything from `input` to `output`, returning its size and SHA-256.
fn copy_hashed(input: &mut impl Read, output: &mut impl Write) -> io::Result<(u64, String)> {
    let mut hasher = Sha256::new();
    let mut size = 0u64;
    let mut buffer = [0u8; 8192];
    loop {
        let n = input.read(&mut buffer)?;
        if n == 0 {
            return Ok((size, hex(&hasher.finalize())));
        }
        hasher.update(&buffer[..n]);
        output.write_all(&buffer[..n])?;
        size += n as u64;
    }
}

/// Extracts `package` into a new or empty `folder`.
///
/// # Errors
/// Returns an error when the package is unsafe or the folder is not empty;
/// nothing it created stays behind.
pub fn unpack(package: &Path, folder: &Path) -> Result<(), ToolError> {
    let ctx = format!("unpacking {}", package.display());
    let file = File::open(package).map_err(|e| ToolError::new(&ctx, e))?;
    let mut archive = ZipArchive::new(file).map_err(|e| ToolError::new(&ctx, e))?;
    let mut problems = archive_problems(&mut archive);
    if problems.is_empty() {
        problems = source_problems(&archive);
    }
    if !problems.is_empty() {
        return Err(ToolError::new(&ctx, problems.join("; ")));
    }
    match fs::read_dir(folder) {
        Ok(mut list) => {
            if list.next().is_some() {
                return Err(ToolError::new(
                    &ctx,
                    format!("{} is not empty", folder.display()),
                ));
            }
        }
        Err(e) if e.kind() == io::ErrorKind::NotFound => {}
        Err(e) => return Err(ToolError::new(&ctx, e)),
    }
    extract_or_undo(&mut archive, folder).map_err(|e| ToolError::new(&ctx, e))
}

/// Extracts the archive into `folder`; after a failure, nothing this created stays.
fn extract_or_undo(archive: &mut ZipArchive<File>, folder: &Path) -> Result<(), String> {
    let mut created = Vec::new();
    let result = extract(archive, folder, &mut created);
    if result.is_err() {
        // Only what this run created, newest first; a folder that is not empty stays.
        for path in created.iter().rev() {
            if fs::remove_file(path).is_err() {
                let _ = fs::remove_dir(path);
            }
        }
    }
    result
}

fn extract(
    archive: &mut ZipArchive<File>,
    folder: &Path,
    created: &mut Vec<PathBuf>,
) -> Result<(), String> {
    make_dir(folder, created)?;
    for i in 0..archive.len() {
        let mut entry = archive.by_index(i).map_err(|e| e.to_string())?;
        let name = entry.name().map_err(|e| e.to_string())?.into_owned();
        extract_entry(&mut entry, &name, folder, created)?;
        // A file system may fold a name that `source_problems` let through, such as `sources.`.
        if fs::symlink_metadata(folder.join(SOURCES_DIR)).is_ok() {
            return Err(format!(
                "unsafe name {name:?}: it comes out as {SOURCES_DIR}, which a package must not bring"
            ));
        }
    }
    Ok(())
}

/// Extracts one entry into `folder`.
fn extract_entry(
    entry: &mut ZipFile<'_, File>,
    name: &str,
    folder: &Path,
    created: &mut Vec<PathBuf>,
) -> Result<(), String> {
    let mut target = folder.to_owned();
    for part in name.split('/').filter(|part| !part.is_empty()) {
        // A second guard after `archive_problems`: exactly one plain name.
        let mut parts = Path::new(part).components();
        match (parts.next(), parts.next()) {
            (Some(Component::Normal(_)), None) => target.push(part),
            _ => return Err(format!("unsafe name {name:?}")),
        }
    }
    if entry.is_dir() {
        return make_dir(&target, created);
    }
    if let Some(parent) = target.parent() {
        make_dir(parent, created)?;
    }
    let mut out = File::options()
        .write(true)
        .create_new(true)
        .open(&target)
        .map_err(|e| format!("{name}: {e}"))?;
    created.push(target);
    let size = entry.size();
    copy_declared(entry, size, &mut |chunk| {
        out.write_all(chunk).map_err(|e| e.to_string())
    })
    .map_err(|e| format!("{name}: {e}"))
}

/// Creates `dir` and the missing folders above it, recording each one made.
fn make_dir(dir: &Path, created: &mut Vec<PathBuf>) -> Result<(), String> {
    if dir.as_os_str().is_empty() || dir.is_dir() {
        return Ok(());
    }
    if let Some(parent) = dir.parent() {
        make_dir(parent, created)?;
    }
    fs::create_dir(dir).map_err(|e| format!("{}: {e}", dir.display()))?;
    created.push(dir.to_owned());
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_score_that_changed_since_the_check_fails_the_pack_and_leaves_the_output_alone() {
        let dir = tempfile::tempdir().expect("tmp");
        let score = dir.path().join("a.pdf");
        fs::write(&score, b"changed after the check").expect("write");
        let mut files = BTreeMap::new();
        files.insert(SIDECAR_FILE.to_owned(), Item::default());
        files.insert(
            "a.pdf".to_owned(),
            Item {
                path: Some(score),
                expect: Some((3, "00".repeat(32))),
            },
        );
        let out = dir.path().join("out.ntz");
        fs::write(&out, b"old").expect("old");
        assert!(write_package(&out, &files, b"{}").is_err());
        assert_eq!(fs::read(&out).expect("old"), b"old");
        let left = fs::read_dir(dir.path()).expect("list").count();
        assert_eq!(left, 2, "no temporary file stays");
    }

    #[test]
    fn an_entry_that_comes_out_as_sources_is_undone_and_named() {
        // Other file systems fold `sources.` or `SOURCES` to `sources`. This one does not, so the
        // entry has the plain name, and only the check on disk is run.
        for name in ["sources/x.ly", "sources/", "sources"] {
            let dir = tempfile::tempdir().expect("tmp");
            let path = dir.path().join("a.ntz");
            let mut zip = ZipWriter::new(File::create(&path).expect("create"));
            let options = SimpleFileOptions::default();
            zip.start_file("a.pdf", options).expect("start");
            if name.ends_with('/') {
                zip.add_directory(name, options).expect("folder");
            } else {
                zip.start_file(name, options).expect("start");
            }
            zip.finish().expect("finish");
            let mut archive = ZipArchive::new(File::open(&path).expect("open")).expect("zip");
            let folder = dir.path().join("out");
            let error = extract_or_undo(&mut archive, &folder).expect_err(name);
            assert!(error.contains(&format!("{name:?}")), "{error}");
            assert!(!folder.exists(), "{name}: nothing stays");
        }
    }

    #[test]
    fn a_relative_folder_has_an_empty_parent_that_needs_no_creating() {
        // `notae unpack a.ntz lib` makes `lib`, whose parent is the empty path.
        let mut created = Vec::new();
        assert_eq!(make_dir(Path::new(""), &mut created), Ok(()));
        assert!(created.is_empty());
    }
}
