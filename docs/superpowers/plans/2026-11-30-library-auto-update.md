# Library Kept Up to Date from a Link — Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Notae downloads its ZIP library from a link typed on the device and keeps it current on its own.

**Architecture:** A Kotlin platform file `platform/LinkLibrary.kt` downloads with `HttpURLConnection` (conditional
request, manual redirects, SHA-256 while writing) and stores link state in `SharedPreferences`. `NotaeViewModel`
drives it: a download from the sheet imports like a chosen ZIP; a check on app start (hourly, Wi-Fi only) downloads a
changed ZIP and applies it with the existing `unpackZipLibrary` + `Action.Rescan` once `snapshot.viewer == null`.
The Rust core is unchanged.

**Tech Stack:** Kotlin, Jetpack Compose, `HttpURLConnection`, `MessageDigest`, `SharedPreferences`; JVM tests with
Robolectric and `com.sun.net.httpserver.HttpServer`.

**Spec:** `docs/superpowers/specs/2026-11-30-library-auto-update-design.md`

## Global Constraints

- No new dependencies (main or test).
- Permissions added: `android.permission.INTERNET`, `android.permission.ACCESS_NETWORK_STATE`; nothing else.
- HTTPS only; a typed address without a scheme gets `https://` (reuse `browserAddress`, then reject `http`).
- The link is only ever typed on the device; nothing built into the app.
- Automatic check: on foreground, at most once per hour (`CHECK_INTERVAL_MS = 3_600_000`), unmetered network only;
  Check now ignores both limits.
- Never apply an update while `snapshot.viewer != null`.
- A failed download/import leaves the library untouched.
- All user-visible text in `values/strings.xml` and `values-pl/strings.xml`.
- Production code: no unchecked `!!`/`unwrap`-style; Conventional Commits; `scripts/check.sh full` passes.

## Review Focus

- Server answers `200` with an HTML error page (captive portal, expired link) → "not a ZIP", library untouched (Task 1 test `htmlBodyIsNotAZip`).
- Redirect from `https://czyz.icu/nutki` to another host, and `http→https` redirect chains → followed, max 5 (Task 1 tests `followsRedirectToAnotherHost`, `tooManyRedirectsFails`).
- Connection drops mid-download → partial file deleted, old ETag kept so the next check retries (Task 1 test `truncatedBodyFails`).
- Update arrives while a score is open → waits, applied after the viewer closes, and only once (Task 2 test `updateWaitsForViewerToClose`).
- Same bytes served with a new ETag → no unpack, no rescan, ETag stored (Task 2 test `sameHashSkipsImport`).

---

### Task 1: `LinkLibrary` download

**Files:**
- Create: `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/LinkLibrary.kt`
- Test: `apps/notae-android/app/src/test/kotlin/com/c2yz/notae/platform/LinkLibraryTest.kt`

**Interfaces:**
- Produces:
  - `data class LinkState(val url: String, val etag: String?, val lastModified: String?, val sha256: String?, val checkedAt: Long)`
  - `sealed interface Download { data object NotModified; data class Fetched(val file: File, val etag: String?, val lastModified: String?, val sha256: String) }`
  - `class LinkException(val reason: Reason, detail: String?) : IOException` with `enum Reason { OFFLINE, HTTP, NOT_ZIP, NO_SPACE }`
  - `fun downloadLink(url: String, etag: String?, lastModified: String?, into: File, usableSpace: () -> Long = { into.parentFile?.usableSpace ?: 0 }): Download` (blocking)
  - `class LinkStore(context: Context)` with `fun load(): LinkState?`, `fun save(state: LinkState)`, `fun clear()` — prefs file `library-link`.

- [ ] Step 1: Write tests against a local `HttpServer` on port 0: `fetchesZipAndHashes` (200 + ETag `"a"` → `Fetched`, sha256 equals `MessageDigest` of the body, file bytes equal body); `sendsConditionalHeaders` (with etag `"a"` the server sees `If-None-Match: "a"` and returns 304 → `NotModified`); `followsRedirectToAnotherHost` (302 to a second server → `Fetched`); `tooManyRedirectsFails` (6 hops → `LinkException(HTTP)`); `htmlBodyIsNotAZip` (200 `<html>` → `LinkException(NOT_ZIP)`, `into` does not exist); `serverErrorFails` (500 → `HTTP`); `truncatedBodyFails` (Content-Length larger than sent → exception, `into` does not exist); `noSpaceFails` (`usableSpace = { 0 }` → `NO_SPACE`); `LinkStore` round trip under Robolectric.
- [ ] Step 2: Run `ANDROID_HOME=$HOME/Android/Sdk ./gradlew testDebugUnitTest --tests '*LinkLibraryTest'` → fails to compile.
- [ ] Step 3: Implement. `instanceFollowRedirects = false`, loop ≤5 on 301/302/303/307/308 resolving `Location` against the current URL; 30 s timeouts; write to `into.path + ".part"`, check first 4 bytes with `isZipHead`, keep 50 MB spare as `ZipLibrary` does, rename to `into` on success, delete `.part` in `finally`. `UnknownHostException`/`ConnectException`/`SocketTimeoutException` → `OFFLINE`. The test server binds `127.0.0.1` over plain http, so `downloadLink` itself accepts http; the https-only rule is enforced where the user's address is read (Task 2).
- [ ] Step 4: Run the tests → pass.
- [ ] Step 5: Commit `feat(link): download a ZIP library from a link with change tracking`.

### Task 2: Download from the sheet, check on start, apply when the viewer is closed

**Files:**
- Modify: `AndroidManifest.xml` (two permissions), `core/NotaeViewModel.kt`, `MainActivity.kt` (`onStart` → `model.checkLink(manual = false)`), `ui/setup/ZipImport.kt` (`ZipImports` gains `download: (url: String, keepUpdated: Boolean) -> Unit`; dialog: **Download** button replaces Open in browser, a `Switch` "Keep up to date", steps text replaced), `platform/ZipLibrary.kt` (`ZipImport.Downloading(name)` state; `ZipImport.Failed` accepts a `LinkException.Reason` via a new `ZipImport.LinkFailed(reason)`), strings EN+PL.
- Test: `apps/notae-android/app/src/test/kotlin/com/c2yz/notae/core/LinkUpdateTest.kt`

**Interfaces:**
- Consumes: Task 1.
- Produces on `NotaeViewModel`: `fun downloadLink(url: String, keepUpdated: Boolean)`, `fun checkLink(manual: Boolean)`, `fun stopUpdating()`, `val link: StateFlow<LinkStatus?>` where `data class LinkStatus(val url: String, val checkedAt: Long, val lastResult: LinkResult)` and `enum class LinkResult { UP_TO_DATE, UPDATED, WAITING, FAILED_OFFLINE, FAILED }`.
- Pure decision helper for tests, in `LinkLibrary.kt`: `fun shouldCheck(manual: Boolean, now: Long, checkedAt: Long, unmetered: Boolean): Boolean` and `fun needsImport(fetched: Download.Fetched, storedSha: String?): Boolean`.

- [ ] Step 1: Tests: `shouldCheck` (manual always true; auto false within 1 h, false on metered, true otherwise); `sameHashSkipsImport` (`needsImport` false when sha equal); `updateWaitsForViewerToClose` — extract the apply gate as `class PendingUpdate { fun offer(file: File); fun takeIfIdle(viewerOpen: Boolean): File? }`, assert `takeIfIdle(true) == null`, then `takeIfIdle(false) == file`, then `null` again.
- [ ] Step 2: Run → fail.
- [ ] Step 3: Implement. `downloadLink` sets `zipState = Downloading(name)`, downloads to `cacheDir/link.zip`, unpacks via existing `unpackZipLibrary({ file.inputStream() }, filesDir)`, then `core.libraryRootPicked(host-derived name e.g. "schola", zipLibraryHandle)`; saves `LinkStore` only when `keepUpdated`. `checkLink`: if a store exists and `shouldCheck`, download on IO; `NotModified` → save `checkedAt`; `Fetched` with `needsImport` → `PendingUpdate.offer`; collect `snapshot` and when `takeIfIdle(snapshot.viewer != null)` returns a file: unpack, `dispatch(Action.Rescan)`, save sha/etag. Unmetered via `ConnectivityManager.isActiveNetworkMetered`.
- [ ] Step 4: Tests pass; `./gradlew lint testDebugUnitTest` pass.
- [ ] Step 5: Commit `feat(link): keep the ZIP library up to date from its link`.

### Task 3: Settings shows the link

**Files:**
- Modify: `ui/settings/SettingsScreen.kt` (`LibraryFolderCard` takes `link: LinkStatus?`, `onCheck`, `onStop`; shows the URL, "Checked <relative time>: Up to date / Updated / Waiting for the score to close / No connection / Could not update", **Check now**, **Stop updating**), the `ZipImports` holder carries `link`, `check`, `stop`; strings EN+PL.
- Test: Roborazzi shots in the existing Settings screenshot test: `settings-link-light`, `settings-link-dark`, phone `phone-settings-link-light`.

- [ ] Step 1: Add the screenshot cases with `LinkStatus("https://czyz.icu/nutki", fixed time, UP_TO_DATE)`.
- [ ] Step 2: Implement; record the new baselines (see the recording workaround in the repo notes: `rm -rf app/build/outputs/roborazzi; verifyRoborazziDebug --rerun-tasks`, copy `_actual`).
- [ ] Step 3: Commit `feat(settings): show the library link with Check now and Stop updating`.

### Task 4: Network decision on the record

**Files:**
- Create: `docs/adr/0005-library-from-a-link.md`
- Modify: `README.md` (lines 6, 119, 315-316), `PRIVACY.md` (network paragraph), `scripts/pages-site.sh:21`, `.github/ISSUE_TEMPLATE/feature_request.yml`, `.github/PULL_REQUEST_TEMPLATE.md`, `docs/adr/0001-on-device-ocr.md` (note "superseded for the library link by ADR 0005"), `CHANGELOG.md` `[Unreleased]`.

- [ ] Step 1: Write ADR 0005: the only network use is GET/conditional GET of the one user-typed HTTPS link and its redirects; no telemetry, no other hosts, no uploads; Wi-Fi-only automatic checks; nothing when the link is unset.
- [ ] Step 2: Update the listed docs to "network only to download the library from a link you type".
- [ ] Step 3: Commit `docs(adr): record the library link as Notae's only network use`.

### Task 5: Device check

- [ ] Run `scripts/check.sh full`.
- [ ] Install on both emulators; on the phone: welcome → Import from a ZIP → From a link `czyz.icu/nutki` → Download, library appears; Settings shows the link "Up to date"; Check now → "Up to date" (304); open a score, Check now with a changed ETag simulated by clearing the stored sha → applied after closing the viewer.
- [ ] Do not touch the tablet's 70-score library (it is a folder library; only confirm Settings looks right).
