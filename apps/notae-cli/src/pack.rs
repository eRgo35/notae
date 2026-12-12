//! Writing and reading `.ntz` packages.

use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::{self, Write};
use std::path::{Component, Path, PathBuf};

use notae_domain::{SIDECAR_DIR, SIDECAR_FILE, SIDECAR_THUMBNAILS, SidecarFile};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, DateTime, ZipArchive, ZipWriter};

use crate::check::{FontChecker, archive_problems, check_with, copy_declared};
use crate::pages::PageCounter;
use crate::{Report, ToolError};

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
    check_output(&root, out)?;
    if !library.join(SIDECAR_FILE).is_file() {
        return Ok(Report {
            errors: vec![format!("no {SIDECAR_FILE}: run `notae build` first")],
            warnings: Vec::new(),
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
    let mut files: BTreeMap<String, Option<PathBuf>> = BTreeMap::new();
    files.insert(SIDECAR_FILE.to_owned(), None);
    for entry in &file.scores {
        files.insert(entry.path.clone(), Some(library.join(&entry.path)));
        let thumbnail = format!("{SIDECAR_THUMBNAILS}/{}.png", entry.sha256);
        if library.join(&thumbnail).is_file() {
            files.insert(thumbnail.clone(), Some(library.join(thumbnail)));
        }
        let notation = format!("{SIDECAR_DIR}/notation/{}", entry.sha256);
        list_files(library, &notation, &mut files).map_err(|e| ToolError::new(ctx, e))?;
    }
    write_package(out, &files, &json)?;
    Ok(report)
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

/// Removes the scores numbered in `exclude`, and the sections left with none of the kept ones.
fn exclude_numbers(file: &mut SidecarFile, exclude: &[(u32, u32)]) -> Result<(), ToolError> {
    file.scores.retain(|e| {
        !e.number
            .is_some_and(|n| exclude.iter().any(|&(a, b)| (a..=b).contains(&n)))
    });
    let layout = file
        .layout()
        .map_err(|e| ToolError::new("reading the layout", e))?;
    if let Some(mut layout) = layout {
        let kept: Vec<u32> = file.scores.iter().filter_map(|e| e.number).collect();
        layout
            .sections
            .retain(|s| kept.iter().any(|n| (s.from..=s.to).contains(n)));
        file.layout = Some(
            serde_json::to_value(layout)
                .map_err(|e| ToolError::new("serializing the layout", e))?,
        );
    }
    Ok(())
}

/// Adds every regular file under `library/dir` to `files`.
fn list_files(
    library: &Path,
    dir: &str,
    files: &mut BTreeMap<String, Option<PathBuf>>,
) -> io::Result<()> {
    let list = match fs::read_dir(library.join(dir)) {
        Ok(list) => list,
        Err(e) if e.kind() == io::ErrorKind::NotFound => return Ok(()),
        Err(e) => return Err(e),
    };
    for item in list {
        let item = item?;
        let name = format!("{dir}/{}", item.file_name().to_string_lossy());
        let kind = item.file_type()?;
        if kind.is_dir() {
            list_files(library, &name, files)?;
        } else if kind.is_file() {
            files.insert(name, Some(item.path()));
        }
    }
    Ok(())
}

/// Writes the entries, sorted, to a temporary file beside `out`, then renames it over `out`.
fn write_package(
    out: &Path,
    files: &BTreeMap<String, Option<PathBuf>>,
    library_json: &[u8],
) -> Result<(), ToolError> {
    let ctx = "writing the package";
    let name = out
        .file_name()
        .map(|n| n.to_string_lossy().into_owned())
        .unwrap_or_default();
    let temp = out.with_file_name(format!(".{name}.{}.tmp", std::process::id()));
    let result = write_entries(&temp, files, library_json)
        .and_then(|()| fs::rename(&temp, out).map_err(|e| e.to_string()));
    if let Err(e) = result {
        let _ = fs::remove_file(&temp);
        return Err(ToolError::new(ctx, e));
    }
    Ok(())
}

fn write_entries(
    temp: &Path,
    files: &BTreeMap<String, Option<PathBuf>>,
    library_json: &[u8],
) -> Result<(), String> {
    let file = File::options()
        .write(true)
        .create_new(true)
        .open(temp)
        .map_err(|e| e.to_string())?;
    let mut zip = ZipWriter::new(file);
    for (name, source) in files {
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
        match source {
            Some(path) => {
                let mut input = File::open(path).map_err(|e| format!("{name}: {e}"))?;
                io::copy(&mut input, &mut zip).map_err(|e| format!("{name}: {e}"))?;
            }
            None => zip.write_all(library_json).map_err(|e| e.to_string())?,
        }
    }
    zip.finish().map_err(|e| e.to_string())?;
    Ok(())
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
    let problems = archive_problems(&mut archive);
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
    let mut created = Vec::new();
    let result = extract(&mut archive, folder, &mut created);
    if let Err(e) = result {
        // Only what this run created, newest first; a folder that is not empty stays.
        for path in created.iter().rev() {
            if fs::remove_file(path).is_err() {
                let _ = fs::remove_dir(path);
            }
        }
        return Err(ToolError::new(&ctx, e));
    }
    Ok(())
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
            make_dir(&target, created)?;
            continue;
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
        copy_declared(&mut entry, size, &mut |chunk| {
            out.write_all(chunk).map_err(|e| e.to_string())
        })
        .map_err(|e| format!("{name}: {e}"))?;
    }
    Ok(())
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
    fn a_relative_folder_has_an_empty_parent_that_needs_no_creating() {
        // `notae unpack a.ntz lib` makes `lib`, whose parent is the empty path.
        let mut created = Vec::new();
        assert_eq!(make_dir(Path::new(""), &mut created), Ok(()));
        assert!(created.is_empty());
    }
}
