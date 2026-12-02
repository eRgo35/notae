//! The most recently opened scores, stored as content keys, each with its library path when
//! known, in a private text file.

#![forbid(unsafe_code)]

use std::collections::HashMap;
use std::fs;
use std::io;
use std::path::Path;

/// How many scores the Recent section remembers.
pub const RECENT_LIMIT: usize = 30;

/// Content keys (lowercase SHA-256 hex) of recently opened scores, newest first.
#[derive(Debug, Clone, Default, PartialEq, Eq)]
pub struct RecentScores {
    keys: Vec<String>,
    /// The library path of a key, to follow its PDF when its content changes ([`Self::relink`]).
    paths: HashMap<String, String>,
}

pub(crate) fn is_content_key(text: &str) -> bool {
    text.len() == 64
        && text
            .bytes()
            .all(|byte| matches!(byte, b'0'..=b'9' | b'a'..=b'f'))
}

impl RecentScores {
    /// Parses one key per line, optionally followed by a tab and its path; invalid lines and
    /// repeats are dropped.
    #[must_use]
    pub fn from_text(text: &str) -> Self {
        let mut recent = Self::default();
        for line in text.lines() {
            let (key, path) = line
                .split_once('\t')
                .map_or((line.trim(), None), |(key, path)| (key.trim(), Some(path)));
            if !is_content_key(key)
                || recent.keys.iter().any(|known| known == key)
                || recent.keys.len() >= RECENT_LIMIT
            {
                continue;
            }
            recent.keys.push(key.to_owned());
            if let Some(path) = path.filter(|path| !path.is_empty()) {
                recent.paths.insert(key.to_owned(), path.to_owned());
            }
        }
        recent
    }

    /// One key per line, newest first, with a tab and its path when known.
    #[must_use]
    pub fn to_text(&self) -> String {
        self.keys
            .iter()
            .map(|key| match self.paths.get(key) {
                Some(path) => format!("{key}\t{path}\n"),
                None => format!("{key}\n"),
            })
            .collect()
    }

    /// Reads `path`; a missing or unreadable file is an empty list.
    #[must_use]
    pub fn load(path: &Path) -> Self {
        fs::read_to_string(path).map_or_else(|_| Self::default(), |text| Self::from_text(&text))
    }

    /// Writes through a temporary file so a crash never leaves half a list.
    ///
    /// # Errors
    ///
    /// Returns the I/O error from writing or renaming the file.
    pub fn save(&self, path: &Path) -> io::Result<()> {
        crate::favorites::write_atomically(path, &self.to_text())
    }

    /// Moves `key` to the front. Keys that are not content keys are ignored.
    pub fn record(&mut self, key: &str) {
        if !is_content_key(key) {
            return;
        }
        self.keys.retain(|existing| existing != key);
        self.keys.insert(0, key.to_owned());
        for dropped in self.keys.split_off(self.keys.len().min(RECENT_LIMIT)) {
            self.paths.remove(&dropped);
        }
    }

    /// Moves `key`, found at library `path`, to the front ([`Self::record`]).
    pub fn record_at(&mut self, key: &str, path: &str) {
        self.record(key);
        if self.keys.iter().any(|known| known == key) {
            self.paths.insert(key.to_owned(), path.to_owned());
        }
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
}
