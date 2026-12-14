//! Favorite scores, stored as content keys with their library paths and the time each was
//! starred in a private JSON file.

#![forbid(unsafe_code)]

use std::collections::HashMap;
use std::collections::hash_map::Entry;
use std::io;

use serde::{Deserialize, Serialize};

use crate::recent::is_content_key;
use crate::store_file::StoreFile;

const SCHEMA_VERSION: u32 = 1;

/// A score a favorite or a set item points at: its content key and its last known library path.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct PieceRef {
    /// Lowercase SHA-256 hex of the PDF.
    pub key: String,
    /// Library-relative path, used to re-link the piece after a rescan.
    pub path: String,
}

/// A favorite in the file: the piece and when it was starred (unix ms; 0 in a file from before
/// sync).
#[derive(Serialize, Deserialize)]
struct FavoriteEntry {
    #[serde(flatten)]
    piece: PieceRef,
    #[serde(default)]
    starred: i64,
}

#[derive(Serialize, Deserialize)]
struct FavoritesFile {
    schema_version: u32,
    items: Vec<FavoriteEntry>,
}

/// Favorite scores, newest first.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Favorites {
    items: Vec<PieceRef>,
    /// When each key was starred, in unix ms.
    starred: HashMap<String, i64>,
}

impl Favorites {
    /// Parses the JSON file; corrupt text or an unknown schema version is an empty list.
    /// Invalid keys and repeats are dropped.
    #[must_use]
    pub fn from_json(text: &str) -> Self {
        Self::parse(text).unwrap_or_default()
    }

    /// The store in `text`, or `None` when it is corrupt or of an unknown schema version.
    fn parse(text: &str) -> Option<Self> {
        let file = serde_json::from_str::<FavoritesFile>(text).ok()?;
        if file.schema_version != SCHEMA_VERSION {
            return None;
        }
        Some(Self::from_entries(
            file.items
                .into_iter()
                .map(|entry| (entry.piece, entry.starred)),
        ))
    }

    /// Favorites in the given order, starred at time 0; invalid keys and repeats are dropped.
    #[must_use]
    pub fn from_items(items: Vec<PieceRef>) -> Self {
        Self::from_entries(items.into_iter().map(|piece| (piece, 0)))
    }

    fn from_entries(entries: impl IntoIterator<Item = (PieceRef, i64)>) -> Self {
        let mut favorites = Self::default();
        for (piece, starred) in entries {
            if is_content_key(&piece.key) && !favorites.contains(&piece.key) {
                favorites.starred.insert(piece.key.clone(), starred);
                favorites.items.push(piece);
            }
        }
        favorites
    }

    /// The JSON file text.
    #[must_use]
    pub fn to_json(&self) -> String {
        let file = FavoritesFile {
            schema_version: SCHEMA_VERSION,
            items: self
                .items
                .iter()
                .map(|piece| FavoriteEntry {
                    piece: piece.clone(),
                    starred: self.starred(&piece.key).unwrap_or_default(),
                })
                .collect(),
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

    /// Adds `piece` at the front, starred at `now_ms`, or removes it if already present. Returns
    /// the new state.
    pub fn toggle(&mut self, piece: PieceRef, now_ms: i64) -> bool {
        if self.contains(&piece.key) {
            self.items.retain(|existing| existing.key != piece.key);
            self.starred.remove(&piece.key);
            false
        } else {
            self.starred.insert(piece.key.clone(), now_ms);
            self.items.insert(0, piece);
            true
        }
    }

    /// Stores `piece` as starred at `starred` (a pulled favorite): an existing one takes the new
    /// path and time in its place, a new one goes before the first starred earlier. A key that
    /// is not a content key is ignored. Returns whether anything changed.
    pub fn put(&mut self, piece: PieceRef, starred: i64) -> bool {
        if !is_content_key(&piece.key) {
            return false;
        }
        if let Some(existing) = self.items.iter_mut().find(|item| item.key == piece.key) {
            let changed = *existing != piece || self.starred.get(&piece.key) != Some(&starred);
            *existing = piece.clone();
            self.starred.insert(piece.key, starred);
            return changed;
        }
        let at = self
            .items
            .iter()
            .position(|item| self.starred.get(&item.key).copied().unwrap_or_default() < starred)
            .unwrap_or(self.items.len());
        self.starred.insert(piece.key.clone(), starred);
        self.items.insert(at, piece);
        true
    }

    /// Removes the favorite with this content key. Returns whether it was there.
    pub fn remove(&mut self, key: &str) -> bool {
        let before = self.items.len();
        self.items.retain(|item| item.key != key);
        self.starred.remove(key);
        self.items.len() != before
    }

    /// When the score with this content key was starred, in unix ms (0 when not known);
    /// `None` when it is not a favorite.
    #[must_use]
    pub fn starred(&self, key: &str) -> Option<i64> {
        self.starred.get(key).copied()
    }

    /// Whether the score with this content key is a favorite.
    #[must_use]
    pub fn contains(&self, key: &str) -> bool {
        self.items.iter().any(|piece| piece.key == key)
    }

    /// Favorites, newest first.
    #[must_use]
    pub fn items(&self) -> &[PieceRef] {
        &self.items
    }

    /// Adds the other list's missing keys at the end; existing order is kept.
    pub fn merge(&mut self, other: &Favorites) {
        for piece in &other.items {
            if !self.contains(&piece.key) {
                self.starred.insert(
                    piece.key.clone(),
                    other.starred(&piece.key).unwrap_or_default(),
                );
                self.items.push(piece.clone());
            }
        }
    }

    /// Points each favorite whose key is not in `library` at the entry with the same path.
    /// `library` holds `(key, path)` pairs. A favorite that ends up with a key already listed
    /// earlier is dropped. Returns whether anything changed.
    /// Each favorite keeps its starred time.
    pub fn relink(&mut self, library: &[(String, String)]) -> bool {
        let mut changed = false;
        let before = self.items.len();
        let mut starred = HashMap::with_capacity(before);
        for mut piece in std::mem::take(&mut self.items) {
            let time = self.starred(&piece.key).unwrap_or_default();
            changed |= piece.relink(library);
            if let Entry::Vacant(slot) = starred.entry(piece.key.clone()) {
                slot.insert(time);
                self.items.push(piece);
            }
        }
        self.starred = starred;
        changed || self.items.len() != before
    }
}

impl PieceRef {
    /// Takes the key of the library entry with this path if the current key is gone.
    pub(crate) fn relink(&mut self, library: &[(String, String)]) -> bool {
        if library.iter().any(|(key, _)| *key == self.key) {
            return false;
        }
        match library.iter().find(|(_, path)| *path == self.path) {
            Some((key, _)) => {
                self.key.clone_from(key);
                true
            }
            None => false,
        }
    }
}
