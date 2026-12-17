//! The export file that carries favorites, sets, score notes, drawings and bar notes to another install: build it, parse it, and
//! plan and apply an import.

#![forbid(unsafe_code)]

use std::collections::HashSet;

use serde::{Deserialize, Serialize};
use serde_json::Value;
use thiserror::Error;

use crate::bar_notes::{BarNote, BarNotes};
use crate::favorites::{Favorites, PieceRef};
use crate::overlays::{Overlay, ScoreOverlay};
use crate::recent::is_content_key;
use crate::score_notes::{ScoreNote, ScoreNotes};
use crate::sets::{Set, SetStore};
use crate::share::{SharedSet, parse_shared};
use crate::ui::browse::civil_from_days;

/// The export version: 5 adds the notes on bars.
pub(crate) const SCHEMA_VERSION: u64 = 5;
/// The version with the marks on scores and no bar notes.
pub(crate) const SCORE_MARKS_SCHEMA_VERSION: u64 = 4;
/// The version with set items' drawings and no score marks; also every shared set with drawings.
pub(crate) const DRAWINGS_SCHEMA_VERSION: u64 = 3;
/// The first export version, which has no score notes.
const FIRST_SCHEMA_VERSION: u64 = 1;
/// The version with score notes and no drawings; also every shared set without drawings.
pub(crate) const NOTES_SCHEMA_VERSION: u64 = 2;
pub(crate) const APP: &str = "notae";

/// The export file's MIME type.
pub const MIME_TYPE: &str = "application/json";

/// Reserved in the Activity request-code namespace for the "Export sets" save-file picker, so
/// its result is never mistaken for a folder pick, even after Android restarted Notae.
pub const EXPORT_REQUEST_CODE: i32 = 0x4e45;

#[derive(Serialize)]
struct ExportOut<'a> {
    schema_version: u64,
    app: &'a str,
    favorites: &'a [PieceRef],
    sets: &'a [Set],
    score_notes: &'a [ScoreNote],
    overlays: &'a [ItemOverlay],
    #[serde(skip_serializing_if = "<[ScoreOverlay]>::is_empty")]
    score_overlays: &'a [ScoreOverlay],
    #[serde(skip_serializing_if = "<[BarNote]>::is_empty")]
    bar_notes: &'a [BarNote],
}

#[derive(Deserialize)]
struct ExportIn {
    favorites: Vec<PieceRef>,
    sets: Vec<Set>,
    #[serde(default)]
    score_notes: Vec<ScoreNote>,
    #[serde(default)]
    overlays: Vec<ItemOverlay>,
    #[serde(default)]
    score_overlays: Vec<ScoreOverlay>,
    #[serde(default)]
    bar_notes: Vec<BarNote>,
}

/// The drawings on one set item, as an export file carries them.
#[derive(Debug, Clone, PartialEq, Serialize, Deserialize)]
pub struct ItemOverlay {
    /// The set.
    pub set_id: String,
    /// The set item.
    pub item_id: String,
    /// Its drawings.
    pub overlay: Overlay,
}

/// The contents of a parsed export file.
#[derive(Debug, Clone, PartialEq)]
pub struct Backup {
    /// The exported favorites.
    pub favorites: Favorites,
    /// The exported sets.
    pub sets: Vec<Set>,
    /// The exported score notes; empty for a version 1 file.
    pub score_notes: ScoreNotes,
    /// The exported drawings; empty before version 3.
    pub overlays: Vec<ItemOverlay>,
    /// The exported marks on scores; empty before version 4.
    pub score_overlays: Vec<ScoreOverlay>,
    /// The exported notes on bars; empty before version 5.
    pub bar_notes: BarNotes,
}

/// A parsed file for the import: a backup of everything, or one shared set.
#[derive(Debug, Clone, PartialEq)]
pub enum ImportFile {
    /// An export of favorites, sets and score notes.
    Backup(Backup),
    /// A set shared by someone else.
    Set(SharedSet),
}

/// Why a file is not an importable export.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Error)]
pub enum BackupError {
    /// The file is not a Notae export.
    #[error("this is not a Notae sets file")]
    NotNotae,
    /// The file was written by a newer version of Notae.
    #[error("this sets file is from a newer version of Notae")]
    UnsupportedVersion,
    /// The file is a Notae export but cannot be read.
    #[error("this sets file is damaged")]
    Invalid,
}

/// What importing a backup would do to the current sets.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct ImportPlan {
    /// Sets whose id is not in the current store.
    pub new_sets: usize,
    /// Current names of the sets the backup replaces.
    pub replaced: Vec<String>,
}

/// The export file text:
/// `{"schema_version":5,"app":"notae","favorites":[…],"sets":[…],"score_notes":[…],"overlays":[…],"score_overlays":[…],"bar_notes":[…]}`;
/// without bar notes version 4 and no `bar_notes`, and without score marks either version 3 and
/// no `score_overlays`.
#[must_use]
pub fn export_json(
    favorites: &Favorites,
    sets: &SetStore,
    score_notes: &ScoreNotes,
    overlays: &[ItemOverlay],
    score_overlays: &[ScoreOverlay],
    bar_notes: &BarNotes,
) -> String {
    // The oldest version that holds it all, so that older apps can still import the file.
    let file = ExportOut {
        schema_version: if !bar_notes.items().is_empty() {
            SCHEMA_VERSION
        } else if !score_overlays.is_empty() {
            SCORE_MARKS_SCHEMA_VERSION
        } else {
            DRAWINGS_SCHEMA_VERSION
        },
        app: APP,
        favorites: favorites.items(),
        sets: sets.sets(),
        score_notes: score_notes.items(),
        overlays,
        score_overlays,
        bar_notes: bar_notes.items(),
    };
    serde_json::to_string(&file).unwrap_or_default()
}

/// `notae-sets-YYYY-MM-DD.json` for the UTC date of `now` (Unix seconds).
#[must_use]
pub fn suggested_file_name(now: u64) -> String {
    let (year, month, day) = civil_from_days(now / 86_400);
    format!("notae-sets-{year:04}-{month:02}-{day:02}.json")
}

/// Parses a file to import: an export file, or a shared set file (`"kind":"set"`). Invalid keys, blank score notes, repeated favorites, repeated set ids and repeated item
/// ids within a set are dropped.
///
/// # Errors
///
/// `NotNotae` for JSON that is not a Notae export, `UnsupportedVersion` for another schema
/// version, `Invalid` for text that is not JSON or does not have the export's shape.
pub fn parse_import(text: &str) -> Result<ImportFile, BackupError> {
    let value: Value = serde_json::from_str(text).map_err(|_| BackupError::Invalid)?;
    if value.get("app").and_then(Value::as_str) != Some(APP) {
        return Err(BackupError::NotNotae);
    }
    match value.get("schema_version").and_then(Value::as_u64) {
        Some(
            FIRST_SCHEMA_VERSION
            | NOTES_SCHEMA_VERSION
            | DRAWINGS_SCHEMA_VERSION
            | SCORE_MARKS_SCHEMA_VERSION
            | SCHEMA_VERSION,
        ) => {}
        Some(_) => return Err(BackupError::UnsupportedVersion),
        None => return Err(BackupError::Invalid),
    }
    match value.get("kind").and_then(Value::as_str) {
        None | Some("backup") => {}
        Some("set") => return parse_shared(&value).map(ImportFile::Set),
        Some(_) => return Err(BackupError::NotNotae),
    }
    let file: ExportIn = serde_json::from_value(value).map_err(|_| BackupError::Invalid)?;
    let mut ids = HashSet::new();
    let mut sets = file.sets;
    sets.retain(|set| ids.insert(set.id.clone()));
    for set in &mut sets {
        set.drop_invalid_items();
    }
    let mut score_notes = ScoreNotes::default();
    for note in file.score_notes {
        if is_content_key(&note.key) {
            score_notes.set(
                PieceRef {
                    key: note.key,
                    path: note.path,
                },
                &note.text,
                note.modified,
            );
        }
    }
    Ok(ImportFile::Backup(Backup {
        favorites: Favorites::from_items(file.favorites),
        sets,
        score_notes,
        overlays: file.overlays,
        score_overlays: file
            .score_overlays
            .into_iter()
            .filter(|marks| is_content_key(&marks.key) && !marks.overlay.is_empty())
            .collect(),
        bar_notes: BarNotes::from_items(file.bar_notes),
    }))
}

/// Counts the backup's new sets and names the current sets it would replace.
#[must_use]
pub fn plan_import(current: &SetStore, backup: &Backup) -> ImportPlan {
    let mut plan = ImportPlan {
        new_sets: 0,
        replaced: Vec::new(),
    };
    for set in &backup.sets {
        match current.get(&set.id) {
            Some(existing) => plan.replaced.push(existing.name.clone()),
            None => plan.new_sets += 1,
        }
    }
    plan
}

/// Adds the backup's new sets, replaces sets with the same id, adds favorites not yet listed
/// at the end, and merges score notes (an imported note replaces the one on the same score) and
/// bar notes (one replaces the note on the same bar).
pub fn apply_import(
    favorites: &mut Favorites,
    sets: &mut SetStore,
    score_notes: &mut ScoreNotes,
    bar_notes: &mut BarNotes,
    backup: Backup,
) {
    favorites.merge(&backup.favorites);
    // Drawings and score marks are moved by the caller, which owns the overlay files.
    score_notes.merge(backup.score_notes);
    bar_notes.merge(backup.bar_notes);
    for set in backup.sets {
        sets.put(set);
    }
}
