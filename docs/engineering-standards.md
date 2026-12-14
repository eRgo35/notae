# Engineering standards

## Local gates

Use Rust 1.98.1 from `rust-toolchain.toml`, including `rustfmt` and `clippy`. The SQLite index bundles its own SQLite, so the host build needs no system libraries.

`scripts/check.sh` runs the gates from any directory and stops at the first failure:

```sh
scripts/check.sh        # fast: the first twelve gates below
scripts/check.sh full   # all nineteen, including the Gradle gates of the Android app
```

Both modes first check that `node`, `pnpm`, `wasm-bindgen` at the crate's version and Playwright's Chromium are installed (see [The web app](#the-web-app)), and `full` also that Playwright's Firefox, `podman` with Playwright's image `mcr.microsoft.com/playwright:v1.65.2-noble`, `cargo-deny`, `cargo-llvm-cov`, `cargo-ndk`, `cargo-about` and the Android SDK are installed and names the install command for anything missing. Run `fast` while working and `full` before merging. The gates, in order:

```sh
cargo fmt --check
cargo clippy --workspace --all-targets -- -D warnings -A clippy::unwrap_used -A clippy::expect_used
cargo clippy --workspace --lib --bins -- -D warnings -D clippy::unwrap_used -D clippy::expect_used
cargo check -p notae-app-core --target wasm32-unknown-unknown --lib --no-default-features
cargo check -p notae-sync --target wasm32-unknown-unknown
cargo clippy -p notae-web --target wasm32-unknown-unknown -- -D warnings -D clippy::unwrap_used -D clippy::expect_used
cargo test --workspace
pnpm -C apps/notae-web install --frozen-lockfile
pnpm -C apps/notae-web wasm
pnpm -C apps/notae-web lint
pnpm -C apps/notae-web typecheck
pnpm -C apps/notae-web test
pnpm -C apps/notae-web e2e --project chromium --project firefox
webkit_e2e  # the WebKit e2e tests in Playwright's image (below)
RUSTDOCFLAGS="-D warnings" cargo doc --workspace --no-deps
cargo deny check
cargo llvm-cov --workspace --summary-only --fail-under-lines 84
licenses  # the third-party license notices are current (below)
apps/notae-android/gradlew -p apps/notae-android lint testDebugUnitTest verifyRoborazziDebug assembleRelease
```

An opt-in pre-push hook runs `fast`: enable it per clone with `git config core.hooksPath scripts/hooks` and skip it once with `git push --no-verify`. No hook is mandatory.

Install the pinned tools with `cargo install --locked --version 0.20.2 cargo-deny`, `cargo install --locked --version 0.9.1 cargo-llvm-cov`, `cargo install --locked --version 4.1.2 cargo-ndk` and `cargo install --locked --version 0.9.3 --features cli cargo-about`. `cargo deny` reports existing transitive duplicate versions as warnings and ignores only the unmaintained-crate advisories with no safe upgrade, each with its reason; see `deny.toml`.

The measured workspace line-coverage baseline was 85.48% (89.72% in 0.5.0); the enforced floor is 84%. Test targets may use `unwrap`/`expect` for fixtures and assertions. Workspace libraries and binaries are checked separately with both Clippy lints denied; narrowly justified lock/invariant checks are documented at their callsites.

## The web core (wasm)

The wasm32 gates compile SQLite's C code for `wasm32-unknown-unknown` (`sqlite-wasm-rs`), so they need a system `clang` with the wasm32 target (Fedora's and Ubuntu's `clang` packages have it). `notae-sync` (the sync code, keys and record encryption the apps share) is checked for `wasm32-unknown-unknown` too; it takes `getrandom`'s `wasm_js` feature on wasm32, which is all `getrandom` 0.4 needs for the browser. The wasm32 Clippy pass holds `notae-web`, the crate the browser loads, to the same panic policy as the host libraries.

`apps/notae-web/scripts/build-wasm.sh` builds the browser module: `notae-web` for `wasm32-unknown-unknown` with the `wasm` profile of the workspace `Cargo.toml` (`release` with LTO, one codegen unit and `opt-level = "s"`, not `"z"`, so the scan stays fast; Android keeps the plain `release` profile), then the JS glue with `wasm-bindgen --target web --remove-name-section` (the function-name section only helps debugging) into `apps/notae-web/src/wasm/pkg/` (generated, not committed). It stops unless `wasm-bindgen --version` equals the `wasm-bindgen` crate version in `Cargo.lock`; install the matching CLI with `cargo install --locked --version 0.2.130 wasm-bindgen-cli`. It prints the module's size and its gzip size.

## The web app

`apps/notae-web` is a Svelte 5 app built with Vite, in strict TypeScript, managed with pnpm (the `packageManager` version in its `package.json`, through `corepack enable`) on Node from its `.nvmrc`. Its gates:

- `install --frozen-lockfile`: the dependencies exactly as `pnpm-lock.yaml` has them.
- `wasm`: `scripts/build-wasm.sh` (above).
- `lint`: ESLint (the recommended rules of ESLint, typescript-eslint and eslint-plugin-svelte) and `prettier --check`.
- `typecheck`: generates the strings, then `svelte-check --fail-on-warnings`.
- `test`: generates the strings, then the Vitest suite in browser mode, in headless Chromium through Playwright. Install the browser once with `pnpm -C apps/notae-web exec playwright install chromium`.
- `e2e` (`full` only): the Playwright tests in `e2e/` against a production build (`vite build --mode e2e`, served by `vite preview` on `127.0.0.1:4173`), in Chromium, Firefox and WebKit. WebKit gets a persistent context per test (`e2e/fixtures.ts`): Playwright's WebKit has no OPFS in an ephemeral one. Install the browsers once with `pnpm -C apps/notae-web exec playwright install chromium firefox`. Playwright's WebKit does not run on every Linux host (not on Fedora), so `check.sh` runs it in Playwright's own image, at the version of `@playwright/test`: install `podman` and `podman pull mcr.microsoft.com/playwright:v1.65.2-noble` (change the tag in `scripts/check.sh` with `@playwright/test`). The `webkit_e2e` gate runs `playwright test --project webkit` in that image with the repository mounted at its own path, the host's uid (`--userns=keep-id`) and the host's network, serving the `dist-e2e/` the Chromium and Firefox gate just built (`NOTAE_E2E_PREBUILT=1`). CI runs all three browsers on Ubuntu without the image.

Every text the app shows comes from `src/lib/strings.gen.ts`, which `pnpm strings` (`scripts/gen-strings.mjs`) generates, not committed, from the Android app's `res/values{,-pl}/strings.xml` and the web-only `apps/notae-web/strings/values{,-pl}/strings.xml`. It fails on a Polish name missing in English, a name in both the Android and the web file, and a format other than `%s`, `%d`, `%N$s`, `%N$d` and `%%`. `src/lib/i18n.ts` picks Polish when the browser lists Polish before English and falls back to English for any text without a translation.

## Third-party license notices

Settings → About Notae → Open-source licenses shows `apps/notae-android/app/src/main/assets/third_party_licenses.txt`: Notae's MIT license, the license texts of the Rust crates in the Android library with each crate's repository (the source of the MPL-2.0 UniFFI crates), SQLite's public-domain notice, and the Android libraries under Apache-2.0 with its text. cargo-about writes the Rust part from `Cargo.lock` for `aarch64-linux-android` without default features, as the Gradle build compiles it, leaving out build and dev dependencies and Notae's own crates (`publish = false`); it cannot leave out proc-macro crates, so those are listed too. The accepted licenses in `about.toml` are those of `deny.toml`. The rest of the file is kept by hand in the template `about.hbs`: add a runtime Android library there when it is added to `app/build.gradle.kts`. After a dependency change, regenerate the file from the repository root:

```sh
cargo about generate -c about.toml -m crates/notae-app-core/Cargo.toml --no-default-features \
  --locked --offline --fail about.hbs -o apps/notae-android/app/src/main/assets/third_party_licenses.txt
```

The web app's Library sheet links to `/third-party-licenses.txt`, which `apps/notae-web/scripts/third-party-licenses.mjs` writes into `public/` before every `pnpm build` (`prebuild`; the file is not committed). It starts with the committed `apps/notae-web/rust-licenses.txt`: Notae's MIT license, the Rust crates in the wasm module (cargo-about with the same `about.toml`, for `wasm32-unknown-unknown`, template `about-web.hbs`) and SQLite's public-domain notice. The script then adds the license files of the npm packages the build bundles (pdf.js with the licenses of its fonts, cMaps and wasm decoders under `/pdfjs/`, Svelte, clsx and the workbox modules), read from `node_modules`; the list is in the script, taken from the build's source maps (`vite build --sourcemap`), and changes when a bundled package does. The npm part is generated on each build because `node_modules` follows the lockfile; the Rust part is committed because cargo-about is not needed to build the web app. After a Rust dependency change, regenerate it from the repository root:

```sh
cargo about generate -c about.toml -m crates/notae-web/Cargo.toml --target wasm32-unknown-unknown \
  --locked --offline --fail about-web.hbs -o apps/notae-web/rust-licenses.txt
```

The `licenses` gate of `scripts/check.sh full` and CI's Rust job run both commands into a temporary file (after `cargo fetch --locked`, so `--offline` finds every crate) and fail when one differs from its committed file.

## Android gates

The Android app in `apps/notae-android` is a Gradle build (Kotlin, Jetpack Compose). Install a JDK (21 or newer; CI uses Temurin 25), the Android SDK (`platforms;android-37.2`, `build-tools;36.0.0`, `ndk;28.2.13676358`), the `aarch64-linux-android` and `x86_64-linux-android` Rust targets and `cargo-ndk`. `ANDROID_HOME` defaults to `~/Android/Sdk` in `scripts/check.sh`. The Gradle build compiles the Rust core with cargo-ndk (16 KB pages) and generates its Kotlin bindings with UniFFI.

- `lint`: Android lint of the app.
- `testDebugUnitTest`: the JVM unit tests, Robolectric UI tests and accessibility checks. They load a host build of the Rust core through JNA.
- `verifyRoborazziDebug`: compares the Roborazzi screenshots with the baselines in `apps/notae-android/app/src/test/screenshots`. After a deliberate visual change, record new baselines with `./gradlew recordRoborazziDebug` and review the images in the diff.
- `assembleRelease`: the arm64 release build. Without the signing variables it writes an unsigned APK (see [`android-release.md`](android-release.md)).

CI also checks that the release APK is 16 KB-aligned (`zipalign -c -P 16` and every `LOAD` segment of its native libraries). Installing and reviewing the app on the Galaxy Tab S10 FE+ stays manual; follow [`android-debugging.md`](android-debugging.md).

## GitHub workflows

| Workflow | Trigger | Purpose |
| --- | --- | --- |
| `ci.yml` | push to `main`, pull requests, manual, and called by `release.yml`; push and PR runs skip changes to only Markdown or `docs/` | Four jobs with `contents: read`. **Rust checks** and **Rust tests and coverage**: the `cargo` gates above and the license notices. **Web gates**: the six `pnpm` gates above, after installing Node from `.nvmrc`, pnpm through corepack, `wasm-bindgen` and Playwright's Chromium, Firefox and WebKit (with their system libraries; this job always runs on GitHub's machines, as Playwright's WebKit does not run on the maintainer's Fedora runner), plus `pnpm build`; the pnpm store is cached (keyed on `pnpm-lock.yaml`). **Gradle gates**: the Gradle command above, then the 16 KB check; it uploads the Roborazzi diffs when a gate fails. Superseded branch/PR runs are cancelled; `main` runs are not. The Rust job frees preinstalled runner directories and sets `CARGO_INCREMENTAL=0` and `CARGO_PROFILE_DEV_DEBUG=0`; the Cargo registry and git sources are cached (keyed on `Cargo.lock`), `target/` is not. |
| `release.yml` | push of a `v*` tag | Checks the tag (`vX.Y.Z`, equal to the workspace version, on `main`, with release notes) and the signing secrets, checks that CI passed on the tagged commit, builds the APK and AAB signed with the release key, verifies them against the pinned certificate, publishes the GitHub Release with the APK and keeps the AAB as a workflow artifact for Google Play. See [`android-release.md`](android-release.md). |
| `audit.yml` | weekly, manual | `cargo deny check advisories` so new RustSec entries surface without code changes; never blocks a release. |
| `dependabot.yml` | weekly | Grouped Cargo and GitHub Actions update PRs, merged by hand. |

The workflows use first-party `actions/*`, pinned by major version, and one third-party action, `taiki-e/install-action` (installs `cargo-deny`, `cargo-about`, `cargo-llvm-cov`, `wasm-bindgen` and `cargo-ndk` at pinned versions), pinned by commit SHA. Workflows can be checked locally with `actionlint`.

## Audit summary

| Rule | Status | Severity | Evidence / remediation |
| --- | --- | --- | --- |
| BASE-001 | pass | important | `AGENTS.md` is canonical and points to these commands. |
| BASE-002 | pass | blocking | `rust-toolchain.toml` pins Rust 1.98.1, rustfmt, and clippy. |
| BASE-003 | pass | blocking | Root `Cargo.lock` is present. |
| BASE-004 | pass | blocking | `scripts/check.sh` runs the documented gates, including the Gradle gates, without hidden flags; CI runs all of them plus the 16 KB check. |
| BASE-005 | pass | advisory | `cargo fmt --check` runs in `scripts/check.sh` and in CI. |
| BASE-006 | pass | important | Clippy warnings are denied across all targets. |
| BASE-007 | pass | important | Workspace and production-only Clippy passes provide static analysis. |
| BASE-008 | pass | blocking | `cargo test --workspace` exercises the behavioral suite and real fixtures. |
| BASE-009 | pass | important | `cargo llvm-cov` enforces a measured 84% line-coverage floor. |
| BASE-010 | pass | important | `cargo deny check` audits advisories, licenses, duplicate versions, and sources. |
| BASE-011 | pass | advisory | `RUSTDOCFLAGS="-D warnings" cargo doc --workspace --no-deps` passes. |
| BASE-012 | pass | blocking | `scripts/check.sh full` and CI build the arm64 release APK. Emulator and device UI review remain manual. |
| BASE-013 | pass | important | Rescan cancellation and worker cleanup are covered by tests; worker startup errors are returned rather than panicking. |
| BASE-014 | pass | advisory | Remaining deviations below include their reason, owner, and review condition. |
| RUST-001 | pass | blocking | Exact toolchain and formatter/linter components are pinned. |
| RUST-002 | pass | important | Resolved in 0.5.0: every workspace member inherits the workspace lints. The old UI crate and its `unsafe_code = "deny"` override for the `android_main` FFI shim are gone; the Kotlin app reaches the core through UniFFI's generated bindings, which need no `unsafe` in Notae's code. |
| RUST-003 | pass | blocking | `cargo fmt --check` runs in `scripts/check.sh` and in CI. |
| RUST-004 | pass | blocking | Clippy runs across all workspace targets; no mutually exclusive features are declared. |
| RUST-005 | pass | blocking | `cargo test --workspace` runs the host behavioral suite. |
| RUST-006 | pass | advisory | Rustdoc warning-denied build passes. |
| RUST-007 | pass | important | `deny.toml` checks advisories, licenses, sources, and bans; current transitive duplicate versions are warnings, not hidden suppressions. |
| RUST-008 | pass | important | 85.48% baseline measured; 84% floor enforced. |
| RUST-009 | pass | important | Workspace libraries and binaries deny `unwrap_used` and `expect_used`; only narrow, documented invariant exceptions remain. |
| RUST-010 | pass | blocking | The workspace forbids `unsafe` and no member overrides it; Notae has no `unsafe` code. |
| COND-001 | gap | important | The workspace has domain/index/application layers, but Cargo manifests are the only direction constraint. Add a `cargo metadata`-based allowed-edge gate before introducing new internal crate dependencies. Owner: Notae maintainers. Review on the next workspace dependency change. Note (0.18.0): `notae-app-core` now depends on `notae-sync` (and, as a dev-dependency only, on `notae-sync-server`, for the in-process round tests); the edge is intended, and the gate is still open. |
| COND-002 | gap | important | Real PDF and image fixtures are tested, but there is no measured parser/render parity score. Add a fixture corpus score and floor before changing parser/rendering dependencies. Owner: Notae maintainers. Review on the next parser or renderer replacement. |
| COND-003 | not-applicable | advisory | No checked-in generated Rust or metadata artifacts require regeneration. |
| COND-004 | not-applicable | advisory | The workspace has no command-line interface; the state machines are exercised through their public APIs in integration tests. |
| COND-005 | pass | important | Closed in 0.5.0: Roborazzi screenshots of every screen, light and dark, are compared with checked-in baselines (`verifyRoborazziDebug`) in `scripts/check.sh full` and CI, headless under Robolectric. The tablet check stays manual. |
| COND-006 | gap | important | PDF inputs are parsed from files, but no fuzz harness exists. Add a fuzz target for PDF ingestion. Owner: Notae maintainers. Review before accepting a new parser or broader untrusted-input surface. |
| COND-007 | not-applicable | advisory | No latency or throughput requirement is claimed. |
| COND-008 | pass | important | `scripts/check.sh full`, CI and every release build the arm64 release APK, and CI installs and drives a debug build on an emulator; installation and interaction on the tablet remain a manual release check. |

`cargo deny` allows the MIT project license, the permissive licenses of the Rust dependencies and MPL-2.0 for UniFFI (owner-approved; file-level copyleft, used unmodified). UniFFI's generated scaffolding compiles under `#![forbid(unsafe_code)]`, so `notae-app-core` needs no exception.
