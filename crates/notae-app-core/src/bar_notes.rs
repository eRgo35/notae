//! Bar notes: the user's text on one bar of a score in the line-by-line view, stored by content
//! key and bar number with the library path in a private JSON file. A bar's number is the one in
//! the drawing's bar map ([`notae_domain::BarMap`]), the same at every width.

#![forbid(unsafe_code)]

use std::io;

use serde::{Deserialize, Serialize};

use crate::favorites::PieceRef;
use crate::recent::is_content_key;
use crate::store_file::StoreFile;

const SCHEMA_VERSION: u32 = 1;

/// The text note on one bar of one score.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct BarNote {
    /// Lowercase SHA-256 hex of the score's PDF.
    pub key: String,
    /// Library-relative path, used to re-link the note after a rescan.
    pub path: String,
    /// The bar's number, from 1.
    pub bar: u32,
    /// The trimmed, non-blank text.
    pub text: String,
    /// When the text last changed, in unix ms.
    pub modified: i64,
}

impl BarNote {
    fn is_valid(&self) -> bool {
        is_content_key(&self.key) && self.bar > 0 && !self.text.is_empty()
    }
}

#[derive(Serialize, Deserialize)]
struct BarNotesFile {
    schema_version: u32,
    notes: Vec<BarNote>,
}

/// The bar notes, at most one per score and bar.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct BarNotes {
    notes: Vec<BarNote>,
}

impl BarNotes {
    /// Parses the JSON file; corrupt text or an unknown schema version is an empty list.
    /// Invalid keys, bar 0, blank texts and a second note on one bar are dropped.
    #[must_use]
    pub fn from_json(text: &str) -> Self {
        Self::parse(text).unwrap_or_default()
    }

    fn parse(text: &str) -> Option<Self> {
        let file = serde_json::from_str::<BarNotesFile>(text).ok()?;
        if file.schema_version != SCHEMA_VERSION {
            return None;
        }
        Some(Self::from_items(file.notes))
    }

    /// The notes in `items`, trimmed; invalid keys, bar 0, blank texts and a second note on one
    /// bar are dropped.
    #[must_use]
    pub fn from_items(items: Vec<BarNote>) -> Self {
        let mut notes = Self::default();
        for mut note in items {
            note.text = note.text.trim().to_owned();
            if note.is_valid() && notes.position(&note.key, note.bar).is_none() {
                notes.notes.push(note);
            }
        }
        notes
    }

    /// The JSON file text.
    #[must_use]
    pub fn to_json(&self) -> String {
        let file = BarNotesFile {
            schema_version: SCHEMA_VERSION,
            notes: self.notes.clone(),
        };
        serde_json::to_string(&file).unwrap_or_default()
    }

    /// Reads `file`; a missing or unreadable file is an empty list.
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

    fn position(&self, key: &str, bar: u32) -> Option<usize> {
        self.notes
            .iter()
            .position(|note| note.key == key && note.bar == bar)
    }

    /// The notes of the score with this content key, by bar.
    #[must_use]
    pub fn of(&self, key: &str) -> Vec<&BarNote> {
        let mut notes: Vec<&BarNote> = self.notes.iter().filter(|note| note.key == key).collect();
        notes.sort_by_key(|note| note.bar);
        notes
    }

    /// Stores the trimmed `text` on `bar` of `piece` as changed at `now_ms`; blank text removes
    /// the note. Bar 0 changes nothing. Returns whether anything changed.
    pub fn set(&mut self, piece: PieceRef, bar: u32, text: &str, now_ms: i64) -> bool {
        let text = text.trim();
        if bar == 0 {
            return false;
        }
        match (self.position(&piece.key, bar), text.is_empty()) {
            (None, true) => false,
            (Some(index), true) => {
                self.notes.remove(index);
                true
            }
            (None, false) => {
                self.notes.push(BarNote {
                    key: piece.key,
                    path: piece.path,
                    bar,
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

    /// Removes the note on `bar` of the score with this content key. Returns whether it was there.
    pub fn remove(&mut self, key: &str, bar: u32) -> bool {
        let before = self.notes.len();
        self.notes.retain(|note| note.key != key || note.bar != bar);
        self.notes.len() != before
    }

    /// The notes.
    #[must_use]
    pub fn items(&self) -> &[BarNote] {
        &self.notes
    }

    /// Adds the other notes; an incoming note replaces the one on the same score and bar.
    /// Invalid notes are left out.
    pub fn merge(&mut self, other: BarNotes) {
        for mut note in other.notes {
            note.text = note.text.trim().to_owned();
            if !note.is_valid() {
                continue;
            }
            match self.position(&note.key, note.bar) {
                Some(index) => self.notes[index] = note,
                None => self.notes.push(note),
            }
        }
    }

    /// Points each note whose key is not in `library` at the entry with the same path.
    /// `library` holds `(key, path)` pairs. Two notes that end up on one bar of one score join
    /// their texts after a blank line (once, when the texts are the same). Returns whether
    /// anything changed.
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
        let mut kept: Vec<BarNote> = Vec::with_capacity(before);
        for note in self.notes.drain(..) {
            match kept
                .iter_mut()
                .find(|kept| kept.key == note.key && kept.bar == note.bar)
            {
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
