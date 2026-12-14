# Sync in the apps (0.18.0)

- **Status:** design, approved answers from the maintainer on 2026-12-14
- **Builds on:** [`2026-12-13-sync-server-prototype-design.md`](2026-12-13-sync-server-prototype-design.md) (crypto, record model,
  wire protocol, server) and [ADR 0008](../../adr/0008-end-to-end-encrypted-sync.md), which this work moves to Accepted.

## Intent

The schola uses Notae on tablets, phones and the web app. Favorites, sets, notes and drawings move between them
only by export files today. The maintainer wants the sync chain from the prototype wired into both apps before
0.18.0, switched on in Settings against a server address the user types, and their own server running at
`https://sync.notae.c2yz.com`, tested end to end across two Android devices and the web app.

## Goals

- Settings → Sync on Android and in the web app (all three looks).
- Turn on: type the server address, then **Create code** (first device) or **Join** (others).
- Create shows the 24 words with **Copy**, and **Show QR code** (hidden until tapped; the QR is as secret as the words).
- Join takes typed or pasted words, or **Scan QR code** with the camera (Android and web).
- Choose what syncs, like Brave: **Sync everything**, and below it Favorites, Sets (with set notes), Score notes,
  Drawings, Recent, Settings. The choice is per device and stays on the device; all on by default.
- Sync runs when the app opens or returns to the foreground (at most once per few minutes), a few seconds after
  each local change, and on **Sync now**. Settings shows the last successful sync or the last error.
- **Turn off sync** forgets the code on this device and keeps its data. **Delete data on the server** deletes the
  chain for every device, after a confirmation.
- The server runs on apex as a podman quadlet behind Traefik at `sync.notae.c2yz.com` (separate infra plan, the
  c2yz-infra approval gate applies).

## Non-goals

- No sync in the background while the app is closed, no push.
- No accounts, no device list, no device removal (unchanged from ADR 0008).
- Library PDFs and the `.notae` sidecar never sync.
- No retention policy on the server yet.
- No Polish word list (English BIP-39 only, as in the prototype).

## Anti-goals

- Notae must make no sync request at all while sync is off.
- A wrong code or wrong server must never touch local data.
- Merging must never lose local data silently: deletions travel only as tombstones the user caused.

## Decisions (maintainer, 2026-12-14)

| # | Decision |
|---|---|
| P1 | Android and the web app both, in 0.18.0. |
| P2/P10 | Words with Copy, and QR: show and scan, both apps. QR via two Rust crates in the core: `qrcode` (encode) and `rqrr` (decode), MIT/Apache. Android camera through the platform Camera2 API (no new JVM library) and the `CAMERA` permission, asked only when the user taps Scan. Web camera through `getUserMedia`. |
| P3/P11 | Everything syncs, chosen per type like Brave (list above). Recent merges across devices into one list of the 30 newest. |
| P12 | Synced settings: native notation, the chosen version name and "All pages", the language, "Open scores in". Device-only: library folder, the web look, the library link and its key, the sync choices themselves. |
| P4 | Foreground + after changes (debounced) + Sync now. Status line with last sync or error. |
| P5 | No default address. `https://` only; `http://localhost` and `http://127.0.0.1` allowed for tests. |
| P6 | Turn off (keep data) and Delete data on the server (confirm) are separate. |
| P7 | apex quadlet, bastion Traefik with the `buffering` middleware, DNS in Cloudflare and BIND, the SQLite file in apex backups. |
| P8 | Privacy texts change: the About line, `PRIVACY.md`, README, ADR 0008 → Accepted. The maintainer fills Play Data safety from a click list. |
| P9 | End-to-end test on two emulators and the web app against `sync.notae.c2yz.com`: edits propagate, a conflict, delete on the server, a wrong code. |

## Approaches considered

1. **Sync engine in the Rust core, hosts do only HTTP** (chosen). The core owns mapping stores ↔ records,
   sealing, merging and `sync-state`; it produces request bodies and consumes response bodies. Kotlin sends them
   with the HTTP code the library link already uses; the web Worker uses `fetch`. One implementation, tested once
   in Rust, as the prototype spec planned.
2. Engine in each host (Kotlin and TypeScript): two implementations of merging and crypto glue; rejected.
3. HTTP client inside the core (e.g. `ureq`): new dependency, not usable in wasm; rejected.

QR: decoding in Rust (`rqrr`) keeps one decoder for both apps and avoids Google Play services; the Google code
scanner and CameraX/ZXing were rejected (P10).

## Design

### Core (`notae-app-core`, using `notae-sync`)

- **Records.** Kinds from the prototype (`favorite`, `set`, `score_note`, `drawing`, `recent`) plus a new
  `settings` kind: one record per chain (natural key `"settings"`), data = the synced settings above, merged
  whole by `modified`. `recent` changes from "one record per device" to **one record per opened score**
  (natural key: content key, data: `PieceRef` + `opened` unix ms) so recent merges by item; the list shows the 30
  newest; older `recent` records are tombstoned by the device that trims them. Drawings: one record per overlay
  file (natural key `<set id>/<item id>`, as in the prototype).
- **Change tracking.** Each store keeps a per-item `modified` time (favorites gain `starred`, recent gains
  `opened`; sets, notes and overlays gain `modified` where missing). `sync-state.json` in `DataFiles` holds the
  chain id, the cursor, and per record id the last seen server `version` (`base`) and the hash of the last pushed
  plaintext, so a sync pushes only what changed since.
- **One sync round** = pull pages until `more: false` → merge each record into its store (newer `modified` wins,
  ties to the server; a tombstone deletes) → push local changes in batches of ≤100 → on `conflict`, open the
  server copy, merge, retry with the new base (bounded retries per round) → save state. The core exposes this as
  a small state machine: `next_request() -> Option<HttpRequest>` and `handle_response(HttpResponse)`, so hosts
  only do I/O. Kinds the device has switched off are neither pushed nor applied on pull, but the cursor still
  advances; turning a kind back on does a full re-pull of that kind (cursor reset for that pass).
- **Secrets.** The 32-byte seed and the server address. Android: stored encrypted with an Android Keystore key
  (AES-GCM, platform API, no library). Web: IndexedDB (known weakness, same-origin script; accepted in ADR 0008).
- **QR payload:** `notae-sync:1:<server url>#<64 hex seed>`, encoded with `qrcode` to a module matrix the hosts
  draw; scanning hands grayscale frames to `rqrr` in the core. Join from QR fills both the address and the code.
- **API** (UniFFI and `notae-web`): `sync_status()`, `sync_create(server) -> words`, `sync_join(server, words)`,
  `sync_words()`, `sync_qr() -> matrix`, `sync_decode_qr(gray, w, h) -> Option<payload>`, `sync_set_kinds(…)`,
  the request/response round, `sync_leave()`, `sync_delete_chain()` (a round that sends `DELETE`).

### Android

- Settings → **Sync** card: off state (address field + Create / Join / Scan), on state (status line, Sync now,
  per-type switches with Sync everything, Show code / Show QR, Turn off, Delete data on the server).
- Camera: a small Camera2 preview screen feeding the Y plane to the core every few frames; `CAMERA` permission
  requested at tap; denial falls back to typing words.
- Triggers: `ON_START` of the process lifecycle (throttled to once per 3 min), a 5 s debounce after a local
  change, Sync now. Requests on `Dispatchers.IO` through a sync-only request function (see HTTP below).

### Web

- The same card in the three looks; camera via `getUserMedia` on a `<video>`, frames to the Worker → core.
- `fetch` from the Worker with `redirect: "error"`. The CSP already allows `connect-src https:`.
  `camera=()` in the deployed `Permissions-Policy` must become `camera=(self)` (part of the pending CSP change B).

### Server and infra

- Server binary unchanged except what the client wiring finds. Containerfile in `apps/notae-sync-server/`.
- Separate c2yz-infra plan (quadlet, volume, Traefik router + buffering middleware on bastion, DNS, backups,
  Gatus check), executed only after the maintainer's go.

### Rulings after the builder check (designer's calls unless marked)

- **Chain lifecycle.** Create pushes the settings record at once, so the chain exists from the first second.
  Join on a `404` fails with "No sync data for this code on this server" and changes nothing locally.
  Delete on the server: the server keeps a small `deleted_chains` row (chain id, time) and answers every later
  request for that chain with `410 {"error":"deleted"}`; it never recreates a deleted chain. A device that gets
  `410` turns sync off, keeps its data and says "Sync data was deleted from the server". A `404` during normal
  sync (cannot happen after Create) is shown as an error and retried later, never acted on.
- **Joining with local data: union.** Items that exist only on the joining device are pushed; items on both sides
  are merged by `modified`. Existing local items with no time yet get `modified = 0`, so on the first sync the
  chain's copy of the same item wins and local-only items are kept. Nothing is deleted by joining.
- **Relink** (a piece rekeyed because its key is missing and its path matches) changes local data only and writes
  the record under the new key; it never writes a tombstone for the old key. Tombstones come only from deletions
  the user made.
- **Times.** Envelope `modified` is unix ms. `Set.modified` stays in seconds for display order; the sync layer
  keeps its own per-record ms time in `sync-state.json` changes and in new store fields. `last_opened_item` of a
  set is device-local and does not sync. `Kind::Recent` docs in `notae-sync` change to one record per score.
- **HTTP.** Sync has its own request path on both hosts: GET/POST/DELETE with a body, no redirects followed
  (a redirect is an error, so the bearer token never goes to another host), the library link's timeouts and user
  agent only.
- **Local testing.** Android debug builds get a debug-only network security config allowing cleartext to
  `10.0.2.2` and `localhost` (with `adb reverse`); release builds allow only `https://`. The address check
  accepts `http://` for `localhost`, `127.0.0.1` and `10.0.2.2`. On the web, loopback works in the `test`/`e2e`
  vite modes; plain `vite dev` against a local server is not supported.
- **Permissions-Policy.** The prepared (not yet deployed) app.notae nginx config in
  `~/work/c2yz.com/notae-app/nginx/default.conf` has `camera=()`; it becomes `camera=(self)` before deploy.
- **Language on the web (maintainer, 2026-12-14):** the web app gains a Language choice in Settings (System default /
  English / Polski), stored like Android's and synced in the settings record; "System default" follows
  `navigator.languages` as today.

## Testing

- Rust: store↔record mapping per kind, merge rules (newer wins, tombstones, ties), per-kind switches, settings
  record, recent trimming, the request/response state machine against an in-process server (as `two_devices.rs`),
  QR encode→decode round trip, wrong code → 404 handled without local changes.
- Android: unit tests for the Sync card states, Roborazzi baselines for the card (off/on, light/dark), the
  `notae-ui-verify` walk on tablet and phone.
- Web: unit tests for the Worker round, Playwright e2e against a local `notae-sync-server` (two browser contexts
  converge).
- Final: the P9 test against `sync.notae.c2yz.com`.

## Left to the builder

Layout details of the Sync card within the house style; exact debounce/throttle values within the ranges above;
how the Camera2 preview is drawn; error message wording (plain, Polish and English).
