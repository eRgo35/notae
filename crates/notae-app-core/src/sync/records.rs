//! The core's stores as sync records, and pulled records applied to the stores.
//!
//! Each kind has a natural key: a favorite, score note and recent score their content key, a set
//! its id, a set item's drawing `<set id>/<item id>`, the marks on a score `score:<content key>`
//! (a drawing record too, which an older version ignores, as its key has no `/`), and the
//! settings `settings`. A record's `modified` is
//! the item's own unix-ms time in its store (0 for an item from before sync, so the chain's copy
//! wins a tie on the first join). Deletions are never inferred here: an item missing locally is
//! simply not a record; tombstones come from the user's deletions only.

use std::fmt::Write as _;
use std::ops::{BitOr, BitOrAssign};

use notae_sync::{Envelope, Kind};
use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};

use crate::favorites::{Favorites, PieceRef};
use crate::overlays::{Overlay, OverlayStore, ScoreOverlay};
use crate::recent::{RECENT_LIMIT, RecentScores, is_content_key};
use crate::score_notes::{ScoreNote, ScoreNotes};
use crate::sets::{Set, SetStore};
use crate::ui_prefs::{OpenScoresIn, UiPrefs, VersionChoice};

use super::state::SyncKinds;

/// The natural key of the one settings record.
pub const SETTINGS_KEY: &str = "settings";

/// The prefix of a score's marks among the drawing records: `score:<content key>`.
pub const SCORE_DRAWING_PREFIX: &str = "score:";

/// One local item as a record.
#[derive(Debug, Clone, PartialEq)]
pub struct LocalRecord {
    /// What it is.
    pub kind: Kind,
    /// Its natural key.
    pub key: String,
    /// When it last changed, in unix ms; 0 when not known.
    pub modified: i64,
    /// The envelope's `data`.
    pub data: Value,
}

/// Lowercase hex SHA-256 of `data` as canonical JSON (object keys sorted, no spaces).
#[must_use]
pub fn data_hash(data: &Value) -> String {
    // `serde_json`'s map is ordered by key, so the text is the same for equal values.
    let text = serde_json::to_string(data).unwrap_or_default();
    let digest = Sha256::digest(text.as_bytes());
    let mut hex = String::with_capacity(64);
    for byte in digest {
        let _ = write!(hex, "{byte:02x}");
    }
    hex
}

/// The stores a pulled record changed, so the caller saves (and redraws) them. Drawings are
/// written as they are applied; [`Changed::OVERLAYS`] only reports them.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub struct Changed(u8);

impl Changed {
    /// The favorites.
    pub const FAVORITES: Self = Self(1);
    /// The sets.
    pub const SETS: Self = Self(1 << 1);
    /// The score notes.
    pub const NOTES: Self = Self(1 << 2);
    /// The drawings.
    pub const OVERLAYS: Self = Self(1 << 3);
    /// The recent list.
    pub const RECENT: Self = Self(1 << 4);
    /// The UI preferences.
    pub const PREFS: Self = Self(1 << 5);

    /// Whether every store in `other` is in `self`.
    #[must_use]
    pub fn contains(self, other: Self) -> bool {
        self.0 & other.0 == other.0
    }

    /// No store changed.
    #[must_use]
    pub fn is_empty(self) -> bool {
        self.0 == 0
    }
}

impl BitOr for Changed {
    type Output = Self;

    fn bitor(self, other: Self) -> Self {
        Self(self.0 | other.0)
    }
}

impl BitOrAssign for Changed {
    fn bitor_assign(&mut self, other: Self) {
        self.0 |= other.0;
    }
}

/// What applying one pulled record did.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct Applied {
    /// The stores to save.
    pub changed: Changed,
    /// The language a pulled settings record changed to, for the host to apply.
    pub language: Option<String>,
    /// Recent scores dropped to keep the newest [`RECENT_LIMIT`], to be sent on as tombstones.
    pub trimmed: Vec<String>,
}

impl Applied {
    fn changed(changed: Changed) -> Self {
        Self {
            changed,
            ..Self::default()
        }
    }
}

/// The data of a recent record.
#[derive(Serialize, Deserialize)]
struct RecentData {
    key: String,
    path: String,
    opened: i64,
}

/// The data of the settings record.
#[derive(Serialize, Deserialize)]
struct SettingsData {
    native_notation: bool,
    viewer_version: Option<VersionChoice>,
    language: String,
    open_scores_in: OpenScoresIn,
    /// Absent from an older app, and while the user has not ordered the sets.
    #[serde(default, skip_serializing_if = "Vec::is_empty")]
    sets_order: Vec<String>,
}

/// The core's stores, borrowed for one step of a sync round.
#[derive(Debug)]
pub struct SyncStores<'a> {
    /// Favorite scores.
    pub favorites: &'a mut Favorites,
    /// Sets.
    pub sets: &'a mut SetStore,
    /// Score notes.
    pub notes: &'a mut ScoreNotes,
    /// Drawings, which write their own files; `None` without a data folder, when drawings
    /// neither sync nor apply.
    pub overlays: Option<&'a OverlayStore>,
    /// Recently opened scores.
    pub recent: &'a mut RecentScores,
    /// UI preferences, holding the synced settings.
    pub prefs: &'a mut UiPrefs,
}

/// Whether a pulled record replaces the local item changed at `local` (`None` when there is
/// none): the newer wins, and a tie goes to the server.
fn pulled_wins(local: Option<i64>, pulled: &Envelope) -> bool {
    local
        .is_none_or(|local| !Envelope::tombstone(pulled.kind, &pulled.key, local).wins_over(pulled))
}

fn to_value(value: &impl Serialize) -> Option<Value> {
    serde_json::to_value(value).ok()
}

impl SyncStores<'_> {
    /// Every local item of the kinds that sync, as records.
    #[must_use]
    pub fn local_records(&self, kinds: &SyncKinds) -> Vec<LocalRecord> {
        let mut records = Vec::new();
        let mut push = |kind: Kind, key: String, modified: i64, data: Option<Value>| {
            if let Some(data) = data {
                records.push(LocalRecord {
                    kind,
                    key,
                    modified,
                    data,
                });
            }
        };
        if kinds.allows(Kind::Favorite) {
            for piece in self.favorites.items() {
                let starred = self.favorites.starred(&piece.key).unwrap_or_default();
                push(Kind::Favorite, piece.key.clone(), starred, to_value(piece));
            }
        }
        if kinds.allows(Kind::Set) {
            for set in self.sets.sets() {
                let mut data = to_value(set);
                if let Some(Value::Object(map)) = &mut data {
                    map.remove("last_opened_item");
                }
                push(Kind::Set, set.id.clone(), set.modified_ms, data);
            }
        }
        if kinds.allows(Kind::ScoreNote) {
            for note in self.notes.items() {
                push(
                    Kind::ScoreNote,
                    note.key.clone(),
                    note.modified,
                    to_value(note),
                );
            }
        }
        if kinds.allows(Kind::Drawing)
            && let Some(overlays) = self.overlays
        {
            for set in self.sets.sets() {
                for (item, overlay) in overlays.all_for(&set.id) {
                    let key = format!("{}/{item}", set.id);
                    push(Kind::Drawing, key, overlay.modified, to_value(&overlay));
                }
            }
            for marks in overlays.all_scores() {
                let key = format!("{SCORE_DRAWING_PREFIX}{}", marks.key);
                push(Kind::Drawing, key, marks.overlay.modified, to_value(&marks));
            }
        }
        if kinds.allows(Kind::Recent) {
            for entry in self.recent.entries() {
                let data = to_value(&RecentData {
                    key: entry.key.clone(),
                    path: entry.path,
                    opened: entry.opened,
                });
                push(Kind::Recent, entry.key, entry.opened, data);
            }
        }
        if kinds.allows(Kind::Settings) {
            let data = to_value(&SettingsData {
                native_notation: self.prefs.native_notation,
                viewer_version: self.prefs.viewer_version.clone(),
                language: self.prefs.language.clone(),
                open_scores_in: self.prefs.open_scores_in,
                sets_order: self.prefs.sets_order.clone(),
            });
            push(
                Kind::Settings,
                SETTINGS_KEY.to_owned(),
                self.prefs.settings_modified,
                data,
            );
        }
        records
    }

    /// Applies a pulled record (its kind and natural key are in the envelope), unless the local
    /// item is newer. A tombstone deletes the item (a set's also deletes its drawings). Data that
    /// does not fit the kind is ignored.
    pub fn apply(&mut self, envelope: &Envelope) -> Applied {
        let key = envelope.key.as_str();
        let data = if envelope.deleted {
            None
        } else {
            match &envelope.data {
                Some(data) => Some(data.clone()),
                None => return Applied::default(),
            }
        };
        match envelope.kind {
            Kind::Favorite => self.apply_favorite(key, envelope, data),
            Kind::Set => self.apply_set(key, envelope, data),
            Kind::ScoreNote => self.apply_note(key, envelope, data),
            Kind::Drawing => self.apply_drawing(key, envelope, data),
            Kind::Recent => self.apply_recent(key, envelope, data),
            Kind::Settings => self.apply_settings(envelope, data),
        }
    }

    fn apply_favorite(&mut self, key: &str, envelope: &Envelope, data: Option<Value>) -> Applied {
        if !pulled_wins(self.favorites.starred(key), envelope) {
            return Applied::default();
        }
        let changed = match data {
            None => self.favorites.remove(key),
            Some(data) => match serde_json::from_value::<PieceRef>(data) {
                Ok(piece) if piece.key == key => self.favorites.put(piece, envelope.modified),
                _ => false,
            },
        };
        Applied::changed(if changed {
            Changed::FAVORITES
        } else {
            Changed::default()
        })
    }

    fn apply_set(&mut self, key: &str, envelope: &Envelope, data: Option<Value>) -> Applied {
        let local = self.sets.get(key);
        if !pulled_wins(local.map(|set| set.modified_ms), envelope) {
            return Applied::default();
        }
        let Some(data) = data else {
            let had_drawings = self.overlays.is_some_and(|overlays| overlays.has_any(key));
            if let Some(overlays) = self.overlays {
                overlays.remove_set(key);
            }
            return Applied::changed(match (self.sets.delete(key), had_drawings) {
                (true, true) => Changed::SETS | Changed::OVERLAYS,
                (true, false) => Changed::SETS,
                (false, true) => Changed::OVERLAYS,
                (false, false) => Changed::default(),
            });
        };
        let Ok(mut set) = serde_json::from_value::<Set>(data) else {
            return Applied::default();
        };
        if set.id != key {
            return Applied::default();
        }
        set.modified_ms = envelope.modified;
        set.last_opened_item = local.and_then(|local| local.last_opened_item.clone());
        set.drop_invalid_items();
        if local == Some(&set) {
            return Applied::default();
        }
        self.sets.put(set);
        Applied::changed(Changed::SETS)
    }

    fn apply_note(&mut self, key: &str, envelope: &Envelope, data: Option<Value>) -> Applied {
        let local = self
            .notes
            .items()
            .iter()
            .find(|note| note.key == key)
            .map(|note| note.modified);
        if !pulled_wins(local, envelope) {
            return Applied::default();
        }
        let changed = match data {
            None => self.notes.remove(key),
            Some(data) => match serde_json::from_value::<ScoreNote>(data) {
                Ok(mut note) if note.key == key => {
                    note.modified = envelope.modified;
                    self.notes.put(note)
                }
                _ => false,
            },
        };
        Applied::changed(if changed {
            Changed::NOTES
        } else {
            Changed::default()
        })
    }

    fn apply_drawing(&mut self, key: &str, envelope: &Envelope, data: Option<Value>) -> Applied {
        if let Some(score) = key.strip_prefix(SCORE_DRAWING_PREFIX) {
            return self.apply_score_drawing(score, envelope, data);
        }
        let (Some((set_id, item_id)), Some(overlays)) = (key.split_once('/'), self.overlays) else {
            return Applied::default();
        };
        let local = overlays.get(set_id, item_id);
        if !pulled_wins(local.as_ref().map(|overlay| overlay.modified), envelope) {
            return Applied::default();
        }
        let Some(data) = data else {
            if local.is_none() {
                return Applied::default();
            }
            overlays.remove_item(set_id, item_id);
            return Applied::changed(Changed::OVERLAYS);
        };
        let Ok(mut overlay) = serde_json::from_value::<Overlay>(data) else {
            return Applied::default();
        };
        overlay.modified = envelope.modified;
        if local.as_ref() == Some(&overlay) {
            return Applied::default();
        }
        match overlays.put(set_id, item_id, &overlay) {
            Ok(()) => Applied::changed(Changed::OVERLAYS),
            Err(error) => {
                eprintln!("notae: cannot save pulled drawings: {error}");
                Applied::default()
            }
        }
    }

    fn apply_score_drawing(
        &mut self,
        key: &str,
        envelope: &Envelope,
        data: Option<Value>,
    ) -> Applied {
        let (Some(overlays), true) = (self.overlays, is_content_key(key)) else {
            return Applied::default();
        };
        let local = overlays.get_score(key);
        if !pulled_wins(local.as_ref().map(|overlay| overlay.modified), envelope) {
            return Applied::default();
        }
        let Some(data) = data else {
            if local.is_none() {
                return Applied::default();
            }
            if let Err(error) = overlays.remove_score(key) {
                eprintln!("notae: cannot remove the score's marks: {error}");
                return Applied::default();
            }
            return Applied::changed(Changed::OVERLAYS);
        };
        let Ok(mut marks) = serde_json::from_value::<ScoreOverlay>(data) else {
            return Applied::default();
        };
        if marks.key != key {
            return Applied::default();
        }
        marks.overlay.modified = envelope.modified;
        if local.as_ref() == Some(&marks.overlay) {
            return Applied::default();
        }
        match overlays.put_score(key, &marks.path, &marks.overlay) {
            Ok(()) => Applied::changed(Changed::OVERLAYS),
            Err(error) => {
                eprintln!("notae: cannot save pulled marks: {error}");
                Applied::default()
            }
        }
    }

    fn apply_recent(&mut self, key: &str, envelope: &Envelope, data: Option<Value>) -> Applied {
        let local = self
            .recent
            .entries()
            .into_iter()
            .find(|entry| entry.key == key)
            .map(|entry| entry.opened);
        if !pulled_wins(local, envelope) {
            return Applied::default();
        }
        let Some(data) = data else {
            return Applied::changed(if self.recent.remove(key) {
                Changed::RECENT
            } else {
                Changed::default()
            });
        };
        let Ok(entry) = serde_json::from_value::<RecentData>(data) else {
            return Applied::default();
        };
        if entry.key != key {
            return Applied::default();
        }
        let before = self.recent.entries();
        self.recent.put(key, &entry.path, envelope.modified);
        let trimmed = self.recent.trim(RECENT_LIMIT);
        Applied {
            changed: if self.recent.entries() != before {
                Changed::RECENT
            } else {
                Changed::default()
            },
            language: None,
            trimmed,
        }
    }

    fn apply_settings(&mut self, envelope: &Envelope, data: Option<Value>) -> Applied {
        // The settings are never deleted.
        let Some(data) = data else {
            return Applied::default();
        };
        if !pulled_wins(Some(self.prefs.settings_modified), envelope) {
            return Applied::default();
        }
        let Ok(settings) = serde_json::from_value::<SettingsData>(data) else {
            return Applied::default();
        };
        if settings.native_notation == self.prefs.native_notation
            && settings.viewer_version == self.prefs.viewer_version
            && settings.language == self.prefs.language
            && settings.open_scores_in == self.prefs.open_scores_in
            && (settings.sets_order.is_empty() || settings.sets_order == self.prefs.sets_order)
            && envelope.modified == self.prefs.settings_modified
        {
            return Applied::default();
        }
        let language =
            (settings.language != self.prefs.language).then(|| settings.language.clone());
        self.prefs.native_notation = settings.native_notation;
        self.prefs.viewer_version = settings.viewer_version;
        self.prefs.language = settings.language;
        self.prefs.open_scores_in = settings.open_scores_in;
        // An older app sends none: the order here stands.
        if !settings.sets_order.is_empty() {
            self.prefs.sets_order = settings.sets_order;
        }
        self.prefs.settings_modified = envelope.modified;
        Applied {
            changed: Changed::PREFS,
            language,
            trimmed: Vec::new(),
        }
    }
}
