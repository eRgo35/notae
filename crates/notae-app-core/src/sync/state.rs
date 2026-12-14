//! `sync-state.json`: what this device knows about its chain between rounds.

use std::collections::BTreeMap;
use std::io;

use notae_sync::Kind;
use serde::{Deserialize, Serialize};

use crate::data_files::DataFiles;

/// The file the sync state lives in, next to the other stores.
const FILE: &str = "sync-state.json";

/// Which kinds of records sync carries. A kind is on when `everything` or its own switch is on.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize, uniffi::Record)]
#[serde(default)]
pub struct SyncKinds {
    /// Every kind, whatever the other switches say.
    pub everything: bool,
    /// Favorite scores.
    pub favorites: bool,
    /// Sets with their set notes.
    pub sets: bool,
    /// Score notes.
    pub score_notes: bool,
    /// Drawings on set pieces.
    pub drawings: bool,
    /// Recently opened scores.
    pub recent: bool,
    /// The synced settings.
    pub settings: bool,
}

impl Default for SyncKinds {
    fn default() -> Self {
        Self {
            everything: true,
            favorites: true,
            sets: true,
            score_notes: true,
            drawings: true,
            recent: true,
            settings: true,
        }
    }
}

impl SyncKinds {
    /// Whether records of `kind` sync.
    #[must_use]
    pub fn allows(&self, kind: Kind) -> bool {
        self.everything
            || match kind {
                Kind::Favorite => self.favorites,
                Kind::Set => self.sets,
                Kind::ScoreNote => self.score_notes,
                Kind::Drawing => self.drawings,
                Kind::Recent => self.recent,
                Kind::Settings => self.settings,
            }
    }
}

/// What this device last pushed or applied for one record.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Seen {
    /// The server version the record had.
    pub base: u64,
    /// [`super::data_hash`] of its data; empty for a tombstone.
    pub hash: String,
}

/// A deletion the user made, waiting to be pushed.
#[derive(Debug, Clone, PartialEq, Eq, Serialize, Deserialize)]
pub struct Tombstone {
    /// The kind of the deleted item.
    pub kind: Kind,
    /// Its natural key.
    pub key: String,
    /// When it was deleted, in unix ms.
    pub modified: i64,
}

/// The device's sync state.
#[derive(Debug, Clone, Default, PartialEq, Eq, Serialize, Deserialize)]
#[serde(default)]
pub struct SyncState {
    /// The chain id, hex.
    pub chain: String,
    /// The server version up to which records have been pulled.
    pub cursor: u64,
    /// The kinds that sync.
    pub kinds: SyncKinds,
    /// A kind was turned on, so the next round pulls from the start.
    pub repull: bool,
    /// Per record id, what was last pushed or applied.
    pub records: BTreeMap<String, Seen>,
    /// The user's deletions not yet pushed.
    pub tombstones: Vec<Tombstone>,
    /// When the last round finished without an error, in unix ms.
    pub last_success_ms: Option<i64>,
    /// When the last round started because the app came to the foreground, in unix ms.
    pub last_foreground_ms: Option<i64>,
}

impl SyncState {
    /// The saved state; `None` when there is none or it does not parse.
    #[must_use]
    pub fn load(files: &dyn DataFiles) -> Option<Self> {
        let bytes = files.read(FILE).ok()??;
        serde_json::from_slice(&bytes).ok()
    }

    /// Writes the state (atomically, as every data file).
    ///
    /// # Errors
    ///
    /// The I/O error from writing the file.
    pub fn save(&self, files: &dyn DataFiles) -> io::Result<()> {
        let text = serde_json::to_vec(self).map_err(io::Error::other)?;
        files.write(FILE, &text)
    }

    /// Deletes the saved state, if any.
    pub fn remove(files: &dyn DataFiles) {
        if let Err(error) = files.remove(FILE) {
            eprintln!("notae: cannot remove the sync state: {error}");
        }
    }
}
