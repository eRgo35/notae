//! `notae clean`: removes what `notae build` writes.

use std::fs;
use std::path::{Path, PathBuf};

use notae_domain::{
    SIDECAR_DIR, SIDECAR_FILE, SIDECAR_NOTATION, SIDECAR_THUMBNAILS, SidecarFile, is_notation_file,
};

use crate::build::{CSV_NAME, LAYOUT_NAME, STAGING_DIR, is_sha256, no_library};
use crate::{Report, ToolError, size_text};

/// Removes library.json, the thumbnails, the drawings and the staging folder, and then `.notae/`
/// if that leaves it empty. Links and files that `build` does not write stay.
///
/// # Errors
/// Returns an error when the folder is not a library, when `.notae` or the staging folder is a
/// link, when library.json is not one that `build` wrote, or when a file cannot be removed.
pub fn clean(library: &Path) -> Result<Report, ToolError> {
    let has = |name: &str| fs::symlink_metadata(library.join(name)).is_ok();
    if !has(SIDECAR_DIR) && !has(STAGING_DIR) {
        if !has(CSV_NAME) && !has(LAYOUT_NAME) {
            return Err(no_library(library, "is not a library"));
        }
        return Ok(Report {
            notes: vec!["Nothing to remove.".to_owned()],
            ..Report::default()
        });
    }
    for name in [SIDECAR_DIR, STAGING_DIR] {
        if fs::symlink_metadata(library.join(name)).is_ok_and(|m| m.file_type().is_symlink()) {
            return Err(ToolError::new(
                name,
                "is a symbolic link; nothing was removed",
            ));
        }
    }
    if has(SIDECAR_FILE) {
        let path = library.join(SIDECAR_FILE);
        let ours = is_file(&path)
            && fs::read(&path)
                .is_ok_and(|bytes| serde_json::from_slice::<SidecarFile>(&bytes).is_ok());
        if !ours {
            return Err(ToolError::new(
                SIDECAR_FILE,
                "is not one that `notae build` wrote; nothing was removed",
            ));
        }
    }
    let sidecar = library.join(SIDECAR_DIR);
    let mut index = vec![library.join(SIDECAR_FILE), sidecar.join("library.json.tmp")];
    index.retain(|path| is_file(path));
    let mut thumbnails = list(&library.join(SIDECAR_THUMBNAILS))?;
    thumbnails.retain(|path| {
        let name = path.file_name().unwrap_or_default().to_string_lossy();
        name.strip_suffix(".png").is_some_and(is_sha256) && is_file(path)
    });
    let mut folders = list(&library.join(SIDECAR_NOTATION))?;
    folders.retain(|path| {
        is_sha256(&path.file_name().unwrap_or_default().to_string_lossy()) && is_folder(path)
    });
    let mut drawings = Vec::new();
    for folder in &folders {
        drawings.extend(list(folder)?);
    }
    drawings.retain(|path| {
        is_notation_file(&path.file_name().unwrap_or_default().to_string_lossy()) && is_file(path)
    });

    let mut removed = Vec::new();
    let mut freed = 0;
    for (files, what) in [
        (index, "library.json"),
        (thumbnails, "thumbnail"),
        (drawings, "drawing"),
    ] {
        for path in &files {
            freed += size(path)?;
            fs::remove_file(path).map_err(|e| ToolError::new(&path.display().to_string(), e))?;
        }
        match files.len() {
            0 => {}
            _ if what == "library.json" => removed.push(what.to_owned()),
            1 => removed.push(format!("1 {what}")),
            n => removed.push(format!("{n} {what}s")),
        }
    }
    let staging = library.join(STAGING_DIR);
    if is_folder(&staging) {
        freed += size(&staging)?;
        fs::remove_dir_all(&staging).map_err(|e| ToolError::new(STAGING_DIR, e))?;
        removed.push(STAGING_DIR.to_owned());
    }
    folders.extend([
        library.join(SIDECAR_NOTATION),
        library.join(SIDECAR_THUMBNAILS),
        sidecar.clone(),
    ]);
    for folder in folders.iter().filter(|folder| is_folder(folder)) {
        // Fails, as it should, while anything is left in it.
        let _ = fs::remove_dir(folder);
    }

    let mut report = Report::default();
    report.notes.push(if removed.is_empty() {
        "Nothing to remove.".to_owned()
    } else {
        format!(
            "Removed {}: {} freed.",
            removed.join(", "),
            size_text(freed)
        )
    });
    if is_folder(&sidecar) {
        report.notes.push(format!(
            "{SIDECAR_DIR}/ stays: it holds files that `notae build` did not write."
        ));
    }
    Ok(report)
}

/// A regular file, not a link to one.
fn is_file(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.is_file())
}

/// A folder, not a link to one.
fn is_folder(path: &Path) -> bool {
    fs::symlink_metadata(path).is_ok_and(|m| m.is_dir())
}

/// What lies in `folder`: nothing when it is missing or a link.
fn list(folder: &Path) -> Result<Vec<PathBuf>, ToolError> {
    if !is_folder(folder) {
        return Ok(Vec::new());
    }
    fs::read_dir(folder)
        .and_then(|items| items.map(|item| item.map(|item| item.path())).collect())
        .map_err(|e| ToolError::new(&format!("listing {}", folder.display()), e))
}

/// The bytes of a file, or of all files below a folder; a link counts as itself.
fn size(path: &Path) -> Result<u64, ToolError> {
    if is_folder(path) {
        return list(path)?.iter().map(|below| size(below)).sum();
    }
    fs::symlink_metadata(path)
        .map(|m| m.len())
        .map_err(|e| ToolError::new(&path.display().to_string(), e))
}
