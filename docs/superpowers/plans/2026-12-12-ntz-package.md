# Notae package (`.ntz`) and `notae` tool Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One documented package format with sections and page sets, a `notae` PC tool that builds, checks, packs, unpacks and OCRs it, and an Android app that shows what it carries.

**Architecture:** `library.json` gains optional fields and stays `version: 1`. The format's types, parsing and validation live in `notae-domain`, shared by the tool and the core. The tool reads `notae.json` and `Indeks.csv`; the apps read only `library.json`. Page sets are stored per content hash in the index, as `modern_from_page` is today.

**Tech Stack:** Rust 1.98.1 (serde, csv, rusqlite, UniFFI; `zip` and `clap` in the PC tool only), Kotlin/Compose.

**Spec:** `docs/superpowers/specs/2026-12-12-ntz-package-design.md`

Native notation (#115) is not in this plan. Its plan follows the chant trial.

## Global Constraints

- `SIDECAR_VERSION` stays `1`. New JSON fields are optional and **omitted when absent**, so existing entries keep their digests and 0.16.0 still reads the file.
- `notae.json` fields: `name`, `scrollbar_step` (1 to 100), `sections` (`from`, `to`, `name`; in order, no overlap, `from <= to`).
- CSV columns, exactly: `Strony chorałowe`, `Strony współczesne`, `Zapis współczesny od strony`. Range syntax `1-2,5`; pages are 1-based.
- JSON page sets: `chant_pages`, `modern_pages` as `[[1,2],[5,5]]`.
- The binary is `notae`; `notae-sidecar` goes away with no alias.
- The apps warn about a bad package and never refuse it.
- `zip` and `clap` are the only new dependencies, and only in `apps/notae-cli`. Pin nothing already vendored twice: reuse the `clap` version in `Cargo.lock`.
- No `unwrap`/`expect` in production code. No `unsafe`. User-visible strings in English and Polish.
- Gates after each task: `scripts/check.sh fast`; for Kotlin also `./gradlew testDebugUnitTest verifyRoborazziDebug` in `apps/notae-android`. Re-record Roborazzi only for shots meant to change.
- Conventional Commits, body `Refs #<issue>`, no attribution. No push.

## Review Focus

1. **A ZIP made by 0.16.0's tool, or with no `.notae/`:** opens exactly as today, with no warning. Task 1 (`reads_a_0_16_library`), Task 6.
2. **A page set past the end of a PDF that was rebuilt shorter:** the viewer shows all pages and does not crash. Task 5 (`pageSetPastTheEndShowsAllPages`).
3. **Drawings on a score shown through a page set that skips or repeats pages:** each drawing stays on its PDF page. Task 5 (`drawingsFollowPdfPageInASet`).
4. **A package with `../` or absolute names, or a ZIP bomb:** `unpack` and `check` refuse it and write nothing outside the folder. Task 3.
5. **`--exclude` on a library whose sections cover the excluded range:** the package keeps its other sections and has no entry for a missing file. Task 3 (`exclude_drops_entries_thumbnails_and_empty_sections`).

---

### Task 1: The format in `notae-domain`

**Files:** create `crates/notae-domain/src/package.rs`; modify `crates/notae-domain/src/{lib,sidecar}.rs`; tests beside them.

**Interfaces, produces:**
- `struct Layout { name: Option<String>, scrollbar_step: Option<u32>, sections: Vec<Section> }`, `struct Section { from: u32, to: u32, name: String }` (serde, unknown fields ignored).
- `Layout::validate(&self) -> Result<(), PackageError>`; `Layout::section_of(&self, number: u32) -> Option<usize>`.
- `type PageRanges = Vec<(u32, u32)>`; `parse_page_ranges(&str) -> Result<PageRanges, PackageError>`; `validate_page_ranges(&[(u32, u32)], page_count: Option<u32>) -> Result<(), PackageError>`.
- `SidecarFile.layout: Option<serde_json::Value>` and `SidecarFile::layout(&self) -> Result<Option<Layout>, PackageError>`: a malformed layout must not stop the file from parsing.
- `SidecarEntry.chant_pages`, `.modern_pages: Option<PageRanges>`.

- [ ] Failing tests: `reads_a_0_16_library`; `entry_without_sets_omits_the_fields` (and its JSON equals 0.16.0's byte for byte); `page_ranges_parse` (`"1-2,5"` → `[(1,2),(5,5)]`, spaces allowed, `""`, `"0"`, `"3-1"`, `"a"`, `"1-"` are errors); `layout_rejects_overlap_disorder_and_bad_step`; `a_malformed_layout_leaves_the_scores_readable`; `section_of_finds_bounds`.
- [ ] Implement, gates, commit `feat(domain): describe the package layout and page sets` (`Refs #116`).

### Task 2: `notae build`, replacing `notae-sidecar`

**Files:** `git mv apps/notae-sidecar apps/notae-cli`; modify its `Cargo.toml`, `src/{main,lib,build,index_csv}.rs`, tests, root `Cargo.toml`, `README.md`, `GLOSSARY.md`.

**Interfaces:** consumes Task 1. Produces `notae_cli::run(library, renderer, page_counter) -> Result<Report, ToolError>`, `trait PageCounter { fn pages(&self, pdf: &Path) -> Result<u32, String>; }` (real one: `pdfinfo`), `read_layout(library: &Path) -> Result<Option<Layout>, ToolError>`, `CsvRow.{chant_pages, modern_pages}`. The generator string is `notae <version>`.

- [ ] Failing tests: `layout_from_notae_json_reaches_library_json`; `an_invalid_layout_is_an_error_and_writes_nothing`; `page_set_columns_reach_the_entry`; `one_page_set_without_the_other_is_an_error`; `a_page_past_the_end_is_an_error`; `old_split_column_still_works`; `plain_split_sets_also_write_modern_from_page` (sets `1-2` and `3-4` of 4 pages give `modern_from_page: 3`; overlapping sets write none); `an_unchanged_library_builds_byte_identical_scores`.
- [ ] Implement with `clap` subcommands; only `build` exists yet. Gates, commit `feat(cli)!: replace notae-sidecar with the notae tool` (`Refs #116`).

### Task 3: `notae check`, `pack`, `unpack`

**Files:** create `apps/notae-cli/src/{check,pack}.rs`; modify `main.rs`, `Cargo.toml`; create `tests/package.rs`.

**Interfaces, produces:** `check(source: &Path) -> Result<Report, ToolError>` for a folder, `.zip` or `.ntz`; `pack(library, out, exclude: &[(u32, u32)]) -> Result<Report, ToolError>`; `unpack(package, folder) -> Result<(), ToolError>`.

- [ ] Failing tests: `pack_twice_is_byte_identical`; `pack_stores_pdfs_and_deflates_json`; `pack_leaves_out_index_notae_json_and_sources`; `pack_refuses_on_errors_and_leaves_an_old_file_alone`; `exclude_drops_entries_thumbnails_and_empty_sections`; `unpack_round_trips`; `unpack_refuses_unsafe_names_and_a_full_folder`; `unpack_stops_at_the_declared_size`; `check_reports_each_error_and_warning_of_the_spec` (one case per item in the spec's list); `check_of_a_plain_zip_without_a_sidecar_is_clean`; exit codes 0 and 1.
- [ ] `pack` writes to a temporary file beside `out`, then renames it. Fonts with no Unicode map come from `pdffonts` (`uni` column `no`); a missing `pdffonts` is one warning. Gates, commit `feat(cli): check, pack and unpack packages` (`Refs #116`).

### Task 4: Layout and page sets in the core

**Files:** create `crates/notae-index/migrations/0005_page_sets.sql`; modify `crates/notae-index/src/{schema,store,search}.rs`, `crates/notae-app-core/src/{sidecar.rs,operations/rescan.rs,operations/events.rs,ui.rs,ui/*.rs,ui_prefs.rs,api/snapshot.rs}`, and the web types generated from them.

**Interfaces, produces on the snapshot:** `Viewer.chant_pages`, `Viewer.modern_pages: Option<Vec<PageSpan>>` with `PageSpan { from: u32, to: u32 }` (next to `modern_from_page`, which stays); `ViewerNotation::All` (pref key `all`); `LibraryLayout { scrollbar_step: u32, sections: Vec<LibrarySection> }` on `Snapshot.library_layout: Option<LibraryLayout>`; `ScanSummary.package_problems: u32`.

- [ ] Failing tests: the migration keeps existing rows; `sets_are_stored_by_hash_and_cleared_when_gone`; `layout_survives_a_restart_and_goes_with_the_library`; `an_invalid_layout_counts_as_one_problem`; `entries_that_do_not_match_their_files_count_as_problems`; `notation_pref_round_trips_all`.
- [ ] Implement, gates, commit `feat(core): carry page sets and the library layout` (`Refs #114`, `Refs #112`).

### Task 5: Page sets in the viewer (#114)

**Files:** `apps/notae-android/app/src/main/kotlin/com/c2yz/notae/platform/PageRenderer.kt`, `ui/viewer/{ViewerScreen,ViewMenu}.kt`, strings, and their tests.

**Interfaces:** `PageRange` becomes a list of 0-based PDF page indices, still a `PageSource`. `notationPages(source, viewer, notation): PageSource?` replaces `notationRange`.

- [ ] Failing tests: `overlappingSetsShowSharedPagesInBoth`; `pageSetPastTheEndShowsAllPages`; `drawingsFollowPdfPageInASet`; `allPagesShowsThePdf`; `aSearchHitOutsideTheSetOpensAllPages`; `previousPieceOpensAtTheLastPageOfItsSet`; the View menu has three segments that fit at 360 dp in Polish and at font scale 1.3.
- [ ] Strings: EN "All pages", PL "Wszystkie strony". Implement, gates, commit `feat(viewer): show each notation's own pages` (`Fixes #114`).

### Task 6: Sections and the import warning (#112, #116)

**Starts only after `fix/94-111` is merged into this branch.** Files: `ui/components/Scrollbar.kt`, `ui/library/ScoreItems.kt`, `ui/components/OperationBanner.kt`, `core/{EffectHandler,NotaeViewModel}.kt`, `platform/{ZipLibrary,LinkLibrary}.kt`, `AndroidManifest.xml`, strings, tests.

- [ ] Failing tests: `bubbleNamesTheSection` (`Boże Narodzenie · 310`); `bubbleUsesTheLibraryStep`; `headingsSplitTheGridAndTheList`; `unsectionedScoresComeLastUnderOther`; `noHeadingsInSearchSetsOrWithoutALayout`; `scrollbarTargetsCountHeadings`; `ntzRoutesToZipImport`; `ntzSuffixIsDroppedFromTheLibraryName`; `anNtzWithoutASidecarWarns`; `aPlainZipWithoutASidecarDoesNot`; the banner's problem line.
- [ ] Strings: EN "Other", PL "Pozostałe"; the problem line uses plurals in both languages. Implement, gates, commits `feat(library): sections from the package` (`Fixes #112`) and `feat(import): open .ntz packages and warn about problems` (`Refs #116`).

### Task 7: `notae ocr`

**Files:** create `apps/notae-cli/src/ocr.rs`; modify `main.rs`, `index_csv.rs`.

**Interfaces, produces:** `ocr(library, lang, reader: &dyn PageReader) -> Result<Report, ToolError>`, with `trait PageReader { fn text(&self, pdf: &Path, lang: &str) -> Result<String, String>; }` (real one: `pdftoppm` at 300 dpi, then `tesseract`).

- [ ] Failing tests: `fills_only_empty_cells_of_pdfs_without_text`; `every_other_byte_of_the_csv_stays` (BOM, quoting, column order, line ends); `a_failed_page_is_a_warning_and_changes_nothing_for_that_score`.
- [ ] Write the CSV through a temporary file and a rename. Gates, commit `feat(cli): OCR scores that have no text` (`Refs #116`).

### Task 8: Documents

**Files:** create `docs/adr/0007-notae-package.md`, `docs/package-format.md`; modify `GLOSSARY.md` (**Package**, **Section**, **Page set**, **Sidecar**), `README.md`, `CHANGELOG.md`, `docs/adr/0004-…` (a line pointing to 0007); add `docs/store/notae-samples.ntz` only if the store kit needs it, otherwise check that `notae check docs/store/notae-samples.zip` is clean.

- [ ] Every command and JSON example in the documents is run or parsed once. Commit `docs: describe the Notae package` (`Fixes #116`).
