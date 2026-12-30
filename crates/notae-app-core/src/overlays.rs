//! Drawings ("marks"). They belong to the score: at most one overlay per content key, stored as
//! `score-overlays/<content key>.json` with the library path for a relink after a rescan. A set
//! item may have its own overlay instead ("In this set only"), stored as
//! `overlays/<set id>/<item id>.json`; drawings made before scores had marks are all of this
//! kind. The library PDF is never written. Coordinates and widths are fractions (0–1) of the
//! page's width and height, so they survive rotation and zoom.

#![forbid(unsafe_code)]

use std::io;
use std::sync::Arc;

use notae_domain::NotationKind;
use serde::{Deserialize, Serialize};

use crate::data_files::DataFiles;

const SCHEMA_VERSION: u64 = 1;

/// The first page number of the lines of native notation; pages of a PDF are all before it.
pub const FIRST_LINE_PAGE: u32 = 200_000_000;

/// The page numbers one drawing's lines may take.
const LINES_PER_DRAWING: u32 = 100_000;

/// The page number of the first line of the drawing of `kind` at `width_mm`. Lines break in other
/// places at another width, so marks belong to the lines of one drawing. They are pages like any
/// other to a version of Notae that does not know them, which keeps them.
#[must_use]
pub fn line_pages(kind: NotationKind, width_mm: Option<u32>) -> u32 {
    let kind = match kind {
        NotationKind::Chant => FIRST_LINE_PAGE,
        NotationKind::Modern => 2 * FIRST_LINE_PAGE,
    };
    kind + width_mm.unwrap_or(0).min(1_000) * LINES_PER_DRAWING
}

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
    /// Zero-based page index, or a line of native notation ([`line_pages`]).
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

/// The marks on one score, by content key, with its library path; also an export file's and a
/// sync record's entry.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ScoreOverlay {
    /// The content key of the score; the file is named after it.
    pub key: String,
    /// Library-relative path, used to re-link the marks after a rescan.
    pub path: String,
    /// The marks.
    pub overlay: Overlay,
}

#[derive(Serialize, Deserialize)]
struct ScoreOverlayFile {
    schema_version: u64,
    path: String,
    #[serde(flatten)]
    overlay: Overlay,
}

/// The overlay files in the app's data.
#[derive(Debug, Clone)]
pub struct OverlayStore {
    files: Arc<dyn DataFiles>,
}

const DIR: &str = "overlays";
const SCORE_DIR: &str = "score-overlays";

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

    /// Whether the item has marks of its own (it is "In this set only"), even none yet.
    #[must_use]
    pub fn has(&self, set_id: &str, item_id: &str) -> bool {
        self.get(set_id, item_id).is_some()
    }

    /// Whether the item has a drawings file, readable or not.
    #[must_use]
    pub fn has_file(&self, set_id: &str, item_id: &str) -> bool {
        Self::file(set_id, item_id).is_some_and(|name| self.files.exists(&name).unwrap_or(false))
    }

    /// Saves the item's drawings, with the `modified` time they carry. An empty overlay is kept:
    /// the item is "In this set only" with no marks yet; [`Self::remove_item`] deletes it.
    ///
    /// # Errors
    ///
    /// An invalid id, or the I/O error from writing the file.
    pub fn put(&self, set_id: &str, item_id: &str, overlay: &Overlay) -> io::Result<()> {
        let name = Self::file(set_id, item_id)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid overlay id"))?;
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

    fn score_file(key: &str) -> Option<String> {
        safe_id(key).then(|| format!("{SCORE_DIR}/{key}.json"))
    }

    fn read_score(&self, key: &str) -> Option<ScoreOverlayFile> {
        let bytes = self.files.read(&Self::score_file(key)?).ok()??;
        serde_json::from_slice(&bytes).ok()
    }

    /// The marks on the score with content key `key`; `None` when it has none or its file is
    /// unreadable.
    #[must_use]
    pub fn get_score(&self, key: &str) -> Option<Overlay> {
        self.read_score(key).map(|file| file.overlay)
    }

    /// Whether the score has marks, without reading them.
    #[must_use]
    pub fn has_score(&self, key: &str) -> bool {
        Self::score_file(key).is_some_and(|name| self.files.exists(&name).unwrap_or(false))
    }

    /// Saves the marks on the score with content key `key` at library `path`, with the
    /// `modified` time they carry; an empty overlay removes the file.
    ///
    /// # Errors
    ///
    /// An invalid key, or the I/O error from writing the file.
    pub fn put_score(&self, key: &str, path: &str, overlay: &Overlay) -> io::Result<()> {
        let name = Self::score_file(key)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid score key"))?;
        if overlay.is_empty() {
            return self.files.remove(&name);
        }
        let file = ScoreOverlayFile {
            schema_version: SCHEMA_VERSION,
            path: path.to_owned(),
            overlay: overlay.clone(),
        };
        let text = serde_json::to_string(&file).map_err(io::Error::other)?;
        self.files.write(&name, text.as_bytes())
    }

    /// Deletes the score's marks, if any.
    ///
    /// # Errors
    ///
    /// An invalid key, or the I/O error from removing the file.
    pub fn remove_score(&self, key: &str) -> io::Result<()> {
        let name = Self::score_file(key)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidInput, "invalid score key"))?;
        self.files.remove(&name)
    }

    /// Every score with marks, sorted by content key.
    #[must_use]
    pub fn all_scores(&self) -> Vec<ScoreOverlay> {
        let Ok(names) = self.files.list(SCORE_DIR) else {
            return Vec::new();
        };
        let mut all: Vec<ScoreOverlay> = names
            .iter()
            .filter_map(|name| {
                let key = name.strip_suffix(".json")?;
                let file = self.read_score(key)?;
                Some(ScoreOverlay {
                    key: key.to_owned(),
                    path: file.path,
                    overlay: file.overlay,
                })
            })
            .collect();
        all.sort_by(|a, b| a.key.cmp(&b.key));
        all
    }

    /// Moves the marks on `old_key` to `new_key` (the PDF at their path changed). When
    /// `new_key` has marks too, the old ones join them page by page and the later `modified`
    /// is kept; strokes and texts already there are not added again, so a repeated relink
    /// changes nothing. Returns whether marks were moved: `false` when the old file could not
    /// be removed.
    pub fn relink_score(&self, old_key: &str, new_key: &str) -> bool {
        let Some(file) = self.read_score(old_key) else {
            return false;
        };
        let moved = match self.get_score(new_key) {
            Some(mut target) => {
                for page in file.overlay.pages {
                    match target.pages.iter_mut().find(|own| own.page == page.page) {
                        Some(own) => {
                            for stroke in page.strokes {
                                if !own.strokes.contains(&stroke) {
                                    own.strokes.push(stroke);
                                }
                            }
                            for text in page.texts {
                                if !own.texts.contains(&text) {
                                    own.texts.push(text);
                                }
                            }
                        }
                        None => target.pages.push(page),
                    }
                }
                target.pages.sort_by_key(|page| page.page);
                target.modified = target.modified.max(file.overlay.modified);
                target
            }
            None => file.overlay,
        };
        if let Err(error) = self.put_score(new_key, &file.path, &moved) {
            eprintln!("notae: cannot move the score's marks: {error}");
            return false;
        }
        if let Err(error) = self.remove_score(old_key) {
            eprintln!("notae: cannot remove the score's old marks: {error}");
            return false;
        }
        true
    }
}
