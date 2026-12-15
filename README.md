<div align="center">

<img src="docs/images/notae-banner.svg" alt="Notae: local-first sheet-music library for Android phones and tablets" width="720">

**Browse and search your sheet-music PDFs on an Android phone or tablet. No
cloud, no account, no tracking.**

<sub>Version 0.15.0 · Android phone and tablet (arm64) · one maintainer ·
<a href="ROADMAP.md">roadmap</a></sub>

[![CI](https://github.com/eRgo35/notae/actions/workflows/ci.yml/badge.svg?branch=main)](https://github.com/eRgo35/notae/actions/workflows/ci.yml)
[![Latest release](https://img.shields.io/github/v/release/eRgo35/notae)](https://github.com/eRgo35/notae/releases/latest)
[![MIT license](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)
[![Rust 1.98.1](https://img.shields.io/badge/Rust-1.98.1-orange?logo=rust)](rust-toolchain.toml)
[![Android 8.0+ (API 26), arm64](https://img.shields.io/badge/Android-8.0%2B%20%7C%20arm64-3DDC84?logo=android&logoColor=white)](#install)

[Download](https://github.com/eRgo35/notae/releases/latest) ·
[Quick start](#quick-start) ·
[Documentation](#documentation) ·
[Changelog](CHANGELOG.md) ·
[Roadmap](ROADMAP.md) ·
[Issues](https://github.com/eRgo35/notae/issues) ·
[Contributing](CONTRIBUTING.md)

<img src="docs/images/screenshot-library.png"
     alt="Notae on a tablet in the light theme: the sidebar with All scores, Recent, Favorites and Sets, and a grid of hymn scores with first-page thumbnails, five of them starred"
     width="860">

<sub>Notae 0.15.0 on an Android tablet emulator, with the sample scores from <a href="docs/store/">docs/store</a>.</sub>

</div>

## Why Notae

If you keep a few hundred scanned or exported scores as plain PDFs, a file
manager gives you file names and nothing else; nothing can search the printed
text inside a scan. Notae adds a private catalogue on top of your existing
folder and leaves the PDFs exactly where they are, or unpacks a ZIP of scores
(say, from your choir's link) into its own storage. Scores open in Notae's own
viewer, where you can draw on the pieces of a set without touching the PDF; a
setting hands them to the viewer you already use instead.

## Features

- **Browse** as a card grid or a dense list, with a collapsible sidebar, a
  **Recent** section and a full-width **preview** with previous/next buttons.
  Light and dark themes follow the system setting. Notae scans when you pick a
  folder and when it starts; it never scans in the background.
- **Search** titles, composers, tags and lyrics (the printed text), narrowed by
  scope chips, with highlighted lyric snippets. `Ctrl K` focuses search when a
  hardware keyboard is attached; a microphone action appears when Android
  provides a speech recognizer. Search ignores case and Polish diacritics:
  `ą ć ę ń ó ś ź ż` match their plain letters and `ł`/`Ł` match `l`/`L`, so
  `lodz` finds `Łódź` in titles, composers, tags and lyrics.
- **Edit details** (number, title, composer, tags). Manual edits are kept when
  a scan runs again.
- **Notes:** a score note on a score, shown wherever it opens, and a set
  note on one occurrence of a score in a set, shown when you open it from
  that set.
- **Share a set** through Android's share sheet as a `.notae-set` file plus a
  readable list, with or without your set notes. Never PDFs or score notes.
  The receiver sees a review of matched and unmatched scores first.
- **Open scores in Notae's viewer**: pages turned one at a time or scrolled
  one under another, one page or two side by side, fit to the page, width or
  height or at 50–200 % of the printed size (**View** menu, remembered on the
  device); tap the edges, swipe or use the keyboard to turn, pinch anywhere to
  zoom. From a set, move to the previous or next piece. The score and set
  notes open beside the score on a tablet in landscape. **Settings → Open scores in** hands them to your PDF viewer
  instead (Samsung Notes when installed, otherwise the Android PDF chooser).
- **Draw on a set's pieces** with a pen, a red pen, a highlighter, an eraser
  and text boxes, with undo. A stylus draws and a finger turns pages. Drawings
  belong to the set, never change the PDF, and travel with backups and, if you
  choose **Include drawings**, with a shared set.
- Parses `<number> - <title>.pdf` file names and re-indexes incrementally by
  SHA-256 content hash, so a renamed file stays one record.
- Reads a PDF's own text layer on-device on Android 15 (API 35) and later.
  Scanned PDFs have no text to search until `notae ocr` adds it
  [on a PC](#preparing-a-library-on-a-pc). PDFs from
  LilyPond's default backend with a TrueType text font carry no Unicode map, so
  letters such as ü can come out wrong in search; engrave them with
  `lilypond -dbackend=cairo`. A failing
  PDF never aborts a scan, and duplicate numbers are reported rather than
  overwritten.

## Screenshots

<table>
  <tr>
    <td width="50%">
      <img src="docs/images/screenshot-search.png"
           alt="Search for night: Silent Night is listed with the matching word highlighted; scope chips All, Titles, Composers, Lyrics and Tags are shown above">
      <br><sub><b>Search</b> titles, composers, tags and lyrics.</sub>
    </td>
    <td width="50%">
      <img src="docs/images/screenshot-preview.png"
           alt="Score details for Silent Night: the first page beside its number, title, Open score, Edit details and Add to set buttons, and the title, composer, tags and file">
      <br><sub><b>Details</b> with <i>Open score</i>, <i>Edit details</i> and <i>Add to set</i>.</sub>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/images/screenshot-library-list.png"
           alt="All scores as a list: each score with a thumbnail, title, number, a star for favorites and a more-actions button">
      <br><sub><b>List view</b> for dense libraries.</sub>
    </td>
    <td width="50%">
      <img src="docs/images/screenshot-set-dark.png"
           alt="The set Christmas Midnight Mass in the dark theme: numbered scores in order, with a text note Homily between them">
      <br><sub><b>Sets</b> for each service, here in the <b>dark theme</b>.</sub>
    </td>
  </tr>
</table>

<sub>All screenshots are real captures of Notae 0.15.0 on an Android 15 tablet
**emulator** (2560×1600), not a physical tablet, with the public-domain sample
scores and demo sets from <a href="docs/store/">docs/store</a>.</sub>

## How it works

Notae reads the folder you pick through Android's Storage Access Framework and
builds its own private index from it. A ZIP you import is unpacked into Notae's
private storage and read from there. Given a link, Notae downloads the ZIP
itself and can keep the library up to date from it (ADR 0005); that link is
its only network use.

```mermaid
flowchart LR
    subgraph tablet["Android tablet"]
        files[("Library folder<br/>PDFs")]
        app["Notae<br/>scan, browse, search,<br/>edit details, view, draw"]
        viewer["Your PDF viewer, if chosen<br/>(Samsung Notes, ...)"]
        files -->|"folder grant (SAF)"| app
        app -->|"open score"| viewer
    end
```

Notae uploads nothing unless you turn on sync (below). The apps do not recognise text in scans:
that happens on the PC, with `notae ocr`
([ADR 0007](docs/adr/0007-notae-package.md)).

## Install

> [!NOTE]
> Notae is young. 0.5.0 rebuilds the app in Jetpack Compose with a new app id,
> `com.c2yz.notae`: it installs beside 0.3.0 or 0.4.0 instead of updating it.
> Use **Export sets** in the old app first and import the file on 0.5.0's
> first screen to keep your favorites and sets (see the
> [changelog](CHANGELOG.md)). Please report anything odd.

Notae ships one Android artifact: a signed **arm64** APK for Android phones
and tablets with Android 8.0 (API 26) or newer, attached to each GitHub Release. The
release workflow builds, signs and verifies it from the release tag.

> [!NOTE]
> Notae is also on Google Play, which signs the app with its own key. The
> GitHub APK and the Play app cannot update each other: to switch, use
> **Export sets** in Settings, uninstall Notae, install the other one, then tap
> **Import from a previous Notae** and pick the exported file.

1. Download `notae-<version>-arm64.apk` and its `.sha256` from the
   [latest release](https://github.com/eRgo35/notae/releases/latest).
2. Verify it. The checksum only catches a corrupted download; the signature
   check is what proves the APK came from the Notae release key.

   ```sh
   V=0.15.0
   sha256sum -c "notae-$V-arm64.apk.sha256"
   apksigner verify --print-certs "notae-$V-arm64.apk" \
     | grep -i 'SHA-256 digest: be27cd781766c5c28a9db106c07b051ceee4e0003105964595e2a848f371f601'
   ```

   `apksigner` ships with the Android SDK build tools. The `grep` must print
   one line; if it prints nothing, do not install the APK. The same
   fingerprint, in the usual colon-separated form, is published in
   [`docs/android-release.md`](docs/android-release.md) and pinned in
   `.github/workflows/release.yml`:

   ```text
   BE:27:CD:78:17:66:C5:C2:8A:9D:B1:06:C0:7B:05:1C:EE:E4:E0:00:31:05:96:45:95:E2:A8:48:F3:71:F6:01
   ```

3. Copy the APK to the tablet and open it (allow installs from your file
   manager or browser when Android asks), or run
   `adb install "notae-$V-arm64.apk"`.

> [!WARNING]
> Installed a self-built (debug) APK before? **Uninstall it first.** Android
> will not update an app signed with a different key, and uninstalling deletes
> Notae's local data (folder access, index, metadata edits) but never your
> PDFs. Releases all use one key, so later upgrades work in place.

## Quick start

**1. Put your PDFs in a folder on the tablet.** Name them
`<number> - <title>.pdf` (for example `12 - Autumn Leaves.pdf`) to get a number
and title for free; other names work and simply have no number.

**2. Open Notae and choose the folder.** Tap **Choose score folder**, pick the
folder in the Android picker and allow access. Notae then scans the folder and
indexes the PDFs. Got the scores as a ZIP or a `.ntz` package, or as a link to one? Tap **Import
scores from a ZIP**: **Choose ZIP file**, or paste the link and tap **Open in
browser**, let the browser download it, and come back (or share the file to
Notae). Importing a newer ZIP later replaces the scores and keeps your
favorites, sets, notes and drawings. Coming from 0.3.0 or 0.4.0? Tap **Import from a previous
Notae** first and pick the file the old app's **Export sets** wrote.
The import carries your favorites and sets only: details you edited (number,
title, composer, tags) and the Recent list stay in the old app. Keep the old
app installed until you have checked that 0.5.0 has what you need.

## Using Notae

- **Browse:** use the sidebar (or the chip row on a narrow window) for All
  scores and Recent, and the header buttons for grid/list and for hiding the
  sidebar. Both choices are remembered.
- **Open:** tap a score to open it in Notae's viewer (or your PDF viewer,
  per Settings). The **⋮** (More
  actions) button on every card and row opens a bottom sheet with **Open
  score**, **Score details** (the first page and metadata) and **Edit
  details**.
- **Search:** tap the search icon (or `Ctrl K`), type, and narrow by scope chip.
- **Edit:** change number, title, composer and tags from the **⋮** sheet's
  **Edit details** or from a score's details.
  Edits live in Notae's private index and never rename the PDF.
- **Notes:** add a score note in a score's details; add a set note to a score
  inside a set. Rows with a set note are marked.
- **Share a set:** use the share icon in the open set or **Share** in its ⋮
  menu, then **Share set** or **Share set with notes**. To receive one, open
  the `.notae-set` file in Notae (or use **Import sets** in Settings) and
  check the review.
- **Scan:** Notae scans when you pick a folder and when it starts. Files that
  did not change are not read again. Use **Rescan** in the Library header
  after adding files while the app is open.

### Preparing a library on a PC

A big library scans slowly on a tablet, and a tablet cannot read the words in a scan. `notae`, the PC tool, prepares
the library once for all devices and packs it into one `.ntz` file. Install it from this repository:

```sh
cargo install --locked --path apps/notae-cli
```

It needs `pdftoppm` (from poppler); `notae doctor` lists the other programs, whether they are installed, and which
commands need them.

**From a folder of PDFs to a package:**

```sh
cd my-library     # a folder of PDFs, named `<number> - <title>.pdf` where you can
notae init        # writes Indeks.csv, with a row for each PDF, and notae.json
notae ocr         # optional: reads the words of scans into Indeks.csv
notae build       # writes .notae/: what the apps read, and the thumbnails
notae check       # says what is wrong, if anything
notae pack        # writes my-library.ntz
```

Between `init` and `build`, open `Indeks.csv` in a spreadsheet and fill in what you know: composer, tags, and the
pages of the chant and of the modern notation. Save it as CSV in UTF-8, separated by commas. Sections go into
`notae.json`. After every change, run `notae build` and `notae pack` again. Then copy the `.ntz` to the tablet and
open it there as you would a ZIP, or put it behind a link. You can also copy the folder itself, `.notae/` included.

| Command | What it does | Programs it needs |
| --- | --- | --- |
| `notae init` | Writes `Indeks.csv` and `notae.json` for a folder of PDFs. Files that exist stay as they are. | none |
| `notae build` | Writes `.notae/`. An error in the library stops it, and nothing is written. | `pdftoppm`; `pdfinfo` if a score has page sets or a start page |
| `notae build --notation` | Also draws the scores line by line from `sources/`, at four line widths. **It runs the code in `sources/`.** | the same, and for LilyPond (`.ly`) `lilypond`; for MusicXML also `musicxml2ly`; for chant (`.tex`) `lualatex` and `gregorio` |
| `notae check` | Checks a folder, `.zip` or `.ntz` and changes nothing. | `pdffonts`; `pdfinfo` if a score has page sets or a start page |
| `notae pack` | Checks the library, then writes the package. `-o` names it, and `--exclude 600-899` leaves numbers out. | as `check` |
| `notae unpack` | Extracts a package into a new or empty folder. | none |
| `notae ocr` | Fills the empty `Tekst OCR` cells of `Indeks.csv` for PDFs without text. `--lang` picks the language; without it, Polish. | `pdftotext`, `pdftoppm`, `tesseract` with the language's data |
| `notae info` | Describes a folder or a package: sections, scores without text, drawings. | `pdftotext`; `pdfinfo` if a score has page sets or a start page |
| `notae doctor` | Lists these programs, their versions and the commands that need them. | none |
| `notae clean` | Removes what `notae build` wrote. | none |

Every command but `unpack` and `doctor` works on the current folder unless you name another. `notae <command> --help`
says more. The exit code is 0 when all is well or there are only warnings, and 1 when there are errors.

> [!WARNING]
> `notae build --notation` runs the code in `sources/`: LilyPond and LaTeX files are programs. Use it only with
> sources you trust. Without `--notation` nothing in `sources/` is run.

The columns of `Indeks.csv`, `notae.json`, the folders that are skipped and the limits are in
[`docs/package-format.md`](docs/package-format.md). If you keep the library in git, commit `.notae/`.

## Build from source

<details>
<summary><b>Prerequisites</b></summary>

- **Rust 1.98.1**, pinned by [`rust-toolchain.toml`](rust-toolchain.toml)
  (rustup selects it automatically, with `rustfmt` and `clippy`), with the
  `aarch64-linux-android` and `x86_64-linux-android` targets and
  `cargo-ndk` 4.1.2.
- **Android toolchain:** a JDK (21 or newer), the Android SDK with platform 36,
  build-tools 36.0.0 and NDK r28c (`28.2.13676358`), and `ANDROID_HOME`
  pointing at it.

</details>

<details>
<summary><b>Build the Android app</b></summary>

```sh
rustup target add aarch64-linux-android x86_64-linux-android
cargo install --locked --version 4.1.2 cargo-ndk

cd apps/notae-android
./gradlew assembleDebug     # debug-signed APK, arm64-v8a and x86_64 (emulator)
./gradlew assembleRelease   # unsigned arm64 release APK
```

Gradle builds the Rust core with cargo-ndk and generates its Kotlin bindings
with UniFFI. Debug builds are signed with your Android SDK debug key, so they
are **not** update-compatible with the official release APK. Release builds
are signed only by the release workflow
([`docs/android-release.md`](docs/android-release.md)). See
[`docs/android-debugging.md`](docs/android-debugging.md) for emulator setup.

</details>

<details>
<summary><b>Web app (development)</b></summary>

Run `pnpm -C apps/notae-web dev` for the dev server. For link tests and manual
tries, `pnpm -C apps/notae-web zip-server` serves ZIPs on
`127.0.0.1:8787`. The app sends the key in `X-Notae-Key` to the library host;
put it in the untracked `apps/notae-web/.env.local` as `VITE_NOTAE_KEY=...`.
Never commit it, and never use the real key in tests.

The web app syncs like the Android app. It has no voice search (Chrome would send the audio to Google), and it opens a folder as a library only in Chrome and Edge. A tagged release is deployed from this PC with `scripts/deploy-web.sh vX.Y.Z` (see `docs/android-release.md`).

</details>

`scripts/check.sh` runs the quality gates (format, Clippy, tests, docs,
`cargo deny`, coverage, and the Gradle lint, tests, screenshot checks and
release build); see [`CONTRIBUTING.md`](CONTRIBUTING.md#quality-gates).

## Project layout

```text
crates/
  notae-domain/     Filename convention, note metadata, file identity.
  notae-index/      SQLite persistence, FTS5 search and the
                    rescan reconciler.
  notae-app-core/   The app logic (state, stores, browse, search, sets,
                    scans) behind a UniFFI API for the Kotlin app.
  notae-sync/       Sync code, keys and record encryption for end-to-end
                    encrypted sync (used by the Android app).
apps/
  notae-cli/        The `notae` PC tool: builds, checks and packs a library.
  notae-sync-server/ The sync server (you run it; see `docs/sync-server.md`).
  notae-android/    The Android app (Gradle): Jetpack Compose UI and the
                    Storage Access Framework, PDF and speech platform code.
docs/               Release procedure, engineering standards, debugging guide,
                    design spec and plans.
```

The UI is Kotlin with Jetpack Compose; the app logic is Rust. Domain logic,
indexing, search, sets and the screen state live in the host-tested crates;
the Kotlin app draws the core's snapshots and adds the platform code. The product scope and
architecture are in the
[design spec](docs/superpowers/specs/2026-10-09-notae-design.md).

## Privacy & security

- **Network only for your library link and, if you turn it on, sync.** Notae connects only to the HTTPS
  link you type under **Import scores from a ZIP → From a link**, to download
  the ZIP and to check it for a newer one (on Wi-Fi or another unmetered
  network, at most hourly, or when you tap Check now), sending only
  `Notae/<version>` as its user agent. Without a link it makes no network
  request. Sync is described below.
  `aapt2 dump permissions notae-$V-arm64.apk` prints `INTERNET`,
  `CAMERA` (only at **Scan QR code**, frames stay on the device),
  `ACCESS_NETWORK_STATE` (to tell Wi-Fi from mobile data) and AndroidX's
  app-private `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
  ([ADR 0005](docs/adr/0005-library-from-a-link.md)).
  The Rust core's Android dependency graph
  (`cargo tree -p notae-app-core --no-default-features --target aarch64-linux-android`)
  contains no HTTP client, TLS or async-network crates. There are no accounts and no
  telemetry.
- **End-to-end encrypted sync (optional).** In **Settings → Sync** you
  type the address of a sync server, create a chain on one device (24 words and a
  QR code) and join the others with them. Favorites, sets, notes, drawings, recent
  scores and some settings are encrypted on the device and sent only to that server,
  which cannot read them; you choose which kinds sync. There is no default server and
  no account, and without a chain Notae makes no sync request. **Turn off sync**
  keeps your data; **Delete data on the server** removes the chain. Anyone with the
  code has full access. The web app syncs the same way.
  See [ADR 0008](docs/adr/0008-end-to-end-encrypted-sync.md) and
  [`docs/sync-server.md`](docs/sync-server.md).
- **No broad storage access.** Notae reads only the folder you pick through
  Android's Storage Access Framework, and only reads from it, or the one ZIP
  file you import.
- **PDFs are never modified.** Those in your folder are not copied, moved,
  renamed or rewritten. The PDFs of an imported ZIP are unpacked into the app's
  private storage, with the index and thumbnails.
- **Handing a score to another viewer** grants that app temporary read access to that
  one PDF.
- **Voice search** is optional: it only launches Android's installed speech
  recognizer. That recognizer is not part of Notae and may use network services
  independently; Notae requests no microphone permission.
- **Signed releases.** APKs are built from version tags and signed with a
  dedicated key whose fingerprint is published (see [Install](#install)).
- **Privacy policy:** [`PRIVACY.md`](PRIVACY.md), published at
  <https://notae.c2yz.com/privacy/> and linked from
  **Settings → About Notae → Privacy policy**.

Found a vulnerability? Follow [`SECURITY.md`](SECURITY.md) and report it
privately.

## Documentation

- [`ROADMAP.md`](ROADMAP.md): what is being built now, next and later.
- [`GLOSSARY.md`](GLOSSARY.md): the domain terms (library, score, scope,
  set, ...).
- [`CONTRIBUTING.md`](CONTRIBUTING.md#development-workflow): setup, quality
  gates and the development workflow from issue to release.
- [`docs/package-format.md`](docs/package-format.md): the `.ntz` package,
  `Indeks.csv`, `notae.json` and `library.json`.
- [`docs/sync-server.md`](docs/sync-server.md): the end-to-end encrypted sync
  server prototype, run locally.
- [`docs/android-release.md`](docs/android-release.md): cutting a release,
  signing and verification.
- [`docs/android-debugging.md`](docs/android-debugging.md): emulator setup,
  crash-log capture and the UI verification checklist.
- [`docs/engineering-standards.md`](docs/engineering-standards.md): quality
  gates and standards audit.
- [`docs/release-notes/`](docs/release-notes/) and
  [`CHANGELOG.md`](CHANGELOG.md): what changed in each release.

## Contributing

Bug reports, ideas and pull requests are welcome. Start with
[`CONTRIBUTING.md`](CONTRIBUTING.md) for the development setup, quality gates,
commit conventions and what must never be committed.

## Known limitations

What comes next is in [`ROADMAP.md`](ROADMAP.md).

- **0.7.0 is verified with host tests and screenshot tests only;** its
  animations, sharing between devices and the phone layouts have not been checked on a device or an
  emulator yet, and the Galaxy Tab S10 FE+ check is pending.
- **No OCR on the device**, by design. The words of a scan can be searched only
  if the library was prepared on a PC with `notae ocr`
  ([ADR 0007](docs/adr/0007-notae-package.md)).
- **Platforms:** Notae runs on Android phones and tablets, and the release is
  arm64 (minSdk 26). There is no desktop, iOS, Windows or macOS build.
- **Sync is optional.** It has no server of its own: you run one and type its address. Drawings are an overlay kept by Notae; they
  are never written into the PDF.
- Preview thumbnails are 400 px wide, so the full-width preview can look soft
  on a large tablet.

## License

Notae is released under the [MIT License](LICENSE). Third-party dependencies
keep their own licenses; for the Rust crates the accepted set is enforced by
`cargo deny` ([`deny.toml`](deny.toml)).
