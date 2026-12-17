<p align="center">
  <img src="docs/images/readme/hero.svg" width="100%" alt="Notae, a sheet-music library: your PDFs, searchable on phone, tablet and the web, with no account">
</p>

<p align="center">
  <a href="https://github.com/eRgo35/notae/actions/workflows/ci.yml"><img src="https://github.com/eRgo35/notae/actions/workflows/ci.yml/badge.svg?branch=main" alt="CI"></a>
  <a href="https://github.com/eRgo35/notae/releases/latest"><img src="https://img.shields.io/github/v/release/eRgo35/notae" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-MIT-blue.svg" alt="MIT license"></a>
  <a href="#android"><img src="https://img.shields.io/badge/Android-8.0%2B%20%7C%20arm64-3DDC84?logo=android&amp;logoColor=white" alt="Android 8.0+ (API 26), arm64"></a>
  <a href="#web-app"><img src="https://img.shields.io/badge/web-app.notae.c2yz.com-2F6FEB" alt="Web app at app.notae.c2yz.com"></a>
</p>

<p align="center">
  <a href="https://github.com/eRgo35/notae/releases/latest"><b>Download for Android</b></a> ·
  <a href="https://app.notae.c2yz.com"><b>Open the web app</b></a> ·
  <a href="#quick-start">Quick start</a> ·
  <a href="#documentation">Docs</a> ·
  <a href="CHANGELOG.md">Changelog</a> ·
  <a href="ROADMAP.md">Roadmap</a>
</p>

<p align="center">
  <img src="docs/images/readme/showcase.png" width="100%" alt="Notae 0.22 on three screens: the web app in a browser with the library grid and the details of Silent Night beside it; a tablet with All scores grouped into Hymns and German chorales; a phone in the dark theme showing the set Christmas Midnight Mass with numbered pieces and a Homily note">
</p>

<p align="center"><sub>Real captures of Notae 0.22: the web app in Chrome at 1440×900, and the Android app on tablet and phone emulators, with the public-domain sample scores and demo set from <a href="docs/store/">docs/store</a>.</sub></p>

## Why Notae

If you keep a few hundred scanned or exported scores as plain PDFs, a file manager gives you file names and nothing
else. Notae puts a private catalogue on top of your folder and leaves the PDFs exactly where they are, or unpacks a
ZIP of scores (say, from your choir's link) into its own storage. Find a piece by title, composer, tag or the words
it sets, gather the pieces of a service into a set, and read them in Notae's viewer, with your pen marks kept beside
the PDF, never in it.

There is no account and no cloud. The only network use is your library link and, if you turn it on, sync to a server
you run.

## What it does

- **Browse** as a card grid or a dense list, grouped into the library's sections, with **Recent** and **Favorites**.
  On a tablet the library and a score's details sit side by side; on a phone the title collapses as you scroll.
  Light and dark themes follow the system.
- **Search** titles, composers, tags and lyrics, with highlighted lyric snippets. Search ignores case and Polish
  diacritics, so `lodz` finds `Łódź`. `Ctrl K` (or `/` on the web) jumps to it.
- **Sets** for each service or concert: drag to reorder, add text notes such as *Homily* between pieces, and share a
  set as a `.notae-set` file (never the PDFs).
- **Read** in Notae's viewer: one page or two, turned or scrolled, fit to page, width or height; tap the edges, swipe
  or use the keyboard. Scores prepared on a PC can also be shown **line by line**, re-wrapped to fit the screen.
- **Draw** with a pen, highlighter, eraser and text boxes on any score, with undo. A stylus draws and a finger turns
  pages. Drawings are an overlay; the PDF is never changed.
- **Notes and details:** edit number, title, composer and tags without renaming the file, add a score note, or a set
  note that shows only within that set.
- **Select several** by pressing and holding, to favorite, add to a set or share them together.

## How it works

<p align="center">
  <img src="docs/images/readme/how-it-works.svg" width="100%" alt="Your scores come from a folder of PDFs, a ZIP or .ntz file, or a link to one, which the notae PC tool can prepare. One Rust core indexes and searches them on your device, inside the Android app and, as WebAssembly, inside the web app. Optional end-to-end encrypted sync goes to a server you run.">
</p>

The app logic is one Rust core. The Android app (Jetpack Compose) reaches it through UniFFI; the web app (Svelte)
runs it compiled to WebAssembly, so both index and search on the device. File names such as
`12 - Autumn Leaves.pdf` give a number and title for free, and files are tracked by their SHA-256, so a renamed PDF
stays one score. The apps read a PDF's own text; the words of a *scan* become searchable only after `notae ocr` on a
PC ([ADR 0007](docs/adr/0007-notae-package.md)).

## Get Notae

### Android

A signed **arm64** APK for Android 8.0 (API 26) or newer is attached to every
[GitHub release](https://github.com/eRgo35/notae/releases/latest). Notae is also on Google Play, in closed testing.

> [!NOTE]
> Google Play signs the app with its own key, so the GitHub APK and the Play app cannot update each other. To switch,
> use **Export sets** in Settings, uninstall Notae, install the other one, and import the file on the welcome screen.

<details>
<summary><b>Install and verify the APK</b></summary>

1. Download `notae-<version>-arm64.apk` and its `.sha256` from the
   [latest release](https://github.com/eRgo35/notae/releases/latest).
2. Verify it. The checksum only catches a corrupted download; the signature check proves the APK came from the Notae
   release key.

   ```sh
   V=0.22.0
   sha256sum -c "notae-$V-arm64.apk.sha256"
   apksigner verify --print-certs "notae-$V-arm64.apk" \
     | grep -i 'SHA-256 digest: be27cd781766c5c28a9db106c07b051ceee4e0003105964595e2a848f371f601'
   ```

   `apksigner` ships with the Android SDK build tools. The `grep` must print one line; if it prints nothing, do not
   install the APK. The same fingerprint is published in [`docs/android-release.md`](docs/android-release.md) and
   pinned in `.github/workflows/release.yml`:

   ```text
   BE:27:CD:78:17:66:C5:C2:8A:9D:B1:06:C0:7B:05:1C:EE:E4:E0:00:31:05:96:45:95:E2:A8:48:F3:71:F6:01
   ```

3. Open the APK on the device (allow installs from your file manager or browser when Android asks), or run
   `adb install "notae-$V-arm64.apk"`.

> [!WARNING]
> Installed a self-built (debug) APK before? **Uninstall it first.** Android will not update an app signed with a
> different key. Uninstalling deletes Notae's own data (folder access, index, edits) but never your PDFs.

</details>

### Web app

Open **[app.notae.c2yz.com](https://app.notae.c2yz.com)**. It is the same app in the browser: the library is stored in
the browser on your computer, and it syncs like the Android app. It opens a folder as a library only in Chrome and
Edge; every browser can import a ZIP, an `.ntz` or a link. It has no voice search.

### PC tool

`notae` prepares a library once for every device: it reads the words of scans, makes thumbnails, draws scores line
by line and packs it all into one `.ntz` file. See [Preparing a library on a PC](#preparing-a-library-on-a-pc).

```sh
cargo install --locked --path apps/notae-cli
```

## Quick start

1. **Gather your PDFs** in one folder. Name them `<number> - <title>.pdf` (for example `12 - Autumn Leaves.pdf`) to
   get a number and title for free; other names work too.
2. **Open Notae.** On the welcome screen, under **Where are your scores?**, pick the folder, paste a link to a ZIP,
   or import a ZIP or `.ntz` file. Notae scans it and shows the library.
3. **Already use Notae on another device?** Tap **Join sync** and scan the code from it, or **Restore a backup** from
   an exported `.ntz`.

Importing a newer ZIP later replaces the scores and keeps your favorites, sets, notes and drawings. A folder is
rescanned when Notae starts; files that did not change are not read again.

## Preparing a library on a PC

A big library scans slowly on a tablet, and no app can read the words in a scan. The `notae` tool does that work once:

```sh
cd my-library     # a folder of PDFs, named `<number> - <title>.pdf` where you can
notae init        # writes Indeks.csv, with a row for each PDF, and notae.json
notae ocr         # optional: reads the words of scans into Indeks.csv
notae build       # writes .notae/: what the apps read, and the thumbnails
notae check       # says what is wrong, if anything
notae pack        # writes my-library.ntz
```

Between `init` and `build`, fill in `Indeks.csv` in a spreadsheet (composer, tags, the pages of the chant and of the
modern notation), saved as UTF-8 CSV with commas. Sections go into `notae.json`. After every change, run
`notae build` and `notae pack` again, then open the `.ntz` in the app or put it behind a link. It needs `pdftoppm`
(from poppler); `notae doctor` lists the other programs and which commands need them.

<details>
<summary><b>All commands</b></summary>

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

Every command but `unpack` and `doctor` works on the current folder unless you name another; `notae <command> --help`
says more. The exit code is 0 when all is well or there are only warnings, and 1 when there are errors. The columns
of `Indeks.csv`, `notae.json`, the skipped folders and the limits are in
[`docs/package-format.md`](docs/package-format.md). If you keep the library in git, commit `.notae/`.

</details>

> [!WARNING]
> `notae build --notation` runs the code in `sources/`: LilyPond and LaTeX files are programs. Use it only with
> sources you trust. Without `--notation` nothing in `sources/` is run.

## Privacy & security

- **No accounts, no analytics, no crash reporting.** Notae connects only to the HTTPS library link you type and, if
  you turn it on, to your sync server. Without them it makes no network request. The Rust core's Android build
  contains no HTTP client, TLS or async-network crates
  (`cargo tree -p notae-app-core --no-default-features --target aarch64-linux-android`).
- **Your PDFs are never modified.** A folder is read in place through Android's folder picker, read-only; an imported
  ZIP is unpacked into the app's private storage. Handing a score to another PDF app grants it read access to that one
  file only.
- **Sync is optional and end-to-end encrypted.** There is no default server: you type the address of one you run,
  create a chain on one device (24 words and a QR code) and join the others with it. Favorites, sets, notes, drawings,
  recent scores and some settings are encrypted on the device; the server cannot read them. See
  [ADR 0008](docs/adr/0008-end-to-end-encrypted-sync.md) and [`docs/sync-server.md`](docs/sync-server.md).
- **One permission to approve:** the camera, only at **Scan QR code**, and its frames never leave the device. The app
  also holds `INTERNET` and `ACCESS_NETWORK_STATE` (to check for library updates on Wi-Fi only).
- **Signed releases**, built from version tags with a key whose fingerprint is published above.

The full policy is [`PRIVACY.md`](PRIVACY.md), published at <https://notae.c2yz.com/privacy/>. Found a vulnerability?
Follow [`SECURITY.md`](SECURITY.md) and report it privately.

## Build from source

<details>
<summary><b>Prerequisites</b></summary>

- **Rust 1.98.1**, pinned by [`rust-toolchain.toml`](rust-toolchain.toml) (rustup selects it automatically, with
  `rustfmt` and `clippy`), with the `aarch64-linux-android` and `x86_64-linux-android` targets and `cargo-ndk` 4.1.2.
- **Android toolchain:** a JDK (21 or newer), the Android SDK with platform 36, build-tools 36.0.0 and NDK r28c
  (`28.2.13676358`), and `ANDROID_HOME` pointing at it.
- **Web app:** Node and pnpm, the `wasm32-unknown-unknown` target, `wasm-bindgen-cli` at the version in
  `Cargo.lock` and a clang that targets wasm (see `apps/notae-web/scripts/build-wasm.sh`).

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

Gradle builds the Rust core with cargo-ndk and generates its Kotlin bindings with UniFFI. Debug builds are signed
with your SDK debug key, so they are **not** update-compatible with the release APK. Release builds are signed only by
the release workflow ([`docs/android-release.md`](docs/android-release.md)). See
[`docs/android-debugging.md`](docs/android-debugging.md) for emulator setup.

</details>

<details>
<summary><b>Run the web app</b></summary>

```sh
pnpm -C apps/notae-web install
pnpm -C apps/notae-web wasm     # builds the core to WebAssembly
pnpm -C apps/notae-web dev
```

`pnpm -C apps/notae-web zip-server` serves ZIPs on `127.0.0.1:8787` for link tests. The app sends its key in
`X-Notae-Key` to the Notae library hosts; put it in the untracked `apps/notae-web/.env.local` as `VITE_NOTAE_KEY=...`.
Never commit it, and never use the real key in tests. Releases are deployed with `scripts/deploy-web.sh vX.Y.Z`
([`docs/android-release.md`](docs/android-release.md)).

</details>

`scripts/check.sh` runs the quality gates: format, Clippy, tests, docs, `cargo deny`, coverage, the web lint, unit
and end-to-end tests, and the Gradle lint, tests, screenshot checks and release build. See
[`CONTRIBUTING.md`](CONTRIBUTING.md#quality-gates).

<details>
<summary><b>Project layout</b></summary>

```text
crates/
  notae-domain/       File-name convention, score metadata, file identity.
  notae-index/        SQLite persistence, FTS5 search and the rescan reconciler.
  notae-app-core/     The app logic (state, browse, search, sets, scans) behind a UniFFI API.
  notae-web/          The core for the browser, wrapped by the WebAssembly bindings.
  notae-sync/         Keys and record encryption for end-to-end encrypted sync.
apps/
  notae-android/      The Android app (Gradle): Jetpack Compose UI and the platform code.
  notae-web/          The web app (Svelte 5, Vite).
  notae-cli/          The `notae` PC tool: builds, checks and packs a library.
  notae-sync-server/  The sync server you run (`docs/sync-server.md`).
docs/                 Release procedure, engineering standards, ADRs, debugging guide, specs and plans.
```

Domain logic, indexing, search, sets and the screen state live in host-tested Rust crates; the apps draw the core's
snapshots and add the platform code. The product scope and architecture are in the
[design spec](docs/superpowers/specs/2026-10-09-notae-design.md).

</details>

## Documentation

- [`ROADMAP.md`](ROADMAP.md): what is being built now, next and later.
- [`GLOSSARY.md`](GLOSSARY.md): the domain terms (library, score, scope, set, ...).
- [`CONTRIBUTING.md`](CONTRIBUTING.md#development-workflow): setup, quality gates and the workflow from issue to release.
- [`docs/package-format.md`](docs/package-format.md): the `.ntz` package, `Indeks.csv`, `notae.json` and `library.json`.
- [`docs/sync-server.md`](docs/sync-server.md): running the end-to-end encrypted sync server.
- [`docs/android-release.md`](docs/android-release.md): cutting a release, signing and verification.
- [`docs/android-debugging.md`](docs/android-debugging.md): emulator setup, crash logs and the UI checklist.
- [`docs/engineering-standards.md`](docs/engineering-standards.md): quality gates and standards.
- [`CHANGELOG.md`](CHANGELOG.md) and [`docs/release-notes/`](docs/release-notes/): what changed in each release.

## Known limitations

- **No OCR in the apps,** by design. The words of a scan are searchable only if the library was prepared on a PC with
  `notae ocr`. A PDF's own text layer is read on the device on Android 15 (API 35) and later, and in the web app.
- **Platforms:** Android phones and tablets (arm64, Android 8.0+) and the web app. There is no iOS, Windows or macOS
  app; on those, use the web app.
- **Sync has no server of its own:** you run one and type its address.
- PDFs from LilyPond's default backend with a TrueType text font carry no Unicode map, so letters such as ü can come
  out wrong in search; engrave them with `lilypond -dbackend=cairo`.

## Contributing

Bug reports, ideas and pull requests are welcome. Start with [`CONTRIBUTING.md`](CONTRIBUTING.md) for the
development setup, quality gates, commit conventions and what must never be committed.

## License

Notae is released under the [MIT License](LICENSE). Third-party dependencies keep their own licenses; for the Rust
crates the accepted set is enforced by `cargo deny` ([`deny.toml`](deny.toml)).
