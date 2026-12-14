# Sync server prototype — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** The server half of a Brave-style sync chain (no accounts, a 24-word sync code, encrypted records the server cannot read) and the shared crypto crate, running locally only.

**Architecture:** `crates/notae-sync` is a pure library (no I/O, builds for `wasm32-unknown-unknown`): the sync code (BIP-39 English, vendored), HKDF key derivation, record ids, XChaCha20-Poly1305 seal/open, the plaintext envelope and the JSON wire types. `apps/notae-sync-server` is an HTTP loop (`tiny_http`, then `std::net` after Task 8) around a pure `handle(&mut Store, &Request) -> Response`, storing records in SQLite through `rusqlite`. The server uses `notae-sync` for the wire types and hex only.

**Tech Stack:** Rust 1.98.1; new crates (maintainer OK, 2026-12-13): `hmac 0.13`, `hkdf 0.13`, `chacha20poly1305 0.11` (`default-features = false`, `alloc`), `tiny_http 0.12` (server only; dropped in Task 8); reused: `rusqlite`, `serde`, `serde_json`, `sha2 0.11`, `thiserror`, `getrandom 0.4` (`wasm_js` on wasm32).

**Spec:** `docs/superpowers/specs/2026-12-13-sync-server-prototype-design.md`.

**Scope:** In: both crates, tests, a wasm32 gate, `docs/sync-server.md`, ADR 0008 (Proposed), the spec's open questions answered. Out: deployment, client wiring (Android and web untouched), QR join, Polish words.

## Global Constraints

- No `unsafe`, no `unwrap`/`expect` in production code (tests may), workspace lints inherited.
- No new crate beyond the four above. The sync crate is in no app's dependency tree, so `third_party_licenses.txt` and `rust-licenses.txt` do not change; the vendored word list carries its MIT notice in its file header.
- Gates: `scripts/check.sh fast` after each task, `ANDROID_HOME=~/Android/Sdk scripts/check.sh full` at the end. Conventional Commits, scope `sync`; no attribution lines.

## Rulings (calls the spec does not settle)

- **Ruling: a write with `base > 0` for a record the server does not have** is a conflict with `version: 0` and no `blob` (the client treats it as "the server has nothing", so its own copy wins and it writes again with `base: 0`).
- **Ruling: a push that would pass a chain limit** (64 MiB or 20 000 records) is rolled back whole and answered `413`; a blob over 1 MiB or more than 100 records is refused before the transaction.
- **Ruling: `limit`** defaults to 500 and is clamped to 1..=500; a `since` or `limit` that is not a number is `400`.
- **Ruling: a malformed chain id or token** (not 64 lowercase hex) is `400` for the chain and `401` for the token; a missing `Authorization` is `401`; a storage error is `500 {"error": "internal"}`.
- **Ruling: unknown paths and methods** are `404 not_found`.
- **Ruling: the server's flags** default to `--listen 127.0.0.1:8787 --db sync.sqlite`.

---

### Task 1: `notae-sync` skeleton, hex and the sync code (BIP-39)

**Files:** Create `crates/notae-sync/{Cargo.toml,src/lib.rs,src/hex.rs,src/code.rs,src/wordlist.rs}`; modify root `Cargo.toml` (member).

- [ ] Write failing tests: BIP-39 vectors (`00…00` → `abandon ×23 art`, `7f…7f` → `legal winner … title`, `80…80` → `letter advice … bless`, `ff…ff` → `zoo ×23 vote`, plus the Trezor 256-bit vector `68a79eac…` → `hamster diagram …`), round trip of a random seed, wrong word count, unknown word, bad checksum, parse tolerates case and extra whitespace; hex round trip and refusal of odd length, uppercase and non-hex.
- [ ] Implement `SyncCode::{generate, from_seed, seed, words, parse}` (11-bit groups over `seed || sha256(seed)[0]`), `hex::{encode, decode}`, the vendored list as `[&str; 2048]`.
- [ ] `cargo test -p notae-sync`; commit `feat(sync): add the sync code as 24 BIP-39 words`.

### Task 2: Chain keys (HKDF) and record ids (HMAC)

**Files:** Create `crates/notae-sync/src/keys.rs`.

- [ ] Failing tests: HKDF-SHA256 RFC 5869 test case 1 through the same helper; a fixed vector for the all-zero seed (computed independently with Python's `hmac`), the four keys pairwise distinct; `record_id` stable, separated by kind and by the `0x00` byte (`("set","ab")` ≠ `("seta","b")`), 64 hex.
- [ ] Implement `ChainKeys::derive(&SyncCode)` with `salt = "notae-sync v1"` and `info` `chain-id`/`auth`/`record-id`/`encrypt`; `chain_id()`, `auth_token()` as hex; `record_id(kind, natural_key)`.
- [ ] Commit `feat(sync): derive the chain keys and record ids`.

### Task 3: Seal and open (XChaCha20-Poly1305 with AAD) and the envelope

**Files:** Create `crates/notae-sync/src/record.rs`.

- [ ] Failing tests: round trip; a changed byte anywhere fails; the blob opened under another record id or another chain fails (AAD); a short blob fails; two seals differ (random nonce); envelope JSON matches the spec's shape (tombstone has no `data`); `Envelope::wins_over` (newer `modified` wins, tie goes to the server).
- [ ] Implement `ChainKeys::{seal, open}` (`nonce(24) || ciphertext+tag`, `AAD = "notae-sync v1" || chain id || record id`), `Kind`, `Envelope`.
- [ ] Commit `feat(sync): seal and open records`.

### Task 4: Wire types and the wasm32 gate

**Files:** Create `crates/notae-sync/src/wire.rs`; modify `scripts/check.sh`, `.github/workflows/ci.yml`, `docs/engineering-standards.md`.

- [ ] Failing tests: `PushResult` serializes as `{"id","status":"ok","version"}` / `{"id","status":"conflict","version","blob"}`; pull response and push request round trip.
- [ ] Implement `PullResponse`, `PulledRecord`, `PushRequest`, `PushRecord`, `PushResponse`, `PushResult`, `ErrorBody`, `Health`.
- [ ] Add `cargo check -p notae-sync --target wasm32-unknown-unknown` to `check.sh`, CI and the standards' gate list.
- [ ] Commit `feat(sync): add the wire types and check the crate for wasm32`.

### Task 5: Server store and `handle()`

**Files:** Create `apps/notae-sync-server/{Cargo.toml,src/lib.rs,src/store.rs,src/main.rs}`; modify root `Cargo.toml`.

- [ ] Failing tests on an in-memory store: health; first write creates the chain; read of an unknown chain `404`; wrong or missing token `401`; malformed chain `400`; pull pagination (`limit`, `more`, `cursor`, `since`); compare-and-set conflict returns the current blob; stale `base` for a missing record; per-record results within one push; blob over 1 MiB, more than 100 records, body over 8 MiB and chain over 20 000 records / 64 MiB give `413`; `DELETE` removes chain and records, then reads are `404` and a new token may recreate it.
- [ ] Implement `Store::{open, in_memory}` (schema, WAL), `Request`, `Response`, `handle`.
- [ ] Commit `feat(sync): serve records from SQLite`.

### Task 6: HTTP loop, binary and the end-to-end test

**Files:** modify `apps/notae-sync-server/src/{lib.rs,main.rs}`; create `apps/notae-sync-server/tests/two_devices.rs`.

- [ ] Failing test: server on `127.0.0.1:0`; devices A and B join one code; A pushes a favorite and a note, B pulls them and opens them; both edit the note offline, A wins the race, B gets a conflict, keeps the newer `modified`, pushes again with the new `base`; both converge on the same plaintext; a third code reads `404` and cannot open A's blobs. Raw HTTP over `std::net::TcpStream`.
- [ ] Implement `serve(server, store, threads)` (one `Mutex<Store>`, body read capped at 8 MiB + 1) and `main` with `--listen`/`--db`.
- [ ] Commit `feat(sync): run the sync server over HTTP`.

### Task 7: Docs and gates

**Files:** Create `docs/sync-server.md`, `docs/adr/0008-end-to-end-encrypted-sync.md`; modify the spec (open questions answered, status), `README.md` (link).

- [ ] Write the run-locally guide with `curl` for two devices and the test client.
- [ ] `cargo deny check`; `ANDROID_HOME=~/Android/Sdk scripts/check.sh full`.
- [ ] Commit `docs(sync): run the sync server locally`.

### Task 8: Security review fixes

**Files:** `apps/notae-sync-server/src/{http.rs,store.rs,lib.rs,main.rs}`, `crates/notae-sync/src/wire.rs`; tests `apps/notae-sync-server/tests/{http.rs,handle.rs}`; `docs/sync-server.md`, the spec.

- [ ] Failing tests: a push naming one id twice is `400`; conflict blobs stop at `Limits::conflict_bytes` (later conflicts have no `blob`); a silent body and a slow head get `408` within the deadline; a stalled client does not block the only worker past the deadline; `GET`/`DELETE` with a body, `POST` without `Content-Length`, chunked, or over the limit are answered without reading a body.
- [ ] Replace `tiny_http` (no socket or timeout access) with an HTTP/1.1 loop on `std::net` with read/write timeouts and a request deadline; `PushResult::Conflict.blob` becomes optional.
- [ ] Document Traefik's body buffering for production.
- [ ] Commits `fix(sync): refuse repeated ids in a push and cap conflict blobs per response`, `fix(sync): bound slow clients with socket timeouts and a request deadline`.
