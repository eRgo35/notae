# The sync server prototype

A local prototype of end-to-end encrypted sync, in the style of Brave Sync v2: no accounts, a chain
joined with a 24-word sync code, and a server that stores only records it cannot read. The Android app uses it from 0.18.0, and the web app too. Notae has no default server: you run
this one and type its address in the app. The design is
[`docs/superpowers/specs/2026-12-13-sync-server-prototype-design.md`](superpowers/specs/2026-12-13-sync-server-prototype-design.md)
and [`2026-12-14-sync-clients-design.md`](superpowers/specs/2026-12-14-sync-clients-design.md);
the decision is [ADR 0008](adr/0008-end-to-end-encrypted-sync.md) (Accepted).

- **`crates/notae-sync`**: the sync code (the BIP-39 English word list, vendored under its MIT
  license in `src/wordlist.rs`), the chain keys (HKDF-SHA256), record ids (HMAC-SHA256), sealing
  and opening records (XChaCha20-Poly1305 with the chain and record id as associated data), the
  plaintext envelope and the JSON wire types. No I/O; it builds for `wasm32-unknown-unknown`.
- **`apps/notae-sync-server`**: a small HTTP/1.1 loop on `std::net` (one request per connection,
  four workers) around `handle()`, storing records in one SQLite file. A second table, `deleted_chains` (chain id, time), remembers
  chains deleted with `DELETE`: every later request for one is `410 {"error":"deleted"}`, and a push
  never recreates it. A device that gets `410` turns sync off and keeps its data.

## Run it

```sh
cargo run -p notae-sync-server -- --listen 127.0.0.1:8787 --db /tmp/notae-sync.sqlite
```

Both flags are optional (defaults `127.0.0.1:8787` and `sync.sqlite` in the current folder). It
speaks plain HTTP: in a deployment TLS ends in front of it.

## Container

`apps/notae-sync-server/Containerfile` builds the server for amd64 and arm64 (the build context is the
repository root; the second arch needs `qemu-user-static`). It runs as user 65532, keeps its database
in the volume `/var/lib/notae-sync` and listens on 8787; bind the published port to loopback and let
Traefik end TLS. The server does not handle `SIGTERM` as PID 1, so run it with an init process
(`--init`, or `RunInit=true` in a quadlet); SQLite commits each request, so stopping it loses nothing.
Build on the target host (`podman build` natively on arm64) when `qemu-user-static` is missing.

```sh
podman build --ignorefile apps/notae-sync-server/Containerfile.containerignore \
  --platform linux/amd64,linux/arm64 --manifest notae-sync-server \
  -f apps/notae-sync-server/Containerfile .
podman run --rm --init -p 127.0.0.1:18787:8787 -v notae-sync:/var/lib/notae-sync notae-sync-server
curl -s http://127.0.0.1:18787/v1/health   # {"ok":true}
```

## Calls from the web app

The web app runs on another origin, so the server answers a browser's preflight (`OPTIONS`, any path) with `204`
and puts `Access-Control-Allow-Origin: *` on every answer. That gives no access to
existing chains: the bearer token is their only key, and a browser never sends it by itself. Creating a chain is open
to anyone, so any web page can now make its visitors' browsers create chains, as curl always could: limit the request
rate at the proxy and watch the disk. A proxy in front must pass `OPTIONS` through and not add a second
`Access-Control-Allow-Origin`.

## Slow and oversized clients

Each request must arrive whole, head and body, within 10 seconds; the socket's read timeout
follows that deadline, so a client that stalls or trickles bytes holds a worker for at most that
long and then gets `408 {"error":"timeout"}`. A body is refused before any of it is read: on `GET`
and `DELETE` (`400`), a `POST` without `Content-Length` or with `Transfer-Encoding` (`400`), and a
`Content-Length` over 8 MiB (`413`). The head may be at most 16 KiB.

With four workers, a handful of slow clients can still delay everyone else by up to the deadline.
In production the proxy in front must absorb them: Traefik's `buffering` middleware with
`maxRequestBodyBytes: 8388608` (and `memRequestBodyBytes` to taste) reads the whole body before
forwarding it, so the server only ever sees complete requests from Traefik, plus Traefik's own
`respondingTimeouts` on the entry point.

## Try two devices with curl

A device turns its sync code into the chain id and the auth token (`ChainKeys::derive`). For a
quick try, use the code whose keys are a test vector in `crates/notae-sync/src/keys.rs`: the
all-zero seed, `abandon` × 23 then `art`. Everyone knows this code, so never sync real data with it.

```sh
S=http://127.0.0.1:8787
CHAIN=4ba11f706df0d491add12cc5a551bf30b8b2cca1c8d2f3eab53d6939cba71831
AUTH="Authorization: Bearer 568b6685e3a8fa9154450094ec83054f36c0de4ccff2e6c2b33079f40dd1a58e"
ID=60a581adbc7152fc4e3d19dcd1fb48944c43a770a19cb2ef58be77a42d04d18b  # record_id("favorite", "abc")

curl -s $S/v1/health                                  # {"ok":true}
curl -s -H "$AUTH" $S/v1/chains/$CHAIN/records        # {"error":"not_found"}: no chain yet

# Device A writes a new record (base 0): the first write creates the chain.
curl -s -H "$AUTH" -d '{"records":[{"id":"'$ID'","base":0,"blob":"00ff"}]}' $S/v1/chains/$CHAIN/records
# {"results":[{"status":"ok","id":"60a5…","version":1}]}

# Device B, which has not pulled yet, writes the same record from base 0: a conflict, with the
# server's copy, which B opens, merges by `modified` and writes again with base 1.
curl -s -H "$AUTH" -d '{"records":[{"id":"'$ID'","base":0,"blob":"0102"}]}' $S/v1/chains/$CHAIN/records
# {"results":[{"status":"conflict","id":"60a5…","version":1,"blob":"00ff"}]}

# Either device pulls what changed since its cursor.
curl -s -H "$AUTH" "$S/v1/chains/$CHAIN/records?since=0&limit=500"
# {"records":[{"id":"60a5…","version":1,"blob":"00ff"}],"cursor":1,"more":false}

# "Leave and delete sync data". The chain is remembered as deleted: every later request for it
# (any method, any token) is 410 {"error":"deleted"}, and a push never recreates it.
curl -s -o /dev/null -w '%{http_code}\n' -X DELETE -H "$AUTH" $S/v1/chains/$CHAIN   # 204
```

The blobs above are placeholders: the server never looks inside a blob, so curl can store any hex.
Real blobs are `ChainKeys::seal_envelope` output: the sealed JSON envelope
`{"schema": 1, "kind": …, "key": <natural key>, "modified": <unix ms>, "deleted": false, "data": …}`
(a tombstone has `"deleted": true` and no `data`). `ChainKeys::open_envelope` refuses an envelope
whose `kind` and `key` do not make the record id it was stored under.

## The test client

`apps/notae-sync-server/tests/two_devices.rs` is a complete client in about a hundred lines: it
starts the server on an ephemeral port, joins two devices with one generated code, seals and pushes
records, resolves conflicts by the newer `modified` (ties go to the server), pulls in pages, checks
that both devices end with the same records, and that a third code gets `404`, a deleted chain `410`, and cannot open the
chain's blobs. Run it, and the server's other tests (in-memory SQLite), with

```sh
cargo test -p notae-sync -p notae-sync-server
```

## Rulings the design left open

- A write with `base > 0` for a record the server does not have is a conflict with `version: 0` and
  no `blob`: the device's copy wins and it writes again from `base: 0`.
- The database stops growing at 4 GiB; a push past that fails with `500 {"error":"internal"}`.
- A push that would pass a chain limit (64 MiB or 20 000 records) is rolled back whole and answered
  `413`; a blob over 1 MiB, more than 100 writes or a body over 8 MiB are refused before it starts.
- A push that names one record id twice is `400`: one write per record.
- A push response carries at most 4 MiB of conflict blobs. Past that, a conflict has its `version`
  and no `blob`; the device pulls the record. A conflict on a record the server does not have also
  has no `blob`, and `version` 0.
- `limit` defaults to 500 and is clamped to 1–500. A pull page also ends at 8 MiB of blobs (16 MiB as hex), with
  `more: true`; it always has at least one record. A malformed chain id or query is `400`, a
  missing or malformed token `401`, an unknown path or method `404`, a deleted chain `410`, a storage error
  `500 {"error": "internal"}`.
