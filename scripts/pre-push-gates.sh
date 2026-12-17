#!/usr/bin/env bash
# Git pre-push hook: pushing a release tag (v*) runs the full quality gates here first, and a failure stops the push.
# GitHub runs no gates; release.yml only builds, signs and publishes. Install once per checkout:
#   ln -sf ../../scripts/pre-push-gates.sh .git/hooks/pre-push
set -euo pipefail
tags=0
while read -r local_ref _ remote_ref _; do
  case "$remote_ref" in refs/tags/v*) [ "$local_ref" = "(delete)" ] || tags=1 ;; esac
done
[ "$tags" -eq 1 ] || exit 0
root=$(git rev-parse --show-toplevel)
echo "pre-push: a release tag: running scripts/check.sh full" >&2
ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk} "$root/scripts/check.sh" full </dev/null
