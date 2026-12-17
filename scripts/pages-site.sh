#!/usr/bin/env bash
# Assembles the project site (https://notae.c2yz.com) for the Pages workflow from .github/pages/:
# the hand-written home page (index.html, site.css, the resized screenshots in img/ and the
# self-hosted fonts in fonts/), and PRIVACY.md as /privacy/ in the default.html layout.
#
# Usage: pages-site.sh <output-dir>
#
# The site is built by GitHub's Jekyll (kramdown), which copies the home page as it is and renders
# the privacy policy; relative links in PRIVACY.md are pointed at the repository here.
#
# The screenshots in .github/pages/img/ are resized WebP copies of docs/store/screenshots/
# (phone/01-library, 03-search, 05-set, 07-line-by-line; tablet/01-library as tablet.webp):
# after refreshing the store screenshots, remake them with
#   magick docs/store/screenshots/phone/NAME.png -resize x800 -strip -quality 88 .github/pages/img/NAME.webp
#   magick docs/store/screenshots/tablet/01-library.png -resize x1000 -strip -quality 88 .github/pages/img/tablet.webp
set -euo pipefail

out=${1:?usage: $0 <output-dir>}
repo=$(cd "$(dirname "$0")/.." && pwd)
pages=$repo/.github/pages
blob=https://github.com/eRgo35/notae/blob/main

mkdir -p "$out/privacy" "$out/_layouts"
cp "$pages/index.html" "$pages/site.css" "$out/"
cp -r "$pages/img" "$pages/fonts" "$out/"
cp "$repo/docs/images/notae-icon.png" "$out/img/icon.png"
cp "$pages/default.html" "$out/_layouts/default.html"
cat > "$out/_config.yml" <<'YAML'
title: Notae
description: Your sheet-music PDFs, searchable on a phone, a tablet and the web. No account, no analytics.
YAML

# Empty front matter keeps Jekyll from also publishing the Markdown source next to the page.
{
  printf -- "---\n---\n"
  perl -0pe "
    s#\]\((?!https?:|\#|mailto:)([^)]+)\)#]($blob/\$1)#g;
    s#href=\"(?!https?:|\#|mailto:)([^\"]+)\"#href=\"$blob/\$1\"#g;
  " "$repo/PRIVACY.md"
} > "$out/privacy/index.md"
