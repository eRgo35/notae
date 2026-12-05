//! Private cache of first-page thumbnails, one PNG per content key.

#![forbid(unsafe_code)]

use std::collections::HashSet;
use std::fs;
use std::io;
use std::path::Path;
use std::sync::Arc;

use crate::data_files::DataFiles;
use crate::pdf_pages::PdfError;

/// Width in pixels thumbnails are rendered at.
pub const THUMBNAIL_WIDTH_PX: i32 = 400;

const DIR: &str = "thumbnails";

/// The `thumbnails/<sha256>.png` files in the app's data.
#[derive(Debug, Clone)]
pub struct ThumbnailCache {
    files: Arc<dyn DataFiles>,
}

fn is_content_key(text: &str) -> bool {
    text.len() == 64
        && text
            .bytes()
            .all(|byte| matches!(byte, b'0'..=b'9' | b'a'..=b'f'))
}

fn name_for(note_key: &str) -> Option<String> {
    is_content_key(note_key).then(|| format!("{DIR}/{note_key}.png"))
}

impl ThumbnailCache {
    /// A cache keeping its files under `thumbnails/` in `files`.
    #[must_use]
    pub fn new(files: Arc<dyn DataFiles>) -> Self {
        Self { files }
    }

    /// What the UI loads the thumbnail for `note_key` from (an absolute path on Android), when
    /// it has been rendered.
    #[must_use]
    pub fn locator(&self, note_key: &str) -> Option<String> {
        let name = name_for(note_key)?;
        self.files
            .exists(&name)
            .is_ok_and(|found| found)
            .then(|| self.files.locator(&name))
    }

    /// [`Self::locator`] for a key already known to be rendered (see [`Self::rendered_keys`]),
    /// without checking the file again.
    pub(crate) fn locator_unchecked(&self, note_key: &str) -> Option<String> {
        name_for(note_key).map(|name| self.files.locator(&name))
    }

    /// The content keys whose thumbnail has been rendered, read from the directory in one pass,
    /// so a snapshot of many rows does not check each file. Empty when the directory cannot be
    /// read, as [`Self::locator`] finds nothing then.
    #[must_use]
    pub fn rendered_keys(&self) -> HashSet<String> {
        let Ok(names) = self.files.list(DIR) else {
            return HashSet::new();
        };
        names
            .iter()
            .filter_map(|name| {
                let key = name.strip_suffix(".png")?;
                is_content_key(key).then(|| key.to_owned())
            })
            .collect()
    }

    /// Keeps `png` as the thumbnail for `note_key`.
    ///
    /// # Errors
    ///
    /// A platform error for anything but a content key, or when the bytes cannot be written.
    pub fn store(&self, note_key: &str, png: &[u8]) -> Result<(), PdfError> {
        let name = name_for(note_key)
            .ok_or_else(|| PdfError::Platform(format!("not a content key: {note_key}")))?;
        self.files
            .write(&name, png)
            .map_err(|error| PdfError::Platform(format!("cannot store thumbnail: {error}")))
    }

    /// Returns the cached thumbnail's locator, rendering it with `render` when missing.
    ///
    /// `render` writes a PNG to the path it is given and returns `Ok(true)`, or
    /// `Ok(false)` when the document has nothing to show. Anything but `Ok(true)`
    /// removes the partial file. When the data has no file paths (the web), `render` is not
    /// called and the result is `Ok(None)`; the thumbnail is stored later.
    ///
    /// # Errors
    ///
    /// Returns the render error, or a platform error when the file cannot be moved into place.
    pub fn ensure(
        &self,
        note_key: &str,
        render: impl FnOnce(&Path) -> Result<bool, PdfError>,
    ) -> Result<Option<String>, PdfError> {
        let Some(name) = name_for(note_key) else {
            return Ok(None);
        };
        if let Some(locator) = self.locator(note_key) {
            return Ok(Some(locator));
        }
        let Some(path) = self.files.path(&name) else {
            return Ok(None);
        };
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)
                .map_err(|error| PdfError::Platform(format!("cannot store thumbnail: {error}")))?;
        }
        let partial = path.with_extension("png.part");
        let outcome = render(&partial);
        if !matches!(outcome, Ok(true)) {
            let _ = fs::remove_file(&partial);
            return outcome.map(|_| None);
        }
        if let Err(error) = fs::File::open(&partial).and_then(|file| file.sync_all()) {
            let _ = fs::remove_file(&partial);
            return Err(PdfError::Platform(format!(
                "cannot flush thumbnail: {error}"
            )));
        }
        fs::rename(&partial, &path).map_err(|error| {
            let _ = fs::remove_file(&partial);
            PdfError::Platform(format!("cannot store thumbnail: {error}"))
        })?;
        Ok(Some(self.files.locator(&name)))
    }

    /// Removes an undecodable thumbnail (for example one truncated by an unclean shutdown) so
    /// the next rescan renders it again.
    pub fn discard(&self, note_key: &str) {
        if let Some(name) = name_for(note_key) {
            let _ = self.files.remove(&name);
        }
    }

    /// Deletes thumbnails whose key is not in `keep`, and stray partial (`.png.part`, `.tmp`) files.
    ///
    /// # Errors
    ///
    /// Returns the error from listing or removing files.
    pub fn prune(&self, keep: &HashSet<String>) -> io::Result<usize> {
        let mut removed = 0;
        for name in self.files.list(DIR)? {
            let stale = match name.strip_suffix(".png") {
                Some(key) => !keep.contains(key),
                None => name.ends_with(".png.part") || name.ends_with(".tmp"),
            };
            if stale && self.files.remove(&format!("{DIR}/{name}")).is_ok() {
                removed += 1;
            }
        }
        Ok(removed)
    }
}
