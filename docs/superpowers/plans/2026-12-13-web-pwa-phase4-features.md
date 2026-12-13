# Web PWA, Phase 4: the full feature set — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The web app at `app.notae.c2yz.com` does what the Android app does with a library: sets, favourites, recent scores, score notes and set notes, drawings on a set's pieces, export, import and sharing of sets, Settings with storage safety; and the first scan of a library runs in parts, so the Worker answers while it runs (issue #124, without the three looks).

**Architecture:** Nothing new in the data model: the core (`notae-app-core`) already owns sets, favourites, recent, notes, overlays, export and import, and the Snapshot already carries them (`set_cards`, `set_entries`, `add_to_set`, `add_picker`, `set_dialog`, `import_confirmation`, `settings`, `viewer.overlay`…). Phase 4 is (1) the three host callbacks the web does not reach yet (`file_written`, `import_file_read`, `import_file_failed`) on `WebApp`/`WebCore`, (2) Svelte screens and dialogs that render those Snapshot fields and send the existing `Action`s, (3) the effects `WriteExport`, `PickImportFile` and `ShareSet` in the browser, (4) storage safety in the browser (`navigator.storage.persist()`/`estimate()`, an install hint on iOS), and (5) a resumable scan under `Driver::Pump`: the worker keeps a scan job between `run_pending` calls and does one time-boxed part per pump; the Worker yields to its message queue between pumps.

**Tech Stack:** as Phase 2 (Rust 1.98.1, wasm-bindgen 0.2.130, Svelte 5.60, Vite 8, TypeScript strict, pdfjs-dist 6.5, Vitest 5 browser mode, Playwright 1.65). **No new dependency.**

**Spec:** `docs/superpowers/specs/2026-12-05-web-pwa-design.md` (Phase 4, Web platform layer: Sharing, Storage safety, PDF/drawings; Measurements: "chunk the first scan"). ADR 0006. Behaviour reference: the Android app (`apps/notae-android/app/src/main/kotlin/com/c2yz/notae/`: `core/EffectHandler.kt`, `ui/sets/*`, `ui/details/DetailsScreen.kt`, `ui/library/ScoreActionsSheet.kt`, `ui/library/PhoneChrome.kt`, `ui/settings/SettingsScreen.kt`, `ui/viewer/Drawing.kt`) and its strings, which the web reuses.

**Scope:** In: the issue's bullets except the looks. Out: the three looks and their device checks (Phase 5); folder import (not in #124); voice search (no recognizer on the web).

## Global Constraints

- Rust: no `unsafe`, no unchecked `unwrap`/`expect` in production code, no new crate. New core API is plain Rust (never `#[uniffi::export]`). **Android behaviour unchanged**: the threaded worker runs a scan start to end exactly as before; Kotlin is not touched.
- Web: no new npm package. Every visible text from `strings.gen.ts` (the Android strings, plus `apps/notae-web/strings/values{,-pl}/strings.xml` for web-only texts, English and Polish). Tokens in `src/look.css`; one plain look (the looks are Phase 5). No hover-only actions; every dialog a `<dialog>` with a heading; 48 px targets.
- Data stays in the browser: no request beyond the app's files and the library link.
- Snapshot in `$state.raw`, actions through `send`/`dispatch` exactly as the core defines them (`src/lib/core/types.ts`).
- Gates: `scripts/check.sh fast` after each task; `scripts/check.sh full` at the end. Conventional Commits, scopes `core`, `index`, `web`, `docs`; no attribution lines.

## Rulings (calls the spec and Android do not settle)

- **Ruling: Settings is the core's `Screen::Settings`, and the Library sheet stays.** Settings' Library card shows the library's name and opens the Library sheet (ZIP, link, updates) in place of Android's folder Change — the web has no folder picker, and the sheet already holds the library's source.
- **Ruling: no language card on the web.** Android's language choice is AppCompat's per-app language; the web follows the browser's languages (Phase 2's `i18n.ts`), as the Android app follows the system by default.
- **Ruling: export is a download.** `WriteExport` saves through `<a download>` with the core's suggested name, and reports `file_written(null)` once handed to the browser; the browser's download UI is the save dialog. `showSaveFilePicker` exists only in desktop Chromium, so one path for all browsers is closest to "one app".
- **Ruling: sharing a set** uses `navigator.share({ files: [<name>.notae-set], text })` where `navigator.canShare` accepts the file, else downloads the `.notae-set` file (a plain-text share would lose the set, which the receiver could not import). As on Android, a cancelled share reports nothing.
- **Ruling: a received `.notae-set` is opened through Settings' "Import sets"**, which reads export files and set files alike (the core tells them apart); the web has no share target (iOS has none).
- **Ruling: `navigator.storage.persist()` is asked after a library is imported** (the user just acted, and from then on there is data to lose) and from Settings' storage card; never at start, where Firefox would show a permission prompt before the user did anything.
- **Ruling: the install hint shows on iPhone and iPad Safari outside the installed app**, on the setup screen and in Settings, because a Safari tab's data does not carry into the installed app (spec, Storage safety). Other browsers keep one storage for tab and app.
- **Ruling: drawings follow `Drawing.kt`'s tools** (pen, red pen, highlighter, eraser, text, undo, redo, clear page, done) and `routeTouch`: a pen draws and its eraser end erases; a finger or mouse draws until a pen was seen (`StylusSeen`), then a finger scrolls; a mouse always draws. Text boxes can be added and deleted (tap one with the text tool); dragging a text box is left out on the web for now (Android drags it), because a drag and a scroll on the same layer need the look's gesture rules (Phase 5).
- **Ruling: a set's pieces are reordered with Up and Down buttons only** (Android also drags); one way that works with keyboard, touch and screen readers, and no drag hint is shown.
- **Ruling: the viewer's notes open as a dialog** on every width (Android puts them beside the score on a wide window); the side panel belongs with the looks' layouts (Phase 5).
- **Ruling: adding a folder to a set and voice search stay out** — the web has no folder picker in all browsers and no speech input in Firefox; they are not part of #124.
- **Ruling: the scan runs in parts of about 50 ms** (a time budget measured with `web_time`, at least one file per part) only under `Driver::Pump`. The parts are the reconciler's additions and the per-file pass after it; listing, hashing (the manifest's) and planning stay one part, as they are fast on the web. While a scan job runs, the inline worker takes no other command (as the threaded worker, which is busy for the whole scan), so a search typed during the scan runs right after it.

## Review Focus

1. **Android unchanged:** the threaded worker runs `RescanJob` to the end in one call; every existing `operations`, `api_*` and Kotlin test passes untouched.
2. **A library replaced, or the core dropped, while a scan job runs:** the job is dropped with the inline worker, never applied to the new library (Task 1 test).
3. **Cancel during the parts:** after the reconciler has started writing, Cancel is refused as before (`RescanNotCancellable`); before that it cancels.
4. **Import of a file from Android and back:** an export written by Android imports on the web, and the web's export imports on Android: the core writes and reads both (Task 7 e2e: export then import in a fresh profile).
5. **Drawings are never lost:** moving to the next piece, closing the viewer or leaving drawing mode saves a changed overlay (`SaveOverlay`), as Android does.

---

### Task 1: The scan in parts under the Pump driver

**Files:**
- Modify: `crates/notae-index/src/reconcile.rs` (`Reconciler::apply` split into a resumable apply), `crates/notae-app-core/src/operations/rescan.rs` (`RescanJob`), `crates/notae-app-core/src/api.rs` (docs of `pump`), `apps/notae-web/src/worker/worker.ts` (`pump` yields between parts), `docs/superpowers/specs/2026-12-05-web-pwa-design.md` (Measurements)
- Test: `crates/notae-index/tests/` (resumable apply equals `apply`), `crates/notae-app-core/src/operations/rescan.rs` tests, `crates/notae-web/tests/app.rs`

**Interfaces:**

```rust
// notae-index
impl Reconciler {
    /// Deletions and the records the index already has, as `apply` does first; the additions wait.
    pub fn begin_apply(plan: RescanPlan, store: &mut IndexStore) -> Result<ApplyInProgress, ReconcileError>;
}
pub struct ApplyInProgress { /* additions left, report so far */ }
impl ApplyInProgress {
    /// Writes additions while `more()` says so (at least one); `true` when none are left.
    pub fn add(&mut self, store: &IndexStore, more: &mut dyn FnMut() -> bool) -> bool;
    pub fn finish(self) -> RescanReport;
}
// `apply` = begin_apply + add(|| true) + finish: unchanged behaviour.

// notae-app-core operations/rescan.rs (crate-private)
struct RescanJob { /* phase: Adding(ApplyInProgress) | Files { next }, files, matched, … */ }
// run_rescan → begin_rescan(...) -> Option<RescanJob>; RescanJob::step(&mut self, state, events, more) -> bool (done).
// Threaded worker: step(|| true) once. Inline: run_pending runs one step per call within a 50 ms budget and
// returns true while a job is left; queued commands wait until the job is done.
```

- [ ] **Step 1:** Failing tests: (a) `begin_apply`/`add` one at a time/`finish` gives the same report and index as `apply` for a plan with deletions, moves, updates and additions; (b) an inline controller with 20 files and a budget of one file per step needs more than one `run_pending` call before `Completed`, sends `Progress` between them, and a `Search` queued during the job runs after `Completed`; (c) `WebApp` over a 30-file manifest: the first `pump` after `library_root_picked` returns while the banner is busy, and later pumps finish the scan with every row.
- [ ] **Step 2:** Run them — FAIL.
- [ ] **Step 3:** Implement. Budget: `web_time::Instant` with a 50 ms deadline (allow attribute with reason, as the other `web_time` sites); tests use a counting closure.
- [ ] **Step 4:** Worker: `pump` calls `core.pump()` once per task; while it returns true it posts the outbox and schedules the next pump with `setTimeout(0)`; idle work (back-fill list, waiting update) runs once it returns false. The `notae:pump` measure stays.
- [ ] **Step 5:** `cargo test --workspace`, `scripts/check.sh fast` — PASS. Commit `feat(core): run the first scan in parts under the pump driver`.

### Task 2: Export and import callbacks on the web core

**Files:** Modify `crates/notae-web/src/app.rs`, `crates/notae-web/src/bindings.rs`, `apps/notae-web/src/lib/protocol.ts`, `apps/notae-web/src/worker/worker.ts`. Test: `crates/notae-web/tests/app.rs`.

**Interfaces:** `WebApp::file_written(error: Option<String>)`, `WebApp::import_file_read(text: String)`, `WebApp::import_file_failed(detail: String)`; protocol messages `{type:'fileWritten', error}`, `{type:'importFileRead', text}`, `{type:'importFileFailed', detail}`.

- [ ] **Step 1:** Failing host tests: `ExportSets` puts a `WriteExport` effect in the outbox whose JSON `import_file_read` accepts, after which the snapshot has an `import_confirmation`; `file_written(None)` sets `settings.export` to `Exported`; `import_file_read("nonsense")` sets `import_status` to `Failed NotNotae`.
- [ ] **Step 2:** Implement, wire the Worker. Commit `feat(web): export and import callbacks on the web core`.

### Task 3: Sections: All, Recent, Favourites, Sets and composers

**Files:** Create `apps/notae-web/src/ui/Sections.svelte` (sidebar in a wide window, bottom bar in a narrow one), `ComposerSheet.svelte`. Modify `Library.svelte` (section empty states, set header, settings button), `Icon.svelte`. Test: `Sections.test.ts`, `Library.test.ts`.

- [ ] Sidebar (≥ 960 px): All scores, Recent, Favourites, Sets (with counts from `snapshot.sections`), then composers (`snapshot.composers`), each sending `SelectSection { key }`; current one `aria-current="page"`. Narrow: a bottom bar with All, Recent, Favourites, Sets (`nav_all`…) and, on All and a composer's scores, a composer chip (`choose_composer`/`all_composers`) opening a radio list (`PhoneChrome.kt`'s `ComposerSheet`).
- [ ] Empty states per section (`library_empty_recent`, `…_favorites`, `…_sets`, `…_composer`), as `LibraryScreen.kt`.
- [ ] Settings button in the bar (`screen_settings`) sends `OpenSettings`.
- [ ] Tests: a section tap sends `SelectSection`; the empty Favourites text; composers listed. Commit `feat(web): sections and composers`.

### Task 4: Score actions: favourite, score note, add to set, edit details

**Files:** Modify `Details.svelte`; create `AddToSetSheet.svelte`, `MetadataEditor.svelte`, `NoteEditor.svelte`. Tests alongside.

- [ ] Details: the star (`score_add_favorite`/`score_remove_favorite`, `ToggleFavorite`), the score note (shown; Add/Edit opens the note editor; `SaveScoreNote`), in a set the set note (`SaveSetNote`) and Remove from set (`RemoveSetItem`), Add to set (`AddToSet`), Edit details (`EditMetadata`).
- [ ] `AddToSetSheet` renders `snapshot.add_to_set`: one checkbox row per set (`ToggleSetMembership`), New set (`AddToSetNewSet`), Done (`CloseAddToSet`).
- [ ] `MetadataEditor` renders `snapshot.metadata_editor`: number, title, composer, tags; Save (`SaveMetadata`), Cancel (`CancelMetadata`), its error.
- [ ] Rows and cards show the favourite and note marks (`score_label_favorite`, `has_set_note`) and "just opened".
- [ ] Commit `feat(web): favourites, score notes, add to set and edit details`.

### Task 5: Sets

**Files:** Create `SetCards.svelte`, `SetView.svelte`, `SetDialog.svelte`, `AddPicker.svelte`, `ShareSetDialog.svelte`, `ConfirmDialog.svelte`. Modify `Library.svelte`, `App.svelte`. Tests alongside.

- [ ] Sets section: New set (`NewSet`), one card per `set_cards` entry (name, date, count, edited, previews), tap `OpenSet`; card actions Edit (`EditSet`), Delete (`DeleteSet`), Share.
- [ ] `SetDialog` renders `snapshot.set_dialog` (name, date `<input type=date>`, description; errors `set_error_name`/`set_error_date`); Save (`SaveSetDialog`), Cancel (`CancelSetDialog`).
- [ ] Delete confirmation (`snapshot.delete_set`: `ConfirmDeleteSet`/`CancelDeleteSet`), remove-item confirmation (`snapshot.remove_item`).
- [ ] Open set (`section_key` `set:…`): header with description, Add (`OpenAddPicker`), Reorder (`ReorderStarted`), Share, Edit; `set_entries` as pieces (rows, tap selects) and notes (tap edits: `EditNote`); reorder mode: list with Move up/Move down (`MoveSetItem`), Done (`ReorderFinished`).
- [ ] `AddPicker` renders `snapshot.add_picker`: search field (`AddPickerSearch`), rows with add/remove (`ToggleAddPickerPiece`), a note field (`AddNote`), Done (`CloseAddPicker`).
- [ ] `ShareSetDialog`: plain, with notes, include drawings → `ShareSet`.
- [ ] Commit `feat(web): sets`.

### Task 6: Notes and drawings in the viewer

**Files:** Create `apps/notae-web/src/lib/drawing.ts` (`DrawSession`, `routeTouch`, `touches`, colours as `Drawing.kt`), `src/ui/DrawLayer.svelte`, `src/ui/DrawToolbar.svelte`. Modify `Viewer.svelte`, `PageCanvas.svelte`. Tests: `drawing.test.ts`, `Viewer.svelte.test.ts`.

- [ ] `drawing.ts`: a pure port of `DrawSession` (begin/extend/end/cancel/addText/deleteText/clearPage/undo/redo/changed) and `routeTouch`; unit tests from `Drawing.kt`'s behaviour.
- [ ] Viewer: Notes button when the row has a score note or set note (`viewer_notes`) opening a panel; in a set, Draw (`viewer_draw`) opens the toolbar; an SVG layer per page draws `viewer.overlay` (hidden with `drawings_hide`) and takes pointer input in drawing mode; Done, moving on and closing send `SaveOverlay` when changed; a pen's first stroke sends `StylusSeen` once; `content_changed` shows `viewer_content_changed`.
- [ ] Commit `feat(web): notes and drawings in the viewer`.

### Task 7: Settings, export, import and sharing

**Files:** Create `src/ui/Settings.svelte`, `src/ui/ImportConfirmation.svelte`, `src/lib/storage.ts`. Modify `App.svelte` (effects `WriteExport`, `PickImportFile`, `ShareSet`; screens `Settings`), web strings. Tests: `Settings.test.ts`, `storage.test.ts`, e2e `sets.spec.ts`, `settings.spec.ts`.

- [ ] Settings (`Screen::Settings`): Back (`CloseSettings`); cards Library (name, "Library" opens the sheet), Open scores in (`SetOpenScoresIn`), Sets and favourites (Export `ExportSets` with `settings.export`; Import `ImportRequested` with `settings.import_status`), Storage (use and quota from `navigator.storage.estimate()`, whether it is kept, "Keep on this device" → `persist()`, the install hint on iOS Safari), Maintenance (indexed, no text, last scan, Scan library), About (privacy `OpenPrivacyPolicy`, licenses link).
- [ ] Effects: `WriteExport` → `<a download>` then `fileWritten(null)` (error → `fileWritten(message)`); `PickImportFile` → a file input (`.json,.notae-set,application/json`) → `importFileRead(text)` or `importFileFailed`; `ShareSet` per the ruling.
- [ ] `ImportConfirmation` renders `snapshot.import_confirmation` (sets, replaced, shared set review: matched, unmatched, exists → Replace/Keep both; Import; Cancel).
- [ ] `persist()` after a library import (Worker posts the import's end) and from Settings.
- [ ] e2e: make a set, add two scores and a note, favourite one, open one (Recent), export; in a fresh context import the file and see the set and favourite; share falls back to a download in Chromium headless.
- [ ] Commit `feat(web): settings, export, import and sharing`.

### Task 8: Setup install hint, docs, gates

- [ ] Setup shows the install hint on iOS Safari outside standalone (web string `web_install_hint`).
- [ ] Spec: Measurements gets the scan-in-parts result; the Phase 4 line says what was built. README/PRIVACY need nothing new (data already "stays in the browser").
- [ ] `scripts/check.sh full` (ANDROID_HOME=~/Android/Sdk). Commit `docs(web): phase 4 results`.
