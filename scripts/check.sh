#!/usr/bin/env bash
# Runs the Notae quality gates from docs/engineering-standards.md on this machine.
#
# Usage: check.sh [fast|full]
#
#   fast  (default) cargo fmt, both Clippy passes, the wasm32 checks of the core and of notae-sync,
#         the wasm32 Clippy pass of notae-web and the test suite, then the web app's gates: install,
#         the wasm build, ESLint and Prettier, svelte-check and the Vitest suite in headless Chromium.
#         Run it while working; the opt-in pre-push hook (scripts/hooks/pre-push) runs it too.
#   full  fast, then the web app's end-to-end tests in Chromium and Firefox and, in Playwright's
#         podman image, WebKit, rustdoc, cargo deny, the coverage floor, the third-party license
#         notices and the Gradle gates of the Android app (lint, unit and screenshot tests,
#         Roborazzi verify, the release build). Run it before merging.
#
# Stops at the first failing gate. Acts on the repository this script lives in, whatever the cwd.
# Both modes need node, pnpm, wasm-bindgen at the crate's version and Playwright's Chromium; full
# also Playwright's Firefox, podman and Playwright's image (webkit_image below).
# Environment for `full` (optional): ANDROID_HOME / ANDROID_SDK_ROOT (default ~/Android/Sdk). The
# NDK is the `ndkVersion` in apps/notae-android/app/build.gradle.kts, under the SDK.
set -euo pipefail

mode=${1:-fast}
case "$mode" in
  fast | full) ;;
  *) echo "usage: $0 [fast|full]" >&2; exit 2 ;;
esac

# Not `git rev-parse --show-toplevel`: hooks in a linked worktree run with GIT_DIR set, which
# makes git report the cwd as the top level.
cd "$(dirname "${BASH_SOURCE[0]}")/.."

missing=0
command -v node > /dev/null || { echo "missing: node (install Node $(cat apps/notae-web/.nvmrc))" >&2; missing=1; }
command -v pnpm > /dev/null || { echo "missing: pnpm (install: corepack enable)" >&2; missing=1; }
wasm_bindgen=$(awk '/^name = "wasm-bindgen"$/ { getline; sub(/^version = "/, ""); sub(/"$/, ""); print; exit }' Cargo.lock)
if [ "$(wasm-bindgen --version 2> /dev/null | awk '{ print $2 }')" != "$wasm_bindgen" ]; then
  echo "missing: wasm-bindgen $wasm_bindgen (install: cargo install --locked --version $wasm_bindgen wasm-bindgen-cli)" >&2
  missing=1
fi
if ! compgen -G "${PLAYWRIGHT_BROWSERS_PATH:-$HOME/.cache/ms-playwright}/chromium_headless_shell-*" > /dev/null; then
  echo "missing: Playwright's Chromium (install: pnpm -C apps/notae-web install && pnpm -C apps/notae-web exec playwright install chromium)" >&2
  missing=1
fi
[ "$missing" = 0 ] || exit 1

# Playwright's WebKit runs in Playwright's own image, at the version of @playwright/test in
# apps/notae-web/package.json: it does not run on every Linux host (Fedora, say).
webkit_image=mcr.microsoft.com/playwright:v1.65.2-noble

if [ "$mode" = full ]; then
  export ANDROID_HOME=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}

  missing=0
  for tool in cargo-deny:0.20.2 cargo-llvm-cov:0.9.1 cargo-ndk:4.1.2 cargo-about:0.9.3; do
    name=${tool%%:*}
    if ! command -v "$name" > /dev/null; then
      # cargo-about's binary needs its `cli` feature.
      features=""
      [ "$name" = cargo-about ] && features=" --features cli"
      echo "missing: $name (install: cargo install --locked --version ${tool#*:}$features $name)" >&2
      missing=1
    fi
  done
  if ! compgen -G "${PLAYWRIGHT_BROWSERS_PATH:-$HOME/.cache/ms-playwright}/firefox-*" > /dev/null; then
    echo "missing: Playwright's Firefox (install: pnpm -C apps/notae-web exec playwright install firefox)" >&2
    missing=1
  fi
  if ! command -v podman > /dev/null; then
    echo "missing: podman, which runs the WebKit tests (install: your distribution's podman package)" >&2
    missing=1
  elif ! podman image exists "$webkit_image"; then
    echo "missing: the image $webkit_image (install: podman pull $webkit_image)" >&2
    missing=1
  fi
  if [ ! -d "$ANDROID_HOME" ]; then
    echo "missing: Android SDK at $ANDROID_HOME (set ANDROID_HOME)" >&2
    missing=1
  fi
  [ "$missing" = 0 ] || exit 1
fi

passed=0
start=$SECONDS
gate() {
  local t=$SECONDS
  echo "==> $*"
  "$@"
  echo "    $((SECONDS - t))s"
  passed=$((passed + 1))
}

# The license notices the apps show must match what cargo-about writes for the current Cargo.lock:
# Android's (about.hbs) and the Rust part of the web app's (about-web.hbs, its wasm module).
licenses() {
  cargo fetch --locked
  notices apps/notae-android/app/src/main/assets/third_party_licenses.txt about.hbs \
    -m crates/notae-app-core/Cargo.toml --no-default-features
  notices apps/notae-web/rust-licenses.txt about-web.hbs \
    -m crates/notae-web/Cargo.toml --target wasm32-unknown-unknown
}

# notices ASSET TEMPLATE CARGO-ABOUT-ARGS...: fails when ASSET differs from what cargo-about writes.
notices() {
  local asset=$1 template=$2 fresh
  shift 2
  fresh=$(mktemp)
  cargo about generate -c about.toml "$@" --locked --offline --fail "$template" -o "$fresh"
  if ! cmp -s "$fresh" "$asset"; then
    diff -u "$asset" "$fresh" | head -n 40 >&2 || true
    rm -f "$fresh"
    echo "$asset is out of date; regenerate it (docs/engineering-standards.md)" >&2
    return 1
  fi
  rm -f "$fresh"
}

# The WebKit e2e tests, in $webkit_image with the repository mounted at its own path and the host's
# network: it serves the dist-e2e/ the Chromium and Firefox gate just built, and the ZIP server.
# /tmp, where e2e/fixtures.ts keeps each test's WebKit profile, is a tmpfs: WebKit's OPFS flush is a
# real fsync, which a disk busy with other work can stall for a second. The sync server runs on the host:
# the image has no cargo, and its libraries are older than those a server built here needs.
webkit_e2e() (
  if (: < /dev/tcp/127.0.0.1/8788) 2> /dev/null; then
    echo "port 8788 is taken: the tests would run against another sync server" >&2
    exit 1
  fi
  cargo build -q -p notae-sync-server
  db=$(mktemp -d)
  target/debug/notae-sync-server --listen 127.0.0.1:8788 --db "$db/sync.sqlite" &
  server=$!
  trap 'kill "$server" || true; rm -rf "$db"' EXIT
  timeout 10 bash -c 'until (: < /dev/tcp/127.0.0.1/8788) 2> /dev/null; do sleep 0.1; done'
  podman run --rm --init --network=host --userns=keep-id --security-opt label=disable --tmpfs /tmp \
    -e HOME=/tmp -e NOTAE_E2E_PREBUILT=1 -v "$PWD:$PWD" -w "$PWD/apps/notae-web" "$webkit_image" \
    node_modules/.bin/playwright test --project webkit
)

gate cargo fmt --check
gate cargo clippy --workspace --all-targets -- -D warnings -A clippy::unwrap_used -A clippy::expect_used
gate cargo clippy --workspace --lib --bins -- -D warnings -D clippy::unwrap_used -D clippy::expect_used
gate cargo check -p notae-app-core --target wasm32-unknown-unknown --lib --no-default-features
gate cargo check -p notae-sync --target wasm32-unknown-unknown
gate cargo clippy -p notae-web --target wasm32-unknown-unknown -- -D warnings -D clippy::unwrap_used -D clippy::expect_used
gate cargo test --workspace
gate pnpm -C apps/notae-web install --frozen-lockfile
gate pnpm -C apps/notae-web wasm
gate pnpm -C apps/notae-web lint
gate pnpm -C apps/notae-web typecheck
gate pnpm -C apps/notae-web test

if [ "$mode" = full ]; then
  gate pnpm -C apps/notae-web e2e --project chromium --project firefox --project phone --project tablet --project perf
  gate webkit_e2e
  gate env RUSTDOCFLAGS="-D warnings" cargo doc --workspace --no-deps
  gate cargo deny check
  # Reuses target/llvm-cov-target between runs; no `cargo clean` needed locally.
  gate cargo llvm-cov --workspace --summary-only --fail-under-lines 84
  gate licenses
  gate apps/notae-android/gradlew -p apps/notae-android lint testDebugUnitTest verifyRoborazziDebug assembleRelease
fi

echo "All $passed gates passed in $((SECONDS - start))s"
