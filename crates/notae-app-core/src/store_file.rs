//! One store file (favorites, sets, recent list, …) inside the app's [`DataFiles`].

use std::io;
use std::path::Path;
use std::sync::Arc;

use crate::data_files::{DataFiles, FsDataFiles};

/// One store file: where it lives and its name.
#[derive(Clone, Debug)]
pub struct StoreFile {
    files: Arc<dyn DataFiles>,
    name: String,
}

impl StoreFile {
    /// The file `name` in `files`.
    #[must_use]
    pub fn new(files: Arc<dyn DataFiles>, name: impl Into<String>) -> Self {
        Self {
            files,
            name: name.into(),
        }
    }

    /// For tests and old callers: [`FsDataFiles`] over the parent directory of `path`, with its
    /// file name as `name`.
    ///
    /// # Errors
    ///
    /// Returns the error from creating the directory, or `InvalidInput` for a path without a
    /// file name.
    pub fn fs(path: &Path) -> io::Result<Self> {
        let name = path
            .file_name()
            .and_then(|name| name.to_str())
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "not a file path"))?;
        let parent = match path.parent() {
            Some(parent) if !parent.as_os_str().is_empty() => parent,
            _ => Path::new("."),
        };
        Ok(Self::new(
            Arc::new(FsDataFiles::new(parent.to_path_buf())?),
            name,
        ))
    }

    /// The text, or `Ok(None)` when the file does not exist; non-UTF-8 bytes are `InvalidData`.
    pub(crate) fn try_read_text(&self) -> io::Result<Option<String>> {
        match self.files.read(&self.name)? {
            Some(bytes) => String::from_utf8(bytes)
                .map(Some)
                .map_err(|error| io::Error::new(io::ErrorKind::InvalidData, error)),
            None => Ok(None),
        }
    }

    /// The text; missing, unreadable or non-UTF-8 is `None`.
    #[must_use]
    pub fn read_text(&self) -> Option<String> {
        self.try_read_text().ok().flatten()
    }

    /// Replaces the file atomically.
    ///
    /// # Errors
    ///
    /// Returns the error from writing.
    pub fn write_text(&self, text: &str) -> io::Result<()> {
        self.files.write(&self.name, text.as_bytes())
    }

    /// Writes `text` as [`Self::write_text`] does. A file already there that `parses` rejects
    /// (damaged, or from a newer Notae) is first kept as `<name>.corrupt`, unless one is kept
    /// already, so a change never destroys what may still be recovered.
    ///
    /// # Errors
    ///
    /// Returns the error from keeping the old file or writing the new one.
    pub fn replace_text(&self, text: &str, parses: impl FnOnce(&str) -> bool) -> io::Result<()> {
        if let Ok(Some(old)) = self.files.read(&self.name)
            && !String::from_utf8(old.clone()).is_ok_and(|old| parses(&old))
        {
            let aside = format!("{}.corrupt", self.name);
            if !matches!(self.files.read(&aside), Ok(Some(_))) {
                self.files.write(&aside, &old)?;
            }
        }
        self.write_text(text)
    }

    /// Deletes the file; missing is not an error.
    ///
    /// # Errors
    ///
    /// Returns the error from removing it.
    pub fn remove(&self) -> io::Result<()> {
        self.files.remove(&self.name)
    }
}
