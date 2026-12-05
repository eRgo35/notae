# Viewer notation switch Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The viewer's View menu offers Chant / Modern for chant PDFs that hold both notations, and shows only the chosen part's pages. The choice is remembered.

**Architecture:** An optional `Indeks.csv` column becomes `modern_from_page` in `library.json`. The scan stores it per PDF content hash in the index. The core exposes it on `Viewer`, next to a new `viewer_notation` pref. The Kotlin viewer wraps the opened `PageSource` in a page range, so `PageArea` and the drawings work as they do today.

**Tech Stack:** Rust 1.98.1 (serde, rusqlite, csv, UniFFI), Kotlin/Compose, Robolectric and Roborazzi tests.

**Spec:** `docs/superpowers/specs/2026-12-05-notation-toggle-design.md`

## Global Constraints

- CSV column name, exactly: `Zapis współczesny od strony`. The value is a 1-based page number. An empty cell means one notation.
- JSON field: `modern_from_page`, optional `u32`, **omitted when absent** (`skip_serializing_if = "Option::is_none"`), so existing entries' digests do not change. `SIDECAR_VERSION` stays `1`.
- A split is valid only when `2 <= modern_from_page <= pageCount`. Otherwise there is no Notation group and all pages show.
- Pref key `viewer_notation`, values `chant` / `modern`, default `chant`.
- Strings: EN "Notation", "Chant", "Modern". PL "Zapis", "Chorałowy", "Współczesny".
- No new dependencies. No `unwrap`/`expect` in production code. No `unsafe`.
- Gates: `scripts/check.sh fast` after each task, plus `./gradlew testDebugUnitTest verifyRoborazziDebug` (from `apps/notae-android`) for Kotlin tasks. Re-record Roborazzi only for shots that are meant to change.
- Commits: Conventional Commits, body `Refs #<issue>` (the issue is created at execution start), no attribution trailer.

## Review Focus

1. **A set piece with drawings, switched to Modern:** drawings must show on the PDF page they were made on, never shifted onto the other part. Covered in Task 4 (`PageRangeTest.mapsShownIndexToPdfIndex`) and Task 5 (`ViewerScreenTest.drawingsFollowPdfPageInModernPart`).
2. **A split value past the end** (the CSV says 4, the PDF has 3 pages, or the PDF was rebuilt shorter): all pages, no group, no crash. Covered in Task 4 (`PageRangeTest.invalidSplitShowsAllPages`).
3. **Previous piece in a set opened at its end, with Modern chosen:** it lands on the modern part's last page. Covered in Task 5 (`ViewerScreenTest.previousPieceOpensAtLastPageOfPart`).
4. **A PDF replaced with a new version without a split:** the old split must not stick. Covered in Task 2 (keyed by sha256) and Task 3 (`sidecar_without_split_clears_it`).
5. **A prefs file from 0.15.0 (no `viewer_notation` line) or a junk value:** falls back to `chant`. Covered in Task 3 (`viewer_notation_round_trip_and_fallback`).

---

### Task 1: Sidecar column and field

**Files:**
- Modify: `crates/notae-domain/src/sidecar.rs` (`SidecarEntry`)
- Modify: `apps/notae-sidecar/src/index_csv.rs` (`CsvRow`, `read_index`)
- Modify: `apps/notae-sidecar/src/build.rs` (`entry`)
- Test: `crates/notae-domain/src/sidecar.rs` (unit tests), `apps/notae-sidecar/tests/sidecar.rs` and its CSV fixture under `apps/notae-sidecar/tests/fixtures`

**Interfaces:**
- Produces: `SidecarEntry.modern_from_page: Option<u32>` (`#[serde(default, skip_serializing_if = "Option::is_none")]`), `CsvRow.modern_from_page: Option<u32>`.

- [ ] **Step 1: Write failing tests**
  - `sidecar.rs` unit tests: `entry_without_split_omits_field` (serialise an entry with `None` and assert the JSON has no `modern_from_page` key), and `entry_with_split_round_trips` (`Some(3)` survives a JSON round trip).
  - `apps/notae-sidecar/tests/sidecar.rs`: `csv_split_column_reaches_entry`. The fixture CSV gets the column with `3` for one row and empty for the others. Assert that entry's `modern_from_page == Some(3)` and the others are `None`. Add `csv_bad_split_is_an_error`: the value `abc` makes `read_index` return `Err`, and its message names the file, as a bad `ID` does.
- [ ] **Step 2: Run them and see them fail:** `cargo test -p notae-domain sidecar && cargo test -p notae-sidecar`
- [ ] **Step 3: Implement.** Add the field to `SidecarEntry`. Read the column in `read_index` as `ID` is read (trimmed, empty → `None`, not a `u32` → `ToolError`). Copy it in `entry`.
- [ ] **Step 4: Run the tests and `scripts/check.sh fast`, all passing.**
- [ ] **Step 5: Commit** `feat(sidecar): carry the page where the modern notation starts`

### Task 2: Index storage

**Files:**
- Create: `crates/notae-index/migrations/0004_notation_split.sql`
- Modify: `crates/notae-index/src/schema.rs` (`MIGRATIONS` gets version 4, name `notation_split`), `crates/notae-index/src/store.rs`
- Test: `crates/notae-index/tests/store_and_search.rs`

**Interfaces:**
- Produces on `IndexStore`:
  - `pub fn set_modern_from_page(&self, sha256: &Sha256Digest, page: Option<u32>) -> Result<(), IndexError>` (`None` deletes the row)
  - `pub fn modern_from_page(&self, sha256: &Sha256Digest) -> Result<Option<u32>, IndexError>`
- SQL: `CREATE TABLE notation_split (sha256 TEXT PRIMARY KEY, modern_from_page INTEGER NOT NULL) STRICT;`. Keyed by content hash, so a changed PDF has no split until its new sidecar entry gives one.

- [ ] **Step 1: Failing test** `notation_split_set_get_clear`: set `Some(3)`, get → `Some(3)`; set `None`, get → `None`. An unknown hash → `None`. Also extend the existing migration test (if there is one) to expect `SCHEMA_VERSION == 4`.
- [ ] **Step 2: Run** `cargo test -p notae-index`. It fails.
- [ ] **Step 3: Implement** the migration and the two methods (`INSERT … ON CONFLICT DO UPDATE` as in `set_sidecar_digest`).
- [ ] **Step 4: Run the tests and `scripts/check.sh fast`, all passing.**
- [ ] **Step 5: Commit** `feat(index): store where a PDF's modern notation starts`

### Task 3: Core: apply, pref, action, snapshot

**Files:**
- Modify: `crates/notae-app-core/src/operations/rescan.rs` (`apply_sidecar_entry`)
- Modify: `crates/notae-app-core/src/ui_prefs.rs` (new `ViewerNotation`, field `viewer_notation`, `from_text`/`to_text`)
- Modify: `crates/notae-app-core/src/api/action.rs`, `crates/notae-app-core/src/api.rs` (`Action::SetViewerNotation`)
- Modify: `crates/notae-app-core/src/ui.rs` (`set_viewer_notation`, the viewer state holds the split)
- Modify: `crates/notae-app-core/src/api/snapshot.rs` (`LayoutPrefs.viewer_notation`, `Viewer.modern_from_page`)
- Test: `crates/notae-app-core/tests/ui_prefs.rs`, `crates/notae-app-core/tests/api.rs` (or the file whose helpers already scan a library with a sidecar; see `text_layer_rescan.rs` / `thumbnails.rs`)

**Interfaces:**
- Consumes: Task 1 `SidecarEntry.modern_from_page`, Task 2 `IndexStore::{set_modern_from_page, modern_from_page}`.
- Produces (UniFFI, so Kotlin sees `ViewerNotation.CHANT/MODERN`, `layout.viewerNotation`, `viewer.modernFromPage: UInt?`, `Action.SetViewerNotation(notation)`):
  - `#[derive(Debug, Clone, Copy, Default, PartialEq, Eq, uniffi::Enum)] pub enum ViewerNotation { #[default] Chant, Modern }` with `key`/`from_key` as `ViewerPages` has
  - `Action::SetViewerNotation { notation: ViewerNotation }`
  - `LayoutPrefs.viewer_notation: ViewerNotation`
  - `Viewer.modern_from_page: Option<u32>`: the raw stored value. Validation against the page count happens in Kotlin, where the page count is known.
- `apply_sidecar_entry` calls `local.set_modern_from_page(&fingerprint.sha256(), entry.modern_from_page)` whenever it applies an entry.
- The value reaches `Viewer`: when the viewer opens a piece (open, Previous, Next), read `modern_from_page` for the piece's content key from the index, and keep it in the viewer state that `snapshot.rs` reads. Follow how the viewer's overlay is loaded.

- [ ] **Step 1: Failing tests**
  - `ui_prefs.rs`: `viewer_notation_round_trip_and_fallback`. `modern` survives `to_text`/`from_text`. A text without the line, and `viewer_notation=junk`, both give `Chant`.
  - Core: `sidecar_split_reaches_viewer`. Scan a library whose sidecar entry has `modern_from_page: 3`, open that score, and assert `snapshot.viewer.modern_from_page == Some(3)`. Then `sidecar_without_split_clears_it`: rescan with the field gone (a new digest because other content changed, e.g. the title), and the viewer gets `None`.
  - `set_viewer_notation_persists`: dispatch `SetViewerNotation { notation: Modern }`, and `snapshot.layout.viewer_notation == Modern`, also after reloading the prefs.
- [ ] **Step 2: Run** `cargo test -p notae-app-core`. The new tests fail.
- [ ] **Step 3: Implement** as in Interfaces.
- [ ] **Step 4: Run the tests and `scripts/check.sh fast`, all passing.** Regenerate the UniFFI Kotlin bindings the way the Android build does, and confirm `./gradlew compileDebugKotlin` still builds. Add `viewerNotation` to any Kotlin `LayoutPrefs(...)` test fixture that constructs it.
- [ ] **Step 5: Commit** `feat(core): remember the viewer's notation and pass a piece's split to it`

### Task 4: Page range over a PageSource

**Files:**
- Modify: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/PageRenderer.kt`. Add next to `PageSource`.
- Test: `apps/notae-android/app/src/test/kotlin/com/c2yz/notae/platform/PageRangeTest.kt` (create; reuse `ui/viewer/FakePages.kt` for a fake source if it fits)

**Interfaces:**
- Produces:
  - `class PageRange(val source: PageSource, val first: Int, override val pageCount: Int) : PageSource`. It delegates with `index + first`. `close()` closes `source`.
  - `fun PageRange.pdfIndex(shown: Int): Int = first + shown`
  - `fun notationRange(source: PageSource, modernFromPage: Int?, notation: ViewerNotation): PageRange?`. It returns `null` when the split is invalid (`modernFromPage == null || modernFromPage < 2 || modernFromPage > source.pageCount`). Chant → `PageRange(source, 0, k - 1)`, Modern → `PageRange(source, k - 1, pageCount - (k - 1))`, with k = `modernFromPage`.

- [ ] **Step 1: Failing tests** in `PageRangeTest`, with a 6-page fake source:
  - `chantShowsPagesBeforeSplit`: k=3, Chant → `pageCount == 2`, `pdfIndex(1) == 1`.
  - `modernShowsPagesFromSplit`: k=3, Modern → `pageCount == 4`, `pdfIndex(0) == 2`. `pageAspect(0)` returns the source's page 2 aspect.
  - `mapsShownIndexToPdfIndex`: `render(1, w)` asks the source for page 3.
  - `invalidSplitShowsAllPages`: k = null, 1, 7 → `notationRange` returns `null`. k = 6 (last page) → Modern has 1 page.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*PageRangeTest*'`. It fails.
- [ ] **Step 3: Implement.**
- [ ] **Step 4: Run it, passing.**
- [ ] **Step 5: Commit** `feat(viewer): show a page range of a score`

### Task 5: View menu group and viewer wiring

**Files:**
- Modify: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/ui/viewer/ViewMenu.kt`, `.../ui/viewer/ViewerScreen.kt`
- Modify: `apps/notae-android/app/src/main/res/values/strings.xml`, `.../values-pl/strings.xml` (`viewer_view_notation`, `viewer_view_notation_chant`, `viewer_view_notation_modern`)
- Test: `apps/notae-android/app/src/test/kotlin/com/c2yz/notae/ui/viewer/ViewerScreenTest.kt`, plus a Roborazzi shot of the open View menu with the group (follow the existing View-menu shot, if any, in `LayoutMatrixScreenshotTest` or `ViewerScreenTest`)

**Interfaces:**
- Consumes: Task 3 `viewer.modernFromPage`, `layout.viewerNotation`, `Action.SetViewerNotation`. Task 4 `notationRange`, `PageRange.pdfIndex`.
- `ViewMenu` gets `notation: ViewerNotation?` (null = no group) and `onNotation: (ViewerNotation) -> Unit`. The group comes first, above Layout, and uses the existing `GroupTitle` and `Choice` rows. A pick closes the menu.
- `ViewerScreen`: `val range = source?.let { notationRange(it, viewer.modernFromPage?.toInt(), notation) }` and `val shown: PageSource? = range ?: source`. `shown` goes to `PageArea`, `rowsFor`, the page count text and `openAtEnd`. Every page index passed to `PageDrawings`, `session.clearPage` and the text requests goes through `range?.pdfIndex(i) ?: i`. Close only the underlying `source` (the existing `DisposableEffect`). When the notation changes: `page = 0` and reset the zoom (new `PageZoom()`, keyed on the notation as on `piece`).

- [ ] **Step 1: Failing tests** in `ViewerScreenTest` (with `FakePages` of 6 pages and `modernFromPage = 3u`):
  - `notationGroupOnlyWithValidSplit`: the View menu shows "Notation" for k=3, and not for `null` or k=7.
  - `modernShowsOnlyModernPages`: with `viewerNotation = MODERN`, the page text reads "Page 1 of 4".
  - `pickingNotationDispatchesAction`: tap "Modern", and `Action.SetViewerNotation(ViewerNotation.MODERN)` is dispatched.
  - `drawingsFollowPdfPageInModernPart`: an overlay with a stroke on PDF page index 2, with Modern shown. The stroke draws on shown page 0, and nothing draws when Chant is shown.
  - `previousPieceOpensAtLastPageOfPart`: in a set, turning back with `openAtEnd` and Modern lands on shown page 3 of 4.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*ViewerScreenTest*'`. They fail.
- [ ] **Step 3: Implement** the menu group, the strings and the wiring.
- [ ] **Step 4: Run** `./gradlew testDebugUnitTest verifyRoborazziDebug`. Record only the new menu shot, then `scripts/check.sh fast`. All passing.
- [ ] **Step 5: Commit** `feat(viewer): switch between chant and modern notation`

### Task 6: Docs and device check

**Files:**
- Modify: `CHANGELOG.md` (Unreleased: the notation switch), `GLOSSARY.md` if it defines viewer or sidecar terms (add "modern notation split")

- [ ] **Step 1:** Update the docs. Note the new optional sidecar field in whatever doc describes `library.json` (search `docs/` for `composer` next to `sha256`).
- [ ] **Step 2:** `scripts/check.sh full`.
- [ ] **Step 3:** `notae-ui-verify` on tablet and phone: a test library with a 604-like PDF and a sidecar entry `modern_from_page: 3`. Check the menu, both parts, the page count, and a set with drawings.
- [ ] **Step 4: Commit** `docs: describe the notation switch`
