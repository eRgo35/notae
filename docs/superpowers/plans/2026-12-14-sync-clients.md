# Sync in the apps (0.18.0) — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Sync favorites, sets, score notes, drawings, recent and a few settings between the Android app and the web app through the end-to-end encrypted chain of the prototype, switched on in Settings against a server address the user types.

**Architecture:** A sans-I/O sync engine in `notae-app-core` (new module `src/sync/`, using `crates/notae-sync`) maps the stores to records, seals and merges them and keeps `sync-state.json`; it is a request/response state machine (`next_request` / `handle_response`). Hosts only do HTTP (Kotlin `HttpURLConnection`, the web Worker's `fetch`), never following redirects, and keep the 32-byte seed (Android Keystore AES-GCM, web IndexedDB). QR codes are encoded (`qrcode`) and decoded (`rqrr`) in the core; the hosts draw the matrix and feed camera frames (Camera2, `getUserMedia`). The server gains remembered deleted chains (`410`) and a Containerfile.

**Tech Stack:** Rust 1.98.1, UniFFI 0.33, wasm-bindgen 0.2.130; Kotlin + Compose (platform Camera2, Android Keystore); Svelte 5 + Vite + Vitest + Playwright. New crates (approved, and no others): `qrcode 0.15` (`default-features = false`), `rqrr 0.11` (`default-features = false`). No new JVM or npm library.

**Spec:** `docs/superpowers/specs/2026-12-14-sync-clients-design.md` (read it whole, including "Rulings after the builder check"), on top of `docs/superpowers/specs/2026-12-13-sync-server-prototype-design.md` and `docs/sync-server.md`.

## Global Constraints

- No `unsafe`; no `unwrap`/`expect` in production code (tests may); workspace lints inherited. Conventional Commits; no attribution lines.
- Gates: `scripts/check.sh fast` after every task; `ANDROID_HOME=~/Android/Sdk scripts/check.sh full` in Task 15. Android tasks also run `apps/notae-android/gradlew -p apps/notae-android lint testDebugUnitTest verifyRoborazziDebug`; web e2e tasks run `pnpm -C apps/notae-web e2e --project chromium --project firefox`.
- Notae makes **no sync request while sync is off**. A wrong code or wrong server never touches local data. Deletions travel only as tombstones the user caused.
- Record kinds and natural keys: `favorite` = content key; `set` = set id; `score_note` = content key; `drawing` = `<set id>/<item id>`; `recent` = content key (one record per score, data `PieceRef` + `opened` unix ms); `settings` = `"settings"` (one per chain). Envelope `modified` is unix ms.
- Synced settings: native notation, the chosen version (`viewer_version`: a name or All pages), language (`""`/`en`/`pl`), Open scores in. Device-only: library folder, web look, library link and key, the sync choices, `last_opened_item` of a set.
- Address: `https://` only; `http://` allowed for hosts `localhost`, `127.0.0.1`, `10.0.2.2`. No default address.
- QR payload: `notae-sync:1:<server url>#<64 lowercase hex seed>`.
- Timing: foreground at most once per 3 min (`FOREGROUND_INTERVAL_MS = 180_000`), 5 s debounce after a local change (`CHANGE_DEBOUNCE_MS = 5_000`), Sync now always. Pull pages `limit=500`; push batches ≤ 100 records and ≤ 4 MiB of hex blobs; at most 3 conflict retries per record per round.
- Exact copy (en / pl): "No sync data for this code on this server" / "Na tym serwerze nie ma danych synchronizacji dla tego kodu"; "Sync data was deleted from the server" / "Dane synchronizacji zostały usunięte z serwera". Every new string exists in English and Polish.
- HTTP for sync: GET/POST/DELETE, `Authorization: Bearer <token>`, JSON body, **no redirects followed** (a 3xx is an error), the library link's timeouts (`TIMEOUT_MS` in `LinkLibrary.kt`) and user agent (`USER_AGENT` in `NotaeViewModel`) on Android; `redirect: 'error'`, `cache: 'no-store'` on the web.

## Rulings (calls the spec leaves open, or where the code contradicts it)

- **Process lifecycle → `MainActivity.onStart`.** `ProcessLifecycleOwner` needs `androidx.lifecycle:lifecycle-process`, a new JVM library. The foreground trigger goes where the library link check already is (`MainActivity.onStart`), throttled to 3 min in the core.
- **Language lives in the core on both hosts.** Android keeps its language in AppCompat, outside the core. `UiPrefs` gains `language: String` (`""`, `en`, `pl`); `Action::SetLanguage { tag, chosen }` sets it (`chosen = true` when the user picks: stamps the settings time; `false` when the host reports what it already uses at startup: no stamp). A pulled language change emits `Effect::ApplyLanguage { tag }`; Android calls `setAppLanguage`, the web re-renders with `setLanguage`.
- **The host keeps the seed; the core asks.** `Effect::StoreSyncSecret { server, seed_hex }` after a successful Create or Join round, `Effect::ForgetSyncSecret` after Turn off, Delete or `410`. At startup the host calls `sync_resume(server, seed_hex)`. A secret that does not open (Keystore key lost after a backup restore) is deleted and sync stays off.
- **Deletions are logged, not diffed.** A record missing locally is never turned into a tombstone (that would tombstone relinked keys). Store operations the user causes (unfavorite, delete set, remove item with drawing, clear note text, erase a drawing to empty, recent trim) append `(kind, natural key, ms)` to `sync-state.json`'s `tombstones` while sync is on; the round pushes them whatever the kind switches say once the kind is on.
- **Change detection.** `sync-state.json` keeps per record id `{base, hash}` where `hash` = hex SHA-256 of the canonical JSON `data` last pushed or applied. A local record whose hash differs is pushed with its store's ms time (0 when it has none, so the chain wins a tie on first join).
- **Per-store ms times.** `PieceRef` stays; favorites store gains `starred: i64` per item; `RecentScores` entries gain `opened: i64`; `ScoreNote` gains `modified: i64`; `Overlay` gains `modified: i64`; `Set` gains `modified_ms: i64` (`Set.modified` stays seconds for display order). All `#[serde(default)]`, so old files read as 0. `UiPrefs` gains `settings_modified: i64`.
- **Kinds.** `SyncKinds { everything, favorites, sets, score_notes, drawings, recent, settings }`, all `true` by default, stored in `sync-state.json`. A kind is effective when `everything || <kind>`. Turning a kind on from off adds it to `repull`; a round with a non-empty `repull` pulls from `since=0` and clears it.
- **Create round = push first.** The chain does not exist until its first write, so a Create round pushes the settings record before pulling. Join's first request is a pull: `404` → `SyncError::NoChain`, phase back to Off, nothing stored.
- **A record that does not open** (`Error::Open` or a bad envelope) is skipped, the cursor still advances, `last_error = BadResponse`. **A record over 1 MiB sealed** is not pushed; the round finishes and `last_error = TooLarge { records }`.
- **WebKit e2e and the sync server.** Playwright's image cannot run a Fedora-built binary reliably, so `webkit_e2e` in `scripts/check.sh` starts `target/debug/notae-sync-server` on the host (host network) around the `podman run`, and the Playwright `webServer` entry for it has `reuseExistingServer: prebuilt`.
- **Licenses.** `rqrr 0.11` is `(MIT OR Apache-2.0) AND ISC` (quirc-derived code): `ISC` joins the `allow` list of `deny.toml` and `accepted` of `about.toml`. Its deps `g2p` (MIT/Apache-2.0) and `lru 0.18` (MIT) are covered; `lru` may add a second `hashbrown` (a `multiple-versions` warning only).
- **Internal edge.** `notae-app-core → notae-sync` is a new internal crate edge; the COND-001 row in `docs/engineering-standards.md` is reviewed in Task 15 (the gate it asks for stays a gap; note the edge and that `notae-sync` does no I/O).
- **Permissions-Policy** (`camera=(self)`) is in the infra repo's nginx config, not here; the infra plan owns it.

## Review Focus

1. **The network drops mid-round** (after a pull page is applied, before the push answers): the next round must neither lose the local edit nor re-apply stale data. Test: `interrupted_round_resumes_without_loss` (Task 6).
2. **A wrong server that answers `200` with HTML** (captive portal, a typo'd host): Join fails with `BadResponse`, nothing local changes, no secret stored. Test: `join_against_html_server_changes_nothing` (Task 6).
3. **The user edits while a round is in flight**: the edit must be pushed on the next round, not marked as pushed. Test: `edit_during_round_is_pushed_next_round` (Task 7).
4. **A relinked score** (key changed, path matched): the old key gets no tombstone, the new key is pushed. Test: `relink_pushes_new_key_without_tombstone` (Task 5).
5. **A drawing too large for one record**: the rest of the round still syncs and the status names it. Test: `oversized_drawing_is_skipped_and_reported` (Task 6).

## Task graph

| Task | Depends on | Track |
| --- | --- | --- |
| 1 Server: deleted chains → 410 | — | server |
| 2 Containerfile | — | server |
| 3 Core deps, QR codec, license notices | — | core |
| 4 Store times, tombstone log hooks, language in the core | — | core |
| 5 Records and `sync-state.json` | 3, 4 | core |
| 6 Sync engine state machine | 5 | core |
| 7 `NotaeCore` sync API + two-device test vs the real server | 1, 6 | core |
| 8 Shared sync strings (en, pl) | — | strings |
| 9 Web: wasm bindings, Worker round, IndexedDB secret, triggers | 7 | web |
| 10 Web: Sync card, Language setting, QR show/scan | 8, 9 | web |
| 11 Web: Playwright e2e with a local server | 1, 10 | web |
| 12 Android: sync HTTP, Keystore secret, triggers, debug network config | 7 | android |
| 13 Android: Sync card, language dispatch, Roborazzi | 8, 12 | android |
| 14 Android: QR scan with Camera2 | 13 | android |
| 15 Docs, privacy, ADR, glossary; `check.sh full` | all | docs |

Parallel: {1, 2, 3, 4, 8} first; then 5 → 6 → 7; then the web track (9–11) and the Android track (12–14) in parallel worktrees; 15 last. Tasks 10 and 13 both touch no shared file except the strings Task 8 owns.

---

### Task 1: Server remembers deleted chains (`410`)

**Files:** Modify `apps/notae-sync-server/src/store.rs`, `apps/notae-sync-server/src/lib.rs`; Test `apps/notae-sync-server/tests/handle.rs`.

**Interfaces:** Produces: every `/v1/chains/{chain}` request for a deleted chain → `410 {"error":"deleted"}`, before auth. Pushes never recreate it.

- [ ] Failing tests in `handle.rs`:
  - `delete_then_pull_is_gone`: create by push, `DELETE` → 204, then `GET …/records` → status 410, body `{"error":"deleted"}`.
  - `delete_then_push_does_not_recreate`: after `DELETE`, a push with the same token → 410, and `store` has no `chains` row.
  - `delete_then_delete_is_gone`: second `DELETE` → 410.
  - `deleted_answer_needs_no_token`: after `DELETE`, a pull with a wrong token → 410 (no data to protect).
- [ ] Run `cargo test -p notae-sync-server --test handle` → the four fail.
- [ ] Schema: `CREATE TABLE IF NOT EXISTS deleted_chains (chain BLOB PRIMARY KEY, deleted INTEGER NOT NULL)`; `Store::delete` inserts the row (unix seconds) in the same transaction; add `pub(crate) fn is_deleted(&self, chain: &[u8]) -> rusqlite::Result<bool>`; `Fail::Gone` → `(410, "deleted")`, checked in `pull`, `push`, `delete` right after parsing the chain id.
- [ ] `cargo test -p notae-sync-server` passes; `scripts/check.sh fast`.
- [ ] Commit `feat(sync): remember deleted chains and answer 410`.

### Task 2: Containerfile for the server

**Files:** Create `apps/notae-sync-server/Containerfile`, `apps/notae-sync-server/Containerfile.containerignore`.

- [ ] Containerfile, build context = repository root:
  - build stage `docker.io/library/rust:1.98.1-slim-trixie`, `COPY . /src`, `cargo build --locked --release -p notae-sync-server` (rusqlite is bundled: no system SQLite; `clang`/`gcc` from the image).
  - runtime `docker.io/library/debian:trixie-slim`, binary at `/usr/local/bin/notae-sync-server`, user `65532:65532`, `VOLUME /var/lib/notae-sync`, `EXPOSE 8787`, `ENTRYPOINT ["/usr/local/bin/notae-sync-server", "--listen", "0.0.0.0:8787", "--db", "/var/lib/notae-sync/sync.sqlite"]`. The published port is bound to loopback by the quadlet (infra plan).
  - The ignore file excludes `target/`, `**/node_modules/`, `apps/notae-web/dist*`, `dist*/`, `apps/notae-android/**/build/`, `.git/`.
- [ ] Verify both arches build (qemu-user-static for the foreign one):
  `podman build --ignorefile apps/notae-sync-server/Containerfile.containerignore --platform linux/amd64,linux/arm64 --manifest notae-sync-server -f apps/notae-sync-server/Containerfile .` → a manifest with two images; `podman run --rm -p 127.0.0.1:18787:8787 <amd64 image>` then `curl -s http://127.0.0.1:18787/v1/health` → `{"ok":true}`.
- [ ] Add a "Container" section to `docs/sync-server.md` with that command. Commit `build(sync): add a Containerfile for the sync server`.

### Task 3: Core dependencies, QR codec, license notices

**Files:** Modify `crates/notae-app-core/Cargo.toml`, `crates/notae-app-core/src/lib.rs`, `deny.toml`, `about.toml`, `about.hbs`, `about-web.hbs`, `apps/notae-android/app/src/main/assets/third_party_licenses.txt`, `apps/notae-web/rust-licenses.txt`, `Cargo.lock`; Create `crates/notae-app-core/src/sync/mod.rs`, `crates/notae-app-core/src/sync/qr.rs`, `crates/notae-app-core/src/sync/address.rs`; Test `crates/notae-app-core/tests/sync_qr.rs`.

**Interfaces — Produces** (`crate::sync`):
- `pub struct QrMatrix { pub size: u32, pub dark: Vec<bool> }` (row-major, `uniffi::Record`, `serde::Serialize`).
- `pub struct QrPayload { pub server: String, pub words: String }` (`uniffi::Record`, `Serialize`).
- `pub fn qr_encode(server: &str, seed: &[u8; 32]) -> Option<QrMatrix>` (EC level M).
- `pub fn qr_decode(gray: &[u8], width: u32, height: u32) -> Option<QrPayload>` (`rqrr::PreparedImage::prepare_from_greyscale`, first grid that decodes to a valid payload).
- `pub fn parse_payload(text: &str) -> Option<QrPayload>`, `pub fn payload(server: &str, seed: &[u8; 32]) -> String`.
- `pub fn check_address(text: &str) -> Option<String>`: trims, drops one trailing `/`; `https://host[:port]`, or `http://` for `localhost`/`127.0.0.1`/`10.0.2.2`; refuses userinfo, path, query, fragment, empty host. Returns the normalised origin.

- [ ] Dependencies: `notae-sync = { path = "../notae-sync" }`, `qrcode = { version = "0.15", default-features = false }`, `rqrr = { version = "0.11", default-features = false }`; dev-dependency `notae-sync-server = { path = "../../apps/notae-sync-server" }` (used in Task 7). Add `"ISC"` to `deny.toml` `allow` and `about.toml` `accepted`.
- [ ] Failing tests (`tests/sync_qr.rs`):
  - `qr_round_trip`: `qr_encode("https://sync.notae.c2yz.com", &[7; 32])` → render each module as a 4×4 px block with a 4-module quiet zone into a gray buffer (0 dark, 255 light) → `qr_decode` → `server == "https://sync.notae.c2yz.com"`, `words == SyncCode::from_seed([7; 32]).words()`.
  - `qr_decode_ignores_other_codes`: a QR of `"https://example.com"` → `None`.
  - `payload_rejects_bad_seed_and_scheme`: `parse_payload("notae-sync:1:https://a.b#zz")` → `None`; `"notae-sync:2:…"` → `None`; `"notae-sync:1:ftp://a.b#<64 hex>"` → `None`.
  - `address_rules`: `check_address("https://sync.notae.c2yz.com/")` → `Some("https://sync.notae.c2yz.com")`; `"http://10.0.2.2:8788"` → `Some(..)`; `"http://example.com"`, `"https://u@h"`, `"https://h/path"`, `"https://h?x"`, `""` → `None`.
- [ ] Implement; `cargo test -p notae-app-core --test sync_qr` passes; the wasm32 check of the core still passes.
- [ ] Notices: add the BIP-39 English word list's MIT notice (source URL and SHA-256 from `crates/notae-sync/src/wordlist.rs`'s header) to `about.hbs` and `about-web.hbs`; regenerate both files with the two `cargo about generate` commands in `docs/engineering-standards.md`; check the diff lists `qrcode`, `rqrr` (ISC text), `g2p`, `lru`, and the RustCrypto crates of `notae-sync`.
- [ ] `cargo deny check` passes (licenses, bans: warnings only); `scripts/check.sh fast`.
- [ ] Commit `feat(sync): QR codes and server address checks in the core`.

### Task 4: Store times, deletion hooks, language in the core

**Files:** Modify `crates/notae-app-core/src/{favorites.rs,recent.rs,score_notes.rs,overlays.rs,sets.rs,ui_prefs.rs}`, `src/api/action.rs`, `src/api/effect.rs`, `src/api/snapshot.rs`, `src/ui.rs` (where actions mutate stores); Test `crates/notae-app-core/tests/{favorites,recent,score_notes,overlays,sets,ui_prefs,language}.rs`.

**Interfaces — Produces:**
- `Favorites` items carry `starred: i64` (stored next to `PieceRef` in `favorites.json`; `#[serde(default)]`); `Favorites::toggle(piece, now_ms: i64)`; `Favorites::starred(&self, key) -> Option<i64>`.
- `RecentScores` entries carry `opened: i64` (an extra tab-separated column in `recent.txt`, missing → 0); `record_at(key, path, now_ms)`; `entries(&self) -> &[RecentEntry { key, path, opened }]`; `trim(&mut self, max: usize) -> Vec<String>` returns trimmed keys.
- `ScoreNote.modified: i64`; `Overlay.modified: i64`; `Set.modified_ms: i64` (set by every `SetStore` mutation alongside `modified`).
- `UiPrefs.language: String`, `UiPrefs.settings_modified: i64` (ms; stamped by `SetOpenScoresIn`, `SetViewerVersion`, `SetNativeNotation`, and `SetLanguage { chosen: true }`).
- `Action::SetLanguage { tag: String, chosen: bool }`; `Snapshot.language: String`.
- `pub trait DeletionLog { fn deleted(&self, kind: notae_sync::Kind, natural_key: &str, now_ms: i64); }` with a no-op default; the `UiModel` holds an `Arc<dyn DeletionLog>` set by Task 7. Called by: unfavorite (`favorite`, key), set delete (`set`, id, plus `drawing` `<set>/<item>` for each overlay), remove item with an overlay (`drawing`), note text cleared (`score_note`), drawing erased to empty (`drawing`), recent trim (`recent`, key).

- [ ] Failing tests (one per store file): `old_file_reads_times_as_zero`, `toggle_stamps_starred`, `record_stamps_opened_and_trim_returns_dropped_keys`, `note_set_stamps_modified`, `overlay_put_keeps_modified`, `set_mutations_stamp_modified_ms`, `settings_actions_stamp_settings_modified`, `set_language_unchosen_does_not_stamp`, and in `tests/ui_prefs.rs` `language_round_trips_in_ui_prefs`; a `RecordingLog` test `user_deletions_reach_the_log` (unfavorite, delete a set with two drawings → three entries, clear a note, recent trim).
- [ ] Implement; existing JSON/text formats stay readable (old files) and the new fields are written.
- [ ] Regenerate the golden snapshot the Rust tests write (`crates/notae-web/tests/app.rs` writes `apps/notae-web/src/lib/core/golden-library.json`) and add `language: string` to `Snapshot` and `SetLanguage` to `Action` in `apps/notae-web/src/lib/core/types.ts` so `types.test.ts` stays green.
- [ ] `scripts/check.sh fast`. Commit `feat(core): per-item change times, a deletion log and the language setting`.

### Task 5: Records and `sync-state.json`

**Files:** Create `crates/notae-app-core/src/sync/{records.rs,state.rs}`; modify `crates/notae-sync/src/record.rs` (`Kind::Settings`, `Kind::Recent` docs: one record per score); Test `crates/notae-app-core/tests/sync_records.rs`, `crates/notae-sync` unit tests.

**Interfaces — Produces:**
- `notae_sync::Kind::Settings` (`"settings"`).
- `pub struct SyncKinds { pub everything: bool, pub favorites: bool, pub sets: bool, pub score_notes: bool, pub drawings: bool, pub recent: bool, pub settings: bool }` (`uniffi::Record`, serde, `Default` = all true) with `fn allows(&self, kind: Kind) -> bool`.
- `pub struct SyncState { chain: String, cursor: u64, kinds: SyncKinds, repull: bool, records: BTreeMap<String, Seen { base: u64, hash: String }>, tombstones: Vec<Tombstone { kind: Kind, key: String, modified: i64 }>, last_success_ms: Option<i64>, last_foreground_ms: Option<i64> }` with `load(files: &dyn DataFiles) -> Option<Self>`, `save(&self, files) -> io::Result<()>`, `remove(files)`; file name `sync-state.json`.
- `pub struct LocalRecord { pub kind: Kind, pub key: String, pub modified: i64, pub data: serde_json::Value }` and `pub fn data_hash(data: &serde_json::Value) -> String`.
- `pub struct SyncStores<'a> { favorites, sets, notes, overlays, recent, prefs }` (mutable borrows of the core's stores) with:
  - `fn local_records(&self, kinds: &SyncKinds) -> Vec<LocalRecord>`; set data is the `Set` without `last_opened_item`; settings data `{native_notation, viewer_version, language, open_scores_in}`.
  - `fn apply(&mut self, kind: Kind, key: &str, envelope: &Envelope) -> Applied` where `Applied { changed: Changed, language: Option<String> }`, `Changed` a small bitset of stores to save. Merge rule: apply only when the pulled envelope is newer than the local item's ms time or ties (`!local.wins_over(server)`); a tombstone deletes (a set tombstone also removes its overlays); a pulled set keeps the local `last_opened_item`; recent keeps the 30 newest by `opened`, returning trimmed keys for tombstoning.

- [ ] Failing tests (`tests/sync_records.rs`), each with the stores on a temp `FsDataFiles`:
  - `each_kind_maps_to_records_and_back`: one item per kind → `local_records` → `apply` on empty stores → equal data.
  - `newer_local_item_is_kept`, `newer_pulled_item_wins`, `tie_goes_to_the_server_copy`.
  - `tombstone_deletes_and_set_tombstone_drops_drawings`.
  - `pulled_set_keeps_local_last_opened_item`.
  - `recent_merges_to_thirty_newest_and_reports_trimmed`.
  - `settings_record_applies_whole_and_reports_language`.
  - `kinds_switch_filters_local_records`: `SyncKinds { everything: false, favorites: false, ..all true }` → no `favorite` records.
  - `relink_pushes_new_key_without_tombstone`: favorite under key A synced (hash in state), relink to key B → `local_records` holds B, the deletion log stays empty.
  - `sync_state_round_trips_and_old_absent_file_is_none`.
- [ ] Implement; `cargo test -p notae-app-core --test sync_records`; `cargo test -p notae-sync`; `scripts/check.sh fast`.
- [ ] Commit `feat(sync): map the stores to sync records`.

### Task 6: The sync engine (sans-I/O state machine)

**Files:** Create `crates/notae-app-core/src/sync/engine.rs`; Test `crates/notae-app-core/tests/sync_engine.rs` (scripted responses, no server).

**Interfaces — Produces** (`crate::sync`, all `uniffi` types also `serde::Serialize` with `#[serde(tag = "type")]` for enums with data):
- `pub enum SyncPhase { Off, Creating, Joining, On, Deleting }`.
- `pub enum SyncTrigger { Foreground, LocalChange, Manual }`.
- `pub enum SyncError { BadAddress, BadCode { detail: String }, NoChain, Deleted, Unauthorized, Offline { detail: String }, Server { status: u16 }, BadResponse, TooLarge { records: u32 } }`.
- `pub struct SyncInfo { pub phase: SyncPhase, pub server: Option<String>, pub kinds: SyncKinds, pub running: bool, pub last_success_ms: Option<i64>, pub last_error: Option<SyncError> }`.
- `pub struct HttpRequest { pub method: String, pub url: String, pub bearer: String, pub body: Option<String> }`, `pub struct HttpResponse { pub status: u16, pub body: String }`.
- `pub enum SyncOutcome { StoreSecret { server: String, seed_hex: String }, ForgetSecret, ApplyLanguage { tag: String }, Saved(Changed) }`.
- `pub struct SyncEngine` with:
  - `fn load(files: Arc<dyn DataFiles>) -> Self` (Off until `resume`/`create`/`join`).
  - `fn create(&mut self, server: &str) -> Result<(), SyncError>`; `fn join(&mut self, server: &str, words: &str) -> Result<(), SyncError>` (checks address and words locally, no request); `fn resume(&mut self, server: &str, seed_hex: &str) -> Result<(), SyncError>`.
  - `fn start_round(&mut self, trigger: SyncTrigger, now_ms: i64) -> bool` (false when Off, running, or `Foreground` within 3 min of the last foreground round).
  - `fn next_request(&mut self, stores: &SyncStores) -> Option<HttpRequest>`; `fn handle_response(&mut self, response: HttpResponse, stores: &mut SyncStores, now_ms: i64) -> Vec<SyncOutcome>`; `fn transport_failed(&mut self, detail: String)`.
  - `fn words(&self) -> Option<String>`, `fn qr(&self) -> Option<QrMatrix>`, `fn set_kinds(&mut self, kinds: SyncKinds)`, `fn leave(&mut self) -> Vec<SyncOutcome>`, `fn delete_chain(&mut self) -> bool`, `fn info(&self) -> SyncInfo`, `fn record_deletion(&mut self, kind, key, now_ms)` (no-op when Off).
- Round order: [Create: push the settings record] → pull `GET {server}/v1/chains/{chain}/records?since={cursor|0 if repull}&limit=500` until `more: false` (save cursor and `records` after each applied page) → push changed local records and tombstones in batches → on `conflict` with a blob: open, merge, retry with the new base (≤ 3); without a blob: pull again → save, `last_success_ms`. `401` → `Unauthorized`; `404` → `NoChain` (Join: back to Off; On: error, retry later); `410` → `Deleted`, phase Off, `sync-state.json` removed, `ForgetSecret`; other non-2xx → `Server { status }`; unparsable body → `BadResponse`.

- [ ] Failing tests (`tests/sync_engine.rs`), driving the engine with hand-written JSON responses:
  - `off_makes_no_request`: fresh engine → `start_round(Manual, 0) == false`, `next_request() == None`.
  - `create_pushes_settings_first_then_pulls`: first request `POST …/records` with one record; after `ok`, a `GET …?since=0&limit=500`; the round ends with `StoreSecret`.
  - `join_404_goes_back_off_without_secret`: `join` → `GET` → `404 {"error":"not_found"}` → phase Off, `last_error == NoChain`, no `StoreSecret`, stores untouched.
  - `join_against_html_server_changes_nothing`: `200 "<html>"` → `BadResponse`, phase Off, stores untouched.
  - `bad_words_and_address_fail_before_any_request`.
  - `gone_turns_off_and_forgets`: phase On, pull → `410` → phase Off, `ForgetSecret`, `last_error == Deleted`, `sync-state.json` gone, local stores unchanged.
  - `conflict_with_blob_merges_and_retries_with_new_base`; `conflict_retries_are_bounded`.
  - `pages_until_more_false_and_cursor_saved_per_page`.
  - `interrupted_round_resumes_without_loss`: apply one page, `transport_failed` before the push answers → next round re-pushes the local edit with the stored base and the pulled item stays.
  - `foreground_is_throttled_to_three_minutes`: `start_round(Foreground, 0)` true; at `179_999` false; at `180_000` true; `Manual` always true when idle.
  - `oversized_drawing_is_skipped_and_reported`: an overlay whose sealed blob > 1 MiB is not in any push body; other records push; `last_error == TooLarge { records: 1 }`.
  - `kind_turned_back_on_repulls_from_zero`.
  - `tombstones_push_once_then_clear`.
  - `redirect_status_is_an_error`: `302` → `Server { status: 302 }`.
- [ ] Implement; `cargo test -p notae-app-core --test sync_engine`; `scripts/check.sh fast`.
- [ ] Commit `feat(sync): the request/response sync engine`.

### Task 7: `NotaeCore` sync API and the two-device test

**Files:** Modify `crates/notae-app-core/src/api.rs`, `src/api/effect.rs`, `src/api/snapshot.rs`, `src/ui.rs`; `apps/notae-web/src/lib/core/types.ts`, golden JSON (regenerated); Test `crates/notae-app-core/tests/sync_two_devices.rs`.

**Interfaces — Produces** (UniFFI methods on `NotaeCore`; every one takes the state lock, never calls the platform):
- `sync_create(server: String) -> Option<SyncError>`; `sync_join(server: String, words: String) -> Option<SyncError>`; `sync_resume(server: String, seed_hex: String)`.
- `sync_start_round(trigger: SyncTrigger) -> bool` (core clock).
- `sync_next_request() -> Option<HttpRequest>`; `sync_handle_response(response: HttpResponse)`; `sync_transport_failed(detail: String)`.
- `sync_words() -> Option<String>`; `sync_qr() -> Option<QrMatrix>`; `sync_decode_qr(gray: Vec<u8>, width: u32, height: u32) -> Option<QrPayload>`; `sync_set_kinds(kinds: SyncKinds)`; `sync_leave()`; `sync_delete_chain() -> bool`.
- `Snapshot.sync: SyncInfo`.
- `Effect::SyncSoon` (after a dispatch that changed synced data while On), `Effect::StoreSyncSecret { server: String, seed_hex: String }`, `Effect::ForgetSyncSecret`, `Effect::ApplyLanguage { tag: String }`.
- Applying a pulled page saves the changed stores, bumps the revision and pushes a snapshot after releasing the lock (as `dispatch` does).

- [ ] Failing tests (`tests/sync_two_devices.rs`): two (or three) `NotaeCore`s on temp dirs with the fake platform from `tests/support`, a `notae_sync_server::Store::in_memory()`, and a helper `fn run_round(core: &NotaeCore, store: &mut Store)` that loops `sync_next_request` → `notae_sync_server::handle` → `sync_handle_response`.
  - `favorite_on_one_device_appears_on_the_other`.
  - `concurrent_note_edits_newest_wins` (A edits at t, B at t+1 ms; both converge on B's text).
  - `set_delete_tombstones_its_drawings_on_the_other`.
  - `join_with_local_data_unions` (B has a local-only favorite and an older copy of A's set: both devices end with both favorites and A's set).
  - `wrong_code_join_gets_no_chain_and_changes_nothing` (third code: `NoChain`, B's stores byte-identical before/after).
  - `delete_on_server_turns_the_other_device_off`: A `sync_delete_chain` round → 204 → A Off with `ForgetSyncSecret`; B's next round → `Deleted`, B Off, B's data kept.
  - `kind_switched_off_is_neither_pushed_nor_applied_then_repulled`.
  - `settings_record_carries_language_and_open_scores_in` (B gets `ApplyLanguage { tag: "pl" }`).
  - `recent_merges_to_thirty_newest` (20 opened on each → 30 shown on both).
  - `edit_during_round_is_pushed_next_round` (dispatch a note edit between two requests of a round).
  - `local_change_emits_sync_soon_only_when_on`.
- [ ] Implement; update `types.ts` (`SyncInfo`, `SyncKinds`, `SyncPhase`, `SyncError`, the four effects) and regenerate the golden JSON; `cargo test -p notae-app-core`; `scripts/check.sh fast`.
- [ ] Commit `feat(sync): expose sync on the core API`.

### Task 8: Shared sync strings (en, pl)

**Files:** Modify `apps/notae-android/app/src/main/res/values/strings.xml`, `values-pl/strings.xml`; `apps/notae-web/strings/values{,-pl}/strings.xml` only for web-only text.

**Interfaces — Produces** (names used by Tasks 10 and 13; Android file, so both apps get them through `gen-strings.mjs`): `settings_sync`, `sync_intro`, `sync_server`, `sync_server_hint`, `sync_create`, `sync_join`, `sync_words`, `sync_words_hint`, `sync_scan_qr`, `sync_copy`, `sync_copied`, `sync_show_code`, `sync_show_qr`, `sync_hide_qr`, `sync_code_secret`, `sync_now`, `sync_running`, `sync_last` (`%s` = a formatted time), `sync_never`, `sync_everything`, `sync_kind_favorites`, `sync_kind_sets`, `sync_kind_score_notes`, `sync_kind_drawings`, `sync_kind_recent`, `sync_kind_settings`, `sync_turn_off`, `sync_turn_off_hint`, `sync_delete_server`, `sync_delete_title`, `sync_delete_body`, `sync_delete_confirm`, `sync_error_address`, `sync_error_code` (`%s` = detail), `sync_error_no_chain`, `sync_error_deleted`, `sync_error_unauthorized`, `sync_error_offline`, `sync_error_server` (`%d`), `sync_error_bad_response`, `sync_error_too_large` (plural, `%d`), `sync_scan_title`, `sync_scan_hint`, `sync_camera_denied`, `sync_qr_not_notae`. Changed: `settings_local_note`.

- [ ] Write all names in both files (plain wording, the exact copy in Global Constraints for `sync_error_no_chain` and `sync_error_deleted`). `settings_local_note` → en "Your library stays on this device. Notae uses the network only for the library link and, when you turn it on, for encrypted sync with the server you choose." / pl "Twoja biblioteka zostaje na tym urządzeniu. Notae łączy się z siecią tylko dla linku do biblioteki i, gdy ją włączysz, dla zaszyfrowanej synchronizacji z wybranym serwerem."
- [ ] `pnpm -C apps/notae-web strings` passes (no Polish-only name, no Android/web duplicate, formats allowed); Android lint `MissingTranslation` clean.
- [ ] Commit `feat(sync): sync strings in English and Polish`.

### Task 9: Web — bindings, Worker round, IndexedDB secret, triggers

**Files:** Modify `crates/notae-web/src/{bindings.rs,app.rs}`, `apps/notae-web/src/lib/protocol.ts`, `src/worker/worker.ts`, `src/lib/core/client.ts`, `src/App.svelte` (visibility trigger); Create `apps/notae-web/src/worker/sync.ts`, `src/worker/sync-secret.ts`; Test `crates/notae-web/tests/app.rs`, `apps/notae-web/src/worker/sync.test.ts`, `src/worker/sync-secret.test.ts`.

**Interfaces:**
- Consumes: the Task 7 `NotaeCore` methods.
- Produces (wasm, JSON across the boundary like the existing bindings): `sync_create(server) -> Option<String>` (error JSON), `sync_join(server, words) -> Option<String>`, `sync_resume(server, seed_hex)`, `sync_start_round(trigger: &str) -> bool`, `sync_next_request_json() -> Option<String>`, `sync_handle_response(status: u16, body: String)`, `sync_transport_failed(detail)`, `sync_words() -> Option<String>`, `sync_qr_json() -> Option<String>`, `sync_decode_qr_json(gray: &[u8], width: u32, height: u32) -> Option<String>`, `sync_set_kinds_json(kinds_json: &str)`, `sync_leave()`, `sync_delete_chain() -> bool`.
- `protocol.ts` `ToWorker` gains `syncCreate {server}`, `syncJoin {server, words}`, `syncNow`, `syncForeground`, `syncSetKinds {kinds}`, `syncLeave`, `syncDelete`, `syncWords {id}`, `syncQr {id}`, `decodeQr {id, gray, width, height}`; `FromWorker` gains `syncWords {id, words}`, `syncQr {id, matrix}`, `qrPayload {id, payload}`, `syncFailed {error}` (synchronous Create/Join refusals).
- `sync.ts`: `export async function runRound(core: SyncCore, fetchFn: typeof fetch): Promise<void>` — loop `next_request` → `fetchFn(url, { method, headers: { Authorization: 'Bearer ' + bearer, 'Content-Type': 'application/json' }, body, redirect: 'error', cache: 'no-store' })` → `handle_response`; a `TypeError` → `transport_failed`. `class SyncScheduler` debounces `SyncSoon` by 5 000 ms and never runs two rounds at once.
- `sync-secret.ts`: IndexedDB database `notae-sync`, store `secret`, key `chain`: `loadSecret(): Promise<{server, seedHex} | null>`, `saveSecret(s)`, `forgetSecret()`. The Worker handles `StoreSyncSecret`/`ForgetSyncSecret` itself (they never reach the page) and calls `sync_resume` at startup.
- `App.svelte`: `visibilitychange` to `visible` and startup post `syncForeground`.

- [ ] Failing tests: `crates/notae-web/tests/app.rs` `sync_bindings_round_trip_json` (create → next request JSON has `method: "POST"`); `sync.test.ts` `runRound_sends_bearer_and_no_redirects`, `runRound_reports_typeerror_as_transport_failure`, `scheduler_debounces_changes_to_one_round`, `scheduler_never_overlaps_rounds`; `sync-secret.test.ts` `secret_round_trips_and_forgets`; a Worker-level test that `StoreSyncSecret` is not forwarded to the page.
- [ ] Implement; `scripts/check.sh fast`.
- [ ] Commit `feat(web): run sync rounds in the worker`.

### Task 10: Web — Sync card, Language setting, QR show and scan

**Files:** Modify `apps/notae-web/src/ui/Settings.svelte`, `src/lib/i18n.ts`, `src/App.svelte` (apply `ApplyLanguage` and `snapshot.language`); Create `apps/notae-web/src/ui/SyncCard.svelte`, `src/ui/QrScan.svelte`, `src/ui/QrCode.svelte`; Test `src/ui/SyncCard.test.ts`, `src/ui/Settings.test.ts`, `src/lib/i18n.test.ts`.

**Interfaces:** Consumes Task 9's messages and Task 8's strings. `i18n.ts` gains `applyLanguage(tag: '' | 'en' | 'pl')`: `''` → `languageFor(navigator.languages)`.

- [ ] Failing tests:
  - `SyncCard.test.ts`: `off_state_shows_address_create_join_scan`; `create_sends_syncCreate_with_the_typed_address`; `join_sends_words_and_address`; `on_state_shows_status_switches_and_actions` (status line from `last_success_ms` / `last_error` via `sync_error_*`); `sync_everything_on_disables_nothing_and_turning_a_kind_off_clears_everything`; `qr_is_hidden_until_show_qr`; `copy_puts_the_words_on_the_clipboard`; `delete_asks_for_confirmation_first`; `no_camera_falls_back_to_words` (`getUserMedia` rejects → `sync_camera_denied` shown, words field focused).
  - `Settings.test.ts`: `language_choice_dispatches_set_language_chosen` (System default / English / Polski).
  - `i18n.test.ts`: `apply_language_empty_follows_the_browser`.
- [ ] Implement: the card in the three looks (house style, no new look-specific CSS beyond tokens); `QrCode.svelte` draws `QrMatrix` on a `<canvas>` with a 4-module quiet zone; `QrScan.svelte` opens `getUserMedia({ video: { facingMode: 'environment' } })` on a `<video>`, grabs a frame every 300 ms to a canvas, converts RGBA to luma (`(299r + 587g + 114b) / 1000`) and posts `decodeQr`; a payload fills address and words and closes the scanner; the stream stops on close.
- [ ] `scripts/check.sh fast`; check the card with `notae-ui-verify` (web, three looks, light/dark).
- [ ] Commit `feat(web): Sync and Language in Settings`.

### Task 11: Web — Playwright e2e against a local sync server

**Files:** Modify `apps/notae-web/playwright.config.ts`, `scripts/check.sh` (`webkit_e2e`), `.github/workflows/ci.yml` only if the web job lacks a cargo build step; Create `apps/notae-web/e2e/sync.spec.ts`.

- [ ] `playwright.config.ts`: a third `webServer`: `command: 'cargo run -q -p notae-sync-server -- --listen 127.0.0.1:8788 --db test-results/sync-e2e.sqlite'` (remove the file first: `rm -f test-results/sync-e2e.sqlite*`), `url: 'http://127.0.0.1:8788/v1/health'`, `cwd` the repo root for `cargo`, `reuseExistingServer: prebuilt`, `timeout: 300_000` (first build).
- [ ] `check.sh` `webkit_e2e`: before `podman run`, `cargo build -q -p notae-sync-server`, start `target/debug/notae-sync-server --listen 127.0.0.1:8788 --db "$(mktemp -d)/sync.sqlite" &`, `trap` kill on return; the container reuses it over the host network.
- [ ] `e2e/sync.spec.ts` (two browser contexts, each with the sample library from `e2e/samples.ts`):
  - `two_contexts_converge`: A types `http://127.0.0.1:8788`, Create code, reads the words; B Join with them; A favorites a score; B Sync now → the favorite shows in B's Favorites; B edits a score note → A Sync now → A shows it.
  - `wrong_code_shows_no_chain`: C joins with another valid 24-word code → "No sync data for this code on this server", sync stays off.
  - `delete_on_server_turns_the_other_off`: A deletes (confirm) → B Sync now → "Sync data was deleted from the server", B off, B's favorite still there.
  - `no_request_while_off`: a page with sync off records no request to port 8788 (`page.on('request')`).
- [ ] `pnpm -C apps/notae-web e2e --project chromium --project firefox` passes; `webkit_e2e` passes in the image.
- [ ] Commit `test(web): end-to-end sync between two browsers`.

### Task 12: Android — sync HTTP, Keystore secret, triggers, debug network config

**Files:** Create `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/SyncHttp.kt`, `platform/SyncSecret.kt`, `app/src/debug/res/xml/network_security_config.xml`, `app/src/debug/AndroidManifest.xml`; Modify `core/NotaeViewModel.kt`, `core/EffectHandler.kt`, `MainActivity.kt`; Test `app/src/test/kotlin/com/c2yz/notae/platform/SyncHttpTest.kt`, `platform/SyncSecretTest.kt`, `core/SyncRoundTest.kt`.

**Interfaces:**
- Consumes the Task 7 UniFFI methods and effects.
- `fun syncExchange(request: HttpRequest, userAgent: String): HttpResponse` (throws `IOException` for transport failures): `HttpURLConnection`, `instanceFollowRedirects = false`, `connectTimeout = readTimeout = TIMEOUT_MS`, `Authorization`, `User-Agent`, `Content-Type: application/json` with a body; any status returned as is (the core treats 3xx as an error).
- `interface SecretBox { fun seal(plain: ByteArray): ByteArray; fun open(sealed: ByteArray): ByteArray? }`; `class KeystoreSecretBox(alias = "notae-sync")` (AndroidKeyStore AES-256 GCM, 12-byte IV prepended, `setRandomizedEncryptionRequired(true)`); `class SyncSecretStore(file: File, box: SecretBox) { fun load(): SyncSecret?; fun save(server: String, seedHex: String); fun forget() }` — the file `filesDir/sync-secret.bin`; an unopenable file is deleted and `load()` returns null.
- `NotaeViewModel`: `fun syncNow()`, `fun syncForeground()` (from `MainActivity.onStart`, next to `checkLink`), debounce `SyncSoon` by 5 000 ms, `syncCreate/Join/SetKinds/Leave/Delete` wrappers; one round at a time on `Dispatchers.IO` (a `Mutex`); at startup `load()` → `core.syncResume`, and `dispatch(Action.SetLanguage(appLanguage(), chosen = false))`.
- `EffectHandler`: `StoreSyncSecret` → `save`; `ForgetSyncSecret` → `forget`; `ApplyLanguage` → `setAppLanguage(tag)`; `SyncSoon` → the debounce.
- Debug-only `network_security_config.xml`: cleartext permitted for `10.0.2.2`, `localhost`, `127.0.0.1`; release has none (default: no cleartext).

- [ ] Failing tests: `SyncHttpTest` (with the existing `ZipServer.kt` test server pattern) `sends_bearer_and_body`, `does_not_follow_redirects_and_sends_no_token_elsewhere`, `returns_error_status_with_body`; `SyncSecretTest` with a fake `SecretBox`: `round_trips`, `unopenable_file_is_deleted_and_off`; `SyncRoundTest`: `round_loops_requests_until_none` (fake exchange), `io_exception_reports_transport_failure`, `sync_soon_is_debounced_to_one_round`, `off_core_makes_no_exchange`.
- [ ] Implement; `gradlew lint testDebugUnitTest` passes; `scripts/check.sh fast`.
- [ ] Commit `feat(android): run sync rounds and keep the code in the Keystore`.

### Task 13: Android — Sync card, language dispatch, Roborazzi

**Files:** Create `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/ui/settings/SyncCard.kt`, `ui/settings/QrCode.kt`; Modify `ui/settings/SettingsScreen.kt` (card after Open scores in; `LanguageCard` also dispatches `Action.SetLanguage(tag, chosen = true)`), `MainActivity.kt`/`NavDisplay` wiring of the sync callbacks; Test `app/src/test/kotlin/com/c2yz/notae/ui/settings/SyncCardTest.kt`, `SettingsScreenTest.kt`, screenshots under `app/src/test/screenshots/`.

**Interfaces:** `@Composable fun SyncCard(sync: SyncInfo, words: () -> String?, qr: () -> QrMatrix?, actions: SyncActions, modifier: Modifier)`, `data class SyncActions(val create: (String) -> Unit, val join: (String, String) -> Unit, val scan: () -> Unit, val syncNow: () -> Unit, val setKinds: (SyncKinds) -> Unit, val turnOff: () -> Unit, val deleteOnServer: () -> Unit)`. `QrCode(matrix: QrMatrix)` draws on a `Canvas` with the quiet zone, dark modules black on white in both themes.

- [ ] Failing tests (`SyncCardTest`): `off_shows_address_create_join_scan`, `create_passes_the_typed_address`, `join_passes_words_and_address`, `status_line_shows_last_sync_or_error`, `turning_a_kind_off_clears_sync_everything`, `show_qr_reveals_the_code_only_on_tap`, `copy_puts_words_on_the_clipboard`, `delete_asks_first`, `error_texts_cover_every_sync_error`; `SettingsScreenTest.language_switch_dispatches_set_language_chosen`. Roborazzi shots `settings-sync-off` and `settings-sync-on` × landscape/portrait × light/dark.
- [ ] Implement in the house style (`NotaeCard`, `PillButton`, `NotaeSwitch`, `TextField`, `NotaeDialog`); `gradlew recordRoborazziDebug`, review the new and changed images (the settings matrix shots change), then `verifyRoborazziDebug` passes.
- [ ] `notae-ui-verify` on the tablet and phone emulators (with `impeccable` and `unslop-anything`); fix findings.
- [ ] Commit `feat(android): Sync card in Settings`.

### Task 14: Android — QR scan with Camera2

**Files:** Create `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/QrCamera.kt`, `ui/settings/QrScanScreen.kt`; Modify `AndroidManifest.xml`, nav wiring; Test `app/src/test/kotlin/com/c2yz/notae/platform/QrCameraTest.kt`, `ui/settings/QrScanScreenTest.kt`.

**Interfaces:**
- Manifest: `<uses-permission android:name="android.permission.CAMERA" />`, `<uses-feature android:name="android.hardware.camera" android:required="false" />`.
- `internal fun lumaOf(plane: ByteBuffer, rowStride: Int, width: Int, height: Int): ByteArray` (copies the Y plane row by row, dropping padding).
- `class QrCamera(context, onFrame: (ByteArray, Int, Int) -> Unit)`: back camera, `ImageReader` `YUV_420_888` near 1280×720, a `HandlerThread`, every 3rd frame to `onFrame`; `open(surface)`, `close()`.
- `QrScanScreen(onPayload: (QrPayload) -> Unit, onCancel: () -> Unit, decode: (ByteArray, Int, Int) -> QrPayload?)`: requests `CAMERA` with `rememberLauncherForActivityResult(RequestPermission())` at tap; denial → back to the card with `sync_camera_denied` and the words field; a payload fills address and words.

- [ ] Failing tests: `lumaOf_drops_row_padding`; `denied_permission_returns_with_the_denied_message` (Robolectric shadow permission); `payload_fills_address_and_words`; a Rust-backed test `decode_finds_a_rendered_qr` (a `QrMatrix` from the core rendered into a luma array → `core.syncDecodeQr` → payload).
- [ ] Implement; `gradlew lint testDebugUnitTest verifyRoborazziDebug`; manual check on the emulator's virtual scene camera (`notae-ui-verify`) scanning a QR shown by the web app.
- [ ] Commit `feat(android): join sync by scanning a QR code`.

### Task 15: Docs, privacy, ADR, glossary; full gates

**Files:** Modify `PRIVACY.md`, `README.md`, `docs/adr/0008-end-to-end-encrypted-sync.md`, `docs/sync-server.md`, `GLOSSARY.md`, `ROADMAP.md`, `CHANGELOG.md` (Unreleased), `docs/engineering-standards.md` (COND-001 note; e2e sync server in the web gates text).

- [ ] `PRIVACY.md`: the camera permission (only at Scan, frames never leave the device); sync: off by default, only to the server the user types, what is sent (chain id, bearer token, record ids, encrypted blobs, sizes, times, IP address), that the operator cannot read records, Turn off vs Delete data on the server, where the code is kept (Android Keystore; web IndexedDB, readable by same-origin script); fix the "only network use" sentences.
- [ ] `README.md`: a Sync paragraph. ADR 0008 → **Accepted (2026-12-14)** with the 0.18.0 consequences (410 deleted chains, QR, per-kind switches). `docs/sync-server.md`: `410 deleted`, the `deleted_chains` table, the container. `GLOSSARY.md`: **Sync** (chain, sync code, record, tombstone; keep the Scan entry's "Avoid: sync"). `ROADMAP.md`: remove "Cloud sync, accounts" from Not in scope.
- [ ] Play Data safety click list for the maintainer in `docs/android-release.md` (data types: none collected by the developer; encrypted user content sent to a user-chosen server; camera used on device only).
- [ ] `ANDROID_HOME=~/Android/Sdk scripts/check.sh full` passes (e2e incl. WebKit with the sync server, `cargo deny`, coverage ≥ 84%, `licenses`, Gradle gates).
- [ ] Commit `docs(sync): sync in the apps in the privacy policy, ADR 0008 accepted`.

The P9 test against `https://sync.notae.c2yz.com` on two emulators and the web app follows the separate c2yz-infra deployment plan and is not part of this plan.
