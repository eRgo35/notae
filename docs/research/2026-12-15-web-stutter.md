# Notae web: why it feels "stuttery" (issue #166)

Measured 2026-12-15. No app code was changed. Raw numbers come from a scripted run, not from eyeballing.

## Method and caveats

- Chrome for the chrome-devtools MCP could not start here (no X server), so I used Playwright's headless Chromium with CDP (`Performance.getMetrics`, `longtask` and `long-animation-frame` observers, a rAF frame log, a MutationObserver). Viewport 1440x900, DPR 1. Run twice: no throttle (x1) and `Emulation.setCPUThrottlingRate` 4 (x4, a phone proxy).
- App served by `pnpm dev` (unbundled modules, Svelte dev mode), so first-load numbers are pessimistic. The prebuilt `dist/` has `index-*.js` 673 KB (pdf.js is inside it, no dynamic `import()`), `notae_web_bg.wasm` 2.8 MB, `pdf.worker.min.mjs` 1.27 MB (lazy).
- Library: the 150 smallest PDFs of `schola/` zipped (37 MB), imported through the file input like `e2e/zip-import.spec.ts`. Most are 1-2 pages, so **page turning could not be measured meaningfully** (4 ArrowRight presses: no snapshot, no DOM change, 163 ms (x1) / 370 ms (x4) total task time over 2.2 s, no long task).
- The Worker was instrumented by rewriting `worker.ts` in flight with a Playwright route (repo untouched). CPU throttling does **not** slow the Worker (dispatch cost is the same at x1 and x4), so on a real phone the wasm numbers below would be several times larger.
- "Latency" = click until the last DOM mutation. One run per cell; treat differences under about 20 ms as noise.

## Interactions x measured cost

Snapshot JSON for 150 rows is **93.1 KB** on every action (1.5 KB with no library; 93.9 KB with a selection; 94.8 KB with the viewer; 101.7 KB while searching).

| Interaction | Latency x1 / x4 | Long tasks (>50 ms) x1 / x4 | Where the time goes | Whole list re-rendered? |
|---|---|---|---|---|
| First load (library already in OPFS) | first row 1140 / 932 ms, FCP 624 / 608 | 51, 108 / 176, 156, 83 | `main.ts` script 50 / 170 ms; first 150-row snapshot handler 108 / 154 ms; worker wasm-init 95 ms + installStorage 49 ms; 118 requests in dev | n/a (mount) |
| Import 37 MB ZIP + scan | 2.3 s wall | none | wasm pump 146 ms total (4 pumps), 5 snapshots | mount |
| Scroll grid (30 wheel steps down, 30 up) | frames max 50 / 67 ms, 2 frames >34 ms | none | 125 thumbnail `readData` round trips, +122 `img` nodes, 31 / 21 layouts, task 697 / 1133 ms over 3 s | no, smooth in headless |
| Section to Recent / Favorites / Sets (empty) | 68-100 / 82-130 ms | none | `dispatch` 12-36 ms in the Worker, 93 KB snapshot unchanged in size | no (empty) |
| Section back to All (150 rows) | 185 / 282 ms | none / 54, 81 | handler 43 ms (x4), layout 16 / 42 ms | **yes: 150 `li` recreated** (149 at x4) |
| Grid <-> list | 89-93 / 110 ms | none | `dispatch` 36-40 ms; 152 attribute writes; style recalc 37-40 ms in one frame at x4 (frame 58-62 ms) | rows reused, all 150 patched |
| Open details | 73 / 133 ms | none / 54 | `dispatch` 9-11 ms; handler 53 ms (x4); 3 layouts | rows reused |
| Details: next score / favorite | 101-102 / 93-130 ms | none | `dispatch` 36-40 ms | rows reused |
| Open viewer | 472 / 569 ms | 69, 175 / 200, 51, 69, 518 | script 350 / 1039 ms; pdf.js render in a rAF callback 174 / 186 ms (main thread); `dispatch` 40 ms | Library unmounted |
| Close viewer (Escape) | 62 / 176 ms | none / 117 | handler 117 ms (x4); 150 `li` recreated, +46 nodes | **yes: 150 `li` recreated** |
| Open Search (Ctrl+K) | 15 / 40 ms | none | `dispatch` 0.8 ms | Library unmounted |
| Type "adoramus" (8 keys, 90 ms apart) | 269 / 262 ms to last change | 106 / 68 | 8 snapshots (101.7 KB each), +291 / -437 DOM nodes, 13 layouts = 111 ms (x1), wasm pump 54 ms total | result list rebuilt per key |
| Clear search | 22 / 9 ms | none | none notable | no |
| Open Settings | 93 / 144 ms | none | script 29 / 77 ms; still a 93 KB snapshot with all rows | Library unmounted |
| Settings back | 32 / 101 ms | none / (frame 92 ms) | handler 42 ms (x4); 150 `li` recreated, layout 11 / 29 ms | **yes: 150 `li` recreated** |

Not isolated: the post-import thumbnail back-fill (pdf.js on the main thread, paused while a score is open); it kept the Worker emitting events for 100+ s after import.

## Transitions: web today vs Android

- Web: **none.** `grep -rnE "transition|animation|@keyframes|prefers-reduced-motion"` over `apps/notae-web/src` (svelte, css, html) finds nothing. Every screen change is a single-frame `{#if}` swap (`src/App.svelte:434-461`), and the details panel, banner, dialogs, selection highlight and sections all appear and disappear instantly.
- Android (`ui/theme/Motion.kt`, `Tokens.kt:93-97`): `short` 120 ms FastOutSlowIn, `medium` 220 ms and `long` 300 ms on the emphasized decelerate `cubic-bezier(0.2, 0, 0, 1)`. In use for: screen slide (`ScreenParts.kt:158`, `NotaeNavDisplay.kt:448`), drop-in banner (`NotaeNavDisplay.kt:247`), dialogs and sheets (`NotaeDialog.kt:174,272`), operation banner and toolbars expand/shrink (`OperationBanner.kt:75`, `LibraryScreen.kt:713`), side panel (`LibraryScreen.kt:282`), section crossfade (`LibraryScreen.kt:604`), details next/previous slide by `motionShift` 24 dp (`DetailsScreen.kt:260-276`), colour fades on icon buttons, chips, sidebar items, pills, rows (`IconButton.kt:41`, `Chip.kt:42`, `SidebarItem.kt:57`, `ScoreItems.kt:518`), page crossfade (`ScoreItems.kt:577`), reorder placement (`ReorderList.kt:166`), phone nav pill (`PhoneChrome.kt:623`), view-menu segments.

## Top 5 causes, ranked

### 1. The library is destroyed and rebuilt on every screen change, with no motion to hide it
Evidence: `App.svelte:444-458` is one `{#if}` chain, so Viewer, Search, Settings and Licenses unmount `Library`. Coming back recreated all 150 `li` every time (viewer close, settings back, section to All), with a 117 ms handler at x4 for viewer close and 81 ms long task for section All. There is no transition to cover it (see above), so the cut plus rebuild reads as a hitch. Rows are not virtualised (`Library.svelte:280-296` renders every row; about 3.4k DOM nodes for 150 cards, 6-14k after navigating, per `Performance.Nodes`).
Fix: keep `Library` mounted under the overlay screens (hide with `inert` + `visibility`/`content-visibility:auto`, or render Search/Settings/Viewer as layers above it), so going back is a no-op. Add `content-visibility: auto; contain-intrinsic-size` on `.row`/`li` (or windowing) so off-screen cards cost no style/layout. Add the Motion.kt tokens as CSS variables (120/220/300 ms, `cubic-bezier(.2,0,0,1)`) and use them for screen slide/fade, details panel, dialogs, banner, and colour fades; honour `prefers-reduced-motion`. Svelte `transition:` or the View Transitions API both work.

### 2. Every action ships and re-applies the whole 93 KB snapshot
Evidence: `snapshot.rs:53` puts all `rows` in the snapshot (even on Settings and Search, where "open settings" still measured 93,110 B); each `Row` (`snapshot.rs:266-`) is about 620 B and carries fields the grid never reads (`tags`, `relative_path`, `title_origin`, `composer_origin`, `text_pending`, `status`). The Worker does `JSON.parse` of the outbox (`worker.ts:491`) and `postMessage`s it; `client.ts:14-25` assigns it; `App.svelte:110-114` replaces `snapshot` and runs `thumbnailNames` over all rows. The main-thread `Worker.onmessage` handler (clone plus synchronous Svelte flush) took 20 ms (grid/list) to 53 ms (details) at x1-x4, 117 ms (viewer close) and 154 ms (first load) at x4. All 150 `RowItem`s get a new `row` object each time and re-derive (`RowItem.svelte:16`, `Library.svelte:117-119` recomputes `groups`; grid<->list wrote 152 attributes).
Fix: (a) slim `Row` to what the list needs and fetch the rest with `selection`; (b) leave `rows` empty when the screen is not Library/Search/set view; (c) in `onMessage`, reuse the previous row object when the new one is deep-equal (or compare a per-row hash) so Svelte skips `RowItem`; (d) longer term, send a diff keyed by `selection_id` instead of the list.

### 3. Every state-changing action pays about 36-40 ms in the Worker before the UI can react (and it is not throttled here)
Evidence: `wasm.dispatch` is 35-40 ms for SelectSection, SetLibraryView, favorite, next score, versus 0.5-1 ms for OpenSearch, OpenSettings, SearchChanged (the same snapshot is built either way, so it is not snapshot building). The throttled and unthrottled runs are equal, so on a phone this is likely 3-4x. Click to first DOM change is therefore 70-140 ms at x1 and there is no pressed or optimistic feedback (no `:active`, no transition). Hypothesis, not proven: the persisted-setting write goes through the OPFS sync handle with `handle.flush()` (`worker/dir.ts:65,88`), which is a real fsync.
Fix: confirm by profiling `dir.ts` writes; then debounce/coalesce persistence of view and section choices and flush on idle or `visibilitychange`, and answer the action with the snapshot first. Meanwhile give buttons an immediate `:active` colour transition (120 ms) so the 40 ms feels instant.

### 4. Opening a score runs pdf.js on the main thread in one 175-520 ms block
Evidence: open viewer: long tasks 69 + 175 ms (x1) and 200 + 51 + 69 + 518 ms (x4), script 350 / 1039 ms, with the biggest block a pdf.js `FrameRequestCallback` render of 174 / 186 ms (`PageCanvas.svelte:73-86` calls `page.render` into a canvas sized by `canvasSize(..., devicePixelRatio, canvasPixels())`). pdf.js ships in the main chunk (no dynamic `import()` found in `lib/pdf.ts`, `Viewer.svelte`, `App.svelte`), so its parse/eval also lands on first load (`main.ts` 50 / 170 ms).
Fix: show the cached first-page thumbnail the moment the viewer opens and crossfade to the canvas; dynamic-import pdf.js (and warm it in `requestIdleCallback` after the list shows); render the first page at a lower scale then refine; where supported draw on an `OffscreenCanvas` in a Worker. Page turn cost needs a re-measure with a multi-page score.

### 5. Search is not debounced and rebuilds the result list per keystroke
Evidence: `Search.svelte:58` sends `SearchChanged` on every `input`; 8 keys gave 8 snapshots of 101.7 KB, 291 nodes added and 437 removed, 13 layouts (111 ms at x1), a 106 ms long task at x1 and wasm pump 54 ms; the results list is keyed by `selection_id` but each result button is rebuilt from fresh row objects (`Search.svelte:91-108`).
Fix: debounce `SearchChanged` by about 100-150 ms (keep the field local, already done), apply fix 2(c) for row reuse, add `contain: content` and `content-visibility: auto` to `.result`, and cap the first rendered hits (show 50, grow on scroll).

## Smaller findings

- Thumbnails: one Worker round trip per visible card (`Thumb.svelte:49-73`, 125 `readData` calls while scrolling, each followed by `pump` + `postOutbox` in `worker.ts` `onmessage`). Scrolling stayed smooth (max frame 50 ms at x1, 67 ms at x4) but a batch read would cut Worker wakeups.
- DOM node count grew from about 3.4k to 13-15k across the run (`Performance.Nodes`, includes detached nodes awaiting GC); worth a heap-snapshot check for retained library trees once fix 1 is done.
- Page-turn latency, the dist (production) build and a real phone are still unmeasured.
