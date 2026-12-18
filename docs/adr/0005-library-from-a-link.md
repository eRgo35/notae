# 0005. The library from a link, kept up to date

- **Status:** Accepted (2026-11-30; maintainer decision for 0.13.0)
- **Issues:** #54 (first part: a link, no passphrase or QR code)
- **Supersedes:** "No network" in ADR 0001 (Consequences) and item 6 of ADR 0004, for the library link only.
- **Design:** [`docs/superpowers/specs/2026-11-30-library-auto-update-design.md`](../superpowers/specs/2026-11-30-library-auto-update-design.md)

## Context

The schola publishes its scores as one ZIP behind a link the maintainer controls. Until 0.12.0 every tablet
downloaded that ZIP in the browser and imported it by hand, and was out of date as soon as a score was added or
corrected. Notae had no `INTERNET` permission, so it could not do this itself.

## Decision

1. **Notae gets `android.permission.INTERNET` and `android.permission.ACCESS_NETWORK_STATE`.**
2. **The only network use is the library link.** Notae sends `GET` requests, conditional on the last `ETag` /
   `Last-Modified`, to the one HTTPS address the user typed in **Import scores from a ZIP → From a link**, and
   follows its redirects (at most five). Nothing else goes over the network: no telemetry, no crash reports, no
   other hosts, no uploads. Without a link Notae makes no network request at all.
3. **The link is typed on the device.** No address is built into the app.
4. **HTTPS only.** Cleartext stays blocked.
5. **Automatic checks** happen when Notae comes to the foreground, at most once an hour, and only on an unmetered
   network; **Check now** in Settings works on any network. A changed ZIP (by `ETag`, then by its SHA-256) is
   downloaded, waits until no score is open, then replaces the library's files, which are scanned again as after a
   ZIP import. Notes, favorites, sets and drawings stay with the scores that still exist.
   Since v0.14.0 a check asks for byte ranges of the same file (`Range`, `If-Range`): the ZIP's table of contents,
   then only the entries that differ from the library on the device, at most five requests per check; a server
   without ranges gets the whole ZIP as before (`docs/superpowers/specs/2026-12-01-incremental-link-updates-design.md`).
6. **Stop updating**, choosing a ZIP file, or choosing a folder forgets the link.

## Options considered

- **A manifest of per-file hashes on the server, downloading only changed PDFs** (the #54 sketch): needs a server
  change and a new format, for savings that matter little on Wi-Fi. Deferred.
- **Background checks while Notae is closed (WorkManager):** a new dependency and a background job the user does not
  see; checking on open is enough for a schola that opens Notae before singing. Rejected for now.
- **Keeping the browser hand-off:** what 0.12.0 did; it leaves tablets out of date. Rejected.

## Consequences

- README, `PRIVACY.md`, the issue and PR templates and the Play Data safety form say "network only to download your
  library from the link you typed" instead of "no network access". Notae still collects and shares no data.
- `aapt2 dump permissions` lists `INTERNET` and `ACCESS_NETWORK_STATE`.
- The link is not a secret: anyone who knows the address can download the ZIP. A passphrase is a later part of #54.

## Note, 2026-12-18

The apps no longer carry a library key or built-in library domains (#222). The link is not secret-protected: anyone who has it can download the ZIP. The server limits bots with a rate limit, robots rules and CrowdSec instead.
