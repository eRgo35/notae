#!/usr/bin/env bash
# Build a tagged release of the web app and deploy it to app.notae.c2yz.com from this PC.
# GitHub Actions cannot reach bastion, so this runs by hand after release.yml has passed.
# The deploy asks for sudo on bastion: run it as `! scripts/deploy-web.sh vX.Y.Z` in Claude Code.
#
# Usage: scripts/deploy-web.sh [--dry-run] vX.Y.Z
set -euo pipefail

DEPLOY="${DEPLOY:-$HOME/work/c2yz.com/notae-app/deploy.sh}"

usage() {
    echo "usage: $0 [--dry-run] vX.Y.Z" >&2
    exit 1
}

dry=()
if [[ "${1:-}" == "--dry-run" ]]; then
    dry=(--dry-run)
    shift
fi
tag="${1:-}"
[[ $# -eq 1 && "$tag" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]] || usage

root="$(git rev-parse --show-toplevel)"
cd "$root"

git rev-parse -q --verify "refs/tags/$tag^{commit}" >/dev/null || {
    echo "no such tag: $tag" >&2
    exit 1
}

env_file="$root/apps/notae-web/.env.local"
[[ -f "$env_file" ]] || {
    echo "missing apps/notae-web/.env.local (it holds VITE_NOTAE_KEY); create it first" >&2
    exit 1
}
[[ -x "$DEPLOY" ]] || {
    echo "deploy script not found or not executable: $DEPLOY" >&2
    exit 1
}

echo "==> checking the release workflow for $tag"
conclusion="$(gh run list -w release.yml --branch "$tag" --json conclusion -q '.[0].conclusion')"
[[ "$conclusion" == "success" ]] || {
    echo "release.yml for $tag is not successful (conclusion: ${conclusion:-none})" >&2
    exit 1
}

tmp="$(mktemp -d)"
cleanup() {
    git -C "$root" worktree remove --force "$tmp/src" >/dev/null 2>&1 || true
    rm -rf "$tmp"
}
trap cleanup EXIT

echo "==> checking out $tag"
git worktree add --detach "$tmp/src" "$tag" >/dev/null
cp "$env_file" "$tmp/src/apps/notae-web/.env.local"
web="$tmp/src/apps/notae-web"

echo "==> installing"
pnpm -C "$web" install --frozen-lockfile
echo "==> building the wasm core (a fresh checkout compiles the Rust core, which takes a while)"
pnpm -C "$web" wasm
echo "==> testing"
pnpm -C "$web" lint
pnpm -C "$web" typecheck
pnpm -C "$web" test
echo "==> building"
pnpm -C "$web" build

[[ -f "$web/dist/index.html" ]] || {
    echo "build produced no dist/index.html" >&2
    exit 1
}
if grep -rqF VITE_NOTAE_KEY "$web/dist"; then
    echo "dist mentions VITE_NOTAE_KEY; refusing to deploy" >&2
    exit 1
fi

echo "==> deploying ${dry[*]:+${dry[*]} }$tag"
"$DEPLOY" "${dry[@]}" "$web/dist"
