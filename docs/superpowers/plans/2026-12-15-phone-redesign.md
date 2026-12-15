# Phone redesign (v0.22.0) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Make the Android app feel like a Samsung app on a phone, as in the approved mockups (#139–#156).

**Architecture:** New sorting, filtering, sharing and layout state goes into the Rust core (`crates/notae-app-core`) as `Action`s, UI prefs and snapshot fields, exposed to Kotlin through UniFFI. All drawing changes are Compose in `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/ui`. Settings sub-screens are Kotlin-local state inside the Settings screen. The web app only follows the core's type changes.

**Tech Stack:** Rust 1.98.1, UniFFI, Kotlin, Jetpack Compose, Robolectric + Roborazzi, Svelte/TS (types only).

**Spec:** `docs/superpowers/specs/2026-12-15-phone-redesign-design.md`

## Global Constraints

- No new dependencies. No `unwrap`/`expect` in production code; `unsafe` stays forbidden.
- Every new user-visible string in `res/values/strings.xml` and `res/values-pl/strings.xml`; never rename or remove a key the web app reads (`apps/notae-web/scripts/gen-strings.mjs`).
- Phone = compact window width (`windowWidthClass() == COMPACT`). Tablet and slim layouts must keep working; their Roborazzi baselines change only where a shared component changes on purpose.
- Margins on the phone: 12 dp from the screen edge for cards and grids, 12 dp gaps.
- Motion from `NotaeMotion` (`ui/theme/Motion.kt`); no crossfade between two copies of the same text.
- Recent keeps **20** scores. Layouts: **Compact** (list), **Normal** (grid, top half of the first page), **Relaxed** (grid, whole page).
- Opening scores: **Notae** / **Line by line** / **Other app** (Notae = `NOTAE` + native notation off; Line by line = `NOTAE` + native notation on; Other app = `SYSTEM_APP`).
- Gates: `scripts/check.sh fast` per task; `ANDROID_HOME=~/Android/Sdk scripts/check.sh full` before merge. Run one Gradle build at a time (the machine has frozen under parallel builds).
- Conventional Commits, `Refs #<n>` / `Fixes #<n>`, no attribution trailers.

## Review Focus

1. A library without number sections (no `library_layout`): the section chip is hidden and nothing crashes; a saved section index beyond the layout's sections acts as none (Task 1 test).
2. Selection mode across a section change, a search, or Back: Back leaves selection mode first, and changing section clears the selection (Task 4 test).
3. Title sort with Polish titles (Ł, Ś, Ż): order is case-insensitive and stable; unnumbered scores still appear (Task 1 test).
4. Large text (font scale 1.3) on the phone: the filter chip row scrolls horizontally, the segmented controls do not wrap letter by letter (Task 2 and Task 7 screenshot tests at 1.3).
5. Sharing scores from a link or ZIP library (files in app storage, not SAF): the share sheet receives readable URIs (Task 4 test of the Kotlin URI resolution for both library kinds).

---

### Task 1: Core — library sort, section filter, layouts, Recent 20

**Files:**
- Modify: `crates/notae-app-core/src/recent.rs` (`RECENT_LIMIT`), `src/ui_prefs.rs`, `src/api/action.rs`, `src/api/snapshot.rs`, `src/api.rs` (handlers), `src/ui/browse.rs`
- Modify: `apps/notae-web/src/lib/core/types.ts` and the web views that switch on `LibraryView` (draw `Relaxed` as the grid)
- Test: `crates/notae-app-core/tests/recent.rs`, `tests/browse.rs`, `tests/ui_prefs.rs`, `tests/json.rs`

**Interfaces:**
- Produces:
  - `RECENT_LIMIT = 20`.
  - `LibraryView { Grid, List, Relaxed }` (pref key `relaxed`); `Grid` is Normal.
  - `enum ScoreSort { Number, Title }` (default `Number`), `Action::SetScoreSort { sort: ScoreSort }`, `UiPrefs.score_sort`, `snapshot.layout.score_sort`.
  - `Action::SelectLibrarySection { index: Option<u32> }`, `UiPrefs.library_section: Option<u32>`, `snapshot.library_section: Option<u32>` (None when there is no layout or the index is out of range).
  - Prefs persist in the existing `ui_prefs` text format (new keys `score_sort=`, `library_section=`); they are device-local like `library_view`.

- [ ] **Step 1: Write failing tests**
  - `recent.rs`: opening 25 scores keeps the newest 20.
  - `browse.rs`: `section_filter_keeps_only_that_range` — with a layout of sections 1–100 "Pieśni" and 101–200 "Psalmy", `SelectLibrarySection{index:Some(1)}` on `all` shows only numbers 101–200; combined with `SelectSection{key:"composer:…"}` shows the intersection; `index:None` shows all.
  - `browse.rs`: `section_filter_out_of_range_is_none` — index 9 with two sections behaves as None and `snapshot.library_section` is None.
  - `browse.rs`: `title_sort_is_case_insensitive_and_keeps_unnumbered` — titles "żal", "Anima", "łza", "ala" (one unnumbered) sort as ala, Anima, łza, żal by Unicode-lowercase comparison, all four present.
  - `ui_prefs.rs`: round trip of `score_sort=title`, `library_section=1`, `library_view=relaxed`; unknown values fall back to defaults.
  - `json.rs`: the snapshot serialises the new fields.
- [ ] **Step 2:** `cargo test -p notae-app-core` — the new tests fail.
- [ ] **Step 3: Implement** the actions, prefs and filtering in `browse.rs` (filter rows by `from..=to` of the chosen section before grouping; Title sort ignores sections). Update the web types (`LibraryView` adds `'Relaxed'`, `ScoreSort`, the new actions and fields) and draw `Relaxed` like `Grid` in the web views.
- [ ] **Step 4:** `cargo test -p notae-app-core` passes; `scripts/check.sh fast` passes (it includes the web gates).
- [ ] **Step 5: Commit** `feat(core): library sort, section filter, relaxed layout and a 20-score Recent` with `Refs #140 #146 #147`.

### Task 2: Core — sets sort, sort a set, add many, share scores

**Files:**
- Modify: `crates/notae-app-core/src/sets.rs` (`sets_by_modified`), `src/api/action.rs`, `src/api/effect.rs`, `src/api/snapshot.rs`, `src/api.rs`, `src/ui_prefs.rs`; web `types.ts`
- Test: `crates/notae-app-core/tests/sets.rs`, `tests/ui_prefs.rs`, `tests/share.rs`

**Interfaces:**
- Produces:
  - `enum SetsSort { Edited, Name, Date }` (default `Edited`), `Action::SetSetsSort { sort: SetsSort }`, `UiPrefs.sets_sort`, `snapshot.layout.sets_sort`; `snapshot.set_cards` follows it (Name: case-insensitive; Date: the set's date, newest first, undated last, then name).
  - `Action::SortSet { set_id: String, by: ScoreSort }`: reorders the set's items once (Number: numbered ascending, then unnumbered by title; Title: case-insensitive; missing pieces keep their relative order at the end). Syncs like any reorder. Unknown set does nothing.
  - `Action::AddScoresToSet { set_id: String, note_keys: Vec<String> }`: appends each score not already in the set, in the given order.
  - `Action::ShareScores { note_keys: Vec<String> }` → `Effect::ShareScores { uri: String, relative_paths: Vec<String> }` (the library root handle and each score's PDF path, as `Effect::OpenPdf` gives them); unknown keys are skipped; none left → no effect.

- [ ] **Step 1: Write failing tests** in `sets.rs`: `sets_sort_by_name`, `sets_sort_by_date_undated_last`, `sort_set_by_number_puts_unnumbered_last`, `sort_set_by_title`, `add_scores_to_set_skips_members`; in `share.rs`: `share_scores_effect_lists_paths`, `share_scores_unknown_only_gives_nothing`; prefs round trip `sets_sort=name`.
- [ ] **Step 2:** `cargo test -p notae-app-core` — they fail.
- [ ] **Step 3: Implement**; add the web types (the web sends none of these yet).
- [ ] **Step 4:** tests pass; `scripts/check.sh fast` passes.
- [ ] **Step 5: Commit** `feat(core): sort sets and set items, add several scores, share scores` with `Refs #142 #145 #154`.

### Task 3: Phone library chrome — title motion, filter row, layouts, menu

**Files:**
- Modify: `ui/library/PhoneChrome.kt` (`CompactLibrary`, `LargeTitle`, `Toolbar`, `TitleCollapse`, `OverflowMenu`, `ComposerChip`), `ui/library/ScoreItems.kt` (grid/list, `Thumbnails`), `ui/library/LibraryScreen.kt`, `res/values*/strings.xml`
- Create: `ui/library/FilterRow.kt` (the chip row and its section and sort sheets)
- Test: `app/src/test/kotlin/com/c2yz/notae/ui/library/PhoneLayoutTest.kt`, `LibraryScreenTest.kt`, `ThumbnailsTest.kt`

**Interfaces:**
- Consumes: Task 1 (`SelectLibrarySection`, `SetScoreSort`, `LibraryView.RELAXED`, `snapshot.libraryLayout`, `snapshot.librarySection`, `snapshot.layout.scoreSort`).
- Produces: `@Composable fun FilterRow(snapshot: Snapshot, dispatch: (Action) -> Unit, modifier: Modifier)` used on the phone under the title for `all` and `composer:*`.

- [ ] **Step 1: Write failing tests**
  - `PhoneLayoutTest.title_moves_into_toolbar`: after scrolling past the collapse range there is exactly one node with the title text, positioned in the toolbar row; at the top it is in the large-title area (no second title node at any scroll offset).
  - `PhoneLayoutTest.filter_row_shows_section_composer_sort_layout`: chips for section (label = chosen section's name or "All sections"), composer, sort, and a layout button; with no `libraryLayout` the section chip is absent.
  - `LibraryScreenTest.choosing_a_section_dispatches_select_library_section` and `…sort_title_dispatches_set_score_sort`.
  - `ThumbnailsTest.normal_grid_crops_to_top_half` (Normal tile thumbnail height ≈ half the Relaxed one for the same width) and `relaxed_grid_shows_whole_page`.
  - `PhoneLayoutTest.menu_has_no_scan_or_view_items`.
  - A Roborazzi capture of the phone library at font scale 1.3 where the chip row scrolls instead of wrapping.
- [ ] **Step 2:** `cd apps/notae-android && ./gradlew testDebugUnitTest --tests '*PhoneLayoutTest*' --tests '*LibraryScreenTest*' --tests '*ThumbnailsTest*'` — they fail.
- [ ] **Step 3: Implement.** One title text node: offset and scale it with the collapse fraction from its large position to the toolbar position (keep `TitleCollapse`'s snap); remove the toolbar's separate fading title on the phone. The section sheet lists "All sections" plus `libraryLayout.sections` names; the sort sheet Number / Title; the layout button opens Compact / Normal / Relaxed. Title sort hides section headings. Remove Scan library and the grid/list item from the phone menu (keep the tablet's).
- [ ] **Step 4:** tests pass; `./gradlew verifyRoborazziDebug` shows only the intended phone library changes; re-record those (`recordRoborazziDebug --tests …`) in a separate `test(ui): …` commit.
- [ ] **Step 5: Commit** `feat(android): phone library filters, moving title and three layouts` with `Fixes #140 #141 #147 #148`.

### Task 4: Selection mode on long press

**Files:**
- Create: `ui/library/Selection.kt` (selection state, top bar, bottom action bar, multi add-to-set sheet)
- Modify: `ui/library/ScoreItems.kt` (long press via `combinedClickable`, check circles, no ⋮ on the phone), `ui/library/LibraryScreen.kt`, `ui/sets/SetsPane.kt` (long press on a set opens `SetActionsSheet`), `core/NotaeViewModel.kt` / `MainActivity.kt` (handle `Effect.ShareScores`), `platform/*` (resolve PDF URIs for SAF, link and ZIP libraries like `OpenPdf`)
- Test: `ui/library/SelectionTest.kt` (new), `platform` URI resolution test

**Interfaces:**
- Consumes: Task 2 (`AddScoresToSet`, `ShareScores`, `Effect.ShareScores`).
- Produces: `class SelectionState { val ids: Set<String>; fun toggle(id: String); fun clear() }` held in `LibraryScreen` with `rememberSaveable`.

- [ ] **Step 1: Write failing tests**
  - `long_press_enters_selection_and_shows_count` ("1 selected"), `tap_in_selection_toggles`, `select_all_selects_visible_scores`.
  - `back_leaves_selection_first`, `changing_section_clears_selection`.
  - `favorite_with_mixed_selection_favorites_the_rest` (dispatches `ToggleFavorite` only for those not yet favorite), `details_enabled_only_for_one`, `add_to_set_dispatches_add_scores_to_set`, `share_dispatches_share_scores`.
  - `phone_tiles_have_no_more_button`.
  - Share URI resolution returns a readable content URI for a SAF library and for an app-storage (link/ZIP) library.
- [ ] **Step 2:** run them — fail.
- [ ] **Step 3: Implement**; the bottom bar replaces the navigation bar while selecting; Details opens the Task 6 sheet (until Task 6 lands, `SelectScore`).
- [ ] **Step 4:** tests and Roborazzi as in Task 3.
- [ ] **Step 5: Commit** `feat(android): long press selects scores` with `Fixes #142`.

### Task 5: Sets, a set, sheets and scrollbars

**Files:**
- Modify: `ui/library/PhoneChrome.kt` (New set as a round 56 dp FAB at bottom end, 12 dp margins), `ui/sets/SetsPane.kt` (sort chip, grid margins), `ui/library/ReorderList.kt` (the phone's set view: rows always draggable by long press), `ui/sets/SetOverlays.kt` (set menu: Sort by number / title via `SortSet`, Edit set, Share), `ui/components/Scrollbar.kt` (inset, fade out ~1 s after scrolling), `ui/components/NotaeDialog.kt` / `ActionSheet.kt` / `LibraryScreen.kt` (the score sheet that appears without sliding)
- Test: `sets/SetsScreenTest.kt`, `sets/ReorderTest.kt`, `components/ScrollbarTest.kt`, `components/OverlayTest.kt`

**Interfaces:**
- Consumes: Task 2 (`SetSetsSort`, `SortSet`).

- [ ] **Step 1: Write failing tests**
  - `new_set_fab_sits_above_the_bar_inside_margins` (bounds: 12 dp from the end edge, above the navigation bar, not overlapping a card's edge).
  - `sets_sort_chip_dispatches_set_sets_sort`.
  - `phone_set_view_reorders_by_long_press_drag` (dispatches `MoveSetItemTo`), `phone_set_has_no_reorder_mode_button`, `set_menu_sort_by_number_dispatches_sort_set`.
  - `scrollbar_inside_content_padding` and `scrollbar_hides_after_idle` (alpha 0 after the idle delay with the test clock).
  - `score_sheet_slides_in_on_first_open` (at the first frame after opening, the sheet's offset is > 0; it reaches 0 after the motion).
- [ ] **Step 2:** fail. **Step 3:** implement (find the cause of the un-animated sheet first: systematic debugging). **Step 4:** pass, Roborazzi as before.
- [ ] **Step 5: Commit** `feat(android): set screens, sliding sheets and inset scrollbars` with `Fixes #143 #144 #145 #149 #153 #154`.

### Task 6: Score details as a sheet on the phone

**Files:**
- Create: `ui/details/DetailsSheet.kt`
- Modify: `nav/NotaeNavDisplay.kt` / `nav/BackStack.kt` (on a compact window, `snapshot.selection` draws the sheet over the library instead of the details route; tablets unchanged), `ui/details/DetailsScreen.kt` (share the info rows)
- Test: `details/DetailsSheetTest.kt` (new), `nav/BackStackTest.kt`

- [ ] **Step 1: Write failing tests**: `phone_selection_shows_sheet_not_screen`, `tablet_selection_still_shows_screen`, sheet shows cover, number and section, title, composer, tags, file and versions, and the score note; buttons dispatch `OpenPdf`, `ToggleFavorite`, `AddToSet`, `EditMetadata`; dismissing (drag or Back) dispatches `ClearSelection`.
- [ ] **Step 2–4:** fail, implement with `ModalSurface(bottomSheet = true)`, pass; Roborazzi for the phone details.
- [ ] **Step 5: Commit** `feat(android): score details as a sheet on the phone` with `Fixes #155`.

### Task 7: Settings and its sub-screens

**Files:**
- Modify: `ui/settings/SettingsScreen.kt` (main cards), `ui/settings/SyncCard.kt` (becomes the Sync sub-screen content)
- Create: `ui/settings/SettingsPages.kt` (Kotlin-local `enum class SettingsPage { MAIN, LIBRARY, LIBRARY_STATUS, SYNC, ABOUT }`, back handling), `ui/components/SegmentedControl.kt`, `ui/components/DropdownRow.kt`
- Test: `settings/SettingsScreenTest.kt`, `settings/SyncCardTest.kt`

**Interfaces:**
- Produces: `@Composable fun SegmentedControl(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier)` and `@Composable fun DropdownRow(label: String, value: String, options: List<String>, onSelect: (Int) -> Unit)` (also used by Task 8).

- [ ] **Step 1: Write failing tests**
  - Main page order: Library row (source + status), Sync row (state + switch), Opening scores (segmented Notae / Line by line / Other app, White page switch, Default scale dropdown), Library view (Layout segmented), General (Language dropdown, Sets and favorites with Export and Import, About Notae row).
  - `opening_scores_line_by_line_dispatches_notae_and_native_on`; `other_app_dispatches_system_app`; `white_page_dispatches_set_white_paper`; `default_scale_dispatches_set_viewer_look_with_scale` (keeping layout and pages).
  - `library_page_shows_only_chosen_source_options` (link: address, Check now, Stop updating; folder: Change; ZIP: Import); `library_status_page_has_facts_and_scan`.
  - `sync_page_icons_and_kinds`; `back_from_sub_page_returns_to_main_not_library`.
  - Polish strings present; font scale 1.3 capture: the segmented control labels do not wrap mid-word.
- [ ] **Step 2–4:** fail, implement, pass; Roborazzi for settings pages.
- [ ] **Step 5: Commit** `feat(android): settings in cards and sub-screens` with `Fixes #150 #151 #152`.

### Task 8: Welcome

**Files:**
- Modify: `ui/setup/WelcomeScreen.kt`, `ui/setup/ZipImport.kt` (the link page), `MainActivity.kt` (Join sync from the welcome screen uses the existing QR scan and `syncJoin`, default server as Settings uses)
- Test: `setup/WelcomeScreenTest.kt`, `setup/ZipImportTest.kt`

- [ ] **Step 1: Write failing tests**: three source cards (Folder → `PickLibraryRoot`, Link → link page, ZIP → the ZIP chooser); "Already use Notae?" with Join sync (starts the QR scan) and Restore a backup (`ImportRequested`, shown only when `importAvailable`); the reconnect state (`PermissionLost`) still shows Reconnect folder first; the link page has the address, Keep up to date, the sync offer with Not now, and Download (`download(url, keepUpdated)`).
- [ ] **Step 2–4:** fail, implement, pass; Roborazzi for welcome.
- [ ] **Step 5: Commit** `feat(android): welcome asks for the library source and offers sync` with `Fixes #156`.

### Task 9: Verification on the phone

- [ ] `ANDROID_HOME=~/Android/Sdk scripts/check.sh full` passes.
- [ ] `notae-ui-verify` on `notae-api35-phone` (never `notae-api35-tablet`): every changed screen, light and dark, English and Polish, font scale 1.3 (set back to 1.0), plus one tablet pass on `notae-test-api35` to see nothing broke. Fix every finding (each as a commit), then rerun the gates.
- [ ] Note in the release notes what was and was not checked.
