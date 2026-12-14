//! Drawings on a set's pieces. Each set item has at most one overlay, stored as
//! `overlays/<set id>/<item id>.json`; the library PDF is never written. Coordinates and widths
//! are fractions (0–1) of the page's width and height, so they survive rotation and zoom.

#![forbid(unsafe_code)]

use std::io;
use std::sync::Arc;

use serde::{Deserialize, Serialize};

use crate::data_files::DataFiles;

const SCHEMA_VERSION: u64 = 1;

/// How a stroke is drawn.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Enum)]
#[serde(rename_all = "snake_case")]
pub enum Tool {
    /// An opaque pen line.
    Pen,
    /// A wide translucent line.
    Highlighter,
}

/// One pen or highlighter line.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Stroke {
    /// Pen or highlighter.
    pub tool: Tool,
    /// ARGB colour.
    pub color: u32,
    /// Line width as a fraction of the page width.
    pub width: f32,
    /// `x0, y0, x1, y1, …` as fractions of the page.
    pub points: Vec<f32>,
}

/// A typed note placed on the page.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct TextBox {
    /// Left edge, as a fraction of the page width.
    pub x: f32,
    /// Top edge, as a fraction of the page height.
    pub y: f32,
    /// The text.
    pub text: String,
    /// Text size as a fraction of the page width.
    pub size: f32,
}

/// The drawings on one page.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct PageOverlay {
    /// Zero-based page index.
    pub page: u32,
    /// Lines, oldest first.
    pub strokes: Vec<Stroke>,
    /// Text boxes.
    pub texts: Vec<TextBox>,
}

/// The drawings on one set item.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize, uniffi::Record)]
pub struct Overlay {
    /// The content key of the PDF they were drawn on; a different key means the PDF changed.
    pub content_key: String,
    /// Pages with drawings.
    pub pages: Vec<PageOverlay>,
    /// When the drawings last changed, in unix ms; 0 in a file from before sync. The core stamps
    /// it when it saves the drawings, so the apps leave it as it is.
    #[serde(default)]
    #[uniffi(default = 0)]
    pub modified: i64,
}

impl Overlay {
    /// No strokes and no text on any page.
    #[must_use]
    pub fn is_empty(&self) -> bool {
        self.pages
            .iter()
            .all(|page| page.strokes.is_empty() && page.texts.is_empty())
    }
}

#[derive(Serialize, Deserialize)]
struct OverlayFile {
    schema_version: u64,
    #[serde(flatten)]
    overlay: Overlay,
}

/// The overlay files in the app's data.
#[derive(Debug, Clone)]
pub struct OverlayStore {
    files: Arc<dyn DataFiles>,
}

const DIR: &str = "overlays";

/// Set and item ids are generated hex strings; anything else (from an imported file) could
/// name a path outside the folder.
fn safe_id(id: &str) -> bool {
    !id.is_empty()
        && id
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || c == '-' || c == '_')
}

impl OverlayStore {
    /// A store keeping its files under `overlays/` in `files`.
    #[must_use]
    pub fn new(files: Arc<dyn DataFiles>) -> Self {
        Self { files }
    }

    fn set_dir(set_id: &str) -> Option<String> {
        safe_id(set_id).then(|| format!("{DIR}/{set_id}"))
    }

    fn file(set_id: &str, item_id: &str) -> Option<String> {
        if !safe_id(item_id) {
            return None;
        }
        Self::set_dir(set_id).map(|dir| format!("{dir}/{item_id}.json"))
    }

    /// The item's drawings; `None` when it has none or its file is unreadable.
    #[must_use]
    pub fn get(&self, set_id: &str, item_id: &str) -> Option<Overlay> {
        let bytes = self.files.read(&Self::file(set_id, item_id)?).ok()??;
        let file: OverlayFile = serde_json::from_slice(&bytes).ok()?;
        Some(file.overlay)
    }

    /// Whether the item has drawings.
    #[must_use]
    pub fn has(&self, set_id: &str, item_id: &str) -> bool {
        self.get(set_id, item_id).is_some()
    }

    /// Saves the item's drawings, with the `modified` time they carry; an empty overlay removes
    /// the file.
    ///
    /// # Errors
    ///
    /// An invalid id, or the I/O error from writing the file.
    pub fn put(&self, set_id: &str, item_id: &str, overlay: &Overlay) -> io::Result<()> {
        let name = Self::file(set_id, item_id)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid overlay id"))?;
        if overlay.is_empty() {
            return self.files.remove(&name);
        }
        let file = OverlayFile {
            schema_version: SCHEMA_VERSION,
            overlay: overlay.clone(),
        };
        let text = serde_json::to_string(&file).map_err(io::Error::other)?;
        self.files.write(&name, text.as_bytes())
    }

    /// Deletes the item's drawings, if any.
    pub fn remove_item(&self, set_id: &str, item_id: &str) {
        if let Some(name) = Self::file(set_id, item_id) {
            let _ = self.files.remove(&name);
        }
    }

    /// Deletes every drawing in the set.
    pub fn remove_set(&self, set_id: &str) {
        if let Some(dir) = Self::set_dir(set_id) {
            let _ = self.files.remove_all(&dir);
        }
    }

    /// Whether any item of the set has a drawings file; cheaper than [`Self::all_for`].
    #[must_use]
    pub fn has_any(&self, set_id: &str) -> bool {
        Self::set_dir(set_id)
            .and_then(|dir| self.files.list(&dir).ok())
            .is_some_and(|names| names.iter().any(|name| name.ends_with(".json")))
    }

    /// Every item of the set with drawings, as `(item id, overlay)`, sorted by item id.
    #[must_use]
    pub fn all_for(&self, set_id: &str) -> Vec<(String, Overlay)> {
        let Some(names) = Self::set_dir(set_id).and_then(|dir| self.files.list(&dir).ok()) else {
            return Vec::new();
        };
        let mut all: Vec<(String, Overlay)> = names
            .iter()
            .filter_map(|name| {
                let item_id = name.strip_suffix(".json")?;
                let overlay = self.get(set_id, item_id)?;
                Some((item_id.to_owned(), overlay))
            })
            .collect();
        all.sort_by(|a, b| a.0.cmp(&b.0));
        all
    }
}
