# Tablet and web redesign (v0.23.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Bring the v0.22.0 phone redesign to tablets (panes, rail, preview on tap, settings list and detail, tour) and to the web (desktop look, no stutter, Android's motion), and make drawing marks belong to the score (#157–#166).

**Architecture:** Two small core changes come first (Track C): a tour pref, then score-level drawings stored by content key and synced as `Drawing` records keyed `score:<key>`. Then two independent tracks run in parallel: Track A in Compose (`apps/notae-android/app/src/main/kotlin/com/c2yz/notae`, below `…/notae`), Track B in Svelte/TS (`apps/notae-web/src`). Pane and page state that the core does not need stays local to each app, as the phone's settings pages do.

**Tech Stack:** Rust 1.98.1, UniFFI, Kotlin, Jetpack Compose, Navigation 3, Robolectric + Roborazzi; Svelte 5, TypeScript, Vite, Vitest (browser), Playwright; the core as WASM in a Worker.

**Spec:** `docs/superpowers/specs/2026-12-15-tablet-and-web-redesign-design.md`

## Global Constraints

- Branch from `feat/phone-redesign` once v0.22.0 is merged to `main` (rebase onto `main` then). No new dependencies; Svelte's `svelte/transition`, `svelte/animate` and the View Transitions API are not dependencies. No `unwrap`/`expect` in production code; `unsafe` forbidden.
- Tablet = `WidthClass.MEDIUM` and `EXPANDED`; two panes from **960 dp** wide with `HeightClass.REGULAR`; panes split **38/62**; details below 960 dp are a bottom sheet at most **640 dp** wide; compact dialogs **440 dp**, bottom-anchored. Phone (`COMPACT`) unchanged except the tour.
- Motion: Short **120 ms** standard `cubic-bezier(.4,0,.2,1)`, Medium **220 ms** emphasized `cubic-bezier(.2,0,0,1)`, Long **300 ms** emphasized; screen fades **90 ms** out, **220 ms** in, **24 px** shift. Only `transform` and `opacity` animate. Web honours `prefers-reduced-motion: reduce` as the spec's table says.
- Strings in `res/values/strings.xml` and `res/values-pl/strings.xml` (Track A and C only); web-only strings in `apps/notae-web/strings/values*/strings.xml` (Track B only). Never rename or remove a key the web reads.
- Track B never edits `src/lib/core/types.ts`; Track C owns it.
- Gates: `scripts/check.sh fast` at the end of each task; `ANDROID_HOME=~/Android/Sdk scripts/check.sh full` before merge. One Gradle build at a time on the machine; while Track A builds, Track B runs its pnpm gates directly (`pnpm -C apps/notae-web lint && … typecheck && … test && … e2e --project chromium`).
- Roborazzi: re-record only the screens a task changes on purpose, in a separate `test(ui): …` commit.
- Conventional Commits, `Refs #<n>` / `Fixes #<n>`, no attribution trailers.

## Tracks and order

```
C1 ─▶ C2 ─┬─▶ A1 ─▶ A2 ─▶ A3 ─▶ A4 ─▶ A5 ─▶ A6 ─▶ A7 ─┐
          └─▶ B1 ─▶ B2 ─▶ B3 ─▶ B4 ─▶ B5 ─▶ B6 ─▶ B7 ─▶ B8 ─┴─▶ V
```

- **Track C (core) first, sequentially:** C1 then C2, merged into the release branch before A and B start. Both tracks consume them (A6/B6 the tour, A7/B8 the drawings).
- **Track A (Android) and Track B (web) in parallel**, each in its own worktree from the branch after C2. They share no files: A touches `apps/notae-android/**`, B touches `apps/notae-web/**` except `src/lib/core/types.ts`.
- **Inside a track the tasks run in order**: A1–A5 share `LibraryScreen.kt` and `nav/NotaeNavDisplay.kt`; B3–B7 share `App.svelte` and `look.css`. B1 must finish before B2 (measure before changing).
- **V** runs after both tracks are merged.

## Review Focus

1. A v0.22.0 device in the same sync chain receives `score:<key>` drawing records: it ignores them without an error and without a stray file, and a v0.23.0 device still reads `<set>/<item>` keys (C2 test `mixed_chain_score_key_is_not_a_set_item`).
2. Rotating a tablet or resizing the window with the details pane open or while selecting: the chosen score and the selection survive; the pane turns into the width-limited sheet below 960 dp and back (A2 and A3 tests).
3. The first tap on a tablet shows the pane without waiting for a double-tap timeout, and a second tap within it opens the score once, not twice (A2 test).
4. `prefers-reduced-motion: reduce` on the web: every row of the motion table degrades as listed and no state is lost (B3 test).
5. A large library on the web (1,000 scores): filtering, opening details and opening settings stay free of long tasks over 200 ms under Chrome (B2 e2e guard).

---

### Task C1: Core — the tour pref

**Files:**
- Modify: `crates/notae-app-core/src/ui_prefs.rs`, `src/api/action.rs`, `src/api/snapshot.rs`, `src/api.rs`; `apps/notae-web/src/lib/core/types.ts`; `apps/notae-android/app/src/main/res/values/strings.xml`, `values-pl/strings.xml` (the four tour cards' titles and bodies, Skip, Show the tour; the web reads them)
- Test: `crates/notae-app-core/tests/ui_prefs.rs`, `tests/api.rs`, `tests/json.rs`

**Interfaces:**
- Produces: `UiPrefs.tour_shown: bool` (key `tour_shown`, default false); `snapshot.show_tour: bool` (library open and not shown); `Action::TourFinished`; `Action::ShowTour`. Strings `tour_library_title/body`, `tour_select_title/body`, `tour_sets_title/body`, `tour_reading_title/body`, `tour_skip`, `settings_show_tour`.

- [ ] **Step 1: Write failing tests**: `tour_shows_once_after_library_opens` (no library → false; library open → true; `TourFinished` → false, persisted); `show_tour_brings_it_back`; prefs round trip `tour_shown=true`, a prefs file without the key → false; `json.rs` serialises `show_tour`.
- [ ] **Step 2:** `cargo test -p notae-app-core` — the new tests fail.
- [ ] **Step 3: Implement**; add the web types (`show_tour`, the two actions) and the strings (English and Polish).
- [ ] **Step 4:** tests pass; `scripts/check.sh fast` passes.
- [ ] **Step 5: Commit** `feat(core): a once-shown first-run tour` with `Refs #164`.

### Task C2: Core — drawings belong to the score

**Files:**
- Modify: `crates/notae-app-core/src/overlays.rs` (score store), `src/api/action.rs`, `src/api/snapshot.rs` (`Viewer`, `has_drawings`), `src/api.rs`, `src/ui.rs` (`viewer_overlay`, rescan re-link), `src/sync/records.rs`, `src/backup.rs` (schema 4), `src/share.rs`; `apps/notae-web/src/lib/core/types.ts`; `GLOSSARY.md` ("Drawing"); `docs/adr/0003-in-app-viewer-and-overlays.md` (amendment: marks on the score, set-only as the exception)
- Test: `crates/notae-app-core/tests/overlays.rs`, `tests/sync_records.rs`, `tests/sync_two_devices.rs`, `tests/backup.rs`, `tests/share.rs`, `tests/api.rs`

**Interfaces:**
- Produces:
  - `OverlayStore::get_score(&self, key: &str) -> Option<Overlay>`, `put_score(&self, key: &str, path: &str, overlay: &Overlay) -> io::Result<()>`, `remove_score(&self, key: &str)`, `all_scores(&self) -> Vec<ScoreOverlay>`, `relink_score(&self, old_key: &str, new_key: &str)`; files `score-overlays/<content key>.json`.
  - `pub struct ScoreOverlay { pub key: String, pub path: String, pub overlay: Overlay }` (serde; also the export file's entry).
  - `Action::SaveScoreOverlay { note_key: String, overlay: Overlay }` (empty deletes, logs a tombstone).
  - `Viewer.overlay` = the item's own marks, else the score's (also outside sets); `Viewer.overlay_set_only: bool`.
  - Sync: `Kind::Drawing`, key `score:<content key>`; export schema 4 with `score_overlays`.

- [ ] **Step 1: Write failing tests**
  - `overlays.rs`: `score_overlay_round_trip`, `empty_score_overlay_deletes_file`, `unsafe_key_is_refused` (a key with `/` or `..`).
  - `api.rs`: `viewer_from_library_shows_score_overlay`; `viewer_in_set_prefers_item_overlay` (`overlay_set_only` true); `viewer_in_set_without_item_overlay_shows_score_overlay` (false); `removing_set_item_keeps_score_overlay`; `rescan_moves_score_overlay_to_new_key` (same path, new content → shown with `content_changed` true); `set_card_has_drawings_counts_score_marks`.
  - `sync_records.rs`: `score_drawing_pushes_with_score_key`, `pulled_score_drawing_applies`, `score_drawing_tombstone_removes`, `drawings_switch_off_skips_score_drawings`, `mixed_chain_score_key_is_not_a_set_item` (a `score:<key>` record never writes under `overlays/`, and `s1/i1` still applies as an item).
  - `sync_two_devices.rs`: `score_marks_follow_the_score_to_another_device`.
  - `backup.rs`: `backup_v4_round_trip_score_overlays`, `backup_v3_imports_without_score_overlays`, `import_keeps_newer_score_overlay`.
  - `share.rs`: `shared_set_carries_shown_marks_per_item` (item without own marks carries the score's).
- [ ] **Step 2:** `cargo test -p notae-app-core` — they fail.
- [ ] **Step 3: Implement.** Re-link by path follows `score_notes.rs`. Add `SaveScoreOverlay` and `overlay_set_only` to the web types. Update the glossary and the ADR 0003 amendment.
- [ ] **Step 4:** tests pass; `scripts/check.sh fast` passes.
- [ ] **Step 5: Commit** `feat(core): drawings belong to the score, set-only as a choice` with `Refs #161`.

---

### Task A1: Tablet library chrome — side menu, rail, title, filters (Track A)

**Files:**
- Modify: `ui/library/LibraryScreen.kt` (side panel ⇄ rail, columns), `ui/components/SidebarItem.kt` (counts), `ui/library/ScoreItems.kt` (column counts), `ui/library/PhoneChrome.kt` (share `LargeTitle` and `FilterRow` with the tablet), `res/values*/strings.xml`
- Test: `app/src/test/kotlin/com/c2yz/notae/ui/library/TabletLayoutTest.kt` (new), `LibraryScreenTest.kt`

**Interfaces:**
- Produces: `internal fun sidebarShown(collapsedPref: Boolean, paneOpen: Boolean, selecting: Boolean): Boolean` (the menu shows only when none is true) and `internal fun gridColumns(chrome: Chrome, paneOpen: Boolean, selecting: Boolean, portrait: Boolean): Int` (landscape 5, selecting 6, beside the pane 2, portrait 4), both in `LibraryScreen.kt`, used by A2–A3.

- [ ] **Step 1: Write failing tests**
  - `gridColumns` and `sidebarShown` table tests for the cases above.
  - `TabletLayoutTest.landscape_shows_side_menu_with_counts_and_settings` (1280×800 dp: All scores 223, Recent, Favorites, Sets, Settings) and `portrait_shows_rail` (800×1280).
  - `large_title_takes_about_15_percent` (title area height within 12–18 % of 800 dp) and `filter_row_under_title_on_tablet`.
  - `fold_moves_layers_not_columns`: during the fold the grid's column count changes once (sampled every frame with the test clock), and the rail/panel offset animates over 220 ms.
- [ ] **Step 2:** `cd apps/notae-android && ./gradlew testDebugUnitTest --tests '*TabletLayoutTest*' --tests '*LibraryScreenTest*'` — fail.
- [ ] **Step 3: Implement**; the fold uses `NotaeMotion.medium()` on a `graphicsLayer` translation, labels fade with `short()`, tiles glide with `Modifier.animateItem()`.
- [ ] **Step 4:** tests pass; `./gradlew verifyRoborazziDebug` shows only the tablet library changes; re-record them.
- [ ] **Step 5: Commit** `feat(android): tablet library with the phone's title and filters, side menu folding to a rail` with `Fixes #159 #165`.

### Task A2: List and detail 38/62, preview on tap (Track A)

**Files:**
- Modify: `nav/NotaeNavDisplay.kt` (`TWO_PANE_MIN_WIDTH` 960 dp, `ListDetailScene` 38/62, `detailsAsSheet` below it on a tablet), `nav/BackStack.kt`, `ui/details/DetailsScreen.kt` (pane layout: paged first page and info beside it), `ui/details/DetailsSheet.kt` (width cap 640 dp, centred), `ui/library/LibraryScreen.kt` / `ScoreItems.kt` (tap = `SelectScore` on a tablet, double tap = `OpenPdf`)
- Test: `nav/BackStackTest.kt`, `nav/ListDetailTest.kt` (new), `details/DetailsScreenTest.kt`, `details/DetailsSheetTest.kt`

**Interfaces:**
- Consumes: A1 `sidebarShown`, `gridColumns`.
- Produces: `fun detailsAsSheet(widthClass: WidthClass, widthDp: Int, height: HeightClass): Boolean` in `nav/BackStack.kt` (compact, or tablet under 960 dp, or a short window).

- [ ] **Step 1: Write failing tests**
  - `detailsAsSheet` table: 360 → true, 800 → true, 959 → true, 960 (regular height) → false, 1280×400 → true.
  - `ListDetailTest.pane_splits_38_62` (1280 dp: list 486 ± 1 dp), `library_full_width_without_selection` (no placeholder node), `menu_folds_while_pane_open_and_returns`.
  - `DetailsScreenTest.pane_pages_through_first_pages` ("Page 1 of 2", next shows page 2) and `pane_shows_info_beside_cover` (title node to the end of the cover at 1280 dp).
  - `tablet_tap_selects_without_waiting` (after one tap and 0 ms, `SelectScore` dispatched), `double_tap_opens_once` (exactly one `OpenPdf`), `phone_tap_still_opens`.
  - `DetailsSheetTest.portrait_tablet_sheet_is_capped_and_centred` (800 dp: width ≤ 640 dp).
  - `rotation_keeps_selection` (1280×800 → 800×1280 → back: same `selectionId`, pane ↔ sheet).
- [ ] **Step 2:** run them — fail.
- [ ] **Step 3: Implement**; the pane keeps sliding in with `NotaeMotion.medium()` and the list takes its new width once (no animated width).
- [ ] **Step 4:** tests pass; Roborazzi for the tablet details at 1280×800 and 800×1280.
- [ ] **Step 5: Commit** `feat(android): tablet list and detail at 38/62 with preview on tap` with `Fixes #160 #163`.

### Task A3: Selection on the tablet (Track A)

**Files:**
- Modify: `ui/library/Selection.kt` (bottom bar beside the rail, Details opens the pane), `ui/library/LibraryScreen.kt`
- Test: `ui/library/SelectionTest.kt`

- [ ] **Step 1: Write failing tests**: `tablet_long_press_selects_and_folds_menu` (six columns), `tablet_details_with_one_opens_pane` (`SelectScore`, selection mode ends), `selection_survives_rotation`, `back_leaves_selection_before_pane`.
- [ ] **Step 2–4:** fail, implement, pass; Roborazzi for T3.
- [ ] **Step 5: Commit** `feat(android): long-press selection on tablets` with `Refs #159`.

### Task A4: Sets side by side (Track A)

**Files:**
- Modify: `nav/NotaeNavDisplay.kt` (`Route.Set` as the detail beside `Library("sets")` from 960 dp), `ui/sets/SetsPane.kt` (extended New set button at the list pane's bottom end), `ui/library/ReorderList.kt` (press-and-drag rows and Start on the tablet, as the phone)
- Test: `sets/SetsScreenTest.kt`, `sets/ReorderTest.kt`, `nav/ListDetailTest.kt`

- [ ] **Step 1: Write failing tests**: `tablet_set_opens_beside_sets_list` (both nodes shown at 1280 dp, 38/62), `start_opens_first_piece` (`OpenPdf` of item 1), `tablet_set_reorders_by_long_press_drag` (`MoveSetItemTo`), `new_set_extended_button_in_list_pane`, `portrait_set_is_its_own_screen`.
- [ ] **Step 2–4:** fail, implement, pass; Roborazzi for T4.
- [ ] **Step 5: Commit** `feat(android): sets and a set side by side on tablets` with `Refs #159`.

### Task A5: Settings as list and detail, compact dialogs (Track A)

**Files:**
- Modify: `ui/settings/SettingsScreen.kt`, `ui/settings/SettingsPages.kt` (two panes on an expanded window, the chosen `SettingsPage` on the right, `LIBRARY` chosen first), `ui/components/NotaeDialog.kt` (440 dp bottom-anchored on a tablet for short questions)
- Test: `settings/SettingsScreenTest.kt`, `components/NotaeDialogTest.kt`

- [ ] **Step 1: Write failing tests**: `expanded_settings_shows_list_and_page` (six entries with value lines, Library page beside), `choosing_entry_swaps_right_pane` (no route pushed), `back_closes_settings_from_two_panes` (one Back leaves Settings), `medium_window_keeps_sub_screens`, `tablet_question_dialog_is_440_and_bottom_anchored` (Turn off sync), `phone_dialog_unchanged`.
- [ ] **Step 2–4:** fail, implement, pass; Roborazzi for T5 and T6 (light).
- [ ] **Step 5: Commit** `feat(android): settings as list and detail on tablets` with `Fixes #162`.

### Task A6: Welcome on the tablet and the tour everywhere (Track A)

**Files:**
- Create: `ui/setup/Tour.kt` (four cards, Skip, Back, Next)
- Modify: `ui/setup/WelcomeScreen.kt` (two columns on a tablet), `nav/NotaeNavDisplay.kt` (the tour over the library while `snapshot.showTour`), `ui/settings/SettingsPages.kt` (About: Show the tour)
- Test: `setup/TourTest.kt` (new), `setup/WelcomeScreenTest.kt`, `settings/SettingsScreenTest.kt`

**Interfaces:**
- Consumes: C1 (`snapshot.showTour`, `Action.TourFinished`, `Action.ShowTour`, the `tour_*` strings).
- Produces: `@Composable fun Tour(onFinish: () -> Unit, modifier: Modifier = Modifier)`.

- [ ] **Step 1: Write failing tests**: `tour_has_four_cards_in_order`, `skip_on_every_card_finishes` (`TourFinished`), `next_on_last_finishes`, `back_on_first_does_nothing`, `about_show_tour_dispatches`, `tablet_welcome_two_columns` (source cards and "Already use Notae?" side by side at 1280 dp), `phone_welcome_unchanged`; captures on phone (360×640) and tablet.
- [ ] **Step 2–4:** fail, implement, pass; Roborazzi for the tour (phone, tablet) and the tablet welcome.
- [ ] **Step 5: Commit** `feat(android): first-run tour and a two-column tablet welcome` with `Fixes #164`.

### Task A7: Drawing on the score, "In this set only" (Track A)

**Files:**
- Modify: `ui/viewer/Drawing.kt` (session saves to score or item; the switch), `ui/viewer/ViewerScreen.kt` (Draw without a set; save via `SaveScoreOverlay` or `SaveOverlay`), `res/values*/strings.xml`
- Test: `viewer/DrawingTest.kt`, `viewer/DrawSessionTest.kt`, `viewer/ViewerScreenTest.kt`

**Interfaces:**
- Consumes: C2 (`Action.SaveScoreOverlay`, `viewer.overlaySetOnly`).

- [ ] **Step 1: Write failing tests**: `draw_available_outside_sets`, `save_outside_set_dispatches_save_score_overlay`, `in_set_saves_to_score_by_default`, `set_only_switch_on_copies_marks_to_item` (`SaveOverlay` with the current marks), `set_only_switch_off_confirms_then_clears_item` (`SaveOverlay` empty after Confirm; nothing on Cancel), `switch_hidden_outside_sets`, `line_by_line_still_has_no_draw`.
- [ ] **Step 2–4:** fail, implement, pass; Roborazzi for the drawing toolbar (`matrix-viewer-set-drawing-*`).
- [ ] **Step 5: Commit** `feat(android): marks on the score, with In this set only` with `Fixes #161`.

---

### Task B1: Profile the web app before changing it (Track B)

**Files:** none changed; results go to a comment on #166.

- [ ] **Step 1:** `pnpm -C apps/notae-web wasm && pnpm -C apps/notae-web dev`; load the golden library (`src/lib/core/golden-library.json`'s 223 scores, or a link library) in Chrome at 1440×900.
- [ ] **Step 2:** For each action — cold start to library, filter by section, change sort, open details, open a score, page turn, open settings, scroll the grid top to bottom, toggle sidebar — record a performance trace (Chrome DevTools, CPU 4× slowdown) and list: long tasks over 50 ms (duration, top frames), style recalc and layout counts, image decode time.
- [ ] **Step 3:** Measure the snapshot: bytes of `core.snapshot_json()`, `JSON.parse` time in the worker, `postMessage` clone and Svelte update time on the main thread, for 223 and 1,000 scores (duplicate rows in a test library), and how many snapshots one action posts.
- [ ] **Step 4:** Repeat Steps 2–3 on `pnpm build && pnpm preview` (dev-mode Svelte inflates numbers); if a mid-range Android phone is at hand, one trace there.
- [ ] **Step 5:** Post the table and the top causes, ranked, as a comment on #166. No commit.

### Task B2: Remove the measured stutter (Track B)

**Files:**
- Modify: only what B1's causes point to, among `src/worker/worker.ts` (post fewer snapshots, skip unchanged ones), `src/lib/core/client.ts`, `src/ui/Thumb.svelte` (decode off-screen with `img.decode()` or `ImageBitmap` from the worker, reserved size), `src/ui/Library.svelte` (`content-visibility: auto` and `contain-intrinsic-size` on tiles), `src/look.css`
- Test: `e2e/perf.spec.ts` (new), unit tests beside each change

- [ ] **Step 1: Write failing tests**: `e2e/perf.spec.ts` `no_long_task_over_200ms_on_filter_details_settings` (PerformanceObserver `longtask` on a 1,000-score library, Chromium); per cause a unit test, e.g. `worker_does_not_post_unchanged_snapshot`, `thumb_swaps_in_after_decode`.
- [ ] **Step 2:** run — they fail (or the guard fails on the current build).
- [ ] **Step 3: Implement** the fixes for B1's causes only.
- [ ] **Step 4:** tests pass; repeat B1's traces for the same actions; add the before/after table to #166.
- [ ] **Step 5: Commit** `perf(web): <the causes fixed>` with `Refs #166`.

### Task B3: Motion tokens and screen changes (Track B)

**Files:**
- Create: `src/lib/motion.ts`
- Modify: `src/look.css` (tokens, reduced-motion rules), `src/App.svelte` (screen changes), `docs/adr/0006-web-version.md` (amendment to item 4: the desktop look in every browser for now)
- Test: `src/lib/motion.test.ts` (new), `e2e/motion.spec.ts` (new)

**Interfaces:**
- Produces: CSS `--motion-short`, `--motion-medium`, `--motion-long`, `--motion-fade-out` (90ms), `--motion-fade-in` (220ms), `--motion-shift` (24px), `--ease-standard`, `--ease-emphasized`; in `motion.ts`: `export const motion: { short: 120; medium: 220; long: 300; fadeOut: 90; fadeIn: 220; shift: 24 }`, `export function reducedMotion(): boolean`, `export function duration(ms: number): number` (0 or 120-ms fade when reduced, per the table), `export function screenChange(update: () => void, direction: 'forward' | 'back'): Promise<void>` (`document.startViewTransition` when present, else a CSS class fallback).

- [ ] **Step 1: Write failing tests**: `motion.test.ts` `tokens_match_android` (120/220/300/90/220/24), `duration_is_zero_when_reduced` (matchMedia mocked), `screen_change_without_view_transitions_still_updates`; `e2e/motion.spec.ts` `library_to_settings_uses_shared_axis` (a `::view-transition` in Chromium) and `reduced_motion_fades_only` (`page.emulateMedia({ reducedMotion: 'reduce' })`).
- [ ] **Step 2–4:** fail, implement, pass.
- [ ] **Step 5: Commit** `feat(web): Android's motion tokens and shared-axis screen changes` with `Refs #166`.

### Task B4: Web shell — sidebar and rail, search, title, filters, layouts, details pane (Track B)

**Files:**
- Create: `src/ui/Sidebar.svelte` (sections with counts, sets under them, Settings; folds to the rail), `src/ui/FilterRow.svelte` (section, composer, sort, layout)
- Modify: `src/App.svelte` (top bar with the one search field, `/` focuses it), `src/ui/Library.svelte` (large title, Compact / Normal / Relaxed, `animate:flip` on tiles), `src/ui/Details.svelte` (pane on the right with paged first page; sheet in a narrow window), `src/ui/Search.svelte`, `src/look.css`, `strings/values*/strings.xml`
- Test: `src/ui/Library.test.ts`, `src/ui/Details.test.ts`, `src/ui/Sidebar.test.ts` (new), `src/ui/FilterRow.test.ts` (new), `e2e/browse.spec.ts`

**Interfaces:**
- Consumes: B3 (`motion`, `duration`), the v0.22 actions `SelectLibrarySection`, `SetScoreSort`, `SetLibraryView`.

- [ ] **Step 1: Write failing tests**: `sidebar_lists_sections_counts_sets_settings`, `sidebar_folds_to_rail_with_transform_only` (computed style animates `transform`, not `width`), `slash_focuses_search` (not while typing in a field), `filter_row_dispatches_section_and_sort`, `relaxed_draws_whole_pages` (tile aspect differs from Normal), `click_shows_details_pane_at_1440` and `details_is_sheet_at_800`, `escape_closes_pane_and_returns_focus`, `large_title_moves_into_bar_on_scroll`; e2e at 1440×900 and 1280×800.
- [ ] **Step 2–4:** fail, implement, pass.
- [ ] **Step 5: Commit** `feat(web): the redesigned library with sidebar, filters, layouts and details pane` with `Refs #157`.

### Task B5: Selection and sets on the web (Track B)

**Files:**
- Create: `src/ui/Selection.svelte` (count, All, bottom bar: Favorite, Add to set, Share, Details)
- Modify: `src/ui/Library.svelte`, `src/ui/RowItem.svelte` (long press, check circles), `src/ui/SetCards.svelte` (sort chip), `src/ui/SetView.svelte` (rows, press-and-drag reorder, Start, Sort set), `src/App.svelte` (`ShareScores` effect through `src/lib/share.ts`)
- Test: `src/ui/Selection.test.ts` (new), `src/ui/SetView.test.ts`, `e2e/sets.spec.ts`

**Interfaces:**
- Consumes: v0.22 actions `AddScoresToSet`, `ShareScores`, `SetSetsSort`, `SortSet`, `MoveSetItemTo`; effect `ShareScores`.

- [ ] **Step 1: Write failing tests**: `long_press_enters_selection` (pointer held 500 ms, mouse and touch), `escape_leaves_selection`, `add_to_set_sends_add_scores_to_set`, `share_sends_share_scores`, `details_only_with_one`, `bar_slides_up_with_medium_motion`, `sets_sort_chip_sends_set_sets_sort`, `set_rows_reorder_by_drag` (`MoveSetItemTo`), `set_menu_sort_by_number_sends_sort_set`, `start_opens_first_piece`.
- [ ] **Step 2–4:** fail, implement, pass.
- [ ] **Step 5: Commit** `feat(web): selection, set sorting and drag reorder` with `Refs #157`.

### Task B6: Settings list and detail, welcome, tour (Track B)

**Files:**
- Create: `src/ui/SettingsPages.svelte` (Library, Sync, Opening scores, Library view, General, About; "Stored in this browser" under Library status), `src/ui/Tour.svelte`
- Modify: `src/ui/Settings.svelte` (list on the left, page on the right; one column when narrow), `src/ui/SyncCard.svelte` (becomes the Sync page), `src/ui/Setup.svelte` (the welcome: three source cards, Join sync, Restore a backup), `src/App.svelte` (tour while `snapshot.show_tour`)
- Test: `src/ui/Settings.test.ts`, `src/ui/Setup.test.ts`, `src/ui/Tour.test.ts` (new), `e2e/settings.spec.ts`

**Interfaces:**
- Consumes: C1 (`show_tour`, `TourFinished`, `ShowTour`, `tour_*` strings).

- [ ] **Step 1: Write failing tests**: `settings_list_and_page_side_by_side_at_1280`, `library_page_shows_only_chosen_source`, `storage_line_shows_usage` (`navigator.storage.estimate` mocked), `opening_scores_segmented_sends_actions`, `welcome_three_sources_and_join_restore`, `tour_four_cards_skip_finishes`, `about_show_tour_sends`.
- [ ] **Step 2–4:** fail, implement, pass.
- [ ] **Step 5: Commit** `feat(web): settings in list and detail, the welcome and the tour` with `Refs #157 #164`.

### Task B7: Viewer — thumbnails and motion (Track B)

**Files:**
- Modify: `src/ui/Viewer.svelte` (page thumbnail strip, Fit / Two pages / Line by line in the bar, W2), `src/ui/PageCanvas.svelte`, `src/ui/Thumb.svelte`
- Test: `src/ui/Viewer.svelte.test.ts`, `e2e/viewer.spec.ts`

- [ ] **Step 1: Write failing tests**: `thumbnail_strip_lists_pages_and_jumps`, `current_page_marked_in_strip`, `two_pages_shows_pairs`, `page_turn_moves_with_transform` (no layout during the turn), `reduced_motion_turns_without_slide`.
- [ ] **Step 2–4:** fail, implement, pass.
- [ ] **Step 5: Commit** `feat(web): viewer with page thumbnails and smooth page turns` with `Fixes #157 #166`.

### Task B8: Drawing on the score on the web (Track B)

**Files:**
- Modify: `src/lib/drawing.ts`, `src/ui/DrawLayer.svelte`, `src/ui/Viewer.svelte` (Draw outside sets, the switch, the confirmation)
- Test: `src/lib/drawing.test.ts`, `src/ui/ViewerDrawing.svelte.test.ts`

**Interfaces:**
- Consumes: C2 (`SaveScoreOverlay`, `viewer.overlay_set_only`).

- [ ] **Step 1: Write failing tests**: the same cases as A7 (`draw_available_outside_sets`, `save_outside_set_sends_save_score_overlay`, `in_set_saves_to_score_by_default`, `set_only_on_copies_marks`, `set_only_off_confirms_then_clears`, `switch_hidden_outside_sets`).
- [ ] **Step 2–4:** fail, implement, pass.
- [ ] **Step 5: Commit** `feat(web): marks on the score, with In this set only` with `Refs #161`.

---

### Task V: Verification

- [ ] `ANDROID_HOME=~/Android/Sdk scripts/check.sh full` passes on the merged branch.
- [ ] `notae-ui-verify` on the tablet emulator **`notae-test-api35`** (never `notae-api35-tablet`): T1–T9 in landscape and portrait, light and dark, English and Polish, font scale 1.3 (set back to 1.0); the fold, the pane and the sheet in motion; rotation with the pane open and while selecting; drawing on a score from the library and from a set with the switch both ways. One pass of the tour on `notae-api35-phone`.
- [ ] The web in Chrome at **1440×900** and **1280×800** (production preview): W1–W3, light and dark, the motion table row by row, again with reduced motion emulated, keyboard only (Tab, `/`, Escape); B1's traces once more, numbers added to #166; sync of a score mark between the web and the tablet.
- [ ] Fix every finding (each as a commit), rerun the gates, and note in the release notes what was and was not checked.
