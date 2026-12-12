# `notae` like cargo, MusicXML and the web catch-up: Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Close #116, #52, #28, #60 and #80 in 0.17.0: the PC tool does all library work from the current folder, draws MusicXML, and the web app shows what 0.17.0 adds on Android.

**Architecture:** New subcommands are thin modules in `apps/notae-cli` over the existing `build`, `check` and `index_csv` code. MusicXML becomes a third source format that is converted to LilyPond in the work folder and drawn as modern notation. The web app reads fields the core already sends.

**Spec:** `docs/superpowers/specs/2026-12-12-ntz-package-design.md`, and the maintainer's decisions below.

## Decisions (maintainer, 2026-12-12)

1. OCR stays on the PC: `notae ocr` closes #28 and #60. ADR 0001 is superseded by ADR 0007.
2. #78 is not in 0.17.0, and neither is a `notae qr` command.
3. #52 closes with MusicXML import on the PC. Comments pinned to a note are not planned. Scans go through Audiveris on the PC first.
4. The CLI works like cargo: subcommands, the current folder by default, plus `init`, `info`, `doctor` and `clean`.
5. The web catches up with page sets, section headings, the line-by-line view and package warnings. Sets, favourites, recent, notes, drawings and the three looks go to a new issue.

## Global Constraints

- The constraints of `2026-12-12-ntz-package.md` apply. **No new dependency**, in Rust or npm.
- No command overwrites or deletes a file the maintainer made by hand. `clean` removes only `.notae/` and `.notae-staging/`.
- Exit codes as today: 0 clean or warnings, 1 errors. Messages go to stderr, results to stdout.
- Web texts come from Android's `strings.xml`; no web-only wording where Android has one.

## Review Focus

1. **A command run in a folder that is not a library:** one clear error that names the folder and points to `notae init`; nothing is written. Task 1 (`build_outside_a_library_points_to_init`).
2. **`init` in a folder that already has `Indeks.csv` or `notae.json`:** both stay byte-identical. Task 1 (`init_never_changes_existing_files`).
3. **`clean` where `.notae` is a link, or has files Notae did not write:** the link's target and unknown files stay. Task 1 (`clean_leaves_links_and_unknown_files`).
4. **A score with both a `.ly` and a MusicXML source:** the `.ly` wins, and the tool says so. Task 2 (`ly_wins_over_musicxml`).
5. **A web viewer whose page set or line file is broken:** the whole PDF shows, with no blank screen. Tasks 3 and 5.

---

### Task 1: `notae` from the current folder (#116)

**Files:** `apps/notae-cli/src/main.rs`; create `src/{init,info,doctor,clean}.rs`, `tests/commands.rs`.

- [ ] The folder of `build`, `check`, `pack` and `ocr` is optional and defaults to the current one. `pack` without `-o` writes `<folder name>.ntz` in the current folder.
- [ ] `notae init [folder]`: writes `Indeks.csv` (every column the tool knows, one row per PDF: file name, number from a leading `NNN - `, title from the rest) and `notae.json` (the folder's name, step 10, no sections). Skips a file that exists and says so.
- [ ] `notae info [folder or package]`: name, scores, size, sections with their score counts, scores outside them, scores without text, drawings, and whether `.notae/` is up to date. Reads only.
- [ ] `notae doctor`: each external program, found or not, its version, and the commands that need it. Exit 1 only when one that `build` always needs is missing.
- [ ] `notae clean [folder]`: removes what `build` writes; scores, `Indeks.csv`, `notae.json` and `sources/` are never touched.
- [ ] Tests first: the three of Review Focus, `pack_names_the_package_after_the_folder`, `init_then_build_then_check_is_clean`, `info_counts_match_the_library`, `info_reads_a_package`, `doctor_names_a_missing_program_and_its_commands`, `clean_then_build_gives_the_same_library`. Commit `feat(cli): work from the library folder like cargo` (`Refs #116`).

### Task 2: MusicXML (#52)

**Files:** `apps/notae-cli/src/notation.rs`, `check.rs`, tests.

- [ ] `.musicxml` and `.mxl` in `sources/` count as modern notation. `musicxml2ly` (part of LilyPond) converts a copy in the work folder; the result is drawn like a `.ly`. The digest covers the MusicXML file; nothing is written to `sources/`.
- [ ] Tests first: `musicxml_draws_modern_notation`, `ly_wins_over_musicxml`, `a_changed_musicxml_is_drawn_again`, `a_broken_musicxml_is_a_warning`; one ignored test with the real programs and a small hand-written file with Polish lyrics. Look at the drawn pages. Commit `feat(cli): draw MusicXML sources` (`Fixes #52`).

### Task 3: Web: page sets (#80)

**Files:** `apps/notae-web/src/lib/viewer-math.ts`, `ui/Viewer.svelte`, tests.

- [ ] The rules of Android's `notationPages`: sets win over the split, a page past the end or a set over 10,000 pages gives the whole PDF, order and repeats are kept, three choices. Unit tests mirror `PageRangeTest.kt`; one e2e test in `viewer.spec.ts`. Commit `feat(web): show each notation's own pages` (`Refs #80`).

### Task 4: Web: sections and package warnings (#80)

**Files:** `apps/notae-web/src/ui/{Library,Banner,ZipImportSheet}.svelte`, `worker/{link,library}.ts`, tests.

- [ ] Headings where Android shows them (All scores and a composer, "Other" last, none in search); real heading elements. The banner's problem line. An `.ntz` without library data warns after a file or link import, also behind a redirect. Commit `feat(web): sections and package warnings` (`Refs #80`).

### Task 5: Web: line by line (#80)

**Files:** `apps/notae-web/src/ui/Viewer.svelte` (a component of its own if it stays small), `lib/pdf.ts`, tests.

- [ ] The switch, the choice of file and the fallback as on Android; only lines near the window are rendered and their heights are reserved; the PDF returns to its page. Tests: unit and one e2e with a real small notation PDF. Commit `feat(web): show a score line by line` (`Fixes #80`).

### Task 6: Documents

With Task 8 of `2026-12-12-ntz-package.md`.

- [ ] ADR 0007 also records decisions 1 and 3; ADR 0001 gets the status "Superseded by 0007". The Settings hint for scores without text names `notae ocr`, in English and Polish. README: the commands in one table. Commit body `Fixes #28, fixes #60`.
