# 0008. End-to-end encrypted sync

- **Status:** Accepted (2026-12-14)
- **Supersedes:** "Cloud sync, accounts" in `ROADMAP.md` Not in scope; ADR 0006 item 2 ("no
  server-side data, no accounts, no sync") for the user's own data; ADR 0005 item 2 ("the only network use is the
  library link"), adding the sync host the user turns on.
- **Design:** [`docs/superpowers/specs/2026-12-14-sync-clients-design.md`](../superpowers/specs/2026-12-14-sync-clients-design.md) (the apps) and [`docs/superpowers/specs/2026-12-13-sync-server-prototype-design.md`](../superpowers/specs/2026-12-13-sync-server-prototype-design.md)
- **Server:** [`docs/sync-server.md`](../sync-server.md)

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
- Accepted for 0.18.0, in the Android app first; the web app gets sync in a later release. There is no default
  server: the user types the address, and without a chain Notae makes no sync request.
- The server remembers a deleted chain and answers every later request for it with `410 deleted`; a device that
  gets it turns sync off and keeps its data.
- A chain is joined by typing or pasting the 24 words, or by scanning a QR code with the camera. The `CAMERA`
  permission is asked only at the scan; frames are decoded on the device.
- The user switches each kind on or off (favorites, sets, score notes, drawings, recent, settings) on each device.
- The code is kept encrypted by an Android Keystore key. The web app will keep it in IndexedDB, which script from
  the same origin can read; this weakness is accepted.
