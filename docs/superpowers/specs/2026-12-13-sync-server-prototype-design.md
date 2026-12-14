# Sync server prototype: end-to-end encrypted, no accounts

- **Status:** Approved as a local prototype, 2026-12-13 (maintainer decisions below); built in `crates/notae-sync` and `apps/notae-sync-server` ([`docs/sync-server.md`](../../sync-server.md)); [ADR 0008](../../adr/0008-end-to-end-encrypted-sync.md) Proposed
- **Supersedes (once accepted):** "Cloud sync, accounts …" in `ROADMAP.md` (Not in scope), ADR 0006 item 2 ("no sync"), and the network line of ADR 0005 item 2 (see [ADR draft](#adr-draft-0008-end-to-end-encrypted-sync))
- **Model:** Brave Sync v2

## Intent

Notae's own data (favorites, sets with their set notes, score notes, drawings, recent) lives on one device and moves only through the export file and `.notae-set` files. This prototype builds the **server half** of a sync chain in the Brave style: no accounts, devices join a chain by entering one sync code, and the server keeps only encrypted records it cannot read. The clients are not wired in yet; the client-side crypto is built as a separate crate so both apps can share it later.

## Goals

- A small HTTP server that stores and serves opaque, versioned records per chain.
- A pure Rust crate with the sync code, key derivation, record encryption and wire types, which builds for Android and for `wasm32-unknown-unknown`.
- The smallest set of new dependencies (see [Dependencies needed](#dependencies-needed)).

## Not goals

- No library PDFs, thumbnails, the index or `ui-prefs.txt` (they are per device).
- No accounts, e-mail, passwords, recovery, or device list and removal (Brave's device list comes later, as one more record kind).
- No client UI, no background sync, no push notifications; the clients poll when the app comes to the foreground.
- No hiding of record sizes, counts or timing from the server (no padding, no dummy traffic).
- No server-side merging: the server never sees plaintext.

## How Brave Sync v2 works (what we copy and what we drop)

Brave generates a 32-byte random seed and shows it as 24 BIP-39 words (or a QR code). From the seed it derives an Ed25519 key pair: the public key is the chain's id on the server, and the client signs a timestamp token for each request. The data is encrypted by Chromium's sync engine with the seed as its custom passphrase, so the server (`go-sync`) stores only encrypted entities with server-assigned versions, and clients fetch "updates since" a progress marker.

We copy: the seed as 24 words, the chain id derived from the seed, the server holding only ciphertext, server versions and a "since" cursor. We drop: Ed25519 request signing (a derived bearer token over TLS is enough and needs no signature crate) and Chromium's Nigori/scrypt layer (the seed has 256 bits of entropy, so no password hashing is needed).

## Threat model

- **Protected:** contents of every record, which scores (content keys) a user has, set names, notes, drawings, and record kinds. The server operator and anyone with a copy of its database see only random-looking ids and ciphertext.
- **Not protected:** the number and size of records, when each device syncs, client IP addresses (seen by Traefik), and that a chain exists.
- **Trusted:** the devices that hold the sync code. Anyone with the 24 words can read and write the chain; there is no revocation except "Delete the chain" and starting a new one.
- **Server misbehaviour:** it can drop, withhold or roll back records (a denial of service), but cannot forge, alter, or move a record to another id or chain without the AEAD failing.

## Sync code and key derivation

1. **Seed:** 32 random bytes from the OS (`getrandom`).
2. **Sync code:** the seed as 24 words of the BIP-39 English list (256 bits + an 8-bit SHA-256 checksum = 24 × 11 bits). Joining a chain means typing or pasting the words; a bad checksum is refused before any request. No BIP-39 passphrase and no PBKDF2 stretching: the seed is already uniformly random.
3. **Keys:** HKDF-SHA256 with `ikm = seed`, `salt = "notae-sync v1"`, and one 32-byte output per `info`:

| `info` | Name | Use |
| --- | --- | --- |
| `chain-id` | chain id | the chain's public name in URLs (64 hex) |
| `auth` | auth token | `Authorization: Bearer <64 hex>`; the server stores only its SHA-256 |
| `record-id` | id key | HMAC-SHA256 key that turns a natural key into a record id |
| `encrypt` | encryption key | XChaCha20-Poly1305 key for record payloads |

The four keys are independent: knowing the chain id and auth token (as the server does) reveals nothing about the id key or the encryption key.

## Record model

A **record** is one encrypted, versioned piece of the user's data. The server sees `{id, version, blob}`.

| Kind | Natural key | Plaintext `data` | Today's store |
| --- | --- | --- | --- |
| `favorite` | content key | `PieceRef` + `starred` (unix ms, for the newest-first order) | `favorites.json` |
| `set` | set id | the whole `Set` (name, date, description, items with set notes, text notes) | `sets.json` |
| `score_note` | content key | `ScoreNote` | `score-notes.json` |
| `drawing` | `<set id>/<item id>` | `Overlay` | `overlays/<set>/<item>.json` |
| `recent` | device id (random, per install) | that device's list of `{key, path, opened}` | `recent.txt` |

- **Record id:** `hex(HMAC-SHA256(id key, kind || 0x00 || natural key))`. Stable on every device, opaque to the server (it hides the kind and the content key).
- **Plaintext:** JSON `{"schema": 1, "kind": …, "key": <natural key>, "modified": <unix ms, device clock>, "deleted": false, "data": …}`. The natural key travels inside, so a device can tell which item a pulled record (a tombstone too) is; opening checks that `kind` and `key` make the record id, so a record cannot be moved under another key. A deletion is the same record with `"deleted": true` and no `data` (a tombstone), encrypted like any other, so the server cannot tell a deletion from an edit. Deleting a set also writes tombstones for its drawings.
- **Blob:** `nonce (24 bytes) || XChaCha20-Poly1305 ciphertext+tag`, with a fresh random nonce and `AAD = "notae-sync v1" || chain id || record id`. The AAD stops the server from swapping blobs between ids or chains.
- **Recent** is one record per device so it never conflicts; each device shows the newest 30 across all `recent` records.

### Versions and conflicts: a server sequence, compare-and-set, newest `modified` wins

Each chain has one counter. Every accepted write sets the record's `version` to the next value, so a version is both the record's revision and the chain's change cursor: a device pulls "everything with `version > cursor`" without trusting any clock. A write carries `base` (the version the device last saw, 0 for a new record); the server accepts it only if the record's current version equals `base`, else it answers with the current record. The client then keeps whichever side has the newer `modified` (ties go to the server copy) and, if that is its own, writes again with the new `base`.

Why not a device clock alone: tablets in a choir loft have wrong clocks, and a cursor built from device time skips changes. Why not plain arrival order: an offline tablet coming back would silently overwrite newer edits. The device clock only breaks real conflicts on one record, where the records are small (one favorite, one note, one set), so a wrong clock can lose at most one concurrent edit of one item.

## HTTP API

JSON over HTTPS (TLS ends at Traefik; the server listens on `127.0.0.1`). Binary values are lowercase hex. Every `/v1/chains/{chain}` request needs `Authorization: Bearer <auth token>`; the first authenticated write creates the chain and stores `SHA-256(token)` (trust on first use; chain ids are 256-bit, so they cannot be guessed). A wrong token is `401`, an unknown chain on read is `404`.

| Method and path | Request | Response |
| --- | --- | --- |
| `GET /v1/health` | none | `200 {"ok": true}` |
| `GET /v1/chains/{chain}/records?since=<u64>&limit=<≤500>` | none | `200 {"records": [{"id", "version", "blob"}], "cursor": <u64>, "more": bool}` |
| `POST /v1/chains/{chain}/records` | `{"records": [{"id", "base", "blob"}]}` (≤ 100) | `200 {"results": [{"id", "status": "ok", "version"} \| {"id", "status": "conflict", "version", "blob"}]}` |
| `DELETE /v1/chains/{chain}` | none | `204`; removes the chain and all its records ("Leave and delete sync data") |

- `cursor` is the highest version returned (or `since` when there is nothing new); the client stores it after applying the page.
- A `POST` is one SQLite transaction; each record succeeds or conflicts on its own.
- **Limits** (constants, `413` when exceeded): 1 MiB per blob, 8 MiB per request body, 64 MiB and 20 000 records per chain. Rate limiting stays with Traefik and CrowdSec.
- Errors: `{"error": "<code>"}` with `400 bad_request`, `401 unauthorized`, `404 not_found`, `413 too_large`.

## Storage

One SQLite file through `rusqlite` (already a workspace dependency, bundled):

```sql
CREATE TABLE chains  (chain BLOB PRIMARY KEY, auth_hash BLOB NOT NULL, seq INTEGER NOT NULL,
                      bytes INTEGER NOT NULL, created INTEGER NOT NULL);
CREATE TABLE records (chain BLOB NOT NULL, id BLOB NOT NULL, version INTEGER NOT NULL,
                      blob BLOB NOT NULL, PRIMARY KEY (chain, id));
CREATE INDEX records_by_version ON records (chain, version);
```

WAL mode. Only the latest version of each record is kept; tombstones stay (a prototype has no garbage collection). Plain files were considered and rejected: compare-and-set and the per-chain counter need transactions.

## Where the code goes

- **`crates/notae-sync`** (library, no I/O, builds for `wasm32-unknown-unknown`): `SyncCode` (seed ↔ 24 words, the BIP-39 English list vendored as a `&[&str; 2048]`), `ChainKeys` (the HKDF step), `record_id`, `seal`/`open`, the plaintext envelope, and the wire types (`serde`) shared with the server.
- **`apps/notae-sync-server`** (binary): `tiny_http` request loop on a small thread pool, one `Mutex<rusqlite::Connection>`, routing in a pure `handle(Request) -> Response` function so tests need no socket. Flags: `--listen 127.0.0.1:8787 --db /var/lib/notae-sync/sync.sqlite`. It depends on `notae-sync` for the wire types only.
- Both join the workspace `members` and inherit the lints (`unsafe_code = "forbid"`, no `unwrap`/`expect` outside tests).

**Client side (later, in the core):** everything in `notae-sync`. The core turns its stores into records, seals and opens them, keeps `sync-state.json` (chain id, cursor, per-record `base` and last pushed hash) in `DataFiles`, and merges pulled records into the stores. The core stays sans-I/O: it produces request bodies and consumes responses, and the hosts send them (Kotlin's HTTP code as for the library link, `fetch` in the web Worker). The seed is stored in the Android Keystore-wrapped preferences and, on the web, in IndexedDB (a known weakness: same-origin script can read it).

**Server side:** only routing, authentication by token hash, compare-and-set, limits and storage. No crypto beyond SHA-256 of the token (`sha2`, already used).

## Testing plan

- `notae-sync` unit tests: the BIP-39 test vectors (all-zero and known seeds → words → seed), checksum rejection, HKDF against a fixed vector, `seal`/`open` round trip, open fails on a changed byte, wrong record id or wrong chain (AAD), `record_id` stable and kind-separated.
- Server tests on `handle()` with an in-memory SQLite: first write creates the chain, wrong token `401`, pull pagination and cursor, compare-and-set conflict returns the current blob, limits give `413`, `DELETE` removes everything.
- One end-to-end test: start the server on an ephemeral port, two simulated devices with the same code push, conflict, resolve by `modified`, and converge; a third code sees nothing. HTTP in the test is a few lines over `std::net::TcpStream`, not a client crate.
- Gates: `scripts/check.sh` as usual, plus `cargo check -p notae-sync --target wasm32-unknown-unknown`, `cargo deny check` (licenses of the new crates), and the coverage floor.

## Wiring into the clients later

1. Core: map stores ↔ records, `sync-state.json`, a `SyncPlan` (what to push, how to merge a pull), behind the existing `DataFiles`; favorites gain a `starred` time and recent an `opened` time.
2. UniFFI and `notae-web` bindings for "start a chain", "join with a code", "sync now", "leave".
3. Android: Settings → Sync (show the 24 words, later a QR code), sync on foreground at most every few minutes; Play Data safety, `PRIVACY.md` and README updates.
4. Web: the same screen in the three looks; `connect-src` for the sync host.
5. Hosting on the c2yz infrastructure behind Traefik (`sync.notae.c2yz.com`), with backups of the SQLite file.

## Dependencies needed

Already in `Cargo.lock` and reused: `rusqlite 0.43` (server storage), `serde`/`serde_json` (wire format, envelope), `sha2 0.11` (token hash, BIP-39 checksum), `thiserror`, `getrandom 0.4.3` (new direct edge only, see below).

New crates (each needs the maintainer's OK). The RustCrypto ones are the releases on `digest 0.11`, the line `sha2 0.11` already uses, so no second `digest` enters the tree:

| Crate | Version | In | Why | Brings in (not in the lock today) |
| --- | --- | --- | --- | --- |
| `hmac` | 0.13 | `notae-sync` | record ids; HKDF is built on it | nothing new (`digest`, `crypto-common` already there) |
| `hkdf` | 0.13 | `notae-sync` | the four keys from the seed (RFC 5869), not hand-written | nothing beyond `hmac` |
| `chacha20poly1305` | 0.11, `default-features = false`, `features = ["alloc"]` | `notae-sync` | XChaCha20-Poly1305 record encryption; pure Rust, works on wasm32, 24-byte nonces safe to pick at random | `aead`, `chacha20`, `poly1305`, `cipher`, `universal-hash`, `inout` |
| `getrandom` | 0.4 (already locked at 0.4.3, via `tempfile`) | `notae-sync` | the seed and the nonces; the `wasm_js` feature for the browser | nothing new (`wasm-bindgen`, `js-sys` already there) |
| `tiny_http` | 0.12, no default features | `notae-sync-server` only | a blocking HTTP/1.1 server without an async runtime | `ascii`, `chunked_transfer`, `httpdate` (`log` already there) |

Deliberately not added: `bip39` (the 2048-word list is vendored and the encoding is ~40 lines with `sha2`), `argon2`/`pbkdf2`/`scrypt` (the seed is random, not a password), `ed25519-dalek` (bearer token instead of signatures), `axum`/`hyper`/`tokio` runtime (far larger for a prototype), any HTTP client (the hosts do the I/O), `base64`/`hex` (a small hex helper, as `sets.rs` already formats hashes).

## Open questions for the maintainer (answered 2026-12-13)

1. **The word list:** vendor the BIP-39 English list (check its license and add it to the notices) or take the `bip39` crate instead. English words only, as Brave does, or a Polish list too?
   **Answer:** vendored, English only; Polish words later. BIP-39 is under the MIT License (its header: `License: MIT`); the notice is in the header of `crates/notae-sync/src/wordlist.rs`, with the source URL and the SHA-256 of `english.txt`. `notae-sync` is in no app's dependency tree yet, so neither `third_party_licenses.txt` nor `rust-licenses.txt` changes; when an app takes it in, its `about.hbs`/`about-web.hbs` must carry the word list's notice (cargo-about does not see vendored files).
2. **`getrandom` on wasm32:** confirm that `wasm_js` alone selects the browser backend in 0.4; if it still needs `--cfg getrandom_backend="wasm_js"`, `build-wasm.sh` sets it, or the host passes random bytes in.
   **Answer:** confirmed from `getrandom` 0.4.3's source: on `wasm32-unknown-unknown` the `wasm_js` feature alone selects the backend, no `--cfg`. `notae-sync` enables it for `target_arch = "wasm32"` only, and `scripts/check.sh` and CI run `cargo check -p notae-sync --target wasm32-unknown-unknown`.
3. **Join flow:** typing 24 words on a tablet is slow; a QR code (Brave's way) needs a scanner on Android later.
   **Answer:** no QR join in the prototype; words only. Client wiring comes later.
4. **Hosting and retention:** whether chains untouched for, say, a year are deleted.
   **Answer:** not decided: the prototype runs locally only (tests and `cargo run`), with no deployment.

Also decided: the new crates `hmac 0.13`, `hkdf 0.13`, `chacha20poly1305 0.11` (`default-features = false`, `alloc`) and `tiny_http 0.12` (server only) are approved, and no other. Building them showed two more transitive crates than the table above lists: `ctutils` and `cmov` (MIT OR Apache-2.0, RustCrypto's constant-time helpers), which `digest 0.11` takes in once `hmac` enables its `mac` feature.

Changed after the security review (2026-12-13): **`tiny_http` was dropped.** It exposes neither the accepted socket nor a timeout, so a client that stalls mid-request holds a worker forever. The server now has its own HTTP/1.1 loop on `std::net` (about 150 lines: one request per connection, socket read and write timeouts, a 10-second deadline for the whole request, a 16 KiB head, `Content-Length` only, bodies refused before reading on `GET`/`DELETE`, chunked or over 8 MiB). In production Traefik buffers request bodies (`buffering` middleware, `maxRequestBodyBytes`). Two API rulings came from the same review: a push naming one record id twice is `400`, and a push response carries at most 4 MiB of conflict blobs; past that, and for a record the server does not have, a conflict has no `blob` (the device pulls the record). See `docs/sync-server.md`.

## ADR draft: 0008. End-to-end encrypted sync

- **Status:** Proposed (2026-12-13)
- **Supersedes:** "Cloud sync, accounts" in `ROADMAP.md` Not in scope; ADR 0006 item 2 ("no server-side data, no accounts, no sync") for the user's own data; ADR 0005 item 2 ("the only network use is the library link"), adding the sync host the user turns on.
- **Context:** the schola uses Notae on tablets, phones and the web app; favorites, sets, notes and drawings move only by export files today.
- **Decision:** an optional Brave-style sync chain: no accounts; a 24-word sync code from which the chain id, an auth token and the encryption keys are derived; records encrypted on the device with XChaCha20-Poly1305; a server that stores opaque blobs with a per-chain sequence and compare-and-set. Library PDFs never sync. Without a chain, Notae makes no sync request.
- **Consequences:** a server to run and back up; `PRIVACY.md`, README, the Play Data safety form and the glossary change ("sync" gains a meaning; the Scan entry's "Avoid: sync" stays); losing every device and the code loses the synced copy; anyone with the code has full access.
