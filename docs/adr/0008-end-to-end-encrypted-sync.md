# 0008. End-to-end encrypted sync

- **Status:** Proposed (2026-12-13)
- **Supersedes (once accepted):** "Cloud sync, accounts" in `ROADMAP.md` Not in scope; ADR 0006 item 2 ("no
  server-side data, no accounts, no sync") for the user's own data; ADR 0005 item 2 ("the only network use is the
  library link"), adding the sync host the user turns on.
- **Design:** [`docs/superpowers/specs/2026-12-13-sync-server-prototype-design.md`](../superpowers/specs/2026-12-13-sync-server-prototype-design.md)
- **Prototype:** [`docs/sync-server.md`](../sync-server.md)

## Context

The schola uses Notae on tablets, phones and the web app; favorites, sets, notes and drawings move only by export
files today.

## Decision

An optional Brave-style sync chain: no accounts; a 24-word sync code (BIP-39 English words) from which the chain id,
an auth token and the encryption keys are derived; records encrypted on the device with XChaCha20-Poly1305; a server
that stores opaque blobs with a per-chain sequence and compare-and-set. Library PDFs never sync. Without a chain,
Notae makes no sync request.

## Consequences

- A server to run and back up.
- `PRIVACY.md`, README, the Play Data safety form and the glossary change ("sync" gains a meaning; the Scan entry's
  "Avoid: sync" stays).
- Losing every device and the code loses the synced copy; anyone with the code has full access.
