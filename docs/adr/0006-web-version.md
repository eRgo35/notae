# 0006. A web version: the Rust core in the browser

- **Status:** Accepted (2026-12-05; maintainer decisions for the web version); item 4 amended 2026-12-15
- **Issues:** #80
- **Supersedes:** "Android only" in ADR 0002 (item 8 and the title).
- **Design:** [`docs/superpowers/specs/2026-12-05-web-pwa-design.md`](../superpowers/specs/2026-12-05-web-pwa-design.md)

## Context

Notae runs only on Android. The maintainer and the schola also use laptops, desktops and iPhones, and no native iOS
app is planned. A web version, installable as a PWA, reaches all of them with one codebase.

## Decision

1. **The web version is the full app**, not a read-only library viewer.
2. **Data stays in the browser**, as on Android: no server-side data, no accounts, and no sync unless the user turns it on ([ADR 0008](0008-end-to-end-encrypted-sync.md)). Data moves between
   devices with the export file and `.notae-set` files.
3. **The Rust core runs in the browser** as WebAssembly in a dedicated Worker; the UI is new, written in Svelte 5
   (a plain Vite SPA).
4. **Three looks, one app:** iOS / iPadOS, the One UI look of the Compose app on Android browsers, and a custom
   desktop look. *Amended 2026-12-15, below: the desktop look in every browser for now.*
5. **Hosting:** the app is served from `app.notae.c2yz.com`; `notae.c2yz.com` stays on GitHub Pages and links to it.
6. **Library downloads carry a secret app key** that both the web app and the Android app send to files.c2yz.com,
   in place of trusting the `Notae/` User-Agent. The key is a deterrent against bots, not access control.

## Options considered

- **Rust core to WASM in a Worker, with a new Svelte UI:** chosen. One implementation of index, search, scan, sets
  and export; native DOM accessibility and text input.
- **Compose Multiplatform for web (Kotlin/Wasm):** rejected. Little of the UI is reusable, canvas rendering is
  weaker for accessibility and IME on iOS, the bundle is large and Kotlin/Wasm to Rust/Wasm interop is hard.
- **Rewriting the core in TypeScript:** rejected. Two diverging implementations of the index, folding and export
  format.
- **A server-rendered app:** rejected. It contradicts keeping data in the browser.
- **UniFFI JS generators:** rejected for now. They track other UniFFI versions and are not production-ready.
- **SvelteKit, Solid 2, Lit, plain TypeScript:** rejected. The core owns navigation; the others are too new, complicate
  theming, or mean hand-written DOM diffing.

## Consequences

- The core builds for `wasm32-unknown-unknown`: no threads (a `Pump` driver next to the threaded one), app files
  behind a `DataFiles` trait (files on Android, SQLite rows on the web), time through `web-time`. Android behaviour
  is unchanged.
- Three looks to design, build and keep consistent, each with light and dark. Amended below: one
  look for now.
- A new host, `app.notae.c2yz.com`, and changes on files.c2yz.com (the key header, CORS for the app's origin).
- The app key ships in both apps, so anyone who opens the web app can read it.
- One tab at a time: the SQLite storage in OPFS is held exclusively by one Worker.
- Data is per browser, and on iOS not shared between a Safari tab and the installed app; the export file is the
  backup.
- README, `PRIVACY.md` and the glossary mention the web version once it ships.

## Amendment (2026-12-15): one look for now

- **Issues:** #158, #166
- **Design:** [`docs/superpowers/specs/2026-12-15-tablet-and-web-redesign-design.md`](../superpowers/specs/2026-12-15-tablet-and-web-redesign-design.md)

Item 4 is amended by the maintainer's decision on the tablet and web redesign: **the desktop look is used in every
browser for now**, on phones, tablets and desktops alike, in light and dark. The iOS / iPadOS and One UI looks come
later, if at all; they would be a decision of their own. The desktop look takes the redesign's structure and Android's
motion tokens (`NotaeMotion`), so the web app still moves as the Android app does.
