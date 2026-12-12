# Native notation (#115) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A **Notes** view that shows a score line by line at the screen's width, drawn on the PC from the LilyPond and Gregorio sources.

**Architecture:** `notae build --notation` renders each source to a PDF with one line of music per page, `.notae/notation/<sha256>/<chant|modern>.pdf`. `library.json` lists which exist. The viewer opens that PDF through the page source it already has and stacks its pages.

**Tech Stack:** Rust (`apps/notae-cli`), LilyPond 2.26, LuaLaTeX with Gregorio, poppler (`pdfunite`), Kotlin/Compose.

**Spec:** `docs/superpowers/specs/2026-12-12-ntz-package-design.md` (on `feat/ntz-package`), section "Native notation (#115)"

**Runs after** tasks 1 to 6 of `2026-12-12-ntz-package.md`, on the same branch.

## Trial results (2026-12-12)

- LilyPond: `-dinclude-settings=lilypond-book-preamble.ly -dseparate-page-formats=pdf` writes one PDF per line. "Adeste Fideles": 106 KB.
- Gregorio: all 35 chant sources are LaTeX files with headings and text between the chants. A Lua function in the output routine ships every line of the page as a page of its own. The source needs no change. "Msza VIII" (5 chants): 35 lines, 55 KB, with title, headings, initials, mode numbers and source note intact.
- The 14 LaTeX files with lyrics only have no notes and are skipped. All 208 `.ly` and 49 `.tex` files have their PDF's file stem.

## Global Constraints

- The constraints of `2026-12-12-ntz-package.md` apply. No new dependency.
- `.ly` gives `modern`, a `.tex` that uses Gregorio gives `chant`. A source is matched by the PDF's file stem in `sources/`.
- Chant line width: 400 pt. LilyPond keeps the source's own width, because the sources set their line breaks by hand.
- The PDF stays the default view and the fallback. Drawings are not shown in the Notes view.
- A source that fails to render is a warning naming the score; the build goes on.

## Review Focus

1. **A score whose source changed but whose PDF did not:** the notation is rendered again. Task 1 (`a_changed_source_is_rendered_again`).
2. **A package listing a notation file that is missing or broken:** the viewer shows the PDF and does not crash. Task 2 (`aMissingNotationFileFallsBackToThePdf`).
3. **Switching to Notes and back:** the PDF returns to the page it was on. Task 2 (`leavingNotesKeepsThePdfPage`).
4. **A long score (300 or more lines):** scrolling stays smooth, because only lines near the screen are rendered. Task 2 (`onlyVisibleLinesAreRendered`).
5. **Dark mode:** lines invert as PDF pages do. Task 2 (`notesFollowThePageColours`).

---

### Task 1: `notae build --notation`

**Files:** create `apps/notae-cli/src/notation.rs`, `apps/notae-cli/src/chant-lines.lua`; modify `main.rs`, `lib.rs`, `build.rs`, `check.rs`, `crates/notae-domain/src/sidecar.rs`; test `tests/notation.rs`.

**Interfaces, produces:** `trait Engraver { fn lilypond(&self, source: &Path, out: &Path) -> Result<(), String>; fn gregorio(&self, source: &Path, out: &Path) -> Result<(), String>; }`; `SidecarEntry.notation: Option<Notation>` with `Notation { chant: Option<String>, modern: Option<String> }`, each value the lowercase SHA-256 of the source file it was drawn from. The PDF's path follows from the entry's `sha256`.

- [ ] Failing tests: `ly_gives_modern_and_gregorio_tex_gives_chant`; `a_lyrics_only_tex_is_skipped`; `unchanged_sources_are_not_rendered_again`; `a_changed_source_is_rendered_again`; `without_the_flag_current_files_are_kept_and_outdated_ones_dropped`; `a_failed_render_is_a_warning_and_leaves_no_file`; `entries_without_notation_keep_their_bytes`; `check_reports_a_missing_notation_file`; `pack_takes_the_notation_of_kept_scores`; ignored by default, run by hand: `renders_a_real_chant_line_by_line`.
- [ ] The tool runs in a temporary folder that holds its output, with `sources/` as the search path; nothing is written into `sources/`. LuaLaTeX runs until its references settle, at most three times. A chant's first line is narrower by its initial: it is moved right by the missing width.
- [ ] Try it on a copy of the schola library: count rendered, skipped and failed sources, total size and time, and put them in the report. Gates, commit `feat(cli): draw native notation line by line` (`Refs #115`).

### Task 2: The Notes view

**Files:** `crates/notae-app-core/src/{sidecar.rs,operations/rescan.rs,api/snapshot.rs}`, `crates/notae-index` (migration `0006_notation.sql`), Android `platform/PageRenderer.kt`, `ui/viewer/{ViewerScreen,ViewMenu}.kt`, strings, tests.

**Interfaces, produces:** `Viewer.notes: Option<ViewerNotes>` with `ViewerNotes { chant: Option<String>, modern: Option<String> }`, each a library path such as `.notae/notation/<sha256>/chant.pdf`. Whether Notes is on lives in the viewer screen and starts off for every score.

- [ ] Failing tests (core): `notes_paths_come_from_the_sidecar`; `notes_go_when_the_sidecar_drops_them`. (Android): `notesToggleShowsOnlyWhenTheFileExists`; `notesFollowTheNotationChoice` (under All pages it shows the chant, or the only one there is); `aMissingNotationFileFallsBackToThePdf`; `leavingNotesKeepsThePdfPage`; `onlyVisibleLinesAreRendered`; `notesFollowThePageColours`; `drawingToolsAreOffInNotes`; `previousAndNextPieceWorkInNotes`.
- [ ] Notes is always one scrolling column without gaps, whatever page layout is chosen, at most 900 dp wide and centred; pinch zoom works as on pages. Strings: EN "Notes view", PL "Widok nut" (the app already has text notes called "Notes"; check the wording beside them). Screenshots: phone and tablet, light and dark, chant and modern. Gates, commit `feat(viewer): show a score line by line` (`Fixes #115`).

### Task 3: Documents

- [ ] `docs/package-format.md`, ADR 0007, `GLOSSARY.md` (**Notes view**), `README.md` (programs the flag needs), `CHANGELOG.md`. Commit `docs: describe native notation` (`Refs #115`).
