# Versions and native notation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A general Version switch (Feature A) and native notation drawn at four widths in the app's colours (Feature B), for 0.18.0.

**Architecture:** `Wersje` in `Indeks.csv` → `versions` in `library.json` → a `versions` table in the index → `Viewer.versions` in the snapshot → the View menu's Version group in both apps; the old chant/modern fields become two versions. `notae build --notation` writes `<kind>-<width>.pdf` and lists `widths`; the snapshot gives each kind's files with their widths; both apps' line-by-line view picks a file by width ÷ zoom and tints it.

**Tech Stack:** Rust 1.98.1 (`notae-domain`, `notae-index`, `notae-app-core`, `notae-cli`), UniFFI, Kotlin/Compose, Svelte 5 + pdf.js, LilyPond 2.26, LuaLaTeX with Gregorio.

**Spec:** `docs/superpowers/specs/2026-12-13-versions-and-native-notation-design.md`

## Global Constraints

- No new dependencies; no `unwrap`/`expect` in production Rust; no `unsafe`.
- Strings in English and Polish, Android `res/values{,-pl}` (shared with the web) or web `strings/values{,-pl}`.
- Feature A in every layer before Feature B. Conventional Commits, small, no attribution lines.
- Roborazzi baselines re-recorded only for intended changes, in their own `test(ui): …` commit.
- Gate: `ANDROID_HOME=~/Android/Sdk scripts/check.sh full`.

---

## Feature A

### Task A1: Domain and CLI

**Files:** `crates/notae-domain/src/{package.rs,sidecar.rs,lib.rs}`, `apps/notae-cli/src/{index_csv.rs,build.rs,check.rs,init.rs,info.rs}`, tests in `apps/notae-cli/tests/`.

- [ ] Failing tests: `versions_parse` (`A: 1-2; B: 3`, spaces, a `;` at the end, empty name, repeated name, no colon, bad ranges); `versions_round_trip_and_a_bad_one_leaves_the_entry_readable`; CLI: `wersje_become_versions`, `wersje_and_old_columns_together_is_an_error`, `check_reports_versions_past_the_end_and_unnamed`, `pages_in_no_version_are_a_warning`.
- [ ] `Version { name, pages }`, `parse_versions`, `validate_versions(&[Version], Option<u32>)`; `SidecarEntry.versions` (lenient) and `SidecarEntry::versions()`.
- [ ] `notae init` writes the `Wersje` column; `info` counts scores with versions.
- [ ] `cargo test -p notae-domain -p notae-cli`; commit `feat(cli): read versions from the Wersje column`.

### Task A2: Index and core

**Files:** `crates/notae-index/migrations/0007_versions.sql`, `crates/notae-index/src/{schema.rs,store.rs,search.rs}`, `crates/notae-app-core/src/{sidecar.rs,operations/rescan.rs,ui/*.rs,ui_prefs.rs,api/{action,snapshot}.rs,api.rs}`.

- [ ] Failing tests: `versions_are_stored_and_cleared`; `a_sidecar_with_versions_reaches_the_viewer`; `old_page_sets_become_chant_and_modern`; `viewer_version_pref_round_trips` (`all`, a name with `=` and spaces, unknown values).
- [ ] `ViewerVersion { name: VersionName, pages }`, `VersionName::{Chant, Modern, Named { name }}`; `Viewer.versions` replaces `chant_pages`/`modern_pages`; `modern_from_page` stays (the apps need the page count).
- [ ] Pref `viewer_version: Option<VersionChoice>` (`All` or `Named { name }`), action `SetViewerVersion`; `ViewerNotation` and `SetViewerNotation` go.
- [ ] Web types (`apps/notae-web/src/lib/core/types.ts`) follow. Commit `feat(core): versions of a score`.

### Task A3: Android

**Files:** `platform/PageRenderer.kt` (`versionPages`), `ui/viewer/{ViewerScreen,ViewMenu}.kt`, strings, tests (`PageRangeTest`, `ViewerScreenTest`, `LineByLineTest`).

- [ ] Version group lists the names and All pages; shown only for ≥ 2 valid versions; the bar names the version. The remembered name picks the version, else the first. Line by line follows the drawing rule of the spec.
- [ ] PL strings: `Wersja`, `Chorał`, `Współczesny`, `Wszystkie strony`. Commit `feat(viewer): the Version switch`; baselines in `test(ui): …`.

### Task A4: Web

**Files:** `src/lib/viewer-math.ts` (`versionPages`), `src/ui/Viewer.svelte`, tests, `e2e/viewer.spec.ts`.

- [ ] As Task A3. Commit `feat(web): the Version switch`.

### Task A5: Docs and schola

- [ ] `docs/package-format.md` (column, field, version table 0.18.0, check list), `GLOSSARY.md` (**Version**), `CHANGELOG.md`. Commit `docs: describe versions`.
- [ ] schola: `narzedzia/wersje.py` fills `Wersje` (spec), README in Polish; `notae build schola`, `notae check schola`; commit in schola, no push.

## Feature B

### Task B1: Drawing at four widths

**Files:** `apps/notae-cli/src/{notation.rs,modern-lines.ly,check.rs,pack.rs,clean.rs}`, `crates/notae-domain/src/sidecar.rs`.

- [ ] Failing tests: `each_source_is_drawn_at_every_width`; `old_single_width_files_are_still_listed_and_packed`; `check_reports_a_missing_width`; `the_widths_count_in_the_digest`.
- [ ] `Notation.widths`, `Notation::files()`; `Engraver` methods take a width in mm. LilyPond: `line-width` set on the book's paper and `\break` dropped; Gregorio: page width. `DRAWING_VERSION` 2.
- [ ] Commit `feat(cli): draw native notation at four widths`.

### Task B2: Core

- [ ] `ViewerNotes { chant, modern }` become lists of `LineFile { width_mm: Option<u32>, path }`; index `notation.widths`. Pref `native_notation: bool`, action `SetNativeNotation`. Commit `feat(core): line files by width and the native notation setting`.

### Task B3: Android and web

- [ ] Pick the file: widest `width_mm ≤ windowWidthDp × 0.15875 ÷ zoom`, else the narrowest; it fills the width and pinching only moves between files. Tint: white → transparent, black → `foreground`, on `background`.
- [ ] Settings switch; a score with drawings opens line by line when on; the View menu switch turns it off for the score; a set piece with hand drawings, or Draw tapped, goes to the PDF with a cue.
- [ ] Commits `feat(viewer): native notation in the app's colours`, `feat(web): native notation in the app's colours`, baselines in `test(ui): …`.

### Task B4: Docs and schola

- [ ] `docs/package-format.md` (files, `widths`, versions table), ADR 0007 consequence, `CHANGELOG.md`, `README.md`.
- [ ] `notae build --notation schola` in the background; commit `.notae` in schola, no push; report `du -sh schola/.notae/notation`.
