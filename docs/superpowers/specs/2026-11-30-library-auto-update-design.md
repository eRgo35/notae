# Library kept up to date from a link

- **Date:** 2026-11-30
- **Release:** v0.13.0
- **Issue:** #54 (this is its first, smallest part: a URL, no passphrase, no QR code)

## Intent

The schola's scores are published as one ZIP behind a link the maintainer controls (`czyz.icu/nutki` →
`https://c2yz.com/schola.zip`, about 80 MB, served with `ETag` and `Last-Modified`). Today every tablet has to
download that ZIP in the browser and import it by hand, and goes out of date the moment a score is added or
corrected. Notae should take the link once and then keep the library current by itself.

## Decisions (maintainer)

- **The link is typed on the device** (Import from a ZIP → From a link), never built into the app: the Play
  build must not hand the schola's library to anyone who installs it.
- **Notae updates on its own** from that link, and tracks whether the file behind it changed.
- The link is not secret on the server side today (anyone with the address can download); that is accepted for now.

## Goals

1. **From a link downloads in Notae.** The sheet's address field gets **Download** (replacing Open in browser) and
   a switch **Keep up to date** (on by default). Download follows redirects, saves the ZIP and imports it as a
   chosen ZIP is imported today (same unpacking, same errors, same "the library keeps its notes, favorites, sets").
2. **Automatic checks.** With Keep up to date on, Notae checks the link when the app comes to the foreground, at
   most once an hour, and only on an unmetered network (Wi-Fi). It sends a conditional request (`If-None-Match` /
   `If-Modified-Since`); `304` means nothing changed and nothing is downloaded.
3. **Change tracking.** Notae stores the link's `ETag`, `Last-Modified` and the SHA-256 of the last ZIP it imported.
   A downloaded ZIP whose SHA-256 equals the stored one is not unpacked again (servers without an `ETag`, or one that
   changes without the content changing).
4. **Never in the middle of playing.** A downloaded update is applied (unpacked, then the library rescanned) only
   when the viewer is not open; if it is, the update waits until the viewer closes.
5. **Settings → Library folder** shows the link, when the library last changed from it and the last check's result
   ("Up to date", "Updated 2 scores…" comes from the normal scan banner; a failed check says so in one line),
   with **Check now** (any network) and **Stop updating** (forgets the link; the scores stay).
6. A failed download or import leaves the current library untouched, as a failed ZIP import does.

## Non-goals

- Passphrase, QR code, `notae://` links, per-file delta downloads (later parts of #54).
- Background checks while Notae is closed (would need WorkManager, a new dependency).
- Updating a library picked from a folder.

## Constraints

- Notae gains `android.permission.INTERNET` and `ACCESS_NETWORK_STATE` (to tell Wi-Fi from mobile data). This
  supersedes "no network access" in ADR 0001, README, PRIVACY.md, the issue templates and the Play Data safety
  form: **new ADR 0005** records that the only network use is fetching the library ZIP from the one link the
  user typed, with no telemetry and no other hosts.
- No new dependencies: `HttpURLConnection`, `java.security.MessageDigest`, `SharedPreferences`.
- HTTPS only (Android blocks cleartext by default); a typed address without a scheme gets `https://`.
- The Play Console Data safety form is updated by the maintainer by hand: Notae still collects and shares no data.

## Approaches

1. **Kotlin platform layer, full ZIP on change (picked).** A small `LinkLibrary` in `platform/` downloads with
   `HttpURLConnection` into `cacheDir`, hashing while it writes, and hands the file to the existing
   `unpackZipLibrary`. State lives in `SharedPreferences`. The Rust core is unchanged: a fresh import is
   `libraryRootPicked`, an update of the library already open is `Action.Rescan`.
2. **Manifest of per-file hashes on the server, download only changed PDFs** (the #54 sketch). Rejected for now:
   needs a server change and a new format, for savings that matter little on Wi-Fi.
3. **Link and state in the Rust core** (settings table, exported in backups). Rejected: a schema change and FFI
   surface for something only the Android platform layer can act on.

## Design notes for the builder

- `platform/LinkLibrary.kt`: `download(url, etag, lastModified, into: File): Result` — `NotModified`, or
  `Downloaded(file, etag, lastModified, sha256)`; follows up to 5 redirects including http→https host changes
  (`HttpURLConnection` does not follow cross-protocol redirects; handle `3xx` by hand), 30 s connect / read
  timeouts, rejects bodies that do not start as a ZIP (`isZipHead`), checks free space as the unpack does.
- State: one `SharedPreferences` file `library-link` with `url`, `etag`, `lastModified`, `sha256`, `checkedAt`.
- `NotaeViewModel` owns the flow: `downloadLink(url, keepUpdated)` from the sheet (shows the existing Unpacking
  dialog as "Downloading…"), `checkLink(manual)` from `MainActivity.onStart` and Check now; a ready update waits in
  a file until `snapshot.screen` is not the viewer.
- Strings in English and Polish. Tests: the download against a JDK `com.sun.net.httpserver.HttpServer` in the
  JVM test (no MockWebServer dependency): 200, 304, redirect, not a ZIP; the hash skip; the deferral.
- Docs: ADR 0005, README privacy lines, PRIVACY.md, issue/PR templates, `docs/store` Data safety notes, CHANGELOG.
