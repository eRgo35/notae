# Incremental link updates Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A check of the library link downloads only the ZIP entries that changed and deletes the ones that went away.

**Architecture:** A new `platform/ZipPatch.kt` parses the ZIP's end record and central directory from HTTP range
responses, compares them with `zip-library/`, fetches the changed spans into a patch folder, and applies the patch by
rebuilding `zip-library.new` from hard links. `LinkLibrary.kt` gets a third `Download` result (`Patched`) and shares
its redirect handling; `NotaeViewModel.checkLink` / `applyUpdateIfIdle` use them.

**Tech Stack:** Kotlin, `HttpURLConnection`, `java.util.zip.Inflater` / `CRC32`, `java.nio.file.Files`; JUnit +
Robolectric with the JDK `HttpServer`.

**Spec:** `docs/superpowers/specs/2026-12-01-incremental-link-updates-design.md`

## Global Constraints

- No new dependencies.
- At most 5 requests per incremental check: the tail, the central directory if needed, at most 3 data requests (`MAX_DATA_REQUESTS = 3`).
- Tail request: `Range: bytes=-65558`. Fall back to a full download when the changed spans exceed 60 % of the ZIP (`FULL_DOWNLOAD_SHARE = 0.6`).
- Range requests after the tail carry `If-Range` (the tail's `ETag`, else its `Last-Modified`); a non-`206` answer to them is a `LinkException(HTTP)` (the check fails and runs again later), not a fallback.
- Same user agent, `Accept-Encoding: identity`, HTTPS-only redirect rules and timeouts as `downloadLink`.
- No `unwrap`-style crashes: every malformed byte is a fallback or a `LinkException`, never an uncaught exception.

## Review Focus

- A ZIP rebuilt with the same contents (new `ETag`, same entries): downloads no entry and reports up to date. → Task 3 `rebuiltZipDownloadsNothing`.
- An entry whose bytes in the response don't inflate to its CRC: the check fails, the library is untouched. → Task 3 `corruptSpanFailsWithoutTouchingTheLibrary`.
- The server's `429` (rate limit) on a data request: a failed check, retried at the next one. → Task 3 `rateLimitedRangeFails`.
- A score removed from the ZIP whose favourite exists: removed from the folder (the core already handles a vanished PDF). → Task 4 `applyRemovesAndReplaces`.
- An update applied twice (a second check before the first applies): `PendingUpdate.offer` drops the older patch folder. → Task 5 `offeringANewUpdateDropsTheOldPatch`.

---

### Task 1: End record, central directory, diff, spans

**Files:**
- Create: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/ZipPatch.kt`
- Modify: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/ZipLibrary.kt` (make `keep` `internal`)
- Test: `apps/notae-android/app/src/test/kotlin/com/c2yz/notae/platform/ZipPatchTest.kt`

**Interfaces:**
- Produces:
  - `data class ZipEntryInfo(val name: String, val crc: Long, val compressedSize: Long, val size: Long, val method: Int, val localOffset: Long, val time: Long)`
  - `data class EndRecord(val cdOffset: Long, val cdSize: Long, val entries: Int)`
  - `fun findEndRecord(tail: ByteArray): EndRecord?`: null when no signature, ZIP64 (`0xFFFFFFFF` / `0xFFFF` fields) or more than one disk
  - `fun parseCentralDirectory(cd: ByteArray, count: Int): List<ZipEntryInfo>?`: null when malformed or a name is not valid UTF-8; `\` becomes `/`; directories are skipped
  - `data class LibraryDiff(val changed: List<ZipEntryInfo>, val removed: List<String>)`
  - `fun diffLibrary(entries: List<ZipEntryInfo>, library: File): LibraryDiff`: only `keep(name)` entries; CRC-32 computed only when the sizes match; removed = kept files under `library` (relative `/` paths) that no entry names
  - `fun dataSpans(changed: List<ZipEntryInfo>, all: List<ZipEntryInfo>, cdOffset: Long, maxRequests: Int = MAX_DATA_REQUESTS): List<LongRange>`: each changed entry's `[localOffset, next local offset or cdOffset)`, sorted, merged first where touching, then by the smallest gaps until `≤ maxRequests`

- [ ] **Step 1: Write the failing tests** in `ZipPatchTest` (build real ZIPs with `ZipOutputStream` in the test):
  - `findsEndRecordInTail`: end record parsed from the last 200 bytes of a 3-entry ZIP; `entries == 3`, `cdOffset + cdSize == zip.size - 22`
  - `noEndRecordIsNull` (random bytes) and `zip64IsNull` (end record with `cdOffset = 0xFFFFFFFF`)
  - `parsesEntriesWithOffsetsAndUtf8Names`: names `"001 - Adeste.pdf"`, `"Będę.pdf"`, `".notae/library.json"`; offsets ascend; `crc` equals `CRC32` of the content
  - `diffFindsChangedAddedAndRemoved`: library has `a.pdf` (same), `b.pdf` (other bytes, same size), `gone.pdf`; ZIP has `a.pdf`, `b.pdf`, `new.pdf`, `notes.txt` → changed `[b.pdf, new.pdf]`, removed `[gone.pdf]`
  - `spansMergeToTheLimit`: 5 changed entries at offsets 0, 100, 1000, 1100, 5000 with cdOffset 6000 → `dataSpans(..., maxRequests = 3)` returns 3 ranges covering every changed entry, and the merged gaps are the two smallest

- [ ] **Step 2: Run** `cd apps/notae-android && ./gradlew testDebugUnitTest --tests '*ZipPatchTest*'`. Expected: compile failure (no `ZipPatch.kt`).

- [ ] **Step 3: Implement** the interfaces above in `ZipPatch.kt` (little-endian reads with a small `ByteBuffer` helper; UTF-8 via `CharsetDecoder` with `REPORT`).

- [ ] **Step 4: Run** the same command. Expected: PASS.

- [ ] **Step 5: Commit** `feat(link): read a ZIP's central directory and compare it with the library` (`Refs #81`).

### Task 2: Shared request with redirects

**Files:**
- Modify: `platform/LinkLibrary.kt` (`downloadLink` keeps its signature and behaviour)
- Test: `platform/LinkLibraryTest.kt` (the existing tests must still pass)

**Interfaces:**
- Produces: `internal fun request(url: String, headers: Map<String, String>, userAgent: String): HttpURLConnection`. It follows the redirects as `downloadLink` does and returns the connection with a non-3xx response code (the caller disconnects). The `UnknownHost`, `Connect` and `SocketTimeout` → `OFFLINE` mapping moves into `internal inline fun <T> mapOffline(block: () -> T): T`.

- [ ] **Step 1:** Refactor `downloadLink` onto `request`, with no behaviour change.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*LinkLibraryTest*'`. Expected: PASS, all existing tests.
- [ ] **Step 3: Commit** `refactor(link): share the redirecting request`.

### Task 3: The incremental check

**Files:**
- Modify: `platform/ZipPatch.kt`, `platform/LinkLibrary.kt` (`Download`)
- Test: `platform/ZipPatchTest.kt` (a JDK `HttpServer` that serves a ZIP's bytes with single `Range` and `If-Range` support, counting requests and body bytes)

**Interfaces:**
- Consumes: Task 1 functions, Task 2 `request` / `mapOffline`, `downloadLink`.
- Produces:
  - `Download.Patched(val dir: File, val changed: List<ZipEntryInfo>, val removed: List<String>, val etag: String?, val lastModified: String?) : Download`
  - `fun checkLinkIncremental(url: String, etag: String?, lastModified: String?, library: File, patchDir: File, into: File, userAgent: String = "Notae", usableSpace: () -> Long = { into.parentFile?.usableSpace ?: 0L }, onProgress: (read: Long, total: Long) -> Unit = { _, _ -> }): Download`
    - It returns `NotModified` on a 304. A 200 to the tail is saved as `Fetched` (the same save as `downloadLink`). On a fallback it calls `downloadLink(url, null, null, into, …)`.
    - With no changes it returns `Patched` with empty lists, and the caller treats that as up to date.
    - Changed entries are written to `patchDir/<name>` with `setLastModified(entry.time)`; `patchDir` is emptied first.
    - Each entry is inflated with `Inflater(true)` (method 8) or copied (method 0); any other method is a fallback. A CRC or size mismatch is a `LinkException(HTTP)`.

- [ ] **Step 1: Write the failing tests:**
  - `unchangedZipIsNotModified`: the server answers 304 to `If-None-Match`, so the result is `NotModified` after 1 request.
  - `rebuiltZipDownloadsNothing`: new ETag, same entries, so the result is `Patched` with empty lists, at most 2 requests, and body bytes ≤ tail + central directory.
  - `oneChangedScoreFetchesOnlyItsSpan`: 20 entries of 50 KB, one of which changed, so the patch holds just that file, its bytes are right, and body bytes < 70 KB + tail.
  - `addedAndRemovedScores`: `changed` contains the added entry and `removed` contains the dropped one.
  - `serverWithoutRangesFallsBackToFull`: the server ignores `Range`, so the result is `Fetched` with the whole ZIP.
  - `mostlyChangedFallsBackToFull`: 80 % of the bytes changed, so the result is `Fetched`.
  - `ifRangeMismatchFails`: the data request gets a 200, so `LinkException(HTTP)` is thrown and `library` is unchanged.
  - `rateLimitedRangeFails`: the data request gets a 429, so `LinkException(HTTP)` is thrown.
  - `corruptSpanFailsWithoutTouchingTheLibrary`: the server flips a byte inside the changed entry, so `LinkException(HTTP)` is thrown and `library` is unchanged.
  - `staysWithinFiveRequests`: 10 scattered changed entries produce at most 5 requests.
- [ ] **Step 2: Run** `./gradlew testDebugUnitTest --tests '*ZipPatchTest*'`. Expected: FAIL.
- [ ] **Step 3: Implement** `checkLinkIncremental` and `Download.Patched`.
- [ ] **Step 4: Run** the same command. Expected: PASS.
- [ ] **Step 5: Commit** `feat(link): fetch only the changed entries of the linked ZIP` (`Refs #81`).

### Task 4: Apply a patch

**Files:**
- Modify: `platform/ZipPatch.kt`
- Test: `platform/ZipPatchTest.kt`

**Interfaces:**
- Produces: `fun applyPatch(patch: Download.Patched, filesDir: File): File`. It builds `filesDir/zip-library.new` from `zip-library/`: every file that is neither changed nor removed is linked with `Files.createLink` (a copy if linking fails), and the patch files are moved in. It then swaps the folders as `unpackZipLibrary` does, throws `ZipImportException(UNREADABLE)` on failure (keeping the old folder), and always deletes `zip-library.new` and `patch.dir`.

- [ ] **Step 1: Write the failing tests:** `applyRemovesAndReplaces` (one file replaced, one removed, one added, untouched files keep their bytes and mtime) and `failedApplyKeepsTheLibrary` (a patch whose file is missing, so the old folder is unchanged).
- [ ] **Step 2: Run** the tests. Expected: FAIL.
- [ ] **Step 3: Implement** `applyPatch`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `feat(link): apply a patch to the library folder` (`Refs #81`).

### Task 5: Wire it into the view model

**Files:**
- Modify: `core/NotaeViewModel.kt` (`checkLink`, `applyUpdateIfIdle`), `platform/LinkLibrary.kt` (`Waiting`, `PendingUpdate`)
- Test: `platform/LinkLibraryTest.kt`

**Interfaces:**
- `Waiting(val url: String, val update: Download)`, where the update is `Fetched` or `Patched`. `PendingUpdate.offer` and `clear` delete the older update's file or folder (a `Download.discard()` extension).
- `checkLink` calls `checkLinkIncremental` with `library = File(filesDir, ZIP_LIBRARY_DIR)` and `patchDir = File(cacheDir, "link-patch")`:
  - an empty `Patched` saves the new etag and lastModified and returns `UP_TO_DATE`;
  - a non-empty `Patched` becomes `WAITING`;
  - `Fetched` keeps today's `needsImport` path.
- `applyUpdateIfIdle` calls `applyPatch` for a `Patched` update, then `Action.Rescan`, and saves the state with `sha256 = null`.

- [ ] **Step 1: Write the failing test** `offeringANewUpdateDropsTheOldPatch` (the older `Patched` folder is deleted), and update `updateWaitsForViewerToClose` and `clearingDropsTheWaitingFile` to the new `Waiting`.
- [ ] **Step 2:** Implement the wiring.
- [ ] **Step 3: Run** `scripts/check.sh fast` and `./gradlew testDebugUnitTest`. Expected: PASS.
- [ ] **Step 4:** On the tablet emulator (`notae-ui-verify`), add `czyz.icu/nutki-nightly` with Download, then Check now. Expected: "Up to date", and logcat shows 1 request (304).
- [ ] **Step 5:** Docs: a `CHANGELOG.md` Unreleased line, and a sentence in ADR 0005 that updates use range requests on the same link.
- [ ] **Step 6: Commit** `feat(link): download only the changed scores on update`, with `Fixes #81`.
