#!/usr/bin/env bash
# Builds the Notae core for the browser: notae-web for wasm32-unknown-unknown with the size-optimized
# `wasm` profile (Cargo.toml), then the wasm-bindgen JS glue into apps/notae-web/src/wasm/pkg/ (not
# committed). Prints the module's size and its gzip size.
#
# Needs wasm-bindgen-cli at the version of the wasm-bindgen crate in Cargo.lock, and a clang with the
# wasm32 target (SQLite's C code is compiled for wasm). Acts on the repository, whatever the cwd.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../../.."

locked=$(awk '/^name = "wasm-bindgen"$/ { getline; sub(/^version = "/, ""); sub(/"$/, ""); print; exit }' Cargo.lock)
installed=$(wasm-bindgen --version | awk '{ print $2 }')
if [ "$installed" != "$locked" ]; then
  echo "wasm-bindgen $installed does not match the crate's $locked in Cargo.lock" >&2
  echo "(install: cargo install --locked --version $locked wasm-bindgen-cli)" >&2
  exit 1
fi

cargo build --profile wasm --target wasm32-unknown-unknown -p notae-web
wasm-bindgen --target web --remove-name-section --out-dir apps/notae-web/src/wasm/pkg \
  target/wasm32-unknown-unknown/wasm/notae_web.wasm

wasm=apps/notae-web/src/wasm/pkg/notae_web_bg.wasm
echo "$wasm: $(wc -c < "$wasm") bytes, $(gzip -9c "$wasm" | wc -c) bytes gzipped"
