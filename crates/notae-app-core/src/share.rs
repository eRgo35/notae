//! The shareable set file (`.notae-set`) and the plain-text list of a set.

#![forbid(unsafe_code)]

use std::collections::HashMap;
use std::fmt::Write as _;
use std::path::Path;

use serde_json::{Value, json};

use crate::backup::{APP, BackupError, DRAWINGS_SCHEMA_VERSION, NOTES_SCHEMA_VERSION};
use crate::overlays::{Overlay, OverlayStore};
use crate::sets::{ItemKind, Set, SetItem, SetStore, new_id};
use crate::ui::search::SearchRow;

/// What the sender's library knew about a shared score, for matching it in the recipient's library.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct SharedPiece {
    /// The score's number in the sender's library.
    pub number: Option<String>,
    /// The score's title.
    pub title: String,
    /// The score's composer.
    pub composer: Option<String>,
}

/// A parsed shared set file.
#[derive(Debug, Clone, PartialEq)]
pub struct SharedSet {
    /// The shared set.
    pub set: Set,
    /// Per piece item (by item id), what the sender knew about the score.
    pub pieces: HashMap<String, SharedPiece>,
    /// The sender's drawings, as `(item id, overlay)`; empty when they were not included.
    pub overlays: Vec<(String, Overlay)>,
}

/// A shared set with its pieces matched against the recipient's library.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct MatchedSet {
    /// The set; a matched piece holds the library row's key and path, an unmatched one the sender's.
    pub set: Set,
    /// How many pieces matched a library row.
    pub matched: usize,
    /// What the sender knew about each unmatched piece, in set order.
    pub unmatched: Vec<SharedPiece>,
}

/// Matches each piece of `shared` to a library row: by key, else by path, else by number and title (title
/// ignoring case and surrounding space; both sides need a number). A match takes the row's key and path; an
/// unmatched piece keeps the sender's key, path, number and title, so it shows as the sender's piece, missing, until
/// a later relink.
#[must_use]
pub fn match_pieces(shared: &SharedSet, rows: &[SearchRow]) -> MatchedSet {
    let mut set = shared.set.clone();
    let mut matched = 0;
    let mut unmatched = Vec::new();
    for item in &mut set.items {
        let info = shared.pieces.get(&item.id);
        let ItemKind::Piece(piece) = &mut item.kind else {
            continue;
        };
        let same_number_and_title = |row: &&SearchRow| {
            info.is_some_and(|info| {
                info.number.is_some()
                    && row.id == info.number
                    && row.title.trim().to_lowercase() == info.title.trim().to_lowercase()
            })
        };
        let found = rows
            .iter()
            .find(|row| row.note_key == piece.key)
            .or_else(|| rows.iter().find(|row| row.relative_path == piece.path))
            .or_else(|| rows.iter().find(same_number_and_title));
        match found {
            Some(row) => {
                piece.key.clone_from(&row.note_key);
                piece.path.clone_from(&row.relative_path);
                item.number = None;
                item.title = None;
                matched += 1;
            }
            None => {
                if let Some(info) = info {
                    item.number.clone_from(&info.number);
                    item.title = Some(info.title.clone());
                }
                unmatched.push(info.cloned().unwrap_or_else(|| piece_info(&[], item)));
            }
        }
    }
    MatchedSet {
        set,
        matched,
        unmatched,
    }
}

/// `set` as an addition beside the set with its id: a new id, and the name `<name> (2)`, "(3)", … — the first
/// that no set in `store` has.
#[must_use]
pub fn keep_both(mut set: Set, store: &SetStore) -> Set {
    set.id = new_id(&set.id);
    let taken = |name: &str| store.sets().iter().any(|other| other.name == name);
    let name = (2..)
        .map(|n| format!("{} ({n})", set.name))
        .find(|name| !taken(name))
        .unwrap_or_default();
    set.name = name;
    set
}

/// Pairs each piece of `set` with a piece of `local` that it replaces, as `(item id in set, item id in local)`:
/// matched by key, else by path. A piece in a set more than once pairs with the local copies in order.
#[must_use]
pub fn pair_items(set: &Set, local: &Set) -> Vec<(String, String)> {
    let mut unpaired: Vec<(&str, &crate::favorites::PieceRef)> = local
        .items
        .iter()
        .filter_map(|item| match &item.kind {
            ItemKind::Piece(piece) => Some((item.id.as_str(), piece)),
            ItemKind::Note { .. } => None,
        })
        .collect();
    let mut pairs = Vec::new();
    for item in &set.items {
        let ItemKind::Piece(piece) = &item.kind else {
            continue;
        };
        let Some(index) = unpaired
            .iter()
            .position(|(_, local)| local.key == piece.key)
            .or_else(|| {
                unpaired
                    .iter()
                    .position(|(_, local)| local.path == piece.path)
            })
        else {
            continue;
        };
        let (local_id, _) = unpaired.remove(index);
        pairs.push((item.id.clone(), local_id.to_owned()));
    }
    pairs
}

/// Keeps the recipient's set notes when `set` replaces `local`: each piece of `set` without a set note takes the
/// note of the piece in `local` it pairs with ([`pair_items`]). A note in `set` wins over the local one.
pub fn keep_set_notes(set: &mut Set, local: &Set) {
    for (id, local_id) in pair_items(set, local) {
        let note = local
            .items
            .iter()
            .find(|item| item.id == local_id)
            .and_then(|item| item.set_note.clone());
        if let Some(item) = set.items.iter_mut().find(|item| item.id == id)
            && item.set_note.is_none()
        {
            item.set_note = note;
        }
    }
}

/// What is shown for a piece item: the library row's number, title and composer, or, when the library lacks it,
/// the number and title a shared set gave it, else its stored path's file stem.
fn piece_info(rows: &[SearchRow], item: &SetItem) -> SharedPiece {
    let ItemKind::Piece(piece) = &item.kind else {
        return SharedPiece {
            number: None,
            title: String::new(),
            composer: None,
        };
    };
    match rows.iter().find(|row| row.note_key == piece.key) {
        Some(row) => SharedPiece {
            number: row.id.clone(),
            title: row.title.clone(),
            composer: row.composer_or_artist.clone(),
        },
        None => SharedPiece {
            number: item.number.clone(),
            title: item.title.clone().unwrap_or_else(|| file_stem(&piece.path)),
            composer: None,
        },
    }
}

/// A stored path's file name without its extension, or the whole path when it has none.
pub(crate) fn file_stem(path: &str) -> String {
    Path::new(path)
        .file_stem()
        .and_then(|stem| stem.to_str())
        .unwrap_or(path)
        .to_owned()
}

/// The shared set file text: `{"schema_version":2,"app":"notae","kind":"set","set":{…}}`, or with `overlays`
/// (the drawings, as `(item id, overlay)`) version 3 with `"overlays":[{"item_id":…,"overlay":{…}}]`, which
/// 0.7.x cannot read. Each piece carries its
/// number, title and composer. Set notes are included only with `with_notes`; score notes, favorites and the
/// last opened item are never included.
#[must_use]
pub fn share_json(
    set: &Set,
    rows: &[SearchRow],
    with_notes: bool,
    overlays: Option<&[(String, Overlay)]>,
) -> String {
    let mut shared = set.clone();
    shared.last_opened_item = None;
    shared.archived = false;
    if !with_notes {
        for item in &mut shared.items {
            item.set_note = None;
        }
    }
    let mut value = serde_json::to_value(&shared).unwrap_or(Value::Null);
    if let Some(items) = value.get_mut("items").and_then(Value::as_array_mut) {
        for (out, item) in items.iter_mut().zip(&set.items) {
            let (ItemKind::Piece(_), Some(out)) = (&item.kind, out.as_object_mut()) else {
                continue;
            };
            let info = piece_info(rows, item);
            out.remove("number");
            if let Some(number) = info.number {
                out.insert("number".to_owned(), Value::String(number));
            }
            out.insert("title".to_owned(), Value::String(info.title));
            if let Some(composer) = info.composer {
                out.insert("composer".to_owned(), Value::String(composer));
            }
        }
    }
    let Some(overlays) = overlays else {
        return json!({"schema_version": NOTES_SCHEMA_VERSION, "app": APP, "kind": "set", "set": value})
            .to_string();
    };
    let drawn: Vec<Value> = overlays
        .iter()
        .map(|(item_id, overlay)| json!({"item_id": item_id, "overlay": overlay}))
        .collect();
    json!({"schema_version": DRAWINGS_SCHEMA_VERSION, "app": APP, "kind": "set", "set": value, "overlays": drawn})
        .to_string()
}

/// A plain list of the set for people without Notae: a header line, then pieces numbered by their order among
/// pieces (`1. 123 – Title (Composer)`) and text notes unnumbered, indented. With `with_notes`, a piece's set note
/// follows it as an indented `– note` line.
#[must_use]
pub fn share_text(set: &Set, rows: &[SearchRow], with_notes: bool) -> String {
    let mut out = set.name.clone();
    if let Some(date) = &set.date {
        let _ = write!(out, " · {date}");
    }
    let mut position = 0;
    for item in &set.items {
        match &item.kind {
            ItemKind::Piece(_) => {
                position += 1;
                let info = piece_info(rows, item);
                let _ = write!(out, "\n{position}. ");
                if let Some(number) = &info.number {
                    let _ = write!(out, "{number} – ");
                }
                out.push_str(&info.title);
                if let Some(composer) = &info.composer {
                    let _ = write!(out, " ({composer})");
                }
                if with_notes && let Some(note) = &item.set_note {
                    let _ = write!(out, "\n   – {}", note.replace('\n', "\n     "));
                }
            }
            ItemKind::Note { text } => {
                let _ = write!(out, "\n   {}", text.replace('\n', "\n   "));
            }
        }
    }
    out
}

/// `<name>.notae-set`, with `/\:*?"<>|` and control characters in the name replaced by `_` and the name cut to its
/// first 100 characters; `set.notae-set` when the name is blank after that.
#[must_use]
pub fn share_file_name(name: &str) -> String {
    let clean: String = name
        .chars()
        .map(|c| {
            if c.is_control() || "/\\:*?\"<>|".contains(c) {
                '_'
            } else {
                c
            }
        })
        .collect();
    let clean: String = clean.trim().chars().take(100).collect();
    let clean = clean.trim_end();
    if clean.is_empty() {
        "set.notae-set".to_owned()
    } else {
        format!("{clean}.notae-set")
    }
}

/// Reads the `set` of a shared set file whose header was already checked. Invalid keys and repeated item ids are
/// dropped.
pub(crate) fn parse_shared(value: &Value) -> Result<SharedSet, BackupError> {
    let object = value.get("set").ok_or(BackupError::Invalid)?;
    let mut set: Set = serde_json::from_value(object.clone()).map_err(|_| BackupError::Invalid)?;
    set.drop_invalid_items();
    let text =
        |item: &Value, field: &str| item.get(field).and_then(Value::as_str).map(str::to_owned);
    let mut pieces = HashMap::new();
    for item in object
        .get("items")
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
    {
        let (Some(id), Some(title)) = (text(item, "id"), text(item, "title")) else {
            continue;
        };
        if set.items.iter().any(|kept| kept.id == id) {
            pieces.entry(id).or_insert(SharedPiece {
                number: text(item, "number"),
                title,
                composer: text(item, "composer"),
            });
        }
    }
    let overlays = value
        .get("overlays")
        .and_then(Value::as_array)
        .into_iter()
        .flatten()
        .filter_map(|drawn| {
            let item_id = drawn.get("item_id")?.as_str()?.to_owned();
            let overlay: Overlay = serde_json::from_value(drawn.get("overlay")?.clone()).ok()?;
            set.items
                .iter()
                .any(|item| item.id == item_id)
                .then_some((item_id, overlay))
        })
        .collect();
    Ok(SharedSet {
        set,
        pieces,
        overlays,
    })
}

/// The drawings each piece of `set` shows, as `(item id, overlay)` sorted by item id: the item's
/// own ("In this set only"), else its score's. A shared set carries them as the item's own.
#[must_use]
pub fn shown_overlays(set: &Set, store: &OverlayStore) -> Vec<(String, Overlay)> {
    let mut shown: Vec<(String, Overlay)> = set
        .items
        .iter()
        .filter_map(|item| {
            let ItemKind::Piece(piece) = &item.kind else {
                return None;
            };
            store
                .get(&set.id, &item.id)
                .or_else(|| store.get_score(&piece.key))
                .filter(|overlay| !overlay.is_empty())
                .map(|overlay| (item.id.clone(), overlay))
        })
        .collect();
    shown.sort_by(|a, b| a.0.cmp(&b.0));
    shown
}
