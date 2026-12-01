# Linked library: download only what changed

- **Date:** 2026-12-01
- **Release:** v0.14.0
- **Issue:** #81 (a later part of #54)

## Intent

The schola library behind the link is about 85 MB (`czyz.icu/nutki`; the full one, `czyz.icu/nutki-nightly`, about
91 MB). Today any change, even one corrected PDF, makes every tablet download the whole ZIP again, which is slow. Notae
should download only the scores that changed.

## Decisions (maintainer)

- Do it for every link, so both `nutki` and `nutki-nightly` benefit; the server side stays as it is (option a: the
  split between the two ZIPs is by number in the sync script, so paths are the same in both ZIPs).
- Approach: compare the ZIP's table of contents with the library on the device, fetch only the changed entries
  (picked in the conversation, 2026-12-01).

## Goals

1. A check that finds a changed ZIP downloads only the entries whose content changed, plus the ZIP's central
   directory, and deletes the scores that left the ZIP. A rebuilt ZIP with the same content downloads no score.
2. Everything else stays as v0.13: the update waits until no score is open, then the library is scanned again;
   a failure leaves the library untouched; Settings shows progress and the result.
3. Any case the incremental path does not handle falls back to today's full download, never to an error.

## Non-goals

- Server-side manifests or delta files; changes to the first download from a link (it is a full download).
- Resuming an interrupted download.

## Constraints

- No new dependencies: `HttpURLConnection`, `java.util.zip.Inflater`/`CRC32`, `java.nio.file.Files`.
- `files.c2yz.com` answers `Range` with `206` and honours `If-Range`, but allows 10 requests a minute with a burst of 5
  (`429` past it). An incremental update uses at most 5 requests: the tail, the central directory when the tail does
  not hold it, and at most 3 data requests.
- The network rules of ADR 0005 hold: the one typed link, `Notae/<version>` user agent, HTTPS only.

## Approaches

1. **HTTP Range on the existing ZIP, compared with the files on the device (picked).** Read the end of the ZIP, parse
   the central directory, and compare each entry with the file of the same path in `zip-library/`: same size and same
   CRC-32 means unchanged (CRC-32 is computed only for files whose size matches). Fetch the changed entries' byte spans.
   No state to keep in sync, so it also works right after the upgrade.
2. **Same, but compare with a stored copy of the last central directory.** Saves hashing local files, but the copy can
   go stale (a manual import, a failed apply) and needs its own lifecycle. Rejected: local CRC-32 is cheap.
3. **Server manifest of per-file hashes and per-file URLs.** Rejected: a server and sync change, and a second format,
   for the same result.

## Design

- **Tail request.** `GET` with `Range: bytes=-65558` (the largest end-of-central-directory record) and the stored
  `If-None-Match` / `If-Modified-Since`. `304` → not modified, as today. `200` → the server ignores ranges: the body is
  the whole ZIP, handled as today's full download. `206` → parse the end record from the tail.
- **Fall back to a full download** when: the end record is not found, the ZIP is ZIP64 or spans disks, an entry name is
  not UTF-8, the offsets do not add up (bytes before the ZIP, an entry past the central directory), the ZIP keeps no
  PDF (the full import refuses it rather than emptying the library), or the changed spans add up to more than 60 % of
  the ZIP (one full request is then cheaper than several). A full download after a `206` tail is a new plain `GET`. A
  later range answered with `200` (the ZIP changed meanwhile) is that full download already; any other answer fails the
  check. A weak `ETag` never matches `If-Range`, so `Last-Modified` is the validator then.
- **Bounds.** The tail and the central directory are read only up to the bytes asked for (the directory at most 16 MB),
  and each entry is streamed to its file, never written past its own size.
- **Central directory.** Read from the tail when it starts inside it, else one more range request with `If-Range` set
  to the tail's `ETag` (or `Last-Modified`). Only entries the unpack keeps count (PDFs and `.notae/`, the same `keep`
  rule).
- **Diff.** Changed = an entry whose path has no file in `zip-library/` or whose size or CRC-32 differs. Removed = a
  kept file in `zip-library/` that no entry names. Nothing changed or removed → up to date (store the new `ETag`).
- **Data requests.** Each changed entry's span runs from its local header to the next entry's local header (or the
  central directory). Spans are merged by the smallest gaps until there are at most 3; each is fetched with
  `If-Range`. Inside a span, local headers are read in order; changed entries are inflated (stored or deflated),
  checked against their CRC-32 and size, and written to a patch folder in `cacheDir`; others are skipped.
- **Result.** `Download.Patched(dir, changed, removed, etag, lastModified)` beside `NotModified` and `Fetched`. It
  waits in `PendingUpdate` like a fetched ZIP. Its stored `sha256` becomes null (it is only the full-download skip).
- **Apply.** In place: check every patch file exists, move each over the old file (an atomic rename), delete the
  removed ones, and rescan. A staging copy of the library was tried first and dropped: Android's SELinux denies apps
  hard links (`avc: denied { link }` for `app_data_file`), so it copied the whole library on every update.
- **Progress.** The bar counts the bytes of the data requests.

## Left to the builder

- Where the code lives (a new `platform/ZipPatch.kt` beside `LinkLibrary.kt` is the expected shape) and how the
  redirect handling of `downloadLink` is shared.
- Tests run against the JDK `HttpServer` (as `LinkLibraryTest` does) with a handler that serves ranges and counts
  requests and bytes: unchanged rebuild, one changed score, an added and a removed score, `.notae/` changes, a server
  without ranges, an `If-Range` mismatch, the 60 % fallback, and the apply step.
