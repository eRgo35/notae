//! Score notes: one free text per score, stored by content key with the library path in a
//! private JSON file.

#![forbid(unsafe_code)]

use std::io;

use serde::{Deserialize, Serialize};

use crate::favorites::PieceRef;
use crate::recent::is_content_key;
use crate::store_file::StoreFile;

const SCHEMA_VERSION: u32 = 1;

/// The text note on one score.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct ScoreNote {
    /// Lowercase SHA-256 hex of the PDF.
    pub key: String,
    /// Library-relative path, used to re-link the note after a rescan.
    pub path: String,
    /// The trimmed, non-blank text.
    pub text: String,
    /// When the text last changed, in unix ms; 0 in a file from before sync.
    #[serde(default)]
    pub modified: i64,
}

#[derive(Serialize, Deserialize)]
struct ScoreNotesFile {
    schema_version: u32,
    notes: Vec<ScoreNote>,
}

/// The score notes, at most one per content key.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct ScoreNotes {
    notes: Vec<ScoreNote>,
}

impl ScoreNotes {
    /// Parses the JSON file; corrupt text or an unknown schema version is an empty list.
    /// Invalid keys, blank texts and repeated keys are dropped.
    #[must_use]
    pub fn from_json(text: &str) -> Self {
        Self::parse(text).unwrap_or_default()
    }

    /// The store in `text`, or `None` when it is corrupt or of an unknown schema version.
    fn parse(text: &str) -> Option<Self> {
        let file = serde_json::from_str::<ScoreNotesFile>(text).ok()?;
        if file.schema_version != SCHEMA_VERSION {
            return None;
        }
        let mut notes = Self::default();
        for mut note in file.notes {
            note.text = note.text.trim().to_owned();
            if is_content_key(&note.key) && !note.text.is_empty() && notes.get(&note.key).is_none()
            {
                notes.notes.push(note);
            }
        }
        Some(notes)
    }

    /// The JSON file text.
    #[must_use]
    pub fn to_json(&self) -> String {
        let file = ScoreNotesFile {
            schema_version: SCHEMA_VERSION,
            notes: self.notes.clone(),
        };
        serde_json::to_string(&file).unwrap_or_default()
    }

    /// Reads `path`; a missing or unreadable file is an empty list.
    #[must_use]
    pub fn load(file: &StoreFile) -> Self {
        file.read_text()
            .map_or_else(Self::default, |text| Self::from_json(&text))
    }

    /// Writes through a temporary file so a crash never leaves half a list.
    ///
    /// # Errors
    ///
    /// Returns the I/O error from writing or renaming the file.
    pub fn save(&self, file: &StoreFile) -> io::Result<()> {
        file.replace_text(&self.to_json(), |text| Self::parse(text).is_some())
    }

    /// The note text of the score with this content key.
    #[must_use]
    pub fn get(&self, key: &str) -> Option<&str> {
        self.notes
            .iter()
            .find(|note| note.key == key)
            .map(|note| note.text.as_str())
    }

    /// Stores the trimmed `text` for `piece` as changed at `now_ms`; blank text removes the note.
    /// Returns whether anything changed.
    pub fn set(&mut self, piece: PieceRef, text: &str, now_ms: i64) -> bool {
        let text = text.trim();
        let existing = self.notes.iter().position(|note| note.key == piece.key);
        match (existing, text.is_empty()) {
            (None, true) => false,
            (Some(index), true) => {
                self.notes.remove(index);
                true
            }
            (None, false) => {
                self.notes.push(ScoreNote {
                    key: piece.key,
                    path: piece.path,
                    text: text.to_owned(),
                    modified: now_ms,
                });
                true
            }
            (Some(index), false) => {
                let note = &mut self.notes[index];
                let changed = note.text != text || note.path != piece.path;
                if note.text != text {
                    text.clone_into(&mut note.text);
                    note.modified = now_ms;
                }
                note.path = piece.path;
                changed
            }
        }
    }

    /// Stores `note` whole (a pulled note), replacing the one with its key. Invalid keys and
    /// blank texts are ignored. Returns whether anything changed.
    pub fn put(&mut self, mut note: ScoreNote) -> bool {
        note.text = note.text.trim().to_owned();
        if !is_content_key(&note.key) || note.text.is_empty() {
            return false;
        }
        match self.notes.iter_mut().find(|own| own.key == note.key) {
            Some(own) if *own == note => false,
            Some(own) => {
                *own = note;
                true
            }
            None => {
                self.notes.push(note);
                true
            }
        }
    }

    /// Removes the note of the score with this content key. Returns whether it was there.
    pub fn remove(&mut self, key: &str) -> bool {
        let before = self.notes.len();
        self.notes.retain(|note| note.key != key);
        self.notes.len() != before
    }

    /// The notes.
    #[must_use]
    pub fn items(&self) -> &[ScoreNote] {
        &self.notes
    }

    /// Adds the other notes; an incoming note replaces the one with the same key.
    pub fn merge(&mut self, other: ScoreNotes) {
        for note in other.notes {
            match self.notes.iter_mut().find(|own| own.key == note.key) {
                Some(own) => *own = note,
                None => self.notes.push(note),
            }
        }
    }

    /// Points each note whose key is not in `library` at the entry with the same path.
    /// `library` holds `(key, path)` pairs. A note that ends up with a key already listed
    /// earlier joins that note's text after a blank line (once, when the texts are the same).
    /// Returns whether anything changed.
    pub fn relink(&mut self, library: &[(String, String)]) -> bool {
        let mut changed = false;
        for note in &mut self.notes {
            let mut piece = PieceRef {
                key: note.key.clone(),
                path: note.path.clone(),
            };
            if piece.relink(library) {
                note.key = piece.key;
                changed = true;
            }
        }
        let before = self.notes.len();
        let mut kept: Vec<ScoreNote> = Vec::with_capacity(before);
        for note in self.notes.drain(..) {
            match kept.iter_mut().find(|kept| kept.key == note.key) {
                Some(kept) if kept.text != note.text => {
                    kept.text = format!("{}\n\n{}", kept.text, note.text);
                    kept.modified = kept.modified.max(note.modified);
                }
                Some(_) => {}
                None => kept.push(note),
            }
        }
        self.notes = kept;
        changed || self.notes.len() != before
    }
}
