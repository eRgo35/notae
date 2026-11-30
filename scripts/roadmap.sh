#!/usr/bin/env bash
# Rewrites the planned part of ROADMAP.md, between its `roadmap:start` and `roadmap:end` markers, from the open
# milestones: each version milestone in version order, then `Later`, each with its issues. `roadmap.yml` runs it
# whenever an issue or milestone changes; run it by hand with `scripts/roadmap.sh` (needs `gh` and `jq`).
set -euo pipefail

cd "$(dirname "$0")/.."
repo=${GITHUB_REPOSITORY:-$(gh repo view --json nameWithOwner --jq .nameWithOwner)}
file=ROADMAP.md

# Titles come from issue authors: keep them plain text in the Markdown.
render='
  def plain: gsub("[\\\\`*_<>\\[\\]|]"; "");
  .[] | "- [\(if .state == "closed" then "x" else " " end)] [#\(.number)](\(.html_url)) \(.title | plain)"'

section() { # milestone json
    local number title url description open closed
    number=$(jq -r .number <<<"$1") title=$(jq -r .title <<<"$1") url=$(jq -r .html_url <<<"$1")
    description=$(jq -r '.description // ""' <<<"$1") open=$(jq -r .open_issues <<<"$1") closed=$(jq -r .closed_issues <<<"$1")
    if [ "$title" = Later ]; then echo "## Later"; else echo "## Next: ${title#v}"; fi
    echo
    [ -z "$description" ] || { echo "$description"; echo; }
    echo "$closed of $((open + closed)) done ([milestone]($url))."
    echo
    gh api --paginate "repos/$repo/issues?milestone=$number&state=all&per_page=100" \
        --jq '[.[] | select(.pull_request | not)] | sort_by(.state != "closed", .number)' | jq -r "$render"
    echo
}

{
    echo '<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->'
    echo
    gh api --paginate "repos/$repo/milestones?state=open&per_page=100" --jq '.[]' |
        jq -s -c 'sort_by(if .title == "Later" then [999999] else (.title | ltrimstr("v") | split(".") | map(tonumber? // 0)) end) | .[]' |
        while IFS= read -r m; do section "$m"; done
    echo '<!-- roadmap:end -->'
} > "$file.part"

awk -v part="$file.part" '
    /<!-- roadmap:start/ { while ((getline line < part) > 0) print line; skip = 1; next }
    /<!-- roadmap:end -->/ { skip = 0; next }
    !skip' "$file" > "$file.new"
grep -q 'roadmap:start' "$file.new" || { echo "no roadmap:start marker in $file" >&2; rm -f "$file.part" "$file.new"; exit 1; }
mv "$file.new" "$file"
rm -f "$file.part"
