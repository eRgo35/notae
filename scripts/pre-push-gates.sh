#!/usr/bin/env bash
# Git pre-push hook: pushing a release tag (v*) runs the full quality gates here first, and a failure stops the push.
# GitHub runs no gates; release.yml only builds, signs and publishes. Install once per checkout:
#   ln -sf ../../scripts/pre-push-gates.sh .git/hooks/pre-push
set -euo pipefail
tags=0
head=$(git rev-parse HEAD)
while read -r local_ref local_sha remote_ref _; do
  case "$remote_ref" in
    refs/tags/v*)
      [ "$local_ref" = "(delete)" ] && continue
      tags=1
      # The gates check the working tree, so the tag must name exactly what is checked out, with nothing uncommitted.
      if [ "$(git rev-parse "$local_sha^{commit}")" != "$head" ]; then
        echo "pre-push: ${remote_ref#refs/tags/} is not the checked-out commit; check it out first" >&2
        exit 1
      fi
      ;;
  esac
done
[ "$tags" -eq 1 ] || exit 0
if [ -n "$(git status --porcelain)" ]; then
  echo "pre-push: uncommitted changes; commit or stash them before pushing a release tag" >&2
  exit 1
fi
root=$(git rev-parse --show-toplevel)
echo "pre-push: a release tag: running scripts/check.sh full" >&2
ANDROID_HOME=${ANDROID_HOME:-$HOME/Android/Sdk} "$root/scripts/check.sh" full </dev/null
