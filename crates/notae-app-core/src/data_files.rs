//! The app's own data (store files, overlays, thumbnails) behind one interface, so the same
//! core runs over plain files (Android) or a SQLite database (the browser).

use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::{Mutex, MutexGuard};

use rusqlite::{Connection, OptionalExtension, params};

/// The app's own data (not the library): store files, overlays, thumbnails.
/// `name` is a `/`-separated relative path such as `overlays/<set>/<item>.json`.
pub trait DataFiles: Send + Sync + std::fmt::Debug {
    /// The bytes of `name`, or `None` when it does not exist.
    fn read(&self, name: &str) -> io::Result<Option<Vec<u8>>>;
    /// Replaces `name` atomically: a reader sees the old bytes or the new ones.
    fn write(&self, name: &str, bytes: &[u8]) -> io::Result<()>;
    /// Whether `name` exists as a file, without reading it.
    fn exists(&self, name: &str) -> io::Result<bool>;
    /// Missing is not an error.
    fn remove(&self, name: &str) -> io::Result<()>;
    /// Removes `prefix` and everything below it (`prefix` names a directory).
    fn remove_all(&self, prefix: &str) -> io::Result<()>;
    /// The names directly below the directory `prefix` ("" = the top), files only, sorted.
    fn list(&self, prefix: &str) -> io::Result<Vec<String>>;
    /// What the UI is given to load `name`: an absolute path for files, the name itself otherwise.
    fn locator(&self, name: &str) -> String;
    /// A real file path when the platform can write `name` directly (thumbnails on Android).
    fn path(&self, name: &str) -> Option<PathBuf>;
}

fn invalid(name: &str) -> io::Error {
    io::Error::new(
        io::ErrorKind::InvalidInput,
        format!("invalid data file name {name:?}"),
    )
}

/// Refuses names that could leave the data directory or are not plain relative paths.
fn check_name(name: &str) -> io::Result<&str> {
    let bad = name.is_empty()
        || name.starts_with('/')
        || name.contains('\\')
        || name.split('/').any(|part| matches!(part, "" | "." | ".."));
    if bad { Err(invalid(name)) } else { Ok(name) }
}

/// `prefix` as a directory name: "" is the top, anything else must be a valid name.
fn check_prefix(prefix: &str) -> io::Result<&str> {
    if prefix.is_empty() {
        Ok(prefix)
    } else {
        check_name(prefix)
    }
}

/// Data files in a directory on disk.
#[derive(Debug)]
pub struct FsDataFiles {
    root: PathBuf,
}

impl FsDataFiles {
    /// Uses `root` as the data directory, creating it.
    pub fn new(root: PathBuf) -> io::Result<Self> {
        fs::create_dir_all(&root)?;
        Ok(Self { root })
    }

    fn file(&self, name: &str) -> io::Result<PathBuf> {
        Ok(self.root.join(check_name(name)?))
    }
}

fn ignore_missing(result: io::Result<()>) -> io::Result<()> {
    match result {
        Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
        other => other,
    }
}

impl DataFiles for FsDataFiles {
    fn read(&self, name: &str) -> io::Result<Option<Vec<u8>>> {
        match fs::read(self.file(name)?) {
            Ok(bytes) => Ok(Some(bytes)),
            Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(None),
            Err(error) => Err(error),
        }
    }

    fn write(&self, name: &str, bytes: &[u8]) -> io::Result<()> {
        let path = self.file(name)?;
        if let Some(parent) = path.parent() {
            fs::create_dir_all(parent)?;
        }
        // Through a sibling `.tmp` that reaches the disk before the rename, so a power cut
        // leaves the old file or the new one, never an empty one.
        let temporary = path.with_extension("tmp");
        {
            let mut file = fs::File::create(&temporary)?;
            io::Write::write_all(&mut file, bytes)?;
            file.sync_all()?;
        }
        fs::rename(temporary, path)
    }

    fn exists(&self, name: &str) -> io::Result<bool> {
        Ok(self.file(name)?.is_file())
    }

    fn remove(&self, name: &str) -> io::Result<()> {
        ignore_missing(fs::remove_file(self.file(name)?))
    }

    fn remove_all(&self, prefix: &str) -> io::Result<()> {
        ignore_missing(fs::remove_dir_all(self.file(prefix)?))
    }

    fn list(&self, prefix: &str) -> io::Result<Vec<String>> {
        let dir = if check_prefix(prefix)?.is_empty() {
            self.root.clone()
        } else {
            self.file(prefix)?
        };
        let entries = match fs::read_dir(dir) {
            Ok(entries) => entries,
            Err(error) if error.kind() == io::ErrorKind::NotFound => return Ok(Vec::new()),
            Err(error) => return Err(error),
        };
        let mut names = Vec::new();
        for entry in entries {
            let entry = entry?;
            if entry.file_type()?.is_file()
                && let Ok(name) = entry.file_name().into_string()
            {
                names.push(name);
            }
        }
        names.sort();
        Ok(names)
    }

    fn locator(&self, name: &str) -> String {
        self.root.join(name).to_string_lossy().into_owned()
    }

    fn path(&self, name: &str) -> Option<PathBuf> {
        self.file(name).ok()
    }
}

/// Data files as rows of one SQLite table.
#[derive(Debug)]
pub struct SqliteDataFiles {
    conn: Mutex<Connection>,
}

fn sql_error(error: rusqlite::Error) -> io::Error {
    io::Error::other(error)
}

impl SqliteDataFiles {
    /// Opens or creates `path` with table `data_files(name TEXT PRIMARY KEY, bytes BLOB NOT NULL)`.
    pub fn open(path: &str) -> io::Result<Self> {
        let conn = Connection::open(Path::new(path)).map_err(sql_error)?;
        conn.execute(
            "CREATE TABLE IF NOT EXISTS data_files (name TEXT PRIMARY KEY, bytes BLOB NOT NULL)",
            [],
        )
        .map_err(sql_error)?;
        Ok(Self {
            conn: Mutex::new(conn),
        })
    }

    fn conn(&self) -> io::Result<MutexGuard<'_, Connection>> {
        self.conn
            .lock()
            .map_err(|_| io::Error::other("data files connection poisoned"))
    }
}

/// The half-open key range `[prefix/, prefix0)` that holds everything below `prefix`
/// (`0` is the character after `/`); the whole table for the top.
fn below(prefix: &str) -> (String, String) {
    if prefix.is_empty() {
        (String::new(), "\u{10FFFF}".to_owned())
    } else {
        (format!("{prefix}/"), format!("{prefix}0"))
    }
}

impl DataFiles for SqliteDataFiles {
    fn read(&self, name: &str) -> io::Result<Option<Vec<u8>>> {
        let name = check_name(name)?;
        self.conn()?
            .query_row(
                "SELECT bytes FROM data_files WHERE name = ?1",
                params![name],
                |row| row.get(0),
            )
            .optional()
            .map_err(sql_error)
    }

    fn write(&self, name: &str, bytes: &[u8]) -> io::Result<()> {
        let name = check_name(name)?;
        self.conn()?
            .execute(
                "INSERT INTO data_files (name, bytes) VALUES (?1, ?2)
                 ON CONFLICT(name) DO UPDATE SET bytes = excluded.bytes",
                params![name, bytes],
            )
            .map(drop)
            .map_err(sql_error)
    }

    fn exists(&self, name: &str) -> io::Result<bool> {
        let name = check_name(name)?;
        self.conn()?
            .query_row(
                "SELECT 1 FROM data_files WHERE name = ?1",
                params![name],
                |_| Ok(()),
            )
            .optional()
            .map(|found| found.is_some())
            .map_err(sql_error)
    }

    fn remove(&self, name: &str) -> io::Result<()> {
        let name = check_name(name)?;
        self.conn()?
            .execute("DELETE FROM data_files WHERE name = ?1", params![name])
            .map(drop)
            .map_err(sql_error)
    }

    fn remove_all(&self, prefix: &str) -> io::Result<()> {
        let (from, to) = below(check_name(prefix)?);
        self.conn()?
            .execute(
                "DELETE FROM data_files WHERE name >= ?1 AND name < ?2",
                params![from, to],
            )
            .map(drop)
            .map_err(sql_error)
    }

    fn list(&self, prefix: &str) -> io::Result<Vec<String>> {
        let (from, to) = below(check_prefix(prefix)?);
        let conn = self.conn()?;
        let mut statement = conn
            .prepare("SELECT name FROM data_files WHERE name >= ?1 AND name < ?2 ORDER BY name")
            .map_err(sql_error)?;
        let names = statement
            .query_map(params![from, to], |row| row.get::<_, String>(0))
            .map_err(sql_error)?;
        let mut direct = Vec::new();
        for name in names {
            let name = name.map_err(sql_error)?;
            if let Some(rest) = name.get(from.len()..)
                && !rest.contains('/')
            {
                direct.push(rest.to_owned());
            }
        }
        Ok(direct)
    }

    fn locator(&self, name: &str) -> String {
        name.to_owned()
    }

    fn path(&self, _name: &str) -> Option<PathBuf> {
        None
    }
}
