//! The most recently opened scores, stored as content keys, each with its library path when
//! known and the time it was opened, in a private text file.

#![forbid(unsafe_code)]

use std::collections::HashMap;
use std::io;

use crate::store_file::StoreFile;

/// How many scores the Recent section remembers.
pub const RECENT_LIMIT: usize = 20;

/// Content keys (lowercase SHA-256 hex) of recently opened scores, newest first.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct RecentScores {
    keys: Vec<String>,
    /// The library path of a key, to follow its PDF when its content changes ([`Self::relink`]).
    paths: HashMap<String, String>,
    /// When each key was last opened, in unix ms; missing (0) in a file from before sync.
    opened: HashMap<String, i64>,
}

/// One recently opened score.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct RecentEntry {
    /// The content key.
    pub key: String,
    /// The library path; empty when not known.
    pub path: String,
    /// When it was last opened, in unix ms; 0 when not known.
    pub opened: i64,
}

pub(crate) fn is_content_key(text: &str) -> bool {
    text.len() == 64
        && text
            .bytes()
            .all(|byte| matches!(byte, b'0'..=b'9' | b'a'..=b'f'))
}

impl RecentScores {
    /// Parses one key per line, optionally followed by a tab and its path, and another tab and
    /// the time it was opened; invalid lines and repeats are dropped.
    #[must_use]
    pub fn from_text(text: &str) -> Self {
        let mut recent = Self::default();
        for line in text.lines() {
            let (key, rest) = line
                .split_once('\t')
                .map_or((line.trim(), None), |(key, rest)| (key.trim(), Some(rest)));
            // The last field is the time only when it is a number: an older two-column line
            // keeps its whole path, tabs and all.
            let (path, opened) = match rest.and_then(|rest| rest.rsplit_once('\t')) {
                Some((path, opened)) => match opened.trim().parse::<i64>() {
                    Ok(opened) => (Some(path), opened),
                    Err(_) => (rest, 0),
                },
                None => (rest, 0),
            };
            if !is_content_key(key)
                || recent.keys.iter().any(|known| known == key)
                || recent.keys.len() >= RECENT_LIMIT
            {
                continue;
            }
            recent.keys.push(key.to_owned());
            recent.opened.insert(key.to_owned(), opened);
            if let Some(path) = path.filter(|path| !path.is_empty()) {
                recent.paths.insert(key.to_owned(), path.to_owned());
            }
        }
        recent
    }

    /// One key per line, newest first, then a tab and its path (empty when not known), and a
    /// tab and the time it was opened.
    #[must_use]
    pub fn to_text(&self) -> String {
        self.entries()
            .into_iter()
            .map(|entry| format!("{}\t{}\t{}\n", entry.key, entry.path, entry.opened))
            .collect()
    }

    /// Reads `file`; a missing or unreadable file is an empty list.
    #[must_use]
    pub fn load(file: &StoreFile) -> Self {
        file.read_text()
            .map_or_else(Self::default, |text| Self::from_text(&text))
    }

    /// Writes through a temporary file so a crash never leaves half a list.
    ///
    /// # Errors
    ///
    /// Returns the I/O error from writing or renaming the file.
    pub fn save(&self, file: &StoreFile) -> io::Result<()> {
        file.write_text(&self.to_text())
    }

    /// Moves `key`, opened at `now_ms` and found at library `path`, to the front. An empty
    /// `path` keeps the one known. Keys that are not content keys are ignored. The list may grow
    /// past [`RECENT_LIMIT`] until [`Self::trim`].
    pub fn record_at(&mut self, key: &str, path: &str, now_ms: i64) {
        if !is_content_key(key) {
            return;
        }
        self.keys.retain(|existing| existing != key);
        self.keys.insert(0, key.to_owned());
        self.opened.insert(key.to_owned(), now_ms);
        if !path.is_empty() {
            self.paths.insert(key.to_owned(), path.to_owned());
        }
    }

    /// Stores `key`, opened at `opened` and found at `path` (a pulled entry), in its place by
    /// time, newest first; an empty `path` keeps the one known. Keys that are not content keys
    /// are ignored. Returns whether anything changed.
    pub fn put(&mut self, key: &str, path: &str, opened: i64) -> bool {
        if !is_content_key(key) {
            return false;
        }
        let before = self.entries();
        self.keys.retain(|existing| existing != key);
        let at = self
            .keys
            .iter()
            .position(|known| self.opened.get(known).copied().unwrap_or_default() < opened)
            .unwrap_or(self.keys.len());
        self.keys.insert(at, key.to_owned());
        self.opened.insert(key.to_owned(), opened);
        if !path.is_empty() {
            self.paths.insert(key.to_owned(), path.to_owned());
        }
        self.entries() != before
    }

    /// Forgets `key`. Returns whether it was listed.
    pub fn remove(&mut self, key: &str) -> bool {
        let before = self.keys.len();
        self.keys.retain(|existing| existing != key);
        self.paths.remove(key);
        self.opened.remove(key);
        self.keys.len() != before
    }

    /// Keeps the `max` newest keys; returns the keys dropped, newest first.
    pub fn trim(&mut self, max: usize) -> Vec<String> {
        let dropped = self.keys.split_off(self.keys.len().min(max));
        for key in &dropped {
            self.paths.remove(key);
            self.opened.remove(key);
        }
        dropped
    }

    /// Points each key that is not in `library` at the entry with its path, as favorites do.
    /// `library` holds `(key, path)` pairs. A key that ends up listed twice keeps its newer place.
    /// Returns whether anything changed.
    pub fn relink(&mut self, library: &[(String, String)]) -> bool {
        let mut changed = false;
        for key in &mut self.keys {
            if library.iter().any(|(known, _)| known == key) {
                continue;
            }
            let Some(path) = self.paths.get(key.as_str()).cloned() else {
                continue;
            };
            if let Some((new, _)) = library.iter().find(|(_, at)| *at == path) {
                self.paths.remove(key.as_str());
                self.paths.insert(new.clone(), path);
                let opened = self.opened.remove(key.as_str()).unwrap_or_default();
                let kept = self.opened.entry(new.clone()).or_default();
                *kept = (*kept).max(opened);
                key.clone_from(new);
                changed = true;
            }
        }
        let mut seen = std::collections::HashSet::new();
        let before = self.keys.len();
        self.keys.retain(|key| seen.insert(key.clone()));
        changed || self.keys.len() != before
    }

    /// Keys, newest first.
    #[must_use]
    pub fn keys(&self) -> &[String] {
        &self.keys
    }

    /// The scores with their paths and times, newest first.
    #[must_use]
    pub fn entries(&self) -> Vec<RecentEntry> {
        self.keys
            .iter()
            .map(|key| RecentEntry {
                key: key.clone(),
                path: self.paths.get(key).cloned().unwrap_or_default(),
                opened: self.opened.get(key).copied().unwrap_or_default(),
            })
            .collect()
    }
}
