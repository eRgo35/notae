//! The web's [`PlatformLibrary`]: the browser Worker unpacks a library ZIP into OPFS, hashes
//! every PDF and hands over a [`Manifest`]; the scan reads that manifest instead of the files.
//! PDFs are never read here: their text and thumbnails come later through the back-fill.

use std::io;
use std::sync::{Arc, Mutex, MutexGuard, PoisonError};

use notae_app_core::data_files::DataFiles;
use notae_app_core::platform::{DocumentContent, DocumentEntry, PlatformError, PlatformLibrary};
use notae_domain::{RelativePdfPath, SIDECAR_FILE, Sha256Digest};

/// The library root's handle on the web: there is only one, the prepared library.
pub const LIBRARY_HANDLE: &str = "opfs:library";

/// Where the manifest is kept in the data files.
const MANIFEST_FILE: &str = "web/library-manifest.json";

/// Where the library's sidecar (`.notae/library.json`) is kept in the data files.
const SIDECAR_COPY: &str = "web/library-sidecar.json";

/// Top-level folders whose PDFs are not scores, as `SafLibrary.enumerateFiles` on Android.
const SKIPPED_ROOT_DIRS: [&str; 4] = ["sources", "skany", "inne", "__MACOSX"];

/// What the Worker found in the unpacked library.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Manifest {
    /// The manifest format; only 1 exists.
    pub version: u32,
    /// The generation folder under `notae-library/` the files were unpacked into.
    pub dir: String,
    /// Every file in the library, PDFs or not.
    pub files: Vec<ManifestFile>,
}

/// One file of the unpacked library.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct ManifestFile {
    /// The library-relative path, `/`-separated.
    pub path: String,
    /// Size in bytes.
    pub size: u64,
    /// The CRC-32 the ZIP recorded.
    pub crc32: u32,
    /// Last modification, in milliseconds since the Unix epoch, when known.
    pub modified_millis: Option<i64>,
    /// The lowercase hex SHA-256 of a PDF; `None` for other files and for a PDF that could
    /// not be read.
    pub sha256: Option<String>,
}

impl Manifest {
    fn validate(&self) -> Result<(), String> {
        if self.version != 1 {
            return Err(format!("unsupported manifest version {}", self.version));
        }
        for file in &self.files {
            RelativePdfPath::new(file.path.clone()).map_err(|error| error.to_string())?;
            if let Some(hex) = &file.sha256 {
                Sha256Digest::parse(hex).map_err(|error| format!("{}: {error}", file.path))?;
            }
        }
        Ok(())
    }
}

/// Whether `path` is a PDF the scan should list: not in a skipped folder, and no part of it hidden.
fn is_listed(path: &str) -> bool {
    let skipped = path
        .split_once('/')
        .is_some_and(|(first, _)| SKIPPED_ROOT_DIRS.contains(&first));
    let hidden = path.split('/').any(|part| part.starts_with('.'));
    !skipped && !hidden && path.to_ascii_lowercase().ends_with(".pdf")
}

/// The library the browser prepared, kept in the data files so it outlives a reload.
pub struct PreparedLibrary {
    files: Arc<dyn DataFiles>,
    manifest: Mutex<Option<Manifest>>,
}

impl PreparedLibrary {
    /// Reads `web/library-manifest.json`; missing or unparsable → no library (logged).
    pub fn load(files: Arc<dyn DataFiles>) -> Self {
        let manifest = match files.read(MANIFEST_FILE) {
            Ok(Some(bytes)) => serde_json::from_slice::<Manifest>(&bytes)
                .map_err(|error| error.to_string())
                .and_then(|manifest| manifest.validate().map(|()| manifest))
                .inspect_err(|error| eprintln!("notae: ignoring {MANIFEST_FILE}: {error}"))
                .ok(),
            Ok(None) => None,
            Err(error) => {
                eprintln!("notae: cannot read {MANIFEST_FILE}: {error}");
                None
            }
        };
        Self {
            files,
            manifest: Mutex::new(manifest),
        }
    }

    /// Validates the manifest (version 1, every path a [`RelativePdfPath`], every hash 64
    /// lowercase hex characters), writes the sidecar bytes (removed when `None`) and then the
    /// manifest. A refused manifest leaves the old one in place.
    ///
    /// # Errors
    /// Why the manifest was refused or could not be saved.
    pub fn set(&self, manifest_json: &str, sidecar: Option<&[u8]>) -> Result<(), String> {
        let manifest: Manifest =
            serde_json::from_str(manifest_json).map_err(|error| error.to_string())?;
        manifest.validate()?;
        let bytes = serde_json::to_vec(&manifest).map_err(|error| error.to_string())?;
        match sidecar {
            Some(sidecar) => self.files.write(SIDECAR_COPY, sidecar),
            None => self.files.remove(SIDECAR_COPY),
        }
        .map_err(|error| error.to_string())?;
        self.files
            .write(MANIFEST_FILE, &bytes)
            .map_err(|error| error.to_string())?;
        *self.lock() = Some(manifest);
        Ok(())
    }

    /// Forgets the library: the root is lost until the next [`PreparedLibrary::set`].
    ///
    /// # Errors
    /// When the data files cannot be removed.
    pub fn clear(&self) -> io::Result<()> {
        self.files.remove(MANIFEST_FILE)?;
        *self.lock() = None;
        self.files.remove(SIDECAR_COPY)
    }

    /// The current manifest as JSON, `None` without a library.
    pub fn manifest_json(&self) -> Option<String> {
        let manifest = self.lock();
        serde_json::to_string(manifest.as_ref()?).ok()
    }

    fn lock(&self) -> MutexGuard<'_, Option<Manifest>> {
        self.manifest.lock().unwrap_or_else(PoisonError::into_inner)
    }

    /// The manifest of the root `handle`; the root is lost without one or for another handle.
    fn manifest(&self, handle: &str) -> Result<MutexGuard<'_, Option<Manifest>>, PlatformError> {
        let manifest = self.lock();
        if handle == LIBRARY_HANDLE && manifest.is_some() {
            Ok(manifest)
        } else {
            Err(PlatformError::PermissionLost)
        }
    }
}

impl PlatformLibrary for PreparedLibrary {
    fn check_root(&self, handle: String) -> Result<(), PlatformError> {
        self.manifest(&handle).map(drop)
    }

    fn enumerate(&self, handle: String) -> Result<Vec<DocumentEntry>, PlatformError> {
        let manifest = self.manifest(&handle)?;
        Ok(manifest
            .iter()
            .flat_map(|manifest| &manifest.files)
            .filter(|file| is_listed(&file.path))
            .map(|file| DocumentEntry {
                path: file.path.clone(),
                display_name: file
                    .path
                    .rsplit('/')
                    .next()
                    .unwrap_or(&file.path)
                    .to_owned(),
                size: file.size,
                modified_millis: file.modified_millis,
            })
            .collect())
    }

    fn hash(&self, handle: String, path: String) -> Result<DocumentContent, PlatformError> {
        let manifest = self.manifest(&handle)?;
        let hex = manifest
            .iter()
            .flat_map(|manifest| &manifest.files)
            .find(|file| file.path == path)
            .and_then(|file| file.sha256.clone());
        Ok(
            hex.map_or(DocumentContent::Unreadable, |hex| DocumentContent::Sha256 {
                hex,
            }),
        )
    }

    fn read_file(&self, handle: String, path: String) -> Result<Option<Vec<u8>>, PlatformError> {
        drop(self.manifest(&handle)?);
        if path != SIDECAR_FILE {
            return Ok(None);
        }
        self.files
            .read(SIDECAR_COPY)
            .map_err(|error| PlatformError::Unavailable {
                detail: error.to_string(),
            })
    }

    fn extract_text_layer(
        &self,
        _handle: String,
        _path: String,
    ) -> Result<Option<String>, PlatformError> {
        Ok(None)
    }

    fn render_thumbnail(
        &self,
        _handle: String,
        _path: String,
        _out_png: String,
    ) -> Result<bool, PlatformError> {
        Ok(false)
    }
}
