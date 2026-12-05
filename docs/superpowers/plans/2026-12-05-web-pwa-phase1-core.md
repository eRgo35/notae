# Web PWA, Phase 1: the core runs in a browser — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `notae-app-core` can run single-threaded inside a browser Worker (no threads, no `std::fs`, no `std::time::*::now`) while the Android app keeps its current threaded, file-based behaviour unchanged.

**Architecture:** Three seams, each with a native implementation that is exactly today's behaviour and a second one the web uses: a **clock** (`web-time`, which re-exports `std::time` on native), a **data store** (`DataFiles`: files in the data directory on Android, rows in a SQLite table on the web), and a **driver** (`Driver::Threads` = today's core thread and worker thread; `Driver::Pump` = the host calls `pump()` and all work runs on its thread). No Kotlin change.

**Tech Stack:** Rust 1.98.1, rusqlite 0.43 (already in the workspace), `web-time` (new, approved in the spec), UniFFI 0.33 (unchanged).

**Spec:** `docs/superpowers/specs/2026-12-05-web-pwa-design.md` (section "Core changes" and Phase 1). Two simplifications of the spec, recorded there in Task 7: the Pump driver runs each queued command to completion (no chunked, resumable rescan yet; measured first in Phase 2), and the JSON stores keep their files and formats, stored through `DataFiles` (Android files unchanged, no migration) instead of becoming relational tables.

## Global Constraints

- Rust 1.98.1 (`rust-toolchain.toml`), edition 2024, `unsafe_code = "forbid"` everywhere, no exceptions.
- Production code: no unchecked `unwrap`/`expect` (`cargo clippy --workspace --lib --bins -- -D warnings -D clippy::unwrap_used -D clippy::expect_used`); tests may use them.
- New dependency allowed in this phase: `web-time` 1.1 only. Anything else goes back to the maintainer.
- Android behaviour unchanged: the data directory keeps the same file names and formats (`recent.txt`, `ui-prefs.txt`, `favorites.json`, `score-notes.json`, `sets.json`, `overlays/`, `thumbnails/<sha256>.png`, `library-root.json`, `pending-set.json`, `index.sqlite`), the same atomic write (`.tmp` + fsync + rename) and the same `.corrupt` copy of an unparsable store.
- The UniFFI surface (`NotaeCore::new`, `dispatch`, `back`, `snapshot`, the callbacks, `Snapshot`) does not change; new API is plain Rust (`pub`, not `#[uniffi::export]`).
- Quality gate: `scripts/check.sh fast` green after every task; Conventional Commits (`refactor(core): …`, `feat(core): …`, `ci: …`, `docs(adr): …`).

## Review Focus

1. **A store file name with `..`, a leading `/` or a backslash** reaches `DataFiles` (overlay ids come from shared sets): it must be refused with an `io::ErrorKind::InvalidInput` error, never escape the data directory. Test in Task 2.
2. **A damaged store on the web** (a row that does not parse) must be kept as `<name>.corrupt` exactly as on Android before it is overwritten. Test in Task 3 against `SqliteDataFiles`.
3. **`pump()` called from inside a listener callback** (the web host will post a snapshot and may pump again): must not deadlock; the lock is never held while the listener runs. Test in Task 5.
4. **Opening a second library while a scan is queued under the Pump driver**: the old worker's queued commands are dropped and its events never reach the new library (today's `is_current` rule). Test in Task 5.
5. **A thumbnail requested on the web, where the platform cannot render to a path**: the scan still completes, the row shows no thumbnail, and a thumbnail stored later through `ThumbnailCache::store` appears in the next snapshot. Test in Task 3.

---

### Task 1: Clock through `web-time`

**Files:**
- Modify: `crates/notae-domain/Cargo.toml`, `crates/notae-app-core/Cargo.toml`, `Cargo.toml` (`[workspace.dependencies] web-time = "1.1"`)
- Modify: `crates/notae-domain/src/identity.rs:5,177`, `crates/notae-app-core/src/api.rs:40,388`, `crates/notae-app-core/src/storage.rs:60,131,188`, `crates/notae-app-core/src/sets.rs:11,197`, `crates/notae-app-core/src/ui.rs:1782-1786`
- Create: `clippy.toml`

**Interfaces:**
- Produces: every "now" in production code reads `web_time::SystemTime::now()` / `web_time::Instant::now()`. Public signatures that take or return `std::time::SystemTime` (`EpochTimestamp::from_system_time`, `to_system_time`, `LibrarySource::last_verified`) keep the `std` type; on native `web_time::SystemTime` *is* `std::time::SystemTime`, so only the `now()` sites change. Where a wasm build needs a `std` value (e.g. `EpochTimestamp::now`), go through `duration_since(web_time::UNIX_EPOCH)`.

- [ ] **Step 1: Add the guard first.** Create `clippy.toml`:

```toml
disallowed-methods = [
  { path = "std::time::SystemTime::now", reason = "panics on wasm32; use web_time::SystemTime::now" },
  { path = "std::time::Instant::now", reason = "panics on wasm32; use web_time::Instant::now" },
]
```

- [ ] **Step 2: Run the lib Clippy pass and see it fail**

Run: `cargo clippy --workspace --lib --bins -- -D warnings -D clippy::unwrap_used -D clippy::expect_used`
Expected: FAIL with `use of a disallowed method` at the five call sites listed above (tests are not in this pass; test code may keep `std::time`, add `#![allow(clippy::disallowed_methods)]` to a test file only if the all-targets pass flags it).

- [ ] **Step 3: Add `web-time` and switch the call sites.**

- [ ] **Step 4: Run the gate**

Run: `scripts/check.sh fast`
Expected: PASS (same test count as before).

- [ ] **Step 5: Commit** — `refactor(core): read the clock through web-time`

---

### Task 2: `DataFiles`, with a filesystem and a SQLite implementation

**Files:**
- Create: `crates/notae-app-core/src/data_files.rs`
- Modify: `crates/notae-app-core/src/lib.rs` (`pub mod data_files;`), `crates/notae-app-core/Cargo.toml` (`rusqlite = { workspace = true }`)
- Test: `crates/notae-app-core/tests/data_files.rs`

**Interfaces:**
- Produces:

```rust
/// The app's own data (not the library): store files, overlays, thumbnails.
/// `name` is a `/`-separated relative path such as `overlays/<set>/<item>.json`.
pub trait DataFiles: Send + Sync + std::fmt::Debug {
    fn read(&self, name: &str) -> io::Result<Option<Vec<u8>>>;
    /// Replaces `name` atomically: a reader sees the old bytes or the new ones.
    fn write(&self, name: &str, bytes: &[u8]) -> io::Result<()>;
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

pub struct FsDataFiles { /* root: PathBuf */ }
impl FsDataFiles { pub fn new(root: PathBuf) -> io::Result<Self>; } // creates root

pub struct SqliteDataFiles { /* conn: Mutex<rusqlite::Connection> */ }
impl SqliteDataFiles {
    /// Opens or creates `path` with table `data_files(name TEXT PRIMARY KEY, bytes BLOB NOT NULL)`.
    pub fn open(path: &str) -> io::Result<Self>;
}
```

- `FsDataFiles::write` is today's `favorites::write_atomically` (sibling `.tmp`, `sync_all`, `rename`), creating parent directories. `SqliteDataFiles::write` is one `INSERT … ON CONFLICT(name) DO UPDATE`. `path()` is `Some` for `FsDataFiles`, `None` for `SqliteDataFiles`. Errors from rusqlite map to `io::Error::other`.
- Names are validated by one private `fn check_name(name: &str) -> io::Result<&str>`: non-empty, no leading `/`, no `\`, no empty, `.` or `..` component; else `io::ErrorKind::InvalidInput`.

- [ ] **Step 1: Write the contract tests**, each run against both implementations through a helper `fn both(test: impl Fn(&dyn DataFiles))` (temp dir and a temp `.sqlite` file):

```rust
#[test] fn missing_reads_none()            // read("a.json") == None
#[test] fn write_then_read_round_trips()   // write("a.json", b"x"); read == Some(b"x"); write again b"y" -> Some(b"y")
#[test] fn nested_names_list_by_directory() // write "overlays/s1/i1.json","overlays/s1/i2.json","overlays/s2/i1.json"
                                             // list("overlays/s1") == ["i1.json","i2.json"]; list("") excludes nested
#[test] fn remove_all_removes_a_directory() // remove_all("overlays/s1"); list("overlays/s1") empty; s2 kept
#[test] fn remove_missing_is_ok()
#[test] fn unsafe_names_are_refused()       // for n in ["", "/a", "../a", "a/../b", "a\\b", "a//b", "./a"]:
                                             //   write(n, b"x").unwrap_err().kind() == InvalidInput (and read, remove)
#[test] fn fs_locator_is_the_absolute_path_and_sqlite_locator_is_the_name()
#[test] fn sqlite_data_survives_reopen()
```

- [ ] **Step 2:** Run `cargo test -p notae-app-core --test data_files` — Expected: FAIL (module missing).
- [ ] **Step 3:** Implement `src/data_files.rs` to the interface above.
- [ ] **Step 4:** Run `cargo test -p notae-app-core --test data_files` — Expected: PASS (16 cases), then `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(core): add DataFiles over files and SQLite`

---

### Task 3: The stores, overlays and thumbnails go through `DataFiles`

**Files:**
- Modify: `crates/notae-app-core/src/favorites.rs` (move `replace_store_file`/`write_atomically` to `StoreFile`), `recent.rs`, `score_notes.rs`, `sets.rs`, `ui_prefs.rs`, `overlays.rs`, `thumbnails.rs`, `ui.rs` (setters near 365–507, 1296, 1426), `api/snapshot.rs` (`thumbnail_for`), `operations/rescan.rs:644-660`
- Create: `crates/notae-app-core/src/store_file.rs`
- Test: existing `tests/favorites.rs`, `recent.rs`, `score_notes.rs`, `sets.rs`, `ui_prefs.rs`, `overlays.rs`, `thumbnails.rs` stay green; add cases to `tests/thumbnails.rs` and `tests/favorites.rs`

**Interfaces:**
- Consumes: `DataFiles`, `FsDataFiles`, `SqliteDataFiles` (Task 2).
- Produces:

```rust
/// One store file: where it lives and its name.
#[derive(Clone, Debug)]
pub struct StoreFile { /* files: Arc<dyn DataFiles>, name: String */ }
impl StoreFile {
    pub fn new(files: Arc<dyn DataFiles>, name: impl Into<String>) -> Self;
    /// For tests and old callers: `FsDataFiles` over the parent directory, the file name as `name`.
    pub fn fs(path: &Path) -> io::Result<Self>;
    pub fn read_text(&self) -> Option<String>;      // missing or non-UTF-8 → None
    pub fn write_text(&self, text: &str) -> io::Result<()>;
    /// Today's `replace_store_file`: an existing text `parses` rejects is first kept as
    /// `<name>.corrupt` unless one exists, then `text` is written.
    pub fn replace_text(&self, text: &str, parses: impl FnOnce(&str) -> bool) -> io::Result<()>;
    pub fn remove(&self) -> io::Result<()>;
}
```

- Each store's `load(path: &Path)` / `save(&self, path: &Path)` becomes `load(file: &StoreFile)` / `save(&self, file: &StoreFile)`; tests change `&path` to `&StoreFile::fs(&path)?`.
- `Overlays` holds `Arc<dyn DataFiles>` and the prefix `overlays`; file names stay `overlays/<set_id>/<item_id>.json`.
- `ThumbnailCache::new(files: Arc<dyn DataFiles>) -> Self` (prefix `thumbnails`), plus:

```rust
pub fn locator(&self, note_key: &str) -> Option<String>;          // existing thumbnail only
pub fn store(&self, note_key: &str, png: &[u8]) -> Result<(), PdfError>;
/// Renders through the platform when `DataFiles::path` gives a file path (Android, unchanged);
/// returns Ok(None) without calling `render` when it does not (the web stores thumbnails later).
pub fn ensure(&self, note_key: &str, render: impl FnOnce(&Path) -> Result<bool, PdfError>)
    -> Result<Option<String>, PdfError>;
```
  `rendered_keys`, `discard`, `prune` keep their meaning. The snapshot's `thumbnail: Option<String>` carries `locator` (an absolute path on Android, as today).
- `copy_sidecar_thumbnail` stores the sidecar's bytes with `ThumbnailCache::store` instead of `std::fs::write`, and falls back to `ensure` + `catalog.render_thumbnail` when the sidecar has none.
- `UiModel::set_data_files(&mut self, files: Arc<dyn DataFiles>)` wires every store, overlays and the thumbnail cache to the standard names listed in Global Constraints. The existing `set_*_path` setters stay as one-line wrappers over `StoreFile::fs` so the existing UI tests need no change.

- [ ] **Step 1: Write the new failing tests**

```rust
// tests/favorites.rs
#[test] fn a_damaged_store_in_sqlite_is_kept_as_corrupt_before_it_is_replaced() {
    // files = SqliteDataFiles in a temp file; files.write("favorites.json", b"{not json");
    // Favorites::default() with one piece .save(&StoreFile::new(files.clone(), "favorites.json"))
    // assert files.read("favorites.json.corrupt") == Some(b"{not json")
    // assert Favorites::load(&same_file) has the one piece
}
// tests/thumbnails.rs
#[test] fn without_a_file_path_ensure_does_not_render_and_store_fills_in() {
    // cache over SqliteDataFiles; key = 64 hex chars
    // ensure(key, |_| panic!("must not render")) == Ok(None); locator(key) == None
    // store(key, b"png"); locator(key) == Some(format!("thumbnails/{key}.png")); rendered_keys() contains key
}
#[test] fn on_files_ensure_renders_to_a_path_as_before() {
    // cache over FsDataFiles; ensure writes through the closure; locator is an absolute path ending in "{key}.png"
}
```

- [ ] **Step 2:** Run `cargo test -p notae-app-core --test favorites --test thumbnails` — Expected: FAIL (API missing).
- [ ] **Step 3:** Add `store_file.rs`, move the stores, overlays, thumbnails and the rescan copy onto it, add `UiModel::set_data_files`.
- [ ] **Step 4:** Run `scripts/check.sh fast` — Expected: PASS, including every pre-existing store, overlay, thumbnail, UI and API test unchanged apart from `&StoreFile::fs(&path)?` arguments.
- [ ] **Step 5: Commit** — `refactor(core): keep app data behind DataFiles`

---

### Task 4: The index worker can run without a thread

**Files:**
- Modify: `crates/notae-app-core/src/operations/rescan.rs` (constructors at 61–131, `run_worker` 244–334)
- Test: `crates/notae-app-core/tests/operation_state.rs` (or a new `tests/inline_worker.rs` using `support/fs_catalog.rs`)

**Interfaces:**
- Produces:

```rust
impl OperationController {
    /// A worker with no thread: commands queue until `run_pending` runs them on the caller's thread.
    pub(crate) fn inline(local: IndexStore, catalog: Box<dyn LibraryCatalog + Send>,
                         thumbnails: Option<ThumbnailCache>) -> Self;
    /// Runs every queued command to completion, in order; `true` when it ran any.
    /// A no-op returning `false` for a threaded controller.
    pub(crate) fn run_pending(&self) -> bool;
}
```
- `run_worker`'s loop body becomes `fn handle(state: &mut WorkerState, command: WorkerCommand, events: &Sender<OperationEvent>, busy: &AtomicBool, cancellation: &AtomicU8) -> bool` (false on `Shutdown`), with `WorkerState { local, catalog, query, scope, thumbnails }`. The threaded worker loops over `commands.recv()` calling `handle`; the inline controller keeps `WorkerState` in a `Mutex<Option<WorkerState>>` and `run_pending` drains `try_recv()` into `handle`. Events go through the same channel, so `try_event`/`wait_event` work unchanged. A cancel requested before a queued rescan runs still cancels it (the existing `cancellation` checks); a rescan that is running finishes (Phase 2 measures whether chunking is needed).

- [ ] **Step 1: Write the failing tests**

```rust
#[test] fn an_inline_worker_does_nothing_until_run_pending() {
    // controller = OperationController::inline(index, fs catalog over 2 PDFs, None)
    // controller.start_rescan()?; assert controller.try_event().is_none()
    // assert controller.run_pending(); collect try_event() until None
    // events start with Started and end with Completed { rows.len() == 2, .. }
}
#[test] fn an_inline_worker_runs_on_the_calling_thread() {
    // FakePlatform records thread ids (support/fake_platform.rs `threads()`):
    // after run_pending, every recorded id == thread::current().id()
}
#[test] fn a_cancel_before_run_pending_cancels_the_queued_rescan() {
    // start_rescan; cancel; run_pending; last event is `OperationEvent::Canceled` (as the threaded worker reports it)
}
```

- [ ] **Step 2:** Run the new tests — Expected: FAIL (`inline` missing).
- [ ] **Step 3:** Extract `handle`/`WorkerState`, add `inline` and `run_pending`.
- [ ] **Step 4:** `scripts/check.sh fast` — Expected: PASS (threaded worker tests unchanged).
- [ ] **Step 5: Commit** — `refactor(core): let the index worker run without a thread`

---

### Task 5: `NotaeCore` with a Pump driver

**Files:**
- Modify: `crates/notae-app-core/src/api.rs` (constructor 100–171, `library_root_picked` 208, `Drop` 288–305, `Shared::run` 325–399, `open_root`, `start_worker` 464, `retire_in_background` 480, `ROOT_FILE`/`PENDING_SET_FILE` handling and `load_root`/`save_root`/`load_pending_set` near 1040–1075)
- Test: `crates/notae-app-core/tests/api_pump.rs` (copy `RecordingListener`, `library_platform`, `is_library`, `is_finished`, `titles` from `tests/api.rs`; if copying grows past ~60 lines, move them into `tests/support/recording_listener.rs` and use it from both)

**Interfaces:**
- Consumes: `DataFiles`, `FsDataFiles` (Task 2), `UiModel::set_data_files` (Task 3), `OperationController::inline`/`run_pending` (Task 4).
- Produces:

```rust
/// How the core does its background work.
pub enum Driver {
    /// A core thread and a worker thread, as on Android.
    Threads,
    /// No threads: the host calls `NotaeCore::pump`, and all work runs on its thread (the web).
    Pump,
}

impl NotaeCore {
    /// Not exported to Kotlin. `index_path` is handed to `IndexStore::open` (a file path on
    /// Android, a name in the OPFS pool on the web).
    pub fn with_data(files: Arc<dyn DataFiles>, index_path: String, driver: Driver,
                     platform: Arc<dyn PlatformLibrary>, listener: Arc<dyn CoreListener>) -> Arc<Self>;
    /// Pump driver: opens a requested library, runs the worker's queued commands, applies its
    /// events and expires an old result, then pushes one snapshot if anything changed.
    /// Returns `true` when it did any work, so the host can pump again. Never holds the lock
    /// while calling the listener. Threads driver: returns `false` and does nothing.
    pub fn pump(&self) -> bool;
}
```
- `NotaeCore::new(data_dir, …)` becomes `with_data(Arc::new(FsDataFiles::new(data_dir)?), data_dir/index.sqlite, Driver::Threads, …)`; a failed `FsDataFiles::new` keeps today's behaviour (logged, the core still starts and the setup screen shows the storage error).
- `Shared` gets `files: Arc<dyn DataFiles>`, `index_path: String`, `driver`; `library-root.json` and `pending-set.json` are read and written through `StoreFile` (same names, same formats).
- `Shared::run`'s body becomes `fn tick(&self, wait: Option<Duration>) -> bool`; the core thread calls `tick(Some(POLL))` in its loop, `pump` calls `self.worker_run_pending(); self.tick(None)` (with `None` meaning `try_event` and no park). Under Pump, `start_worker` uses `OperationController::inline` and an old worker is dropped in place instead of `retire_in_background`. `library_root_picked` only records the request under Pump (no unpark).

- [ ] **Step 1: Write the failing tests**

```rust
#[test] fn pump_core_opens_and_scans_a_library_on_the_calling_thread() {
    // core = NotaeCore::with_data(FsDataFiles(temp), temp/index.sqlite, Driver::Pump, library_platform(&["Ave","Kyrie"]), listener)
    // core.library_root_picked("Scores", ROOT); core.dispatch(Action::Rescan);
    // while core.pump() {}   (bounded: at most 1000 iterations)
    // latest snapshot: is_library && is_finished && titles == ["Ave","Kyrie"] (sorted as tests/api.rs expects)
    // platform.threads() all == thread::current().id()
}
#[test] fn pump_core_does_nothing_until_pumped() {
    // after library_root_picked, no snapshot with Screen::Library arrives; platform.calls() has no "check_root"
}
#[test] fn pump_core_keeps_its_data_in_sqlite_data_files() {
    // files = SqliteDataFiles; open, scan, star the first row with `Action::ToggleFavorite { .. }`
    // files.read("favorites.json") is Some and parses; files.read("library-root.json") is Some
    // a new core over the same files + index, pumped, reopens the library and shows the star
}
#[test] fn pumping_from_inside_the_listener_does_not_deadlock() {
    // a listener whose on_snapshot calls core.pump() once (Weak<NotaeCore> set after construction);
    // a full open+scan completes within 10 s
}
#[test] fn picking_a_second_library_drops_the_first_ones_queued_work() {
    // pick ROOT, dispatch Rescan, then pick "content://tree/other" before pumping; pump to idle;
    // final snapshot shows only the second library's titles; no FileSucceeded for the first library's paths
}
```

- [ ] **Step 2:** `cargo test -p notae-app-core --test api_pump` — Expected: FAIL (`with_data` missing).
- [ ] **Step 3:** Implement `Driver`, `with_data`, `pump`, `tick`, and the Pump branches.
- [ ] **Step 4:** `scripts/check.sh fast` — Expected: PASS, with `tests/api.rs` (threaded, Kotlin's path) unchanged and green. Run `tests/api.rs` five times (`for i in 1 2 3 4 5; do cargo test -p notae-app-core --test api || break; done`) — Expected: 5 passes (the threaded path is timing-sensitive; #107 was a flake there).
- [ ] **Step 5: Commit** — `feat(core): run the core without threads under a Pump driver`

---

### Task 6: A wasm32 build gate

**Files:**
- Modify: `rust-toolchain.toml` (`targets = ["wasm32-unknown-unknown"]`), `scripts/check.sh` (after the Clippy lines), `.github/workflows/ci.yml` (Rust job, after Clippy), `docs/engineering-standards.md` (gate list)

**Interfaces:**
- Produces: gate `cargo check -p notae-app-core --target wasm32-unknown-unknown --lib --no-default-features` in `fast` and in CI. (`check`, not `build`: the cdylib link needs sqlite-wasm-rs's host hooks, which Phase 2's `notae-web` crate provides.)

- [ ] **Step 1:** Add the target and the gate.
- [ ] **Step 2:** Run `scripts/check.sh fast` — Expected: PASS, the new line reports the wasm check.
- [ ] **Step 3:** Prove the gate bites: temporarily add `let _ = std::time::Instant::now();` in `ui.rs` — Clippy fails with `disallowed method`; revert. (The wasm check itself only catches non-compiling code; the Clippy guard from Task 1 catches clock panics.)
- [ ] **Step 4: Commit** — `ci: check the core for wasm32`

---

### Task 7: ADR 0006 and the spec's simplifications

**Files:**
- Create: `docs/adr/0006-web-version.md`
- Modify: `docs/adr/0002-compose-ui-over-ffi.md` (status line: item 8 "Android only" superseded by ADR 0006), `docs/superpowers/specs/2026-12-05-web-pwa-design.md` ("Core changes" items 1 and 3, "Calls made without the maintainer"), `GLOSSARY.md` (add **Web app** and **Driver** entries; **Library** mentions browser storage)

- [ ] **Step 1:** Write ADR 0006 in the house format (Status, Issues #80, Supersedes ADR 0002 item 8, Design link, Context, Decision = the spec's six maintainer decisions, Options considered = the spec's table, Consequences: three looks, `app.notae.c2yz.com`, app key on downloads, one tab at a time, data per browser).
- [ ] **Step 2:** In the spec, replace "Core changes" 1 and 3 with what Tasks 3–5 built (Pump driver running whole commands; `DataFiles` with Android files unchanged and SQLite rows on the web) and move "JSON stores move into SQLite" out of the calls list, adding "Pump runs each command to completion; chunk the rescan only if Phase 2 measures a long block on an iPhone".
- [ ] **Step 3:** `scripts/check.sh fast` — Expected: PASS (docs only).
- [ ] **Step 4: Commit** — `docs(adr): add ADR 0006, the web version`
