# Notae package (`.ntz`) and the `notae` command-line tool

- **Status:** Draft, waiting for the maintainer's approval
- **Issues:** #116, #112, #114, #115 (all 0.17.0)
- **Builds on:** ADR 0004 (sidecar), ADR 0005 (library link)

## Why

A library is prepared by hand today: `notae-sidecar` writes `.notae/`, a separate script zips it, and nothing checks the result before it reaches the choir's tablets. Sections (#112), page sets (#114) and native notation (#115) each need a place in that library. This design gives them one documented format and one tool.

## Goals

- One documented package format that Android, the web app and the PC tool agree on.
- `notae build`, `pack`, `unpack`, `check` and `ocr` replace `notae-sidecar` and the hand-made ZIP.
- Today's libraries and plain ZIPs keep working, with no edits.

## Not goals

- The apps never write a package, and no package is refused for failing the check: the apps warn.
- No transposing, and no editing of notes in the app.
- No signing or encryption.

## Approaches considered

1. **Extend `.notae/library.json` with optional fields, and keep one hand-written `notae.json` as the tool's input.** The apps keep reading one file, and older apps ignore the new fields. **Proposed.**
2. A new manifest the apps read next to `library.json`. Cleaner names, but two files to keep in step in three programs.
3. A SQLite package. Fast to open, but it ties the PC tool to the app's schema, which ADR 0004 already rejected.

## The package

A `.ntz` is a ZIP. A plain `.zip` or a folder with the same content is equally valid.

| Path | Content | Written by |
| --- | --- | --- |
| `<number> - <title>.pdf` | Scores, in the root or in folders | maintainer |
| `notae.json` | Library name, sections, scrollbar step. Optional | maintainer |
| `Indeks.csv` | The catalogue. Optional | maintainer |
| `.notae/library.json` | Everything the apps read | `notae build` |
| `.notae/thumbnails/<sha256>.png` | First pages | `notae build` |
| `.notae/notation/<sha256>/<chant or modern>.pdf` | Native notation, one line of music per page (#115) | `notae build` |
| `sources/`, `skany/`, `inne/` | Sources, scans, other material. Ignored by the apps | maintainer |

Names are UTF-8 with `/` separators, with no absolute paths and no `..`. PDFs and PNGs are stored and JSON is deflated. Entries are sorted by path and carry a fixed timestamp, so the same content always gives the same bytes and a link update fetches only what changed.

### `notae.json`

```json
{
  "name": "Schola",
  "scrollbar_step": 10,
  "sections": [
    { "from": 300, "to": 399, "name": "Boże Narodzenie" },
    { "from": 400, "to": 499, "name": "Wielkanoc" }
  ]
}
```

Sections are in order and do not overlap, with `from <= to`. The step is 1 to 100.

### `library.json` additions

All optional, so `version` stays 1 and 0.16.0 still reads the file.

- `layout`: `name`, `scrollbar_step` and `sections`, copied from `notae.json`.
- Per score, `chant_pages` and `modern_pages`: lists of `[from, to]` pairs, such as `[[1, 2], [5, 5]]`. `modern_from_page` is still written when the sets are a plain split, so older apps keep their view.
- Per score, `notation`: which of `chant` and `modern` have a native file.

An invalid `layout` or page set is ignored with a warning in the scan summary; the rest of the library loads.

## Page sets (#114)

`Indeks.csv` gains `Strony chorałowe` and `Strony współczesne`, written as `1-2,5`. Ranges may overlap. Where both are empty, `Zapis współczesny od strony` works as today. Filling in only one of the two is an error, as is a page past the end of the PDF. A page in neither set is hidden in both views and `notae check` warns about it. The viewer gets a third choice, **All pages**, so a hidden page can always be reached; a search hit on a page outside the current set opens in All pages.

## Sections (#112)

The scrollbar bubble reads `Boże Narodzenie · 310`. The grid and the list get a full-width heading above each section when sorted by number. Scores outside every section, or without a number, come last under **Other**. Headings are not shown in search, in sets, or under any other sort order. Without a layout the library looks as it does today.

## Native notation (#115)

`notae build --notation` finds a score's source in `sources/` by the same file stem, renders it and packs it. Without the flag, existing files are kept while their score is unchanged.

**Proposed change from the earlier choice of SVG: a PDF with one line of music per page.** Tried on `001 - Adeste Fideles.ly` with LilyPond 2.26:

| | Per-line PDF | SVG |
| --- | --- | --- |
| Size for the score | 106 KB | 180 KB, or 323 KB with the text as outlines |
| Lyrics font | Embedded | Must be on the device, unless outlined |
| Drawing it on Android and the web | The PDF code both apps have | A new library on Android |
| Result | Lines laid out to the screen width, zoom, dark mode | The same |

Either way the line breaks are fixed on the PC, so a narrow phone shows smaller notes rather than shorter lines. The viewer gets a **Notes** toggle next to the notation choice, shown only when the file exists; the PDF stays the default and the fallback. Drawings belong to PDF pages and are not shown on the Notes view.

**Risk: chant.** The GABC files are fragments placed by LaTeX files, with text between them, so LilyPond's per-line mode has no equivalent. Cutting Gregorio's output into lines needs its own trial before the viewer work starts. If it fails, 0.17.0 ships the Notes view for LilyPond only and chant follows later.

## The `notae` tool

`apps/notae-sidecar` becomes `apps/notae-cli` with the binary `notae`. There is no alias.

| Command | Does |
| --- | --- |
| `notae build <folder> [--notation]` | What `notae-sidecar` does today, plus layout, page sets and notation |
| `notae check <folder or file>` | Validates and changes nothing. Exit code 0 is clean or warnings only, 1 is errors |
| `notae pack <folder> -o <file> [--exclude 600-899]` | Checks, then writes the package. Refuses on errors |
| `notae unpack <file> <folder>` | Extracts safely into a new or empty folder |
| `notae ocr <folder> [--lang pol]` | Fills empty `Tekst OCR` cells for PDFs that have no text, using Tesseract. Never changes a filled cell |

- `pack` includes the scores and `.notae/`, and leaves out `notae.json`, `Indeks.csv`, sources and scans: the choir's copy holds only what the apps read. `--exclude` drops a number range from both the files and `library.json`, which is how `schola.zip` is made next to `schola-full.zip`.
- `check` reports as errors: rows without a PDF, duplicate numbers, invalid layout or page sets, unsafe names, and a sidecar that does not match its files. It reports as warnings: PDFs without a row, pages in neither set, missing thumbnails, and fonts with no Unicode map (#96, through `pdffonts`).
- External programs stay external, as `pdftoppm` is today: `pdffonts`, `tesseract`, `lilypond`, `gregorio` and `lualatex`. A missing one is named only when a command needs it.

## What the apps do

- The file chooser and the library link accept `.ntz` and `.zip`.
- After an import, the scan summary shows one line when the package has problems: "This package has problems: 3 scores don't match its index". The scores still open.
- A plain ZIP with no `.notae/` gives no warning. An `.ntz` without one does.
- Android and the web app read the same fields. The web app gets page sets, sections and Notes after Android, in its Phase 3.

## New dependencies

- `zip` (Rust, PC tool only), for `pack`, `unpack` and `check`.
- `clap` (Rust, PC tool only), for the commands and `--help`.

Neither reaches the Android app or the web app.

## Order of work

1. Format: `library.json` fields, validation, ADR 0007, `docs/package-format.md`, glossary.
2. CLI: rename, `build`, `check`, `pack`, `unpack`.
3. Page sets, in the index, the core and the viewer.
4. Sections, on top of the scrollbar bubble (#111).
5. `notae ocr`.
6. Trial of the chant lines, then native notation.

## Testing

- The domain crate tests parsing and validation, with a 0.16.0 `library.json` that must keep loading.
- The tool's tests run each command on a small library, check that `pack` twice gives identical bytes, and that `unpack` refuses `../` and absolute paths.
- Android and core tests cover page sets, headings and the import warning; the tablet and phone get a walkthrough.

## Questions for the maintainer

1. Native notation as per-line PDF instead of SVG?
2. The `zip` and `clap` dependencies for the PC tool?
3. `notae pack` leaving out `Indeks.csv` and sources?
4. **All pages** as a third choice in the viewer?
