# Notae on the web (PWA)

- **Date:** 2026-12-05
- **Issue:** #80 (Web version for other devices)
- **Status:** approved by the maintainer, 2026-12-05
- **Supersedes:** "Android only" in ADR 0002 (item 8 and the title) once ADR 0006 is written as part of this work

## Intent

Notae runs only on Android. The maintainer and the schola also use laptops, desktops and iPhones, and no native iOS
app is planned. Notae gets a web version, installable as a PWA, that is the **full app**: library from a link or a
ZIP, search, viewer, sets, favorites, score notes, set notes, drawings, export and import. It is for the maintainer
and the schola.

The web version stays **local-first, like Android**: every browser keeps its own library and data; there are no
accounts and no sync. Data moves between devices with the export file and `.notae-set` files that exist today.

## Decisions (maintainer)

1. **Full app**, not a read-only library viewer.
2. **Data stays in the browser**, exactly as on Android. No server-side data, no accounts, no sync.
3. **The Rust core runs in the browser** as WebAssembly; the UI is new, written in **Svelte 5** (plain Vite SPA,
   no SvelteKit).
4. **Three looks, one app:**
   - **iOS / iPadOS:** feels like an iOS app (tab bar, large titles, sheets, grouped lists, safe areas).
   - **Android browser:** the One UI look of the existing Compose app (the full web app runs on Android too; it
     is not a redirect to Google Play).
   - **Desktop:** a modern custom look of its own, designed through Impeccable (PRODUCT.md interview, then a
     visual direction chosen from comps) and reviewed with unslop-anything.
5. **Hosting:** the app is served from **`app.notae.c2yz.com`** on bastion. **`notae.c2yz.com` stays on GitHub
   Pages** and gets a link that opens the app. The app is reachable from the same countries as the maintainer's
   other services (Cloudflare WAF rule on the c2yz.com zone, bastion geoblock).
6. **Library downloads carry a secret app key.** files.c2yz.com stops trusting the `Notae/` User-Agent and instead
   requires a key that both the web app and the Android app send with every download request, so bots that find
   the Shlink short links (czyz.icu/nutki, /nutki-nightly) get nothing. CORS on files.c2yz.com allows only
   `https://app.notae.c2yz.com` (and `null`, see Hosting).

## Goals

1. On an iPhone, a laptop and an Android phone, a schola member can open `app.notae.c2yz.com`, install it, type
   the library link, and get the same library, search results and viewer as on the Android app.
2. Everything the Android app stores per device (sets, favorites, recent, score notes, set notes, drawings, UI
   preferences, link state) is stored in the browser and survives reloads and restarts.
3. Export files and `.notae-set` files are interchangeable between Android and web in both directions.
4. Search behaves identically on both (same FTS5 schema, same Polish/diacritic folding: `lodz` finds `Łódź`).
5. The app works offline once installed and the library is downloaded; only the link check needs the network.
6. The Android app keeps working unchanged for its users through the core refactor (no behaviour change, tests
   green at every step).

## Non-goals

- Accounts, sync, server-side storage, publishing sets from a server (a possible later feature, separate design).
- A native iOS app or an App Store build.
- OCR (still `Later`, #28/#60).
- Moving notae.c2yz.com off GitHub Pages.
- Background downloads while the app is closed.

## Anti-goals (a failure even if it technically works)

- A "website in a phone": hand-built back buttons, hamburger menus, hover-only actions, centered modals on iPhone.
- Two diverging implementations of the index, search, scan or export format (no TypeScript re-implementation of
  core logic).
- Any network traffic beyond the app's own static files and the library link (no telemetry, no CDNs, no fonts or
  scripts from third parties).
- Losing a user's sets, notes or drawings silently (eviction, a second tab, an update).

## Constraints

- Rust 1.98.1, `unsafe_code = "forbid"` with no exceptions, no unchecked `unwrap`/`expect` in production code.
- New dependencies need the maintainer's approval (listed below; this design approves that list).
- iOS: storage is per origin and **not shared between a Safari tab and the installed Home Screen app**; installed
  apps get their own eviction counter and `persist()` is granted heuristically; no `share_target`, no
  `file_handlers`, no folder picker; a web content process is killed around a few hundred MB.
- OPFS sync access handles only exist in a dedicated Worker, and the SQLite pool holds them exclusively: **one tab
  at a time**.
- The schola ZIPs are ~84 MB (base) and ~90 MB (full), measured 2026-12-05.
- pdf.js caps canvases at 5 MP on mobile; iOS caps total canvas memory, so only visible pages are rendered.

## Spike results (2026-12-05, throwaway, deleted)

`notae-index`, unchanged, compiled to `wasm32-unknown-unknown` with rusqlite 0.43 (its built-in `sqlite-wasm-rs`
backend), `sqlite-wasm-vfs` 0.3 `sahpool` and `wasm-bindgen` 0.2.130, under `#![forbid(unsafe_code)]`, run in a
module Worker in desktop Chrome:

- SQLite + FTS5 builds with the system clang (22) targeting wasm32; no Emscripten.
- `#[wasm_bindgen]` compiles under `forbid(unsafe_code)`.
- Schema v4 is created in OPFS; rows persist across reloads; `lodz` → "Łódź", `kruger` → "Krüger".
- A second tab fails with `NoModificationAllowedError` on `createSyncAccessHandle` (expected).
- Size: 1.97 MB wasm, 741 KB gzipped, including SQLite.
- No COOP/COEP headers or SharedArrayBuffer needed.

Not yet verified: Safari/iOS, Firefox.

## Approaches considered

| Approach | Verdict | Why |
| --- | --- | --- |
| **Rust core → WASM in a Worker + new Svelte UI** | **Chosen** | One implementation of index, search, scan, sets and export; native DOM accessibility and text input; proven by the spike. |
| Compose Multiplatform for web (Kotlin/Wasm) | Rejected | Most of the UI is tied to Android APIs, so little is reused; canvas rendering with weaker accessibility and IME on iOS; multi-MB bundle; hard Kotlin/Wasm ↔ Rust/Wasm interop. |
| Rewrite the core in TypeScript | Rejected | Two diverging implementations of the index, folding and export format. |
| Server-rendered app | Rejected | Contradicts decision 2 (data stays in the browser). |
| UniFFI JS generators (uniffi-bindgen-react-native web, uniffi-bindgen-js) | Rejected for now | They track UniFFI 0.31/0.32, not our 0.33, and are not production-ready. |
| SvelteKit (adapter-static) | Rejected | The core owns navigation; Kit's router and load model would fight it. |
| Solid 2 / Lit / plain TS | Rejected | Solid 2 is weeks old; Lit's shadow DOM complicates theming and ARIA; plain TS means hand-written DOM diffing. |

## Architecture

```
main thread (Svelte UI)  ⇄ postMessage ⇄  dedicated module Worker
  renders snapshots                         notae-web (wasm-bindgen) → notae-app-core → notae-index (SQLite/OPFS)
  sends actions                             JS platform layer: fetch, ZIP unpack → OPFS, pdf.js text + thumbnails
  pdf.js page rendering, drawing layer
```

- **Same model as Android:** Rust owns screen state and pushes snapshots; the UI renders them and sends actions.
  Back (browser, Android back gesture) maps to the core's `back()` through `history.pushState`.
- **`crates/notae-web`** (new): a thin wasm-bindgen facade over `notae-app-core`, next to the UniFFI API, not
  instead of it. UniFFI and the bindgen CLI are cfg-gated off on wasm.
- **`apps/notae-web`** (new): the Svelte app, Vite build, PWA manifest and service worker.

### Core changes (`notae-app-core`, `notae-domain`)

The core today runs its own worker thread, calls the platform synchronously, writes JSON files with `std::fs` and
reads `SystemTime::now()` / `Instant::now()`. None of these work on `wasm32-unknown-unknown`. They change for
both platforms, with Android behaviour unchanged:

1. **No threads in the core (built, Phase 1).** `Driver::{Threads, Pump}` chooses how the core runs.
   `NotaeCore::with_data(files, index_path, driver, platform, listener)` builds a core; under `Pump` the host calls
   `NotaeCore::pump() -> bool` (plain Rust, not UniFFI) and the index worker is an `OperationController::inline`
   plus `run_pending`. Each queued command runs to completion, and nothing runs for a library about to be replaced.
   Android keeps `Threads`. Pump runs each command to completion; chunk the rescan only if Phase 2 measures a long
   block on an iPhone.
2. **Platform requests instead of blocking calls.** Work that needs async platform APIs (hash, text layer,
   thumbnail) becomes a request the core emits and the host answers later. Reading library files already copied
   into OPFS can stay synchronous on the web. Thumbnails on the web are stored later through
   `ThumbnailCache::store`, because the scan cannot render to a path there.
3. **One persistence path behind `DataFiles` (built, Phase 1).** The trait
   (`crates/notae-app-core/src/data_files.rs`) has `FsDataFiles` (Android: the same files, the same `.tmp` + fsync
   + rename, no migration) and `SqliteDataFiles` (web: table `data_files(name, bytes)`). `StoreFile` wraps one
   store file, including its `.corrupt` copy. The JSON stores, overlays, thumbnails, `library-root.json` and
   `pending-set.json` all go through it.
4. **Injected clock (built, Phase 1).** Every `now()` goes through `web-time` (std on native, the JS clock on
   wasm32). `clippy.toml` disallows std `SystemTime::now` and `Instant::now`, and each `web_time` call site carries
   an allow with a reason.

The gate `cargo check -p notae-app-core --target wasm32-unknown-unknown --lib --no-default-features` runs in CI and
in `scripts/check.sh fast`; the target is in `rust-toolchain.toml`.

### Web platform layer

- **Library from a link:** `fetch` with the app key header, conditional on `ETag`; the v0.14.0 incremental update
  (central directory, then byte ranges of changed entries) is ported. Downloads stream-unzip into OPFS (zip.js or
  fflate, or the core's own ZIP reader over an OPFS file; builder's call after measuring) so memory stays small.
- **Library from a ZIP file:** file input; same unpack path.
- **Library from a folder:** `showDirectoryPicker` where available (desktop Chromium), else
  `<input webkitdirectory>` as a one-time import into OPFS. The web never reads a live folder in place.
- **PDF:** pdfjs-dist 6.x renders visible pages only (mobile 5 MP cap); text layer via `getTextContent()`;
  thumbnails rendered by pdf.js and stored as bytes. Drawings on an SVG layer with Pointer Events
  (`pointerType: 'pen'`, pressure, touch ignored while a pen draws).
- **Sharing:** `navigator.share({ files })` where supported, download otherwise; receiving a `.notae-set` is an
  in-app import (no share target on iOS).
- **One tab:** a Web Locks guard; a second tab shows "Notae is open in another tab" with a button to take over.
- **Storage safety:** call `navigator.storage.persist()`; on iOS, guide the user to install before downloading
  the library (data in a Safari tab does not carry over into the installed app); Settings shows storage use and
  offers the export file as a backup.
- **Strings:** generated at build time from the Android `values/strings.xml` and `values-pl/strings.xml`
  (positional placeholders, plurals through `Intl.PluralRules`), one source of truth.

### Looks

One component tree; each look is a token set plus a few components that swap behaviour:

| | iOS / iPadOS | Android | Desktop |
| --- | --- | --- | --- |
| Navigation | Tab bar on iPhone, sidebar on iPad, large titles collapsing on scroll | As the Compose app (phone chrome, tablet sidebar/rail) | Multi-pane window, sidebar, `Ctrl K` |
| Modals | Sheets from the bottom, action sheets | One UI dialogs and sheets | Dialogs and popovers |
| Lists | Grouped inset lists for settings | One UI cards, 26 px radius, blue accent | Denser lists, hover, keyboard focus |
| Type | `system-ui` (SF) | `system-ui` | Chosen with the desktop direction |

- The look is picked from the platform at start, with a manual override in Settings.
- Icons: an open icon set (SF Symbols are licensed for Apple-platform apps only). Light and dark for every look.
- Materials: no hand-rolled glassmorphism; iOS-style translucency only where it reads as the system's.

## Hosting and infrastructure

- **`app.notae.c2yz.com`** on bastion: a static nginx container behind Traefik, following the c2yz.com pattern
  (deploy script, `nginx -t` in a throwaway container, reload, keep previous). The DNS record is DNS-only (grey,
  not proxied); the geo filter is applied by the bastion's firewalld. HTTPS only; long cache for hashed assets, no
  cache for `index.html` and the service worker. The deploy script and nginx config live outside this repo, in
  `~/work/c2yz.com/notae-app/`. Changes go through the c2yz-infra workflow (plan, approval, changelog).
- **`notae.c2yz.com`** stays on GitHub Pages; the README and site get an "Open Notae in your browser" link. The
  README link goes live after Phase 2.
- **files.c2yz.com** (bastion nginx):
  - Requires the app key header `X-Notae-Key` on the secret ZIP path; a
    request without the right key gets 404, as an unknown client does today.
  - CORS origins: `https://app.notae.c2yz.com` and `null` (browsers send `Origin: null` after the czyz.icu
    redirect). Answers the `OPTIONS` preflight
    the custom header causes, allows the key header plus `Range`, `If-Range`, `If-None-Match`,
    `If-Modified-Since`, and exposes `ETag`, `Last-Modified`, `Content-Length`, `Content-Range`, `Accept-Ranges`.
  - Keeps the 10 r/min rate limit; preflights must not eat it.
- **Shlink (czyz.icu):** needs no change; it already sends CORS headers. `X-Notae-Key` is sent only to
  files.c2yz.com and czyz.icu.
- **Traefik** stops gzipping `application/zip`, so byte ranges and the ZIP's size stay exact.
- **The app key** is built into both the web app and the Android app (a build-time value, never committed: a CI
  secret and a local untracked file). It is a **deterrent, not access control**: anyone who opens the web app can
  read it. It stops bots scanning the short links. ADR 0005's "no address built into the app" still holds: the
  link itself is typed on the device.
- **Transition:** during the rollout the server accepts either the key or the old `Notae/` User-Agent, so
  installed Android versions without the key keep updating; the User-Agent rule is removed after an Android
  release with the key has reached the schola (maintainer's call when).

## Dependencies this design approves

- Rust: `wasm-bindgen` 0.2.130, `wasm-bindgen-futures`, `js-sys`/`web-sys` (as needed), `sqlite-wasm-rs` 0.6
  (`wasm-bindgen` feature), `sqlite-wasm-vfs` 0.3 (`sahpool`), `web-time`, `console_error_panic_hook`. Dev:
  `wasm-bindgen-test`. Tool: `wasm-bindgen-cli` 0.2.130 (pinned to the crate version).
- Web: `svelte` 5, `vite` 8, `@sveltejs/vite-plugin-svelte`, `typescript` (strict), `vite-plugin-pwa`,
  `pdfjs-dist` 6, one streaming unzip library if the core's ZIP path is not used (zip.js or fflate), `vitest`
  (browser mode), `@playwright/test`, `eslint` + `eslint-plugin-svelte`, `prettier` + `prettier-plugin-svelte`,
  `svelte-check`. Package manager: pnpm.
- Anything else goes back to the maintainer.

## Phases

Each phase ends releasable and leaves Android working.

1. **Core for the browser:** no threads (`Pump` driver), platform requests, one persistence path behind `DataFiles`
   (no migration on Android), injected clock. Android behaviour unchanged; existing Rust and Kotlin tests green; new wasm tests in CI.
2. **Web foundation:** `crates/notae-web`, Worker, Svelte app, PWA, generated strings, one-tab guard; library
   from a ZIP file and from a link (with the app key), search, details, viewer. One working look.
3. **Infrastructure** (can run alongside 2): `app.notae.c2yz.com` on bastion; files.c2yz.com key + CORS +
   transition; Shlink CORS (already fine); Android sends the key; link from notae.c2yz.com.
4. **Full feature set:** sets, favorites, recent, score notes, set notes, drawings, export/import, sharing,
   settings, storage safety. Built 2026-12-13 (plan `docs/superpowers/plans/2026-12-13-web-pwa-phase4-features.md`,
   with its rulings), in one look; the first scan runs in parts.
5. **Three looks:** iOS, Android (One UI), desktop (Impeccable interview → direction from comps → build); verified
   on real iPhone/iPad, an Android phone and desktop browsers, with impeccable and unslop-anything reviews.

Also: ADR 0006 (web version, superseding "Android only"), README/PRIVACY/GLOSSARY updates, CI gates for the web
build in `scripts/check.sh` and GitHub CI.

## Calls made without the maintainer (check these)

- Server keeps accepting the `Notae/` User-Agent during a transition, so old Android installs keep updating.
- The app key is a build-time secret (CI secret + untracked local file), not in git.
- A second tab can take over the database instead of only being refused.
- The web never reads a live local folder: folders are imported into browser storage.
- The look is chosen automatically by platform with a manual override in Settings.

## Left to the builder

- zip.js vs fflate vs the core's ZIP reader for unpacking, after measuring on an iPhone.
- Whether to chunk the rescan under `Pump`: only if Phase 2 measures a long block on an iPhone.
- Virtualising the grid only if `content-visibility` and lazy thumbnails are not enough.
- Icon set choice (open license, matching each look).

Answered in Phase 2:

- The app key travels in the header `X-Notae-Key`. It goes only to `files.c2yz.com` and `czyz.icu`, over https, with no user-info and the default port, and every request that carries it uses `redirect: 'error'`, so no redirect can pass it to another host.
- ZIPs are unpacked with `DecompressionStream`, with no ZIP library.
- Link tests use a Node test server (`apps/notae-web/scripts/zip-server.mjs`) instead of a dev proxy.

## Measurements (Phase 2)

The long work is marked with `performance.measure` (`notae:unpack`, `notae:hash`, `notae:pump` for pumps over 50 ms, `notae:backfill`); read them with `performance.getEntriesByType('measure')` in the Worker's DevTools. Measured 2026-12-09: Playwright's Chromium 1.65 (fresh profile), production build from `pnpm preview`, desktop AMD Ryzen 7 3800X; the schola library: an 84 MB ZIP, 180 PDFs, a sidecar with 223 thumbnails.

| Measure | Value |
| --- | --- |
| Import unpack | 2.1 s |
| Hashing | 0.1 s (SHA-256 of 180 PDFs, 103 MB) |
| Longest pump (first scan) | **5.7 s** (one pump) |
| Back-fill total, and number of scores | 0.5 s, one run; the sidecar supplies the thumbnails and page text, so almost nothing is left to fill in |
| Longest pump on reload (unchanged library) | 0.2 s |
| Wasm size (raw / gzip) | 2.23 MB / 0.85 MB |
| Total transfer on first load | 2.9 MB (before the service worker's precache, 7.6 MB in all) |
| OPFS usage after import | 112 MB (plus 7.6 MB in the precache) |

Rule: chunking the rescan is needed when the longest pump on desktop Chrome exceeds 1 s (an iPhone is about 2-4x slower); otherwise it is not needed on desktop, and to be checked on an iPhone in Phase 5. Chunking is not implemented in Phase 2.

**Result: chunking is needed.** The first scan of the real library runs as one 5.7 s pump on a fast desktop, so the Worker answers nothing for that long (an iPhone: about 11-23 s). The UI stays responsive (the scan runs in the Worker), but the banner does not move. A rescan of an unchanged library (0.2 s) is fine. Chunk the first scan before Phase 5 ships to iPhones.

**Phase 4: the scan runs in parts.** Under the pump driver a scan's start (listing, the manifest's hashes, planning, the deletions and the records the index already has) is one pump, and then each pump writes additions and indexes files for about 50 ms (at least one addition or file per pump), so the Worker answers between the parts and the banner moves; the Worker runs one pump per task and yields between them. The threaded worker (Android) still runs a scan in one go. The real library has not been measured again since: the 5.7 s above is the one pump before this change, and the longest pump of the first scan with parts is still to be measured (Task 8 / Phase 5); the start part, which holds no addition, is the one to watch.
