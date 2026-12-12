# Web PWA, Phase 2: web foundation — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A Svelte 5 PWA in `apps/notae-web` runs the Rust core (`crates/notae-web`, wasm-bindgen) in a module Worker over OPFS, one tab at a time, and gives the library from a ZIP file or a link (app key, ETag, incremental byte-range update), search, details and a pdf.js viewer, in one plain neutral look.

**Architecture:** The main thread renders snapshots (kept in `$state.raw`) and sends actions to a dedicated module Worker. The Worker owns everything with storage: the wasm core under Phase 1's `Driver::Pump` (`NotaeCore::with_data` over `SqliteDataFiles` and `IndexStore` in the sahpool OPFS VFS), and the JS platform layer that unpacks ZIPs into OPFS and downloads links. **Sync platform calls are served from a prepared manifest:** the Worker unpacks and SHA-256-hashes every PDF *before* a scan and commits a manifest (paths, sizes, times, CRC-32, SHA-256) into `DataFiles` in one atomic write; the core's `PlatformLibrary` on the web (`PreparedLibrary`, plain Rust) answers `check_root`/`enumerate`/`hash`/`read_file` from it, `extract_text_layer` → `Ok(None)`, `render_thumbnail` → `Ok(false)`. **Back-fill:** after a scan the core lists the scores still without text or thumbnail (`NotaeCore::backfill_needed`); the main thread reads them with pdf.js (the sidecar's `.notae/thumbnails/<key>.png` first) and feeds them back (`store_page_texts`, `store_thumbnail`). The Rust callbacks never hold JS objects: the listener fills an outbox the Worker drains after each call, so nothing needs `unsafe impl Send`.

**Tech Stack:** Rust 1.98.1, wasm-bindgen 0.2.130, sqlite-wasm-rs 0.6, sqlite-wasm-vfs 0.3 (sahpool); Svelte 5.60, Vite 8, TypeScript (strict), vite-plugin-pwa 2.0, pdfjs-dist 6.5, Vitest 5 (browser mode), Playwright 1.65, ESLint 10, Prettier, pnpm. ZIP inflate with the platform's `DecompressionStream('deflate-raw')`: no unzip library.

**Spec:** `docs/superpowers/specs/2026-12-05-web-pwa-design.md` (Architecture, Web platform layer, Phase 2). Builds on `docs/superpowers/plans/2026-12-05-web-pwa-phase1-core.md` (assumed done: `DataFiles`/`SqliteDataFiles`, `StoreFile`, `ThumbnailCache::store/locator`, `Driver::Pump`, `NotaeCore::with_data`, `NotaeCore::pump`, `OperationController::inline/run_pending`). Behaviour ported from `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/` (`ZipLibrary.kt`, `LinkLibrary.kt`, `ZipPatch.kt`, `PageRenderer.kt`, `SafLibrary.kt`) and the specs `2026-11-23-zip-library-import-design.md`, `2026-11-30-library-auto-update-design.md`, `2026-12-01-incremental-link-updates-design.md`. Server side: `docs/superpowers/plans/2026-12-05-web-pwa-phase3-infra.md` (decisions A1 B1 C1 D1 E2 F1).

**Scope:** In: the crate, the Worker, the app shell, PWA, generated strings, the one-tab guard, library from a ZIP file and from a link, Library (All scores, grid/list), Search, read-only Details, Viewer, the scan banner. Out (Phase 4): sets, favorites, recent, composer and other sidebar sections, score/set notes, drawings, export/import, sharing, Settings, storage safety (`persist()`, install hint), folder import. Out (Phase 5): the three looks, icon set.

**Approved by the maintainer 2026-12-05 (beyond the spec's list):** `typescript-eslint` (ESLint cannot parse TypeScript or `<script lang="ts">` without it), `@eslint/js` and `globals` (the recommended rule set and browser/worker globals), `@vitest/browser-playwright` (the provider package Vitest 5 browser mode needs). If refused: drop the ESLint gate (svelte-check + Prettier stay) and run Vitest in browser mode through the approved `@playwright/test` only if Vitest supports that without the provider; otherwise stop and ask.

**Maintainer answers 2026-12-05:** extra dev deps approved; Edit details, folder import and composer sections move to Phase 4; scan timing in Phase 2 is desktop Chrome only (no iPhone measurement yet).

## Global Constraints

- Rust 1.98.1, edition 2024, `unsafe_code = "forbid"` with no exception (no `unsafe impl Send/Sync` for JS values: use the outbox); no unchecked `unwrap`/`expect` in production code (both Clippy passes, plus a wasm32 pass for `notae-web`).
- New Rust deps, only in `crates/notae-web`: `wasm-bindgen = "=0.2.130"`, `wasm-bindgen-futures`, `sqlite-wasm-rs = { version = "0.6", features = ["wasm-bindgen"] }`, `sqlite-wasm-vfs = { version = "0.3", features = ["sahpool"] }`, `console_error_panic_hook` (the last four under `[target.'cfg(target_arch = "wasm32")'.dependencies]`). Tool: `wasm-bindgen-cli` 0.2.130, equal to the crate (the build script checks). No `js-sys`/`web-sys` needed; add one only if a step cannot do without it.
- Web deps: exactly the spec's list (plus the four above once approved), versions as in Tech Stack. pnpm with a committed `pnpm-lock.yaml` and `"packageManager"` pinned; Node from `.nvmrc` (24).
- Android unchanged: no Kotlin change; the UniFFI surface only gains serde derives; `scripts/check.sh full` (Gradle gates) stays green.
- New core API is plain Rust (`pub`, never `#[uniffi::export]`).
- Network: only the app's own origin and the typed link. CSP in `index.html`: `default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; worker-src 'self'; connect-src 'self' https:; img-src 'self' blob: data:; style-src 'self' 'unsafe-inline'; object-src 'none'; base-uri 'none'` (test builds add `http://127.0.0.1:* http://localhost:*` to `connect-src`). No CDN, font, analytics or third-party script; pdf.js fonts, cMaps and wasm are served from `/pdfjs/`.
- App key: header **`X-Notae-Key`**, value `import.meta.env.VITE_NOTAE_KEY` (CI secret / untracked `apps/notae-web/.env.local`, never committed; empty → no header). Sent **only to `files.c2yz.com` and `czyz.icu`** (`KEY_HOSTS`; test builds add `127.0.0.1`), and **every request that carries it uses `redirect: 'error'`**, so no redirect can carry it to another host (maintainer decision E2).
- Links: `https://` only (a typed address without a scheme gets `https://`, as `linkAddress` in `LinkLibrary.kt`); test builds also accept `http://127.0.0.1` and `http://localhost`.
- Strings: every user-visible text comes from `src/lib/strings.gen.ts`, generated from `apps/notae-android/app/src/main/res/values{,-pl}/strings.xml` plus the web-only `apps/notae-web/strings/values{,-pl}/strings.xml`; no literal UI text in `.svelte` files. Language: Polish when `navigator.languages` names `pl` first among en/pl, else English.
- One look: tokens in `src/look.css` only; `system-ui`; light and dark through `prefers-color-scheme`; a blue accent; no hover-only actions, no hand-built hamburger menus.
- OPFS layout: library files under `notae-library/<generation>/`; SQLite pool files `index.sqlite` and `data.sqlite`; the library root handle is the constant `opfs:library`; JS-owned state lives in `DataFiles` under `web/` (`web/library-manifest.json`, `web/library-sidecar.json`, `web/link.json`, `web/backfill-tried.json`, `web/patch-pending.json`).
- The Snapshot is held in `$state.raw` and replaced whole; the newest revision wins.
- Gates: `scripts/check.sh fast` green after every task; Conventional Commits with scopes `core`, `web`, `ci`, `docs`.

## Review Focus

1. **A second tab, or Take over, while the first tab is downloading or scanning:** the first tab stops its Worker and says so; the new tab retries opening the database until the old handles are gone (≤ 5 s), and nothing is lost. Test in Task 6 (`take over while the first tab is busy`).
2. **The page is closed or reloaded in the middle of an unpack or a patch:** the library the user had stays usable (a full unpack commits by writing the manifest last; a patch writes `web/patch-pending.json` first and the next start re-hashes those paths), orphan generation folders are removed. Test in Task 8 (`an interrupted unpack keeps the old library`) and Task 9 (`an interrupted patch is repaired on the next start`).
3. **Real-world ZIPs:** names in CP852 (no UTF-8 flag), `\` separators, `__MACOSX/`, hidden files, `../` (refused as unreadable), entries with a data descriptor (sizes only in the central directory), ZIP64 (refused as unreadable, never a crash), a method other than stored/deflated. Tests in Task 7.
4. **A server that does not behave:** a range answered with `200`, `429` on a range, a weak `ETag`, `Content-Range` not exposed (size unknown → full download), a `304`, an HTML page instead of a ZIP, no `Content-Length` (indeterminate progress). Tests in Task 9.
5. **A PDF pdf.js cannot open, or one with no text layer:** back-fill records it as tried and never loops on it, also after a reload; back-fill pauses while the viewer is open or a scan runs. Test in Task 11.

---

### Task 1: Snapshot, Action and Effect as JSON

**Files:**
- Modify: `crates/notae-app-core/src/api/snapshot.rs`, `api/action.rs`, `api/effect.rs`, and the types they reach: `text.rs` (`RowStatus`, `Failure`, the view types `snapshot.rs` re-exports), `ui_prefs.rs` (the enums), `sets.rs` (`SetFieldError`), `ui.rs` (`PickerRow`)
- Test: `crates/notae-app-core/tests/json.rs`

**Interfaces:**
- Produces: every type reachable from `Snapshot` and `Effect` derives `serde::Serialize`; every type reachable from `Action` derives `serde::Deserialize`. Representation rule (the TS types in Task 6 mirror it): an enum with any data-carrying variant is `#[serde(tag = "type")]` (`{"type":"Setup","setup":{…}}`, unit variants `{"type":"Loading"}`); a unit-only enum is a bare string (`"Grid"`); field names stay snake_case; `Option` → `null`. Types that already derive serde for storage (`Overlay` and its parts, `IndexStatus`) keep their representation unchanged.

- [ ] **Step 1: Write the failing tests**

```rust
#[test] fn a_snapshot_serializes_with_tagged_enums() {
    // core = NotaeCore::with_data(FsDataFiles(temp), …, Driver::Pump, FakePlatform::default(), listener); snap = core.snapshot()
    // v = serde_json::to_value(&snap)
    // v["screen"] == json!({"type":"Setup","setup":{"type":"Unconfigured"}}); v["rows"] == json!([]); v["layout"]["library_view"] == json!("Grid")
}
#[test] fn actions_parse_from_json() {
    // from_str::<Action>(r#"{"type":"SearchChanged","query":"lodz"}"#) == Action::SearchChanged { query: "lodz".into() }
    // r#"{"type":"Rescan"}"# == Action::Rescan
    // r#"{"type":"SearchScopeChanged","scope":"Titles"}"# == Action::SearchScopeChanged { scope: SearchScope::Titles }
    // r#"{"type":"SetViewerLook","layout":"Pages","pages":"One","scale":{"type":"Percent","value":150}}"# parses
}
#[test] fn effects_serialize_with_tagged_enums() {
    // to_value(Effect::OpenUrl { url: "u".into() }) == json!({"type":"OpenUrl","url":"u"})
}
```

- [ ] **Step 2:** `cargo test -p notae-app-core --test json` — Expected: FAIL (`Serialize` not implemented).
- [ ] **Step 3:** Add the derives by the rule above; the compiler lists every type still missing one.
- [ ] **Step 4:** `cargo test -p notae-app-core --test json` — PASS; `scripts/check.sh fast` — PASS (Kotlin untouched).
- [ ] **Step 5: Commit** — `feat(core): serialize snapshots and parse actions as JSON`

---

### Task 2: Back-fill API (text and thumbnails from the host)

**Files:**
- Modify: `crates/notae-app-core/src/operations/rescan.rs` (`OperationController::with_index`, `apply_host_text`), `crates/notae-app-core/src/api.rs` (`Backfill`, three methods)
- Test: `crates/notae-app-core/tests/backfill.rs` (reuses `support/fake_platform.rs` and the recording listener from Phase 1's `tests/api_pump.rs`)

**Interfaces:**
- Consumes: `OperationController::inline` and its `Mutex<Option<WorkerState>>`, `ThumbnailCache::store/locator`, `NotaeCore::with_data/pump` (Phase 1).
- Produces:

```rust
// operations/rescan.rs
impl OperationController {
    /// Inline controller only: runs `f` on the worker's index on the caller's thread (never while
    /// `run_pending` runs, which holds the same lock). `None` for a threaded controller.
    pub(crate) fn with_index<R>(&self, f: impl FnOnce(&IndexStore) -> R) -> Option<R>;
}
/// Applies text the host read from the PDF: `classify_text_layer(Ok(Some(text)), has_existing)`
/// then the same writes as `apply_pdf_text_layer`. `Ok(false)` when no note has `hash`.
pub(crate) fn apply_host_text(local: &IndexStore, hash: &Sha256Digest, text: String) -> Result<bool, UiError>;

// api.rs
/// A score the host should complete after a scan on a platform that cannot read PDFs during one.
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize)]
pub struct Backfill {
    pub note_key: String,       // the SHA-256 content key
    pub relative_path: String,
    pub needs_text: bool,       // status OcrPending: the text layer was never read
    pub needs_thumbnail: bool,  // no thumbnail stored
}
impl NotaeCore {
    /// Pump driver: every indexed score with status Ready or OcrPending that needs text or a
    /// thumbnail, in library order. Empty under the Threads driver or with no library open.
    pub fn backfill_needed(&self) -> Vec<Backfill>;
    /// Stores text the host read (`(note_key, raw text)`; the core normalizes it), then refreshes
    /// the rows with one `set_search` of the current query; the next `pump` sends the snapshot.
    /// Unknown keys and blank texts are skipped. Returns how many were applied.
    pub fn store_page_texts(&self, texts: Vec<(String, String)>) -> usize;
    /// Stores a first-page PNG through `ThumbnailCache::store` and pushes one snapshot.
    pub fn store_thumbnail(&self, note_key: &str, png: &[u8]) -> Result<(), PdfError>;
}
```

- [ ] **Step 1: Write the failing tests**

```rust
#[test] fn after_a_scan_without_pdf_access_every_score_needs_text_and_a_thumbnail() {
    // Pump core over SqliteDataFiles; FakePlatform with "Ave.pdf","Kyrie.pdf", set_text(Ok(None)), set_thumbnail(Ok(false))
    // pick + Rescan, pump to idle; items = core.backfill_needed()
    // items.len() == 2 && items.iter().all(|i| i.needs_text && i.needs_thumbnail); relative paths == ["Ave.pdf","Kyrie.pdf"]
}
#[test] fn stored_text_becomes_searchable_and_leaves_the_list() {
    // store_page_texts(vec![(key_ave, "Gloria in excelsis\nDeo".into())]) == 1; pump to idle
    // dispatch SearchChanged{"excelsis"}; pump; latest rows titles == ["Ave"]; that row's text_pending == false
    // backfill_needed(): Ave.needs_text == false, Kyrie.needs_text == true
}
#[test] fn a_stored_thumbnail_shows_in_the_next_snapshot_and_leaves_the_list() {
    // store_thumbnail(&key_ave, b"png")?; last snapshot's Ave row thumbnail == Some(format!("thumbnails/{key_ave}.png"))
    // backfill_needed(): Ave.needs_thumbnail == false
}
#[test] fn unknown_keys_are_skipped() { /* store_page_texts(vec![("0".repeat(64), "x".into())]) == 0 */ }
#[test] fn the_threads_driver_lists_nothing() { /* NotaeCore::new(…) after a scan: backfill_needed().is_empty() */ }
```

- [ ] **Step 2:** `cargo test -p notae-app-core --test backfill` — Expected: FAIL (`backfill_needed` missing).
- [ ] **Step 3:** Implement as above; `backfill_needed` = `with_index(|l| l.list_all())` filtered, `needs_thumbnail` from `model.thumbnail_cache()?.locator(key).is_none()`.
- [ ] **Step 4:** `cargo test -p notae-app-core --test backfill` — PASS; `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(core): let the host fill in text and thumbnails after a scan`

---

### Task 3: `crates/notae-web`: the prepared library and the web app object (host-tested)

**Files:**
- Create: `crates/notae-web/Cargo.toml` (`crate-type = ["cdylib", "rlib"]`, workspace lints), `src/lib.rs`, `src/prepared.rs`, `src/app.rs`
- Modify: `Cargo.toml` (members), `deny.toml` (`targets` += `wasm32-unknown-unknown`)
- Test: `crates/notae-web/tests/prepared.rs`, `crates/notae-web/tests/app.rs`; golden file `apps/notae-web/src/lib/core/golden-library.json` (written by the test)

**Interfaces:**
- Consumes: `DataFiles`, `SqliteDataFiles`, `Driver::Pump`, `NotaeCore::with_data/pump` (Phase 1); Task 1 JSON; Task 2 back-fill.
- Produces:

```rust
// prepared.rs — the web's PlatformLibrary
pub const LIBRARY_HANDLE: &str = "opfs:library";
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct Manifest { pub version: u32 /* 1 */, pub dir: String /* generation folder */, pub files: Vec<ManifestFile> }
#[derive(Debug, Clone, PartialEq, Eq, serde::Serialize, serde::Deserialize)]
pub struct ManifestFile { pub path: String, pub size: u64, pub crc32: u32, pub modified_millis: Option<i64>,
                          pub sha256: Option<String> /* PDFs only; None = unreadable */ }
pub struct PreparedLibrary { /* files: Arc<dyn DataFiles>, manifest: Mutex<Option<Manifest>> */ }
impl PreparedLibrary {
    /// Reads `web/library-manifest.json`; missing or unparsable → no library (logged).
    pub fn load(files: Arc<dyn DataFiles>) -> Self;
    /// Validates (version 1, every path a `RelativePdfPath`-style relative path, sha256 64 lowercase hex),
    /// writes the sidecar bytes (`web/library-sidecar.json`, removed when `None`) and then the manifest.
    pub fn set(&self, manifest_json: &str, sidecar: Option<&[u8]>) -> Result<(), String>;
    pub fn clear(&self) -> io::Result<()>;
    pub fn manifest_json(&self) -> Option<String>;
}
impl PlatformLibrary for PreparedLibrary {
    // check_root: Ok when handle == LIBRARY_HANDLE and a manifest is set, else PermissionLost
    // enumerate: files ending ".pdf" (any case), skipping those whose first segment is in
    //   {".notae","sources","skany","inne"} when nested (SafLibrary.enumerateFiles); display_name = last segment
    // hash: Sha256{hex} / Unreadable (sha256 None or path unknown)
    // read_file: SIDECAR_FILE → web/library-sidecar.json bytes; anything else Ok(None)
    // extract_text_layer → Ok(None); render_thumbnail → Ok(false)
}

// app.rs — everything the bindings expose, in plain Rust
pub enum Outgoing { Snapshot(Snapshot), Effect(Effect) } // serde: {"type":"snapshot","snapshot":…} / {"type":"effect","effect":…}
pub struct WebApp { /* core: Arc<NotaeCore>, library: Arc<PreparedLibrary>, files: Arc<SqliteDataFiles>, outbox: Arc<Outbox> */ }
impl WebApp {
    pub fn open(data_path: &str, index_path: &str) -> Result<Self, String>;  // web: "data.sqlite", "index.sqlite"
    pub fn dispatch(&self, action_json: &str) -> Result<(), String>;
    pub fn back(&self) -> bool;
    pub fn pump(&self) -> bool;
    /// The outbox as a JSON array, emptied: effects in order, only the newest snapshot.
    pub fn take_outbox(&self) -> String;
    pub fn snapshot_json(&self) -> String;
    pub fn set_library(&self, manifest_json: &str, sidecar: Option<&[u8]>) -> Result<(), String>;
    pub fn library_manifest(&self) -> Option<String>;
    pub fn clear_library(&self) -> Result<(), String>;
    pub fn library_root_picked(&self, display_name: String);   // handle LIBRARY_HANDLE
    pub fn pdf_opened(&self, error_json: Option<&str>) -> Result<(), String>;
    pub fn backfill_needed_json(&self) -> String;
    pub fn store_page_texts(&self, texts_json: &str) -> Result<usize, String>; // [[key, text], …]
    pub fn store_thumbnail(&self, note_key: &str, png: &[u8]) -> Result<(), String>;
    /// Names under `thumbnails/` or `web/` only; else None.
    pub fn read_data(&self, name: &str) -> Option<Vec<u8>>;
    /// Names under `web/` only, except `web/library-*` (owned by `set_library`).
    pub fn write_data(&self, name: &str, bytes: &[u8]) -> Result<(), String>;
}
```

- [ ] **Step 1: Write the failing tests**

```rust
// tests/prepared.rs
#[test] fn serves_the_manifest_to_the_core() {
    // set(manifest with "001 - Ave.pdf"(sha A), "sub/Kyrie.PDF"(sha B), "skany/x.pdf", ".notae/library.json"(no sha), "broken.pdf"(sha None))
    // enumerate(HANDLE) paths == ["001 - Ave.pdf", "sub/Kyrie.PDF", "broken.pdf"]; display_name of the second == "Kyrie.PDF"
    // hash("sub/Kyrie.PDF") == Sha256{B}; hash("broken.pdf") == Unreadable; hash("nope.pdf") == Unreadable
    // read_file(".notae/library.json") == Some(sidecar bytes); read_file("x") == None
}
#[test] fn without_a_manifest_the_root_is_lost() { /* check_root(HANDLE) == Err(PermissionLost); check_root("other") likewise */ }
#[test] fn the_manifest_survives_a_reload() { /* set; PreparedLibrary::load(same SqliteDataFiles reopened).manifest_json() == Some(..) */ }
#[test] fn invalid_manifests_are_refused_and_keep_the_old_one() {
    // version 2, "../a.pdf", "/a.pdf", sha "XYZ" → Err; manifest_json() unchanged
}
// tests/app.rs
#[test] fn a_prepared_library_opens_scans_and_reports_backfill() {
    // WebApp::open(temp data, temp index); set_library(two PDFs); library_root_picked("Samples"); while pump() {} (≤ 1000)
    // last outbox snapshot: screen {"type":"Library"}, rows titles from file names; backfill_needed_json lists 2 items
}
#[test] fn the_outbox_keeps_effects_in_order_and_only_the_newest_snapshot() {
    // dispatch OpenSearch, SearchChanged "a", {"type":"OpenPrivacyPolicy"}; take_outbox(): exactly one snapshot (highest revision) and one OpenUrl effect; take_outbox() again == "[]"
}
#[test] fn data_names_outside_their_prefixes_are_refused() {
    // read_data("favorites.json") == None; write_data("sets.json", b"x").is_err(); write_data("web/library-manifest.json", b"x").is_err(); write_data("web/link.json", b"{}") ok
}
#[test] fn a_bad_action_is_an_error_not_a_panic() { /* dispatch("{") is Err; dispatch(r#"{"type":"Nope"}"#) is Err */ }
#[test] fn snapshot_json_matches_the_golden_file() {
    // the snapshot after the scan above, revision and temp paths normalized; NOTAE_UPDATE_GOLDEN=1 rewrites
    // apps/notae-web/src/lib/core/golden-library.json, else assert_eq! with it
}
```

- [ ] **Step 2:** `cargo test -p notae-web` — Expected: FAIL (crate empty).
- [ ] **Step 3:** Implement `prepared.rs` and `app.rs`; the listener is `struct Outbox(Mutex<Vec<Outgoing>>)` implementing `CoreListener` (pure Rust, `Send + Sync`).
- [ ] **Step 4:** `NOTAE_UPDATE_GOLDEN=1 cargo test -p notae-web --test app snapshot_json_matches_the_golden_file`, then `cargo test -p notae-web` — PASS; `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(web): add the notae-web crate with a prepared library`

---

### Task 4: wasm bindings, the wasm build and the Rust gates

**Files:**
- Create: `crates/notae-web/src/bindings.rs` (`#[cfg(target_arch = "wasm32")]`), `apps/notae-web/scripts/build-wasm.sh`
- Modify: `crates/notae-web/Cargo.toml` (wasm32 target deps), `crates/notae-web/src/lib.rs`, `scripts/check.sh`, `.github/workflows/ci.yml` (Rust job), `docs/engineering-standards.md`, `.gitignore` (`/apps/notae-web/src/wasm/pkg/`)

**Interfaces:**
- Consumes: `WebApp` (Task 3).
- Produces (JS names in `apps/notae-web/src/wasm/pkg/notae_web.js`):

```rust
#[wasm_bindgen(start)] fn start();                                // console_error_panic_hook::set_once
#[wasm_bindgen] pub async fn install_storage() -> Result<(), JsError>;
    // sqlite_wasm_vfs::sahpool::install::<sqlite_wasm_rs::WasmOsCallback>(&OpfsSAHPoolCfg::default(), true).await
#[wasm_bindgen] pub struct WebCore(WebApp);
#[wasm_bindgen] impl WebCore {
    #[wasm_bindgen(constructor)] pub fn new() -> Result<WebCore, JsError>;   // WebApp::open("data.sqlite", "index.sqlite")
    // one method per WebApp method, same names; String errors → JsError; Option<Vec<u8>> ↔ Uint8Array | undefined
}
```
- `build-wasm.sh`: fails unless `wasm-bindgen --version` equals the `wasm-bindgen` version in `Cargo.lock`; runs `cargo build --release --target wasm32-unknown-unknown -p notae-web` and `wasm-bindgen --target web --out-dir apps/notae-web/src/wasm/pkg target/wasm32-unknown-unknown/release/notae_web.wasm`; prints the wasm size and its gzip size.
- New gate (fast and CI Rust job): `cargo clippy -p notae-web --target wasm32-unknown-unknown -- -D warnings -D clippy::unwrap_used -D clippy::expect_used`.

- [ ] **Step 1:** Add the gate line to `scripts/check.sh` before writing `bindings.rs`.
- [ ] **Step 2:** `scripts/check.sh fast` — Expected: FAIL at the new gate (`sqlite-wasm-rs` host hooks / unresolved deps, or no wasm target deps yet).
- [ ] **Step 3:** Add the target deps and `bindings.rs`; add `build-wasm.sh`; document the gate and the wasm build (system clang with the wasm32 target) in `docs/engineering-standards.md`; add the gate to `ci.yml` (`taiki-e/install-action` with `wasm-bindgen@0.2.130` is for the web job in Task 5).
- [ ] **Step 4:** `scripts/check.sh fast` — PASS; `apps/notae-web/scripts/build-wasm.sh` — prints sizes near 2 MB / 750 KB gzip; `cargo deny check` — PASS (licenses of the new crates are in the allow list).
- [ ] **Step 5: Commit** — `feat(web): build the core as wasm with wasm-bindgen`

---

### Task 5: Web app scaffold, generated strings and the web fast gates

**Files:**
- Create: `apps/notae-web/package.json` (scripts `strings`, `wasm`, `dev`, `build`, `preview`, `lint`, `format`, `typecheck`, `test`, `e2e`; `"packageManager": "pnpm@<pinned>"`), `pnpm-lock.yaml`, `.nvmrc`, `vite.config.ts`, `svelte.config.js`, `tsconfig.json` (strict, `noUncheckedIndexedAccess`), `eslint.config.js`, `.prettierrc.json`, `index.html` (CSP from Global Constraints), `src/main.ts`, `src/App.svelte`, `src/look.css`, `scripts/strings-core.mjs` (pure: no Node APIs), `scripts/gen-strings.mjs` (CLI), `strings/values/strings.xml`, `strings/values-pl/strings.xml`, `src/lib/i18n.ts`
- Modify: `scripts/check.sh`, `.github/workflows/ci.yml` (new `web` job), `docs/engineering-standards.md`, `.gitignore` (`node_modules/`, `dist/`, `src/lib/strings.gen.ts`, `public/pdfjs/`, `.env.local`, `test-results/`, `playwright-report/` under `/apps/notae-web/`)
- Test: `apps/notae-web/src/lib/strings.test.ts`, `src/lib/i18n.test.ts`

**Interfaces:**
- Produces:

```ts
// scripts/strings-core.mjs
export function parseStringsXml(xml: string): { strings: Record<string, string>; plurals: Record<string, Partial<Record<'zero'|'one'|'two'|'few'|'many'|'other', string>>> };
export function renderModule(en: Parsed, pl: Parsed): string;   // throws on: a pl name missing in en, a duplicate name across Android and web files, a format other than %s %d %N$s %N$d %%
// src/lib/strings.gen.ts (generated): export const en = {…} as const; export const pl: Partial<…>; export type StringKey; export type PluralKey;
// src/lib/i18n.ts
export function language(): 'en' | 'pl';
export function t(key: StringKey, ...args: (string | number)[]): string;           // pl falls back to en
export function tp(key: PluralKey, count: number, ...args: (string | number)[]): string; // Intl.PluralRules(language()).select(count), missing quantity → 'other'; `%d` takes count when args is empty
```
- Unescaping: `\'` `\"` `\n` `\@` `\?`, XML entities and numeric references; `translatable="false"` strings are kept (English only).
- Web-only strings (English / Polish), in `strings/values{,-pl}/strings.xml`:
  - `web_other_tab` "Notae is open in another tab." / "Notae jest otwarte w innej karcie."
  - `web_take_over` "Use here" / "Użyj tutaj"
  - `web_taken_over` "Notae was opened in another tab." / "Notae otwarto w innej karcie."
  - `web_unsupported` "This browser cannot keep Notae’s library. Use a current Safari, Chrome, Edge or Firefox." / "Ta przeglądarka nie może przechowywać biblioteki Notae. Użyj aktualnego Safari, Chrome, Edge lub Firefoksa."
  - `web_failed` "Notae stopped: %1$s" / "Notae przestało działać: %1$s"
  - `web_reload` "Reload" / "Odśwież"
  - `web_update_ready` "A new version of Notae is ready." / "Nowa wersja Notae jest gotowa."
  - `web_library` "Library" / "Biblioteka"
- `scripts/check.sh` (both modes; checks `node`, `pnpm`, `wasm-bindgen` 0.2.130 and Playwright's chromium first, naming the install command when missing): `pnpm -C apps/notae-web install --frozen-lockfile`, `pnpm -C apps/notae-web wasm`, `… lint` (ESLint + `prettier --check`), `… typecheck` (`strings` then `svelte-check --fail-on-warnings`), `… test` (Vitest browser mode, chromium headless).
- CI `web` job (`ubuntu-latest` or the local runner as the other jobs): checkout, `actions/setup-node@v6` (`.nvmrc`, pnpm store cache), `corepack enable`, Rust toolchain (wasm32 target from `rust-toolchain.toml`), `taiki-e/install-action` `wasm-bindgen@0.2.130`, `pnpm exec playwright install --with-deps chromium`, then the same four commands.

- [ ] **Step 1: Write the failing tests**

```ts
// strings.test.ts
test('parses strings, plurals and escapes', () => {
  const p = parseStringsXml(`<resources><string name="a">It\\'s “%1$s”</string><plurals name="n"><item quantity="one">%d score</item><item quantity="other">%d scores</item></plurals></resources>`);
  expect(p.strings.a).toBe('It\'s “%1$s”'); expect(p.plurals.n?.other).toBe('%d scores');
});
test('refuses a Polish name missing in English', () => expect(() => renderModule(en, plWithExtra)).toThrow(/not in English/));
test('refuses an unknown format', () => expect(() => renderModule(withFormat('%.1f'), empty)).toThrow(/format/));
test('the Android and web files generate without errors', async () => { /* import('./strings.gen') resolves; en.zip_choose === 'Choose ZIP file'; pl.zip_choose is defined */ });
// i18n.test.ts
test('fills positional arguments', () => expect(t('link_progress', '1 MB', '5 MB')).toBe('1 MB of 5 MB'));
test('Polish plurals use few and many', () => { setLanguage('pl'); expect(tp('library_scores', 3)).toBe('3 utwory'); expect(tp('library_scores', 5)).toBe('5 utworów'); });
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test` — Expected: FAIL (modules missing).
- [ ] **Step 3:** Implement the scaffold, the generator and `i18n.ts`; `App.svelte` renders `t('brand_name')` only for now.
- [ ] **Step 4:** `scripts/check.sh fast` — PASS (Rust gates and the four web gates).
- [ ] **Step 5: Commit** — `feat(web): scaffold the Svelte app with strings from Android`

---

### Task 6: The Worker, the core client, the one-tab guard and the first screen

**Files:**
- Create: `src/lib/protocol.ts`, `src/lib/core/types.ts`, `src/lib/core/client.ts`, `src/lib/tab-guard.ts`, `src/worker/worker.ts`, `src/ui/Blocked.svelte`, `src/ui/Loading.svelte`, `src/ui/Setup.svelte` (no import yet), `playwright.config.ts`, `e2e/tab-guard.spec.ts`
- Modify: `src/App.svelte`, `scripts/check.sh` (full: `pnpm -C apps/notae-web e2e`), `ci.yml` (web job: `playwright install --with-deps chromium firefox webkit`, `pnpm build`, `pnpm e2e`), `docs/engineering-standards.md`
- Test: `src/lib/core/types.test.ts`, `src/lib/tab-guard.test.ts`, `e2e/tab-guard.spec.ts`

**Interfaces:**
- Consumes: `WebCore`, `install_storage` (Task 4); golden snapshot (Task 3).
- Produces:

```ts
// core/types.ts — hand-written mirror of Task 1's JSON
export type Snapshot = {…}; export type Row = {…}; export type Action = …; export type Effect = …; export type Backfill = {…};
export const SNAPSHOT_KEYS: readonly (keyof Snapshot)[]; export const ROW_KEYS: readonly (keyof Row)[];
// plus a compile-time check that each list covers every key of its type (Exclude<…> extends never)

// protocol.ts
export type ToWorker =
  | { type: 'dispatch'; action: Action } | { type: 'back'; id: number }
  | { type: 'importZip'; file: File } | { type: 'downloadLink'; url: string; keepUpdated: boolean }
  | { type: 'checkLink'; manual: boolean } | { type: 'stopLink' }
  | { type: 'readData'; id: number; name: string }
  | { type: 'storeTexts'; texts: [string, string][] } | { type: 'storeThumbnail'; noteKey: string; png: Uint8Array }
  | { type: 'backfillTried'; keys: string[] } | { type: 'pdfOpened'; error: PdfOpenError | null };
export type FromWorker =
  | { type: 'snapshot'; snapshot: Snapshot } | { type: 'effect'; effect: Effect }
  | { type: 'back'; id: number; handled: boolean } | { type: 'data'; id: number; bytes: Uint8Array | null }
  | { type: 'library'; dir: string | null } | { type: 'import'; state: ImportState | null }
  | { type: 'link'; status: LinkStatus | null } | { type: 'backfill'; items: Backfill[] }
  | { type: 'storageBusy' } | { type: 'fatal'; message: string };

// tab-guard.ts
export type Guard = { state: 'held' | 'elsewhere' | 'taken'; takeOver(): Promise<void>; onTaken(cb: () => void): void };
export async function acquireTab(locks?: LockManager): Promise<Guard>;  // lock "notae-db": {ifAvailable: true}; takeOver = {steal: true}; held for life

// client.ts
export class CoreClient {
  snapshot: Snapshot | null;  // $state.raw in the component that owns the client
  static start(onMessage: (m: FromWorker) => void): CoreClient;   // new Worker(new URL('../../worker/worker.ts', import.meta.url), { type: 'module' })
  send(m: ToWorker): void; back(): Promise<boolean>; readData(name: string): Promise<Uint8Array | null>; stop(): void;
}
export function unsupported(): boolean; // no navigator.storage.getDirectory, no navigator.locks, or new DecompressionStream('deflate-raw') throws
```
- Worker start: `init()` the wasm; `install_storage()` retried every 250 ms for up to 5 s while it fails with `NoModificationAllowedError` (posting `storageBusy` once), then `fatal`; `new WebCore()`; remove generation folders under `notae-library/` other than the manifest's `dir`; post `library`; pump.
- Pump loop: after every inbound message and on a 1 s interval, `while (core.pump()) post(core.take_outbox())`, then post the outbox once more. Snapshots are posted as parsed objects; the Worker keeps the latest for its own checks (viewer open, banner busy).
- Effects on the web: `PickLibraryRoot` → main opens the import sheet (Task 8); `OpenUrl` → `window.open(url, '_blank', 'noopener')`; `OpenPdf` → main opens a blob URL of the PDF in a new tab and sends `pdfOpened` (only reachable with `OpenScoresIn::System`); `StartVoiceSearch`, `WriteExport`, `PickImportFile`, `ShareSet` → ignored with `console.warn` (Phase 4).
- `App.svelte` order: `unsupported()` → `Blocked` (`web_unsupported`); `acquireTab()`; `elsewhere` → `Blocked` (`web_other_tab` + `web_take_over`); `held` → start the client and render by `snapshot.screen.type` (`Loading`, `Setup`; the rest in Tasks 8–12); `onTaken` → `client.stop()` (terminates the Worker) and `Blocked` (`web_taken_over` + `web_reload`); `fatal` → `Blocked` (`web_failed`).
- Playwright: projects chromium, firefox, webkit; `webServer` runs `pnpm build --mode e2e && pnpm preview --port 4173` with `VITE_NOTAE_KEY=e2e-key` (not a secret) and the ZIP test server from Task 9 once it exists.

- [ ] **Step 1: Write the failing tests**

```ts
// types.test.ts
test('the golden snapshot has exactly the keys the UI types name', () => {
  expect(Object.keys(golden).sort()).toEqual([...SNAPSHOT_KEYS].sort());
  expect(Object.keys(golden.rows[0]).sort()).toEqual([...ROW_KEYS].sort());
  expect(golden.screen).toEqual({ type: 'Library' });
});
// tab-guard.test.ts (two LockManager users in one page: navigator.locks is shared)
test('a second acquire is elsewhere and take over moves the lock', async () => {
  const a = await acquireTab(); const b = await acquireTab();
  expect(a.state).toBe('held'); expect(b.state).toBe('elsewhere');
  const taken = new Promise<void>((r) => a.onTaken(r)); await b.takeOver(); await taken;
  expect(b.state).toBe('held'); expect(a.state).toBe('taken');
});
// e2e/tab-guard.spec.ts
test('first tab shows setup, second tab offers take over', async ({ context }) => {
  const one = await context.newPage(); await one.goto('/'); await expect(one.getByRole('button', { name: 'Choose ZIP file' })).toBeVisible();
  const two = await context.newPage(); await two.goto('/'); await expect(two.getByText('Notae is open in another tab.')).toBeVisible();
  await two.getByRole('button', { name: 'Use here' }).click();
  await expect(two.getByRole('button', { name: 'Choose ZIP file' })).toBeVisible();
  await expect(one.getByText('Notae was opened in another tab.')).toBeVisible();
});
test('take over while the first tab is busy', async ({ context }) => {
  // tab one starts importing the samples ZIP (Task 8 adds the control; until then mark test.fixme with a comment naming Task 8)
  // tab two takes over during the unpack; two reaches Library with 12 rows after its own import or the old library; reload of one shows "open in another tab"
});
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test && pnpm -C apps/notae-web e2e --project=chromium` — Expected: FAIL.
- [ ] **Step 3:** Implement the files above. `Setup.svelte` shows `setup_*` texts per `SetupScreen` and a `zip_choose` button that does nothing yet.
- [ ] **Step 4:** `scripts/check.sh fast` — PASS; `pnpm -C apps/notae-web e2e` — PASS on chromium, firefox and webkit. If firefox or webkit cannot open the sahpool VFS in Playwright, stop and report (do not skip the project).
- [ ] **Step 5: Commit** — `feat(web): run the core in a worker, one tab at a time`

---

### Task 7: Reading ZIPs

**Files:**
- Create: `apps/notae-web/src/worker/zip.ts`, `src/worker/cp852.ts`, `src/worker/zip-test-helpers.ts` (`makeZip`, test-only)
- Test: `src/worker/zip.test.ts`

**Interfaces:**
- Produces (ports of `ZipPatch.kt` and `ZipLibrary.kt`):

```ts
export type ZipEntry = { name: string; crc: number; compressedSize: number; size: number; method: number; localOffset: number; time: number };
export type EndRecord = { cdOffset: number; cdSize: number; entries: number; comment: number };
export const TAIL_BYTES = 65_557;
export function findEndRecord(tail: Uint8Array): EndRecord | null;               // null for ZIP64 / multi-disk, as Kotlin
export function parseCentralDirectory(cd: Uint8Array, count: number, names: 'utf8' | 'cp852'): ZipEntry[] | null; // folders dropped, `\` → `/`; null when malformed or (utf8) a name is not UTF-8
export function readDirectory(zip: Blob): Promise<{ end: EndRecord; entries: ZipEntry[] }>; // throws ZipError: 'not_zip' (no PK\3\4 head), 'unreadable' (no end record, ZIP64, malformed); utf8 first, then cp852
export function keep(name: string): boolean;                                     // ZipLibrary.kt `keep`, SKIPPED_ROOT_DIRS = .notae, sources, skany, inne
export function safePath(name: string): string;                                  // throws ZipError 'unreadable' for '', '/x', '..' segments
export function readEntry(zip: Blob, entry: ZipEntry): Promise<Uint8Array>;      // local header at localOffset, stored or DecompressionStream('deflate-raw'); never more than entry.size bytes; throws 'unreadable' on another method or a size/CRC mismatch
export function dataSpans(changed: ZipEntry[], all: ZipEntry[], cdOffset: number, maxRequests?: number): [number, number][]; // inclusive ranges, MAX_DATA_REQUESTS = 3
export function crc32(bytes: Uint8Array, seed?: number): number;
export function dosTime(date: number, time: number): number;                     // local time, as Kotlin's GregorianCalendar
export class ZipError extends Error { reason: 'not_zip' | 'no_pdfs' | 'no_space' | 'unreadable'; detail?: string }
```
- `cp852.ts`: the 128 code points of CP852 for bytes 0x80–0xFF (`TextDecoder` has no CP852).

- [ ] **Step 1: Write the failing tests** (ZIPs built with `makeZip(entries, { utf8Flag, method, dataDescriptor, comment })`, plus `docs/store/notae-samples.zip` imported with `?url`)

```ts
test('reads the samples ZIP', async () => { const d = await readDirectory(samples); expect(d.entries.filter((e) => keep(e.name))).toHaveLength(12); });
test('inflates an entry and checks its CRC', async () => { expect(new TextDecoder().decode(await readEntry(zip, e))).toBe('hello'); });
test('a corrupted entry fails as unreadable', async () => { await expect(readEntry(flipped, e)).rejects.toMatchObject({ reason: 'unreadable' }); });
test('CP852 names decode when not UTF-8', async () => { expect(names(cp852Zip)).toContain('Będę śpiewał.pdf'); });
test('backslashes become folders', async () => { expect(names(z)).toContain('a/b.pdf'); });
test('a data-descriptor entry reads from the central directory sizes', async () => { /* readEntry ok */ });
test('ZIP64 and comment-less garbage are unreadable, a text file is not a ZIP', async () => { /* reasons 'unreadable', 'unreadable', 'not_zip' */ });
test('keep follows the Android rule', () => {
  expect(['a.pdf', '.notae/library.json', '.notae/thumbnails/x.png'].every(keep)).toBe(true);
  expect(['__MACOSX/a.pdf', '.hidden.pdf', 'a/.x.pdf', 'skany/a.pdf', 'a.txt'].some(keep)).toBe(false);
});
test('safePath refuses escapes', () => { for (const n of ['../a.pdf', 'a/../../b.pdf', '/a.pdf']) expect(() => safePath(n)).toThrow(); });
test('dataSpans merges to at most three requests', () => { /* port of the Kotlin test values in apps/notae-android/app/src/test/…/ZipPatchTest.kt */ });
test('crc32 matches the standard check value', () => expect(crc32(new TextEncoder().encode('123456789'))).toBe(0xcbf43926));
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test src/worker/zip.test.ts` — Expected: FAIL.
- [ ] **Step 3:** Implement `zip.ts` and `cp852.ts` to the interface.
- [ ] **Step 4:** Same command — PASS; `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(web): read ZIP files in the browser`

---

### Task 8: The library from a ZIP file

**Files:**
- Create: `src/worker/dir.ts`, `src/worker/library.ts`, `src/ui/ZipImportSheet.svelte`, `e2e/zip-import.spec.ts`
- Modify: `src/worker/worker.ts` (`importZip`), `src/ui/Setup.svelte`, `src/App.svelte` (`ImportState` overlay: `zip_unpacking`, `zip_error_*`)
- Test: `src/worker/library.test.ts`, `e2e/zip-import.spec.ts`

**Interfaces:**
- Consumes: Task 7; `WebCore.set_library/library_root_picked/library_manifest/write_data/read_data` (Task 4).
- Produces:

```ts
// dir.ts — the only file that touches OPFS; library.ts takes a Dir so its tests run on MemoryDir
export interface Dir {
  write(path: string, bytes: Uint8Array): Promise<void>;   // OpfsDir: getFileHandle({create}) → createSyncAccessHandle → truncate(0), write, flush, close
  read(path: string): Promise<Uint8Array | null>;
  remove(path: string): Promise<void>;                     // a folder: recursive; missing: no error
  list(prefix: string): Promise<string[]>;                 // direct children names
  free(): Promise<number>;                                 // navigator.storage.estimate(): quota - usage
}
export function opfsDir(root: 'notae-library'): Promise<Dir>; export class MemoryDir implements Dir { constructor(free?: number) }

// library.ts
export type Manifest = { version: 1; dir: string; files: ManifestFile[] };            // = Rust Manifest (Task 3)
export type ManifestFile = { path: string; size: number; crc32: number; modified_millis: number | null; sha256: string | null };
export const SPARE_BYTES = 50 * 1024 * 1024;
/** Unpacks the kept entries of `zip` into a new generation folder `g<Date.now()>`, hashing each PDF
 *  (crypto.subtle SHA-256) — the manifest for set_library plus the sidecar bytes. The old generation is
 *  not touched; on any failure the new folder is removed and a ZipError thrown
 *  ('not_zip' | 'no_pdfs' | 'no_space' [free − Σsizes < SPARE_BYTES or QuotaExceededError] | 'unreadable'). */
export async function unpackZip(zip: Blob, dir: Dir, onProgress?: (done: number, total: number) => void):
  Promise<{ manifest: Manifest; sidecar: Uint8Array | null }>;
```
- Worker `importZip(file)`: post `import {kind:'unpacking', name}` → `unpackZip` → `core.set_library(JSON, sidecar)` (the commit point) → remove the previous generation → post `library` → `core.library_root_picked(name without .zip)` → pump; on `ZipError` post `import {kind:'failed', reason, detail}` and keep everything as it was.
- `ZipImportSheet.svelte` (Setup's "Import scores from a ZIP" and the Library sheet in Task 9): `zip_choose` opens `<input type="file" accept=".zip,application/zip">`; with a library open, `zip_replace_question` / `zip_replace_detail` / `zip_replace` / `zip_choose_another` first.

- [ ] **Step 1: Write the failing tests**

```ts
// library.test.ts
test('unpacks the samples into a new generation with hashed PDFs', async () => {
  const d = new MemoryDir(); const { manifest } = await unpackZip(samples, d);
  expect(manifest.files.filter((f) => f.sha256)).toHaveLength(12);
  expect(manifest.files[0]!.sha256).toMatch(/^[0-9a-f]{64}$/); expect(await d.list(manifest.dir)).toHaveLength(12);
});
test('keeps the sidecar and returns its bytes', async () => { /* ZIP with .notae/library.json → sidecar non-null, file listed without sha256 */ });
test('a ZIP without PDFs fails and leaves no folder', async () => { /* rejects {reason:'no_pdfs'}; d.list('') == [] */ });
test('too little space fails before writing', async () => { /* new MemoryDir(10 * 1024 * 1024) → {reason:'no_space'} */ });
test('an interrupted unpack keeps the old library', async () => {
  // unpack A; then unpack a ZIP whose 3rd entry has a bad CRC → rejects 'unreadable'; d.list('') == [A.dir]
});
// e2e/zip-import.spec.ts
test('a ZIP file becomes the library and survives a reload', async ({ page }) => {
  await page.goto('/'); await page.locator('input[type=file]').setInputFiles('../../docs/store/notae-samples.zip');
  await expect(page.getByRole('listitem')).toHaveCount(12);
  await page.reload(); await expect(page.getByRole('listitem')).toHaveCount(12);
});
test('a text file is refused with the Android message', async ({ page }) => { /* "This file is not a ZIP." visible; still on Setup */ });
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test src/worker/library.test.ts && pnpm -C apps/notae-web e2e e2e/zip-import.spec.ts` — Expected: FAIL.
- [ ] **Step 3:** Implement `dir.ts`, `library.ts`, the Worker handler and the sheet; un-fixme `take over while the first tab is busy` (Task 6).
- [ ] **Step 4:** Both commands — PASS (e2e on all three browsers); `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(web): import the library from a ZIP file`

---

### Task 9: The library from a link (key, ETag, incremental update)

**Files:**
- Create: `src/worker/link.ts`, `scripts/zip-server.mjs` (dependency-free `node:http`), `src/ui/LibrarySheet.svelte`, `e2e/link.spec.ts`
- Modify: `src/worker/library.ts` (`applyPatch`, `repairPatch`), `src/worker/worker.ts`, `src/ui/ZipImportSheet.svelte` (From a link), `src/App.svelte` (`visibilitychange` → `checkLink {manual:false}`), `vite.config.ts` (Vitest `globalSetup` starts the ZIP server), `playwright.config.ts` (second `webServer`)
- Test: `src/worker/link.test.ts`, `src/worker/library.test.ts`, `e2e/link.spec.ts`

**Interfaces:**
- Consumes: Tasks 7–8.
- Produces (ports of `LinkLibrary.kt` and `ZipPatch.kt`; constants equal: `MAX_REDIRECTS` handled by the browser, `CHECK_INTERVAL_MS = 3_600_000`, `FULL_DOWNLOAD_SHARE = 0.6`, `MAX_CD_BYTES = 16 MiB`, `MAX_DATA_REQUESTS = 3`):

```ts
export const KEY_HEADER = 'X-Notae-Key';
export const KEY_HOSTS: readonly string[];     // ['files.c2yz.com', 'czyz.icu'] (+ '127.0.0.1' when import.meta.env.MODE is 'test' or 'e2e')
export function linkAddress(text: string): string | null;  // LinkLibrary.kt `linkAddress`, plus loopback http in test modes
export function linkName(url: string): string;
export type LinkState = { url: string; target: string | null; etag: string | null; lastModified: string | null; sha256: string | null; checkedAt: number };
export type LinkStatus = { url: string; checkedAt: number; result: 'checking' | 'up_to_date' | 'updated' | 'waiting' | 'offline' | 'failed'; read: number; total: number };
export type Download =
  | { kind: 'not_modified'; target: string }
  | { kind: 'fetched'; zip: Blob; etag: string | null; lastModified: string | null; sha256: string; target: string }  // the ZIP saved to OPFS `notae-library/download.zip`
  | { kind: 'patched'; dir: string; changed: ZipEntry[]; removed: string[]; etag: string | null; lastModified: string | null; target: string };
export class LinkError extends Error { reason: 'offline' | 'http' | 'not_zip' | 'no_space'; detail?: string }
/** The URL keyed requests go to: `state.target` when set, else the link itself when its host is in
 *  KEY_HOSTS and does not redirect, else the final URL of one unkeyed GET (`redirect: 'follow'`,
 *  body cancelled after the headers). Re-resolved once when a keyed request to a stored target fails. */
export async function resolveTarget(url: string, state: LinkState | null): Promise<string>;
/** fetch with `cache: 'no-store'`; adds X-Notae-Key (when VITE_NOTAE_KEY is set) only if the host of
 *  `url` is in KEY_HOSTS, and then uses `redirect: 'error'`; otherwise `redirect: 'follow'`. A TypeError → LinkError('offline'). */
export async function linkFetch(url: string, headers: Record<string, string>, signal?: AbortSignal): Promise<Response>;
export async function downloadLink(url: string, state: LinkState | null, dir: Dir, onProgress: (read: number, total: number) => void): Promise<Download>;
export async function checkLinkIncremental(url: string, state: LinkState, manifest: Manifest, dir: Dir, onProgress: (read: number, total: number) => void): Promise<Download>;
  // the Kotlin algorithm: tail range with If-None-Match/If-Modified-Since → 304 / 200 (full) / 206; validator = strong ETag else Last-Modified;
  // size from Content-Range (unreadable → full); diff = entries kept whose (size, crc32) differ from the manifest's or are missing, removed = manifest paths no entry names;
  // nothing changed → patched with empty lists; spans > 60 % of size → full; ranges with If-Range; a 200 on a range = the whole new ZIP (fetched); other status → LinkError('http');
  // changed entries written to `notae-library/patch/` with size and CRC-32 checks
export function shouldCheck(manual: boolean, now: number, checkedAt: number): boolean; // manual, or hourly when not (navigator.connection?.type === 'cellular' || saveData)

// library.ts
/** Writes web/patch-pending.json (changed + removed paths), copies the patch files over the current
 *  generation, deletes removed files, re-hashes the changed paths and returns the new manifest; removes `patch/`. */
export async function applyPatch(patch: Download & { kind: 'patched' }, manifest: Manifest, dir: Dir, pending: (paths: string[] | null) => Promise<void>): Promise<Manifest>;
/** On start: re-hashes (size, CRC-32, SHA-256) the paths in a leftover patch-pending list, dropping files that are gone. */
export async function repairPatch(paths: string[], manifest: Manifest, dir: Dir): Promise<Manifest>;
```
- Worker: `downloadLink {url, keepUpdated}` → `import {kind:'downloading', name, read, total}` → full download → `unpackZip` → commit as Task 8; with keepUpdated, `web/link.json` = LinkState (via `write_data`). `checkLink {manual}` (and once after start): with a saved link and `shouldCheck`, `checkLinkIncremental`; `fetched` whose sha256 equals the stored one → up to date; an update waits while the latest snapshot has a `viewer` (`waiting`) and is applied when it closes (unpack or `applyPatch` → `set_library` → `{type:'Rescan'}`); `stopLink` forgets `web/link.json`. Status posted as `link`.
- `zip-server.mjs` (port from `ZIP_SERVER_PORT`, default 8787; answers on both `127.0.0.1` and `localhost`): `PUT /__zip/<name>` stores a ZIP body; `GET /<name>` serves it with a strong ETag, `Last-Modified`, `Accept-Ranges`, single ranges, `If-Range`, `If-None-Match`; when `REQUIRE_KEY` is set, a missing/wrong `X-Notae-Key` gets 404; modes by query: `?noranges`, `?weak`, `?limit=N` (429 after N), `?nolength` (chunked, no `Content-Length`), `?hide=content-range` (not exposed); `GET /redirect?to=<url>` → 302; `GET /__log` → JSON list of `{host, path, range, key: boolean}`; CORS: echoes an `Origin` that is `null` or a loopback origin, answers `OPTIONS`, exposes the Phase 3 headers.
- `LibrarySheet.svelte` (a toolbar button `web_library` on the Library screen): library name (`settings.library_name`), the link line (`link_updates_from`, `link_checking`, `link_up_to_date` with relative time, `link_waiting`, `link_check_offline`, `link_check_failed`, progress `link_progress`), `link_check_now`, `link_stop`, the ZIP sheet to replace the library, and Scan library (`{type:'Rescan'}`).

- [ ] **Step 1: Write the failing tests** (against the ZIP server; ZIPs built with `makeZip` and PUT first)

```ts
// link.test.ts
test('the key goes only to key hosts', async () => {
  await downloadLink(`http://127.0.0.1:${P}/a.zip`, null, d, noop);  await downloadLink(`http://localhost:${P}/a.zip`, null, d, noop);
  expect(log().map((r) => [r.host, r.key])).toEqual([['127.0.0.1', true], ['localhost', false]]);
});
test('a short link is resolved without the key, then fetched with it', async () => {
  // link http://localhost:P/redirect?to=http://127.0.0.1:P/a.zip → log: [localhost redirect key:false, 127.0.0.1 a.zip key:false (the resolve), 127.0.0.1 a.zip key:true]; state.target saved
});
test('a key host that redirects elsewhere never passes the key on', async () => {
  // target http://127.0.0.1:P/redirect?to=http://localhost:P/a.zip → rejects LinkError; log has no localhost entry with key:true
});
test('304 is not modified and downloads nothing', …);
test('an HTML page is not a ZIP', …);                                    // reason 'not_zip'
test('no Content-Length still downloads, with total -1', …);
test('a rebuilt ZIP with the same contents fetches no score', …);       // patched, changed [] removed []; ≤ 2 requests
test('one changed score fetches only its bytes', …);                     // changed.length 1; data bytes < 20 % of the ZIP
test('added and removed scores and a changed sidecar', …);
test('a server without ranges falls back to a full download', …);       // ?noranges → fetched
test('an If-Range mismatch is the whole new ZIP', …);                   // swap the ZIP between tail and range → fetched
test('a weak ETag uses Last-Modified as the validator', …);
test('hidden Content-Range falls back to a full download', …);
test('more than 60 % changed falls back to a full download', …);
test('429 on a range fails the check and leaves the library', …);      // LinkError 'http'; manifest unchanged; patch/ removed
// library.test.ts
test('an interrupted patch is repaired on the next start', async () => {
  // applyPatch with a Dir that throws on the 2nd write → rejects; pending list kept; repairPatch(pending) → manifest sha256 of the changed path == hash of what is on disk
});
// e2e/link.spec.ts
test('a typed link downloads the library and keeps it up to date', async ({ page }) => {
  // PUT samples; type http://127.0.0.1:8787/samples.zip, Keep up to date on, Download → 12 rows
  // PUT samples minus one; Library sheet → Check now → 11 rows; sheet shows "Updated …"
});
test('an update waits while a score is open', async ({ page }) => { /* change ZIP, open the viewer, Check now → "New scores are ready…"; close viewer → rows change */ });
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test src/worker/link.test.ts src/worker/library.test.ts && pnpm -C apps/notae-web e2e e2e/link.spec.ts` — Expected: FAIL.
- [ ] **Step 3:** Implement `link.ts`, `applyPatch`/`repairPatch`, the server, the Worker handlers and the sheets. Map errors to the Android strings (`link_error_offline`, `link_error_not_zip`, `link_error_http`, `zip_error_no_space`).
- [ ] **Step 4:** Both commands — PASS; `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(web): keep the library up to date from a link`

---

### Task 10: Library, Search and Details

**Files:**
- Create: `src/lib/history.ts`, `src/lib/format.ts` (ports of the Kotlin texts for `StatusMessage`, `RowStatus`, `SetupError`, `SectionTitle`, `Subtitle`: see `ui/components/OperationBanner.kt`, `ui/details/DetailsScreen.kt`, `ui/setup/WelcomeScreen.kt`), `src/ui/Library.svelte`, `src/ui/RowItem.svelte`, `src/ui/Banner.svelte`, `src/ui/Search.svelte`, `src/ui/Details.svelte`, `src/ui/Icon.svelte` (≤ 6 inline SVG glyphs: search, back, close, grid, list, library), `e2e/browse.spec.ts`
- Modify: `src/App.svelte`
- Test: `src/lib/history.test.ts`, `src/lib/format.test.ts`, `src/ui/Library.test.ts` (renders the golden snapshot), `e2e/browse.spec.ts`

**Interfaces:**
- Consumes: `CoreClient`, `Snapshot` (Task 6), `t`/`tp` (Task 5).
- Produces:

```ts
// history.ts — one sentinel entry: start → history.pushState({ notae: 1 }, ''); popstate → client.back();
// handled → pushState again; not handled → history.back() (leaves the app). Escape = the same back().
export function installBack(back: () => Promise<boolean>, win?: Window): () => void;
// format.ts
export function statusText(m: StatusMessage): string; export function rowStatusText(s: RowStatus): string;
export function setupErrorText(e: SetupError): string; export function titleText(t: SectionTitle): string; export function subtitleText(s: Subtitle): string;
```
- Library: `title`/`subtitle`, rows as a grid or list (`layout.library_view`, switch → `SetLibraryView`), each row `RowItem` (number, title, composer, thumbnail slot for Task 11); a tap → `SelectScore`; the banner (`busy`, `fraction`, `statusText`, `cancel_enabled` → `CancelRescan`, `acknowledge_enabled` → `AcknowledgeOperation`). Wide windows (≥ 960 px) show Details beside the list; narrow ones over it.
- Search (`screen.type === 'Search'`, opened by the search button or `Ctrl K`/`⌘K` → `OpenSearch`): the field (each input → `SearchChanged`), scope chips (`SearchScopeChanged`), results with `snippet` (`before`, `<mark>hit</mark>`, `after`), a result → `SearchResultChosen`; no microphone.
- Details (`selection`): number, title, composer, tags, `rowStatusText`, previous/next (`SelectScore`), Open score (`OpenPdf` with the row's `relative_path`, `note_key`, `item_id`), back (`ClearSelection`). No star, notes or Edit details (Phase 4, maintainer 2026-12-05; folder import and composer sections are Phase 4 too).

- [ ] **Step 1: Write the failing tests**

```ts
// history.test.ts (a fake Window with pushState/back/popstate)
test('back that the core handles re-arms the sentinel', async () => { /* popstate → back() true → pushState called twice in total, history.back not called */ });
test('back the core does not handle leaves the app', async () => { /* back() false → win.history.back called once */ });
// format.test.ts
test('a finished scan reads as on Android', () => expect(statusText({ type: 'Finished', summary: { added: 2, updated: 0, moved: 0, deleted: 0, conflicts: 0, failures: 0, sidecar_ignored: false } })).toBe('…'));  // the exact English text OperationBanner.kt builds for 2 added: copy it from there
// Library.test.ts
test('renders every row of the golden snapshot', () => { render(Library, { snapshot: golden, send }); expect(screen.getAllByRole('listitem')).toHaveLength(golden.rows.length); });
test('a row tap selects it', async () => { /* click first row → send({ type: 'SelectScore', selection_id: golden.rows[0].selection_id }) */ });
// e2e/browse.spec.ts
test('search finds a score by title and back returns to the library', async ({ page }) => {
  // import samples; Ctrl+K; type "freude" → one result "Ode an die Freude"; choose it → details show it;
  // browser back → search with "freude"; browser back → library with 12 rows
});
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test && pnpm -C apps/notae-web e2e e2e/browse.spec.ts` — Expected: FAIL.
- [ ] **Step 3:** Implement the files above.
- [ ] **Step 4:** Both — PASS; `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(web): browse, search and show score details`

---

### Task 11: Thumbnails and back-fill

**Files:**
- Create: `src/lib/pdf.ts`, `src/lib/backfill.ts`, `src/ui/Thumb.svelte`, `scripts/copy-pdfjs-assets.mjs` (copies `pdfjs-dist/{standard_fonts,cmaps,wasm}` into `public/pdfjs/`; run by `predev`/`prebuild`/`pretest`)
- Modify: `src/worker/worker.ts` (back-fill list, tried set, `storeTexts`, `storeThumbnail`), `src/ui/RowItem.svelte`, `src/ui/Details.svelte`, `src/App.svelte`
- Test: `src/lib/backfill.test.ts`, `e2e/backfill.spec.ts`

**Interfaces:**
- Consumes: `Backfill` (Task 2), `store_page_texts`/`store_thumbnail`/`read_data`/`write_data` (Tasks 3–4), `library` message (Task 8).
- Produces:

```ts
// pdf.ts
export function setupPdfjs(): void;  // GlobalWorkerOptions.workerSrc = pdf.worker.min.mjs?url; standardFontDataUrl '/pdfjs/standard_fonts/', cMapUrl '/pdfjs/cmaps/', wasmUrl '/pdfjs/wasm/', isEvalSupported false
export async function openScore(dir: string, relativePath: string): Promise<PDFDocumentProxy>; // OPFS read on the main thread (getFile)
export async function pageText(doc: PDFDocumentProxy): Promise<string>;    // items joined by ' ', pages by '\n' (SafLibrary.extractTextLayer)
export async function firstPagePng(doc: PDFDocumentProxy, widthPx?: number /* 400 = THUMBNAIL_WIDTH_PX */): Promise<Uint8Array>; // white background, canvas.toBlob('image/png')
// backfill.ts
export type BackfillDeps = { readFile(path: string): Promise<Uint8Array | null>; open(path: string): Promise<PDFDocumentProxy>;
  storeTexts(t: [string, string][]): void; storeThumbnail(key: string, png: Uint8Array): void; tried(keys: string[]): void; paused(): boolean };
/** Works through `items` one at a time in idle time: a thumbnail from `.notae/thumbnails/<key>.png` when present, else pdf.js;
 *  text from pdf.js; texts sent in batches of 10; every attempted key reported as tried (also on failure). Waits while `paused()`. */
export async function runBackfill(items: Backfill[], deps: BackfillDeps, signal: AbortSignal): Promise<void>;
```
- Worker: after the pump loop goes idle with a scan just finished (banner `busy` went false) and once after start, `backfill_needed_json` minus the keys in `web/backfill-tried.json` → `backfill` message; `backfillTried` adds keys (the set is pruned to keys in the current list when written).
- Main: `paused()` = a viewer is open or the banner is busy. `Thumb.svelte` loads `row.thumbnail` lazily (`IntersectionObserver`) through `client.readData(name)` → blob URL cached in a `Map` (revoked when a new snapshot no longer names it).

- [ ] **Step 1: Write the failing tests**

```ts
// backfill.test.ts (real pdf.js over the samples PDFs, fake store)
test('extracts text and renders a 400 px PNG', async () => {
  await runBackfill([{ note_key: k, relative_path: '04 - Silent Night.pdf', needs_text: true, needs_thumbnail: true }], deps, signal);
  expect(stored.texts[0]![1]).toMatch(/Silent/i); expect(pngWidth(stored.pngs[0]!)).toBe(400); expect(stored.tried).toEqual([k]);
});
test('a sidecar thumbnail is used without rendering', async () => { /* readFile('.notae/thumbnails/k.png') returns bytes → stored png === those bytes; open() not called for the thumbnail */ });
test('a broken PDF is tried once and does not throw', async () => { /* open rejects → tried == [k], nothing stored */ });
test('waits while paused', async () => { /* paused() true for 3 ticks → nothing stored until it turns false */ });
// e2e/backfill.spec.ts
test('thumbnails appear after the scan and stay after a reload', async ({ page }) => {
  // import samples (no sidecar) → every row shows an <img> within 20 s; reload → images shown and no new storeThumbnail is posted (tried set)
});
test('text from the PDF is searchable after back-fill', async ({ page }) => { /* search a word only in a sample PDF's page text (pick one from the PDF) → found */ });
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test src/lib/backfill.test.ts && pnpm -C apps/notae-web e2e e2e/backfill.spec.ts` — Expected: FAIL.
- [ ] **Step 3:** Implement the files above.
- [ ] **Step 4:** Both — PASS; `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(web): fill in thumbnails and text after a scan`

---

### Task 12: The viewer

**Files:**
- Create: `src/lib/viewer-math.ts`, `src/ui/Viewer.svelte`, `src/ui/PageCanvas.svelte`, `e2e/viewer.spec.ts`
- Modify: `src/App.svelte`
- Test: `src/lib/viewer-math.test.ts`, `e2e/viewer.spec.ts`

**Interfaces:**
- Consumes: `pdf.ts` (Task 11), `snapshot.viewer`, `layout.viewer_*` (Task 1 JSON).
- Produces:

```ts
export const MOBILE_CANVAS_PIXELS = 5_000_000; export const DESKTOP_CANVAS_PIXELS = 16_777_216;
export function canvasPixels(): number;   // matchMedia('(pointer: coarse)') → mobile cap
/** Device pixels for a page shown `cssW`×`cssH` at `dpr`, scaled down so width × height ≤ cap. */
export function canvasSize(cssW: number, cssH: number, dpr: number, cap: number): { width: number; height: number };
/** PageRenderer.kt `notationRange`: null unless 2 ≤ modernFromPage ≤ pageCount. */
export function notationRange(pageCount: number, modernFromPage: number | null, notation: 'Chant' | 'Modern'): { first: number; count: number } | null;
/** CSS size of one page for a ViewerScale in a viewport, for one or two pages side by side (Auto: fit width on a short window, else fit page). */
export function pageCssSize(pagePts: { w: number; h: number }, viewport: { w: number; h: number }, scale: ViewerScale, pagesSideBySide: 1 | 2): { w: number; h: number };
```
- `Viewer.svelte`: opens `viewer.row.relative_path` from the `library` dir; `ViewerLayout` Pages → the current page or spread only, Scroll → a column where only pages within one viewport of the screen keep a canvas (`IntersectionObserver`; a page leaving releases its canvas: width = height = 0); ←/→, PageUp/PageDown and taps on the outer thirds turn pages; set navigation `ViewerPrevious`/`ViewerNext` when `has_previous`/`has_next`; the notation switch (`SetViewerNotation`) when `modern_from_page` splits; the View menu sends `SetViewerLook` (layout, pages, Fit page/Fit width/Fit height/percent); Back/Escape → `CloseViewer` (through `installBack`). No drawing layer (Phase 4).

- [ ] **Step 1: Write the failing tests**

```ts
test('canvas stays under the mobile cap', () => { const s = canvasSize(1200, 1700, 3, MOBILE_CANVAS_PIXELS); expect(s.width * s.height).toBeLessThanOrEqual(5_000_000); expect(s.width / s.height).toBeCloseTo(1200 / 1700, 2); });
test('canvas uses the full dpr when it fits', () => expect(canvasSize(400, 600, 2, MOBILE_CANVAS_PIXELS)).toEqual({ width: 800, height: 1200 }));
test('notation ranges as on Android', () => {
  expect(notationRange(5, 3, 'Chant')).toEqual({ first: 0, count: 2 }); expect(notationRange(5, 3, 'Modern')).toEqual({ first: 2, count: 3 });
  expect(notationRange(5, 1, 'Chant')).toBeNull(); expect(notationRange(5, 6, 'Modern')).toBeNull(); expect(notationRange(5, null, 'Chant')).toBeNull();
});
test('fit width of two pages halves the width', () => expect(pageCssSize({ w: 595, h: 842 }, { w: 1000, h: 800 }, { type: 'FitWidth' }, 2).w).toBe(500));
// e2e/viewer.spec.ts
test('opens a score, renders page 1, Escape closes', async ({ page }) => {
  // import samples; open "Silent Night" → Open score → a canvas with non-zero width is visible; Escape → details again
});
test('scroll mode keeps canvases only near the screen', async ({ page }) => { /* a multi-page sample (or a generated 10-page PDF fixture): count of canvases with width > 0 ≤ 4 */ });
```

- [ ] **Step 2:** `pnpm -C apps/notae-web test src/lib/viewer-math.test.ts && pnpm -C apps/notae-web e2e e2e/viewer.spec.ts` — Expected: FAIL.
- [ ] **Step 3:** Implement the files above.
- [ ] **Step 4:** Both — PASS; `scripts/check.sh fast` — PASS.
- [ ] **Step 5: Commit** — `feat(web): show scores in a pdf.js viewer`

---

### Task 13: Installable and offline (PWA)

**Files:**
- Create: `apps/notae-web/public/icons/icon-512.png` (copy of `docs/store/graphics/icon-512.png`), `src/ui/UpdatePrompt.svelte`, `e2e/pwa.spec.ts`
- Modify: `vite.config.ts` (vite-plugin-pwa), `index.html` (`theme-color`, `apple-touch-icon`, `apple-mobile-web-app-capable`), `src/App.svelte`
- Test: `e2e/pwa.spec.ts`

**Interfaces:**
- Produces: `VitePWA({ registerType: 'prompt', manifest: { name: 'Notae', short_name: 'Notae', start_url: '/', scope: '/', display: 'standalone', background_color, theme_color, icons: [{ src: '/icons/icon-512.png', sizes: '512x512', type: 'image/png', purpose: 'any' }] }, workbox: { globPatterns: ['**/*.{js,css,html,wasm,png,svg,bcmap,pfb,ttf,json}'], maximumFileSizeToCacheInBytes: 4 * 1024 * 1024, navigateFallback: '/index.html', runtimeCaching: [] } })` — the service worker never sees library requests (cross-origin, no runtime caching). `UpdatePrompt` (`web_update_ready`, `web_reload`) calls `updateSW(true)`; the app never reloads by itself.

- [ ] **Step 1: Write the failing tests**

```ts
test('the manifest makes the app installable', async ({ page, request }) => { /* GET /manifest.webmanifest → name 'Notae', display 'standalone'; navigator.serviceWorker.ready resolves */ });
test('works offline once the library is in', async ({ page, context }) => {
  // import samples; wait for serviceWorker.ready; context.setOffline(true); reload → 12 rows; open a score → canvas renders
});
test('no request leaves the origin', async ({ page }) => { /* record page.on('request') during start, import, search, viewer: every URL's origin === the app's (or blob:/data:) */ });
```

- [ ] **Step 2:** `pnpm -C apps/notae-web e2e e2e/pwa.spec.ts` — Expected: FAIL.
- [ ] **Step 3:** Configure the plugin and the prompt.
- [ ] **Step 4:** Same — PASS on chromium, firefox and webkit (WebKit offline: if Playwright's WebKit cannot run service workers offline, record that in the test with `test.fixme` and a comment, and tell the maintainer); `scripts/check.sh full` — PASS.
- [ ] **Step 5: Commit** — `feat(web): install the app and work offline`

---

### Task 14: Measure the scan of the real library, record the decisions

**Files:**
- Modify: `src/worker/worker.ts` (keep `performance.measure` marks `notae:unpack`, `notae:hash`, `notae:pump` for pumps over 50 ms), `src/lib/backfill.ts` (`notae:backfill`), `docs/superpowers/specs/2026-12-05-web-pwa-design.md` (new section "Measurements (Phase 2)"; "Left to the builder" answered: header `X-Notae-Key`, key only to `files.c2yz.com`/`czyz.icu` with `redirect: 'error'`, unzip with `DecompressionStream`, a Node test server instead of a dev proxy), `README.md` (a short "Web app (development)" paragraph: `pnpm dev`, `pnpm zip-server`, `.env.local`)

- [ ] **Step 1:** Get the 84 MB schola ZIP outside the browser into the scratchpad (curl with the key once Phase 3 Task 1 is live, or `cd schola && zip -r <scratchpad>/schola.zip . -i '*.pdf' '.notae/*'`). Never commit it.
- [ ] **Step 2:** In desktop Chrome (`pnpm build && pnpm preview`, fresh profile), import it with Choose ZIP file; in the Worker's DevTools console read `performance.getEntriesByType('measure')`. Record: unpack, hashing, the longest single `notae:pump` (the scan), back-fill total and how many scores needed it, wasm and total transfer sizes, OPFS usage (`navigator.storage.estimate()`). Repeat after a reload (startup scan of an unchanged library).
- [ ] **Step 3:** Write the numbers into the spec's new section with the rule: **chunking needed** when the longest pump on desktop Chrome exceeds 1 s (an iPhone is about 2–4× slower), else "not needed on desktop; check on iPhone in Phase 5". Do not implement chunking.
- [ ] **Step 4:** `scripts/check.sh full` — PASS.
- [ ] **Step 5: Commit** — `docs(spec): record the web scan measurements and Phase 2 decisions`
