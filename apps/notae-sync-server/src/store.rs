//! The SQLite store: one row per chain, the latest version of each record.

use std::path::Path;

use rusqlite::{Connection, OptionalExtension, params};

/// The limits the server enforces; [`Limits::default`] holds the designed values.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub struct Limits {
    /// The largest blob, in bytes.
    pub blob: usize,
    /// The largest request body, in bytes.
    pub body: usize,
    /// The most writes in one push.
    pub push: usize,
    /// The most records returned by one pull.
    pub pull: usize,
    /// The most blob bytes one pull returns, past its first record; more follow on the next page.
    pub pull_bytes: usize,
    /// The most blob bytes one chain may hold.
    pub chain_bytes: u64,
    /// The most records one chain may hold.
    pub chain_records: u64,
    /// The most conflict blob bytes one push response carries; past it a conflict has no blob.
    pub conflict_bytes: usize,
}

impl Default for Limits {
    fn default() -> Self {
        Self {
            blob: 1 << 20,
            body: 8 << 20,
            push: 100,
            pull: 500,
            pull_bytes: 8 << 20,
            chain_bytes: 64 << 20,
            chain_records: 20_000,
            conflict_bytes: 4 << 20,
        }
    }
}

/// The schema; `IF NOT EXISTS` so opening an existing file is a no-op.
const SCHEMA: &str = "
CREATE TABLE IF NOT EXISTS chains  (chain BLOB PRIMARY KEY, auth_hash BLOB NOT NULL, seq INTEGER NOT NULL,
                                    bytes INTEGER NOT NULL, created INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS records (chain BLOB NOT NULL, id BLOB NOT NULL, version INTEGER NOT NULL,
                                    blob BLOB NOT NULL, PRIMARY KEY (chain, id));
CREATE TABLE IF NOT EXISTS deleted_chains (chain BLOB PRIMARY KEY, deleted INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS records_by_version ON records (chain, version);
";

/// The server's storage. Every chain and record id is 32 bytes; versions are the chain's sequence.
pub struct Store {
    conn: Connection,
    /// The limits; tests lower them to reach them cheaply.
    pub limits: Limits,
}

/// A record as stored.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(crate) struct Stored {
    pub id: Vec<u8>,
    pub version: i64,
    pub blob: Vec<u8>,
}

/// One write of a push.
pub(crate) struct Write {
    pub id: Vec<u8>,
    pub base: i64,
    pub blob: Vec<u8>,
}

/// The outcome of one write.
pub(crate) enum Written {
    Ok {
        id: Vec<u8>,
        version: i64,
    },
    /// `blob` is `None` when the server has no such record, or when the response already carries
    /// [`Limits::conflict_bytes`] of conflict blobs (the device pulls the record instead).
    Conflict {
        id: Vec<u8>,
        version: i64,
        blob: Option<Vec<u8>>,
    },
}

/// Why a store call failed.
#[derive(Debug)]
pub(crate) enum StoreError {
    /// The chain exists and the token's hash differs.
    Unauthorized,
    /// The push would pass a chain limit; nothing was written.
    TooLarge,
    /// SQLite failed.
    Sql(rusqlite::Error),
}

impl From<rusqlite::Error> for StoreError {
    fn from(e: rusqlite::Error) -> Self {
        StoreError::Sql(e)
    }
}

/// The most pages the database grows to: 4 GiB of SQLite's 4 KiB pages. Creating a chain is open to
/// all, so this, not the disk, is what a flood of them fills; pushes then fail with a `500`.
const MAX_PAGES: u32 = 1 << 20;

impl Store {
    /// Opens (or creates) the database file, in WAL mode.
    pub fn open(path: &Path) -> rusqlite::Result<Self> {
        let conn = Connection::open(path)?;
        conn.pragma_update(None, "journal_mode", "WAL")?;
        Self::with(conn)
    }

    /// A store in memory, for tests.
    pub fn in_memory() -> rusqlite::Result<Self> {
        Self::with(Connection::open_in_memory()?)
    }

    fn with(conn: Connection) -> rusqlite::Result<Self> {
        conn.execute_batch(SCHEMA)?;
        conn.query_row(&format!("PRAGMA max_page_count = {MAX_PAGES}"), [], |_| {
            Ok(())
        })?;
        Ok(Self {
            conn,
            limits: Limits::default(),
        })
    }

    /// The SHA-256 of the chain's token, or `None` for an unknown chain.
    pub(crate) fn auth_hash(&self, chain: &[u8]) -> rusqlite::Result<Option<Vec<u8>>> {
        self.conn
            .query_row(
                "SELECT auth_hash FROM chains WHERE chain = ?1",
                [chain],
                |row| row.get(0),
            )
            .optional()
    }

    /// Whether the chain was deleted; a deleted chain never comes back.
    pub(crate) fn is_deleted(&self, chain: &[u8]) -> rusqlite::Result<bool> {
        self.conn.query_row(
            "SELECT EXISTS (SELECT 1 FROM deleted_chains WHERE chain = ?1)",
            [chain],
            |row| row.get(0),
        )
    }

    /// Up to `limit` records with `version > since` and `Limits::pull_bytes` of blobs (at least one
    /// record), oldest first, and whether more follow.
    pub(crate) fn pull(
        &self,
        chain: &[u8],
        since: i64,
        limit: usize,
    ) -> rusqlite::Result<(Vec<Stored>, bool)> {
        let mut statement = self.conn.prepare_cached(
            "SELECT id, version, blob FROM records WHERE chain = ?1 AND version > ?2
             ORDER BY version LIMIT ?3",
        )?;
        let fetch = i64::try_from(limit).unwrap_or(i64::MAX).saturating_add(1);
        let rows = statement.query_map(params![chain, since, fetch], |row| {
            Ok(Stored {
                id: row.get(0)?,
                version: row.get(1)?,
                blob: row.get(2)?,
            })
        })?;
        let mut records: Vec<Stored> = Vec::new();
        let mut bytes = 0;
        for row in rows {
            let record = row?;
            bytes += record.blob.len();
            let full = records.len() >= limit || bytes > self.limits.pull_bytes;
            if full && !records.is_empty() {
                return Ok((records, true));
            }
            records.push(record);
        }
        Ok((records, false))
    }

    /// Applies `writes` in one transaction, creating the chain with `auth_hash` on its first write.
    /// Each write is stored only if the record's current version (0 when absent) equals its base.
    pub(crate) fn push(
        &mut self,
        chain: &[u8],
        auth_hash: &[u8],
        writes: &[Write],
    ) -> Result<Vec<Written>, StoreError> {
        let limits = self.limits;
        let tx = self.conn.transaction()?;
        let existing: Option<(Vec<u8>, i64, i64)> = tx
            .query_row(
                "SELECT auth_hash, seq, bytes FROM chains WHERE chain = ?1",
                [chain],
                |row| Ok((row.get(0)?, row.get(1)?, row.get(2)?)),
            )
            .optional()?;
        let (mut seq, mut bytes) = match existing {
            Some((stored, _, _)) if stored != auth_hash => return Err(StoreError::Unauthorized),
            Some((_, seq, bytes)) => (seq, bytes),
            None => {
                tx.execute(
                    "INSERT INTO chains (chain, auth_hash, seq, bytes, created) VALUES (?1, ?2, 0, 0, unixepoch())",
                    params![chain, auth_hash],
                )?;
                (0, 0)
            }
        };
        let mut count: i64 = tx.query_row(
            "SELECT COUNT(*) FROM records WHERE chain = ?1",
            [chain],
            |row| row.get(0),
        )?;
        let mut results = Vec::with_capacity(writes.len());
        let mut conflict_budget = limits.conflict_bytes;
        for write in writes {
            let current: Option<(i64, i64)> = tx
                .query_row(
                    "SELECT version, length(blob) FROM records WHERE chain = ?1 AND id = ?2",
                    params![chain, write.id],
                    |row| Ok((row.get(0)?, row.get(1)?)),
                )
                .optional()?;
            let (version, old_len) = current.unwrap_or((0, 0));
            if version != write.base {
                let size = usize::try_from(old_len).unwrap_or(usize::MAX);
                let blob = if current.is_some() && size <= conflict_budget {
                    conflict_budget -= size;
                    Some(tx.query_row(
                        "SELECT blob FROM records WHERE chain = ?1 AND id = ?2",
                        params![chain, write.id],
                        |row| row.get(0),
                    )?)
                } else {
                    None
                };
                results.push(Written::Conflict {
                    id: write.id.clone(),
                    version,
                    blob,
                });
                continue;
            }
            seq += 1;
            bytes += len_i64(&write.blob) - old_len;
            if current.is_none() {
                count += 1;
            }
            if u64::try_from(bytes).unwrap_or(u64::MAX) > limits.chain_bytes
                || u64::try_from(count).unwrap_or(u64::MAX) > limits.chain_records
            {
                // Dropping the transaction rolls it back.
                return Err(StoreError::TooLarge);
            }
            tx.execute(
                "INSERT INTO records (chain, id, version, blob) VALUES (?1, ?2, ?3, ?4)
                 ON CONFLICT (chain, id) DO UPDATE SET version = excluded.version, blob = excluded.blob",
                params![chain, write.id, seq, write.blob],
            )?;
            results.push(Written::Ok {
                id: write.id.clone(),
                version: seq,
            });
        }
        tx.execute(
            "UPDATE chains SET seq = ?2, bytes = ?3 WHERE chain = ?1",
            params![chain, seq, bytes],
        )?;
        tx.commit()?;
        Ok(results)
    }

    /// Removes the chain and all its records; `false` if there was no such chain.
    pub(crate) fn delete(&mut self, chain: &[u8]) -> rusqlite::Result<bool> {
        let tx = self.conn.transaction()?;
        tx.execute("DELETE FROM records WHERE chain = ?1", [chain])?;
        let removed = tx.execute("DELETE FROM chains WHERE chain = ?1", [chain])?;
        tx.execute(
            "INSERT OR IGNORE INTO deleted_chains (chain, deleted) VALUES (?1, unixepoch())",
            [chain],
        )?;
        tx.commit()?;
        Ok(removed > 0)
    }
}

fn len_i64(blob: &[u8]) -> i64 {
    i64::try_from(blob.len()).unwrap_or(i64::MAX)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_database_stops_growing_at_its_cap() {
        let store = Store::in_memory().unwrap();
        let cap: u32 = store
            .conn
            .query_row("PRAGMA max_page_count", [], |row| row.get(0))
            .unwrap();
        let page: u32 = store
            .conn
            .query_row("PRAGMA page_size", [], |row| row.get(0))
            .unwrap();
        assert_eq!(u64::from(cap) * u64::from(page), 4 << 30);

        store
            .conn
            .execute_batch("PRAGMA max_page_count = 20")
            .unwrap();
        let full = store
            .conn
            .execute_batch("CREATE TABLE t (b BLOB); INSERT INTO t VALUES (zeroblob(200000));");
        assert!(full.is_err());
    }
}
