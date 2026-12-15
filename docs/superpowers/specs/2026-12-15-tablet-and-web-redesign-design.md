# Tablet and web redesign with smooth motion (v0.23.0)

Approved by the maintainer on 2026-12-15 (comment on #158), from the mockups in the artifact "Notae tablet and web redesign" (slug `3fb7a09e-6ced-4755-ab0e-e8efa2e75730`): boards T1–T9 (tablet), W1–W3 (web, desktop look), W4 (motion spec) and board 00 (decisions). Issues: parent #158, tablet #159–#165, web #157 and #166. Builds on the v0.22.0 phone redesign (`2026-12-15-phone-redesign-design.md`, branch `feat/phone-redesign`).

## Intent

On a tablet Notae should spread itself across panes as Samsung's own tablet apps do (Settings, My Files, SmartThings), so fewer taps are needed (the maintainer's rule, #158 at 03:40). The web app should take the same structure with desktop density, and both should move smoothly, with one set of motion tokens.

## Approved answers (#158)

1. One tap on a tablet shows the score in the details pane; the Open button or a double tap opens it.
2. Drawing marks belong to the score everywhere, with an "In this set only" choice in the drawing toolbar.
3. The web builds the desktop look now and uses it in every browser, Android and iOS included; the One UI and iOS looks later, if at all.
4. A tablet in portrait keeps the rail.
5. The phone gets the same four tour cards.

## Goals

**Tablet (Android, medium and expanded width classes)**

1. **The phone redesign on the large screen (#159, T1, T9).** The library takes the phone's pieces: the large title (shorter, about 15 % of the window height), the filter row (section, composer, sort, layout), the three layouts, long-press selection, the set rows, the settings pages and the welcome. Landscape: the side menu with counts (All scores, Recent, Favorites, Sets) and Settings, five grid columns. Portrait: the rail, four columns.
2. **Side menu that folds into a rail (#165, T1, T2).** The ☰ button folds the side menu into the rail and back; it also folds on its own while the details pane is open and while selecting, and comes back when they close (unless the user folded it). The rail and menu move on their own layer (Medium 220 ms, emphasized); the grid takes its new column count once and the tiles glide there; nothing re-flows per frame.
3. **List and detail 38/62 (#160, T2).** From 960 dp wide (with a regular height): the library takes 38 % (two columns) and the details 62 %. The details pane uses its width: a large first page that pages through the score (Page 1 of N), and beside it number and section, title, composer, Open score, Line by line (when the score has native notation), tags, file, versions, In sets and the score note. No "Select an item" placeholder: without a selection the library has the full width; closing the pane gives it back.
4. **Preview before opening (#163).** On a tablet with the pane (approved answer 1), a tap on a score shows it in the pane at once (`SelectScore`); Open score or a double tap opens it (`OpenPdf`). Below 960 dp (portrait, or a narrow window) the details are a bottom sheet limited in width (T9b, at most 640 dp, centred), and a tap opens the sheet the same way.
5. **Selection on the tablet (T3).** Long press as on the phone: "N selected" and All in the top bar, check circles, a bottom bar with Favorite, Add to set, Share, Details (Details with one selected opens the pane). The side menu folds to the rail while selecting, so the grid gets six columns.
6. **Sets side by side (#144, #145, #154 on tablet, T4).** The list of sets and the open set side by side (38/62). The set shows rows that reorder by press and drag in place, a Start button (opens the first piece), and the sets list has an extended New set button at its bottom end.
7. **Settings as list and detail (#162, T5, T6).** On an expanded window the main settings list (six entries with their value lines: Library, Sync, Opening scores, Library view, General, About Notae) stays on the left and the chosen page shows on the right; the first entry is chosen when Settings opens. Short questions (Turn off sync, Delete on server, Remove from set and the like) are compact dialogs, 440 dp wide, anchored to the bottom, not full-width. Medium windows keep the phone's sub-screens.
8. **Welcome and tour (#164, T7).** The welcome in two columns on a tablet (the question and the three source cards; "Already use Notae?" beside them). After the welcome, four skippable cards on every device, phone included (approved answer 5): **Your library**, **Press and hold to select**, **Sets**, **Reading** (page turns, line by line). Skip on every card, Back and Next, shown once; Settings › About Notae has **Show the tour**. Existing users see it once after updating.

**Drawing (#161, approved answer 2)**

9. **Marks belong to the score.** Drawing works in every PDF view of a score, not only in sets. Marks are saved on the score and show wherever it opens. Opened from a set, the drawing toolbar has an **In this set only** switch: on, the set item gets its own copy of the marks (starting from the score's) and later strokes go there; off, after a confirmation ("Use the score's marks here? This set's own marks are removed."), the item's own marks are deleted and the score's show again. Drawings made before this release were made in a set, so they stay set-only. Not in this release: the floating toolbar, sticky notes and marks pinned to lines in Line by line (T8's exploration).

**Web (desktop look)**

10. **The redesign on the web (#157, W1–W3).** A sidebar with the sections and their counts, the sets under it and Settings at the bottom, folding to a rail; one search field in the top bar (`/` focuses it); the large title and the filter row; the three layouts (Relaxed is now its own whole-page grid); long-press selection with the bottom bar; the details pane on the right (sheet in a narrow window); sets with sort, sort a set, press-and-drag reorder; settings as list and detail (W3, with "Stored in this browser" under Library status); the welcome and the tour; the viewer with page thumbnails, Fit, Two pages and Line by line (W2).
11. **No stutter, then motion (#166, W4).** Measure first (Chrome performance traces on the dev server and a production preview: long tasks per action, snapshot JSON size and parse time, layout thrash, image decoding), fix what the traces show, then add the motion of W4 with Android's tokens, honouring `prefers-reduced-motion`.

## Motion (W4, shared with Android)

Tokens equal Android's `NotaeMotion` (`ui/theme/Motion.kt`, `Tokens.kt`): `--motion-short: 120ms` (standard easing, state changes), `--motion-medium: 220ms` (emphasized, things that move: sheet, pane, rail), `--motion-long: 300ms` (emphasized, a whole screen), screen fades 90 ms out and 220 ms in with a 24 px shift; `--ease-standard: cubic-bezier(.4,0,.2,1)`, `--ease-emphasized: cubic-bezier(.2,0,0,1)`.

| What | Motion | Reduced motion | Web technique |
|---|---|---|---|
| Screen change (library → viewer, → settings) | shared axis: out 90 ms, in 220 ms with a 24 px slide | fade 120 ms | `document.startViewTransition`, CSS fallback |
| Details sheet / pane | sheet slides up with scrim; pane slides in from the end; library re-lays out once with FLIP (Medium) | appears at once, scrim fades 120 ms | Svelte `fly`, `animate:flip` on tiles |
| Sidebar ↔ rail | 72 ↔ 232 px on its own layer, labels fade in the first/last 60 ms, tiles glide (FLIP) (Medium) | snaps | transforms on a fixed-size layer; never animate grid columns |
| Large title → bar title | moves and scales with the scroll | swaps at the threshold | `animation-timeline: scroll()`, JS fallback |
| Selection mode | checks scale in from 0.6, bottom bar slides up, count crossfades (Short/Medium) | appear at once | |
| List add, remove, reorder | removed fade 90 ms, the rest move; dragged row lifts (scale 1.02, shadow) (Medium) | no movement | `animate:flip` |
| Dialogs, popovers | fade and scale from 0.94; popover grows from its trigger (Short in, 90 ms out) | fade only | |
| Hover, press, focus, switches, chips | colour and thumb position (Short) | unchanged | |

Only `transform` and `opacity` move; never `width`, `height`, `top` or grid columns.

## Non-goals

- The phone: unchanged except the tour cards and what shared core changes bring. Phone Roborazzi baselines change only for the tour.
- T8's drawing exploration beyond the scope switch (floating toolbar, sticky notes, pen side-button eraser changes, notes pinned to lines). Drawing in Line by line stays off.
- The web's One UI and iOS looks (ADR 0006 item 4 is amended, below).
- Sending the web snapshot as diffs, unless the profile shows that the snapshot is the cause (then it is a follow-up issue, not part of this release).

## Constraints

- Tablet = `WidthClass.MEDIUM` and `EXPANDED` (`ui/components/WindowWidth.kt`); two panes from 960 dp with `HeightClass.REGULAR` (was 840 dp, R37); the rail from 600 dp. Phone (`COMPACT`) behaviour stays.
- Core changes in Rust with tests, Kotlin through UniFFI, web through `apps/notae-web/src/lib/core/types.ts`; no new dependencies (Svelte's own `svelte/transition` and `svelte/animate` are part of Svelte); no `unwrap`/`expect` in production code; `unsafe` forbidden.
- Strings in English and Polish; the web reads the Android `strings.xml`, so keys it uses are never renamed or removed; web-only strings go to `apps/notae-web/strings/`.
- Light and dark; large text (1.3) on Android; keyboard and screen reader on the web (the pane and the selection bar reachable by Tab, Escape closes them).
- Motion tokens as above on both platforms; `prefers-reduced-motion: reduce` on the web, the animator duration scale on Android.
- Sync stays compatible both ways with v0.22.0 devices in the same chain.

## Core (Rust) changes

**Tour.** `UiPrefs.tour_shown: bool` (key `tour_shown`, default false), `snapshot.show_tour: bool` (true when a library is open and the tour was not shown), `Action::TourFinished` (Skip or the last card) and `Action::ShowTour` (Settings › About). Device-local like the viewer hint.

**Score drawings.** How drawings live today: `crates/notae-app-core/src/overlays.rs` keeps one `Overlay` per set item in `overlays/<set id>/<item id>.json` (fractions of the page, a `content_key` of the PDF drawn on, a `modified` stamp); `Action::SaveOverlay { set_id, item_id, overlay }`; `snapshot.viewer.overlay` only when the viewer was opened from a set; sync sends `Kind::Drawing` records keyed `<set id>/<item id>` under the Notes and drawings switch (`sync/records.rs`); the export file (schema 3) carries `overlays: [ItemOverlay]`; removing an item or a set deletes its drawings and logs a tombstone; `.notae-set` sharing can carry them. Android (`ui/viewer/Drawing.kt`, `ViewerScreen.kt`) and the web (`src/lib/drawing.ts`, `src/ui/DrawLayer.svelte`, `Viewer.svelte`) offer Draw only with a set.

The change:

- **Store.** Score marks in `score-overlays/<content key>.json`: `{ key, path, overlay }`, `path` being the library-relative path used to re-link after a rescan, as score notes do. Set-only marks stay where they are, unchanged.
- **Actions.** `Action::SaveScoreOverlay { note_key: String, overlay: Overlay }` (an empty overlay deletes). `SaveOverlay` keeps its meaning: the set item's own marks. The app turns "In this set only" on by saving the current marks with `SaveOverlay` and off by saving an empty one; no further action is needed.
- **Snapshot.** `viewer.overlay` becomes the shown marks: the set item's own when it has them, otherwise the score's, in or out of a set. New `viewer.overlay_set_only: bool`. `content_changed` as today. `Row.has_drawings` (set cards) counts both.
- **Rescan.** When a score's PDF changes at the same path, its score marks move to the new content key (their `overlay.content_key` keeps the old one, so the viewer shows the existing "drawn on another version" cue).
- **Sync.** Score marks travel as `Kind::Drawing` records keyed `score:<content key>` under the same Notes and drawings switch, last writer wins on `modified`, deletions as tombstones. A v0.22.0 device splits a drawing key at `/`, finds none in `score:…` and ignores the record, so a mixed chain neither fails nor stores it; no new `Kind` (an unknown kind would not deserialize on older devices).
- **Export file.** Schema 4 adds `score_overlays: [{ key, path, overlay }]` (default empty, so schema 3 files import); on import the newer `modified` wins.
- **Sharing a set** with drawings carries, per item, the marks shown for it (its own, else the score's); the receiver stores them as that set's own marks.
- **Line by line**: a score with score marks opens as its PDF, as a set piece with drawings does today; the glossary's "Drawing" entry and ADR 0003 are updated.

## Approaches considered

- **Two panes from 840 dp (today) vs 960 dp (mockups).** At 840–960 dp a 38 % library is under two columns. Chosen: 960 dp, with the width-limited sheet below.
- **Details on tablet: open on tap vs preview on tap.** Approved: preview (My Files), Open as the second step.
- **Score drawings: new sync `Kind` vs `Drawing` with a `score:` key.** A new kind fails to deserialize on v0.22.0. Chosen: the same kind with a key old devices ignore.
- **Existing drawings: promote to the score vs keep set-only.** Promoting conflicts when one score has different marks in two sets. Chosen: keep them set-only; nothing changes for them.
- **Web looks (ADR 0006 item 4).** Approved: desktop look in every browser now; ADR 0006 gets an amendment saying so, with the other looks deferred.
- **Web stutter: guess vs measure.** Chosen: measure first (Track B's first task); only causes the traces show are fixed.
- **Web motion: a library vs Svelte's built-ins and the View Transitions API.** No new dependencies; Svelte's transitions and `startViewTransition` (with a CSS fallback in browsers without it) cover W4.

## Left to the builder

- Exact dp and px within the 12 dp / 8 px grids; tile sizes for five, two and six columns; the sheet's width cap within 560–640 dp.
- How the double tap is detected, provided the first tap shows the pane without waiting for the double-tap timeout.
- Wording beyond the mockups (tour card bodies, the scope confirmation), in English and Polish.
- On the web: whether Ctrl/⌘-click also starts selection, and the breakpoints for the pane and the rail (keep the current ones unless the mockups' 1280 and 1440 widths need others).
- Which stutter fixes from W4's list apply, decided by the profile.
