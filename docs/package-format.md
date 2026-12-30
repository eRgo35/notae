# The Notae package format

A reference for anyone who writes a Notae library by hand or with another tool. The `notae` tool does all of this for
you: see [Preparing a library on a PC](../README.md#preparing-a-library-on-a-pc). The reasons are in
[ADR 0007](adr/0007-notae-package.md).

A **package** is a ZIP file named `.ntz`. A `.zip`, or a folder, with the same content works the same. Only the PDFs
are required.

## The folder

| Path | What | Written by | Read by |
| --- | --- | --- | --- |
| `<number> - <title>.pdf` | The scores, in the root or in folders. | you | tool, apps |
| `notae.json` | The library's name, scrollbar step and sections. Optional. | you, or `notae init` | tool |
| `Indeks.csv` | The catalogue. `notae build` needs it. | you, or `notae init` | tool |
| `.notae/library.json` | All that the apps know about the library beyond the PDFs. | `notae build` | tool, apps |
| `.notae/thumbnails/<sha256>.png` | The first page of each score. | `notae build` | apps |
| `.notae/notation/<sha256>/chant-<width>.pdf`, `modern-<width>.pdf` | Native notation, one line of music per page, at each line width. | `notae build --notation` | apps |
| `.notae/notation/<sha256>/modern-<width>.bars.json` | Where each bar of the modern notation is, line by line. | `notae build --notation` | apps |
| `sources/` | Sources of the native notation. | you | tool |
| `skany/`, `inne/` | Original scans and other material. | you | nobody |

- `<sha256>` is the SHA-256 of the score's PDF, in lowercase hex.
- A PDF in `sources/`, `skany/`, `inne/` or `.notae/` is not a score. This holds only in the root: `Psalmy/skany/` is a
  folder of scores.
- A PDF whose name starts with a dot, or in a folder whose name does, such as `.Trash-1000/`, is not a score at any depth.
  Nor is one in `__MACOSX/` in the root.
- A PDF named `12 - Autumn Leaves.pdf` gives number 12 and the title "Autumn Leaves". Any other name is all title.
- A PDF that is a symbolic link is not a score.
- `notae pack` takes the scores and the parts of `.notae/` that `library.json` lists. It leaves out `Indeks.csv`,
  `notae.json`, `sources/`, `skany/` and `inne/`.

## `notae.json`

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

| Field | Value |
| --- | --- |
| `name` | The library's name, shown by `notae info`. Optional. |
| `scrollbar_step` | The scrollbar's bubble rounds score numbers down to this step. 1 to 100; without it, 10. |
| `sections` | Runs of score numbers, each shown under its `name`. In order, without overlap, `from` not greater than `to`, and no empty name. May be left out. |

`notae build` copies the file into `library.json` as `layout`. A mistake in it stops the build.

It also adds `release` there, a number that says which release of the library this is: `2026123001` is the first one
built on 30 December 2026 (UTC), `2026123002` the second. A build that changes nothing keeps the number. The apps show it
in Settings › Library. A library without `notae.json` has no number.

## `Indeks.csv`

UTF-8, with or without a byte order mark, separated by commas (not semicolons). The first line holds the column names,
spelled exactly as here. The columns can be in any order, and other columns are ignored. Only `Nazwa pliku` is
required.

| Column | Value | In `library.json` |
| --- | --- | --- |
| `ID` | The score's number, a whole number. Used by one score only. | `number` |
| `Tytuł` | Title. If empty, the one in the file name. | `title` |
| `Autor` | Composer. | `composer` |
| `Rodzaj` | Kind of score; it becomes the first tag. | `tags` |
| `Tagi` | Tags, separated by `;`. | `tags` |
| `Nazwa pliku` | The PDF's path in the library, with `/` between folders. One row per PDF. A row without it is skipped. | `path` |
| `Tekst OCR` | The text to search. If empty, the apps use the PDF's own text. `notae ocr` fills it for scans. | `text` |
| `Wersje` | The score's versions, such as `Cyfrowa: 1-2; Skan: 3-4`: each a name, a colon and its pages, the versions separated by `;`. | `versions` |
| `Zapis współczesny od strony` | The page where the modern notation starts; the chant is before it. Pages count from 1. | `modern_from_page` |
| `Strony chorałowe` | The pages of the chant view, such as `1-2,5`. | `chant_pages` |
| `Strony współczesne` | The pages of the modern view, such as `3-5`. | `modern_pages` |

- **Versions** (`Wersje`) are what the viewer's Version choice offers, with **All pages** after them. Their pages are
  written as page sets are, may overlap and are shown in the order written. Names are not empty and differ; a score
  has at most 100 versions and 10,000 ranges in all. A page in no version shows only under **All pages**. A score
  with fewer than two versions shows all its pages, with no choice.
- The last three columns are the older way, from before versions. The apps show them as two versions, **Chant** and
  **Modern** (in Polish **Chorał** and **Współczesny**). A row fills in `Wersje` or these, not both.
- The two page sets may overlap. Fill in both or neither, and stay inside the PDF. The page sets win over
  `Zapis współczesny od strony`.
- A cell with a comma goes in quotes: `"1-2,5"`.

```csv
ID,Tytuł,Autor,Rodzaj,Tagi,Nazwa pliku,Tekst OCR,Wersje
310,Adeste fideles,J. F. Wade,kolęda,Boże Narodzenie;łacina,310 - Adeste fideles.pdf,,"Cyfrowa: 1-2; Skan: 3-4"
312,Puer natus in Bethlehem,,kolęda,łacina,312 - Puer natus in Bethlehem.pdf,,"Chorał: 1-2,5; Współczesny: 3-5"
```

## `.notae/library.json`

This is the file to write if you make a package without the `notae` tool. UTF-8, without a byte order mark.

```json
{
  "version": 1,
  "generator": "my-tool 1.0",
  "scores": [
    {
      "path": "312 - Puer natus in Bethlehem.pdf",
      "size": 147098,
      "sha256": "3e20661d1377aff540c458679d7bd5eb2d838ee209b10d162b8008c5a43cc25d",
      "number": 312,
      "title": "Puer natus in Bethlehem",
      "composer": null,
      "tags": ["kolęda", "łacina"],
      "text": null,
      "versions": [
        { "name": "Chorał", "pages": [[1, 2], [5, 5]] },
        { "name": "Współczesny", "pages": [[3, 5]] }
      ],
      "notation": {
        "modern": "6cbe4f2d99cfdef73a21a2170e64ecb9ff629e0dcf0f36bd1d4ea4801ace9231",
        "widths": [60, 75, 90, 110, 165, 270],
        "bars": true
      }
    }
  ],
  "layout": {
    "name": "Schola",
    "scrollbar_step": 10,
    "sections": [{ "from": 300, "to": 399, "name": "Boże Narodzenie" }]
  }
}
```

| Field | Value |
| --- | --- |
| `version` | Always 1. Required. |
| `generator` | The program that wrote the file. Required. |
| `scores` | One entry per PDF. Required. |
| `layout` | The content of `notae.json`. Optional. |

Each entry of `scores`:

| Field | Value |
| --- | --- |
| `path` | The PDF's path in the library, with `/` between folders. Required. |
| `size` | Its size in bytes. Required. |
| `sha256` | Its SHA-256, 64 lowercase hex digits. Required. |
| `number`, `title` | Without one, the app takes it from the file name. |
| `composer`, `tags`, `text` | Composer, a list of tags, and the text to search. |
| `versions` | The score's versions, in order: each a `name` and its `pages`, a list of `[from, to]` pairs, both ends included. |
| `modern_from_page` | The page where the modern notation starts, from 2 to the last. |
| `chant_pages`, `modern_pages` | Page sets: lists of `[from, to]` pairs, both ends included. Both or neither. |
| `notation` | Which drawings the score has: `chant`, `modern` or both. Each value is a SHA-256 that stands for the source it was drawn from. The apps only look whether it is there; `notae build` compares it to see whether the source changed. `widths` lists the line widths in millimetres both were drawn at, rising: at most 8, each from 20 to 1000. Without it there is one width, in the files of 0.17.0. `bars`, when `true`, says the modern drawing has a bar map at each width ([Bar maps](#bar-maps)); without it the apps offer no notes on bars. |

- An app uses an entry only if a PDF has the same path and size. For a new or changed PDF it then trusts the `sha256`
  and does not read the file to check it, so a wrong one attaches the wrong data.
- `notae pack` gives every file the same time, so a changed PDF of the same size shows only by its entry's `sha256`. When
  that differs from the one the app has, the app reads the PDF, and uses the entry only if the PDF matches it.
- What the user edited in the app wins over the entry.
- `text` wins over the PDF's own text.
- When the page sets are a plain split, `notae build` also writes `modern_from_page`, for 0.16.0.
- `versions` wins over `chant_pages`, `modern_pages` and `modern_from_page`, which the apps read as two versions, Chant
  and Modern. `notae build` writes `versions` only for a row with `Wersje`, so 0.17.0 and older show such a score
  whole.
- In the line-by-line view, a drawing stands only for the version it was engraved from: with both drawings, the chant
  one for the first version and the modern one for the second; with one drawing, the first version only. Every other
  version shows its PDF pages. **All pages** shows every version's drawing, one after another. A drawing whose page is more than 1.25
  times its width is not used: the apps take the next width that fits, else the PDF.

### Versions

`version` has been 1 since the file first came, in 0.8.0. Every later field is optional, and an older app ignores the
ones it does not know. An app ignores a whole file with another `version`.

| Since | Fields |
| --- | --- |
| 0.8.0 | `version`, `generator`, `scores` with `path`, `size`, `sha256`, `number`, `title`, `composer`, `tags`, `text` |
| 0.16.0 | `modern_from_page` |
| 0.17.0 | `chant_pages`, `modern_pages`, `notation`, `layout` |
| 0.18.0 | `versions`, `notation.widths` |
| 0.23.0 | `notation.bars` |

## Thumbnails

`.notae/thumbnails/<sha256>.png` is the score's first page, 400 pixels wide. An app makes the missing ones itself,
which takes longer.

```sh
pdftoppm -png -f 1 -l 1 -scale-to-x 400 -scale-to-y -1 -singlefile "312 - Puer natus in Bethlehem.pdf" "<sha256>"
```

## Native notation

`.notae/notation/<sha256>/chant-<width>.pdf` and `modern-<width>.pdf`, such as `chant-60.pdf`, are PDFs with one line
of music on each page, its lines `<width>` millimetres wide. The viewer's **Line by line** picks the widest drawing that
fits the window's width divided by the zoom (one dp or CSS pixel counting as 1/160 inch), or the narrowest when none
does, and stacks its pages at the window's width in the app's colours: white becomes transparent and black the text
colour. So give the pages of a drawing one width and no wide margins. List each in the entry's `notation`, with its
`widths`, or the apps do not look for it.

| Width | For |
| --- | --- |
| 60, 75, 90, 110 mm | a phone in portrait, from the largest notation size to the smallest |
| 165 mm | a phone in landscape, a tablet in portrait |
| 270 mm | a tablet in landscape, a large screen |

`notae build --notation` draws these six. A library may list up to eight widths, from 20 to 1000 mm, rising; one from
0.18.0 to 0.22 lists four (60, 120, 180 and 270 mm).

A library from 0.17.0 has `chant.pdf` and `modern.pdf` at one width and no `widths`; the apps still show them.

`notae build --notation` draws them from `sources/`. A source has the name of its PDF with another extension, in any
folder below `sources/`.

| Source | Gives | Drawn with |
| --- | --- | --- |
| `.ly` | `modern-<width>.pdf` | LilyPond |
| `.musicxml`, `.mxl` | `modern-<width>.pdf`, if there is no `.ly` | LilyPond and its `musicxml2ly` |
| `.tex` that uses Gregorio | `chant-<width>.pdf` | LuaLaTeX with Gregorio |

- **This runs the code in `sources/`.** Use `--notation` only with sources you trust.
- A `.tex` file without Gregorio holds only words and is skipped.
- A MusicXML file is checked before it is drawn, and one with anything in it that Notae does not know is refused. Still
  draw only files from people you trust.
- A source that cannot be drawn is a warning, and the score is left without that drawing.
- Each drawing is then compressed with qpdf (`qpdf --object-streams=generate --recompress-flate --compression-level=9
  --deterministic-id`), which leaves what it shows as it was. Without qpdf the build still draws and warns once; a
  drawing qpdf cannot compress is a warning and is kept as drawn.
- Every source is drawn at the six widths. LilyPond breaks the lines anew at each width and ignores the source's
  `\break`s, which are for its paper; it may break at every bar line, also where the source forbids it
  (`\autoLineBreaksOff`). A line still wider than the width, such as words that do not wrap or a bar too wide, is
  drawn smaller.
- A drawing with a page more than 10 mm wider than its width is a warning and is left out at that width. A score
  lists one set of widths, so its other drawing goes without that width too. `notae check` warns about such a page.
- Only a drawing whose source changed is drawn again, also when a file it names or a shared `.ily` or `.sty` changed.
  A drawing of 0.17.0, at one width, or one at other widths, is drawn again at the six widths.
- Without `--notation`, `notae build` keeps the drawings that are still current, also those of 0.17.0 at one width,
  and removes those whose source changed or is gone.

### Bar maps

`modern-<width>.bars.json` sits beside each `modern-<width>.pdf` when the entry's `notation` has `"bars": true`. It
says where each bar is, so that a note on a bar (the line-by-line view's **Note**) stays on its bar at every width:

```json
{ "lines": [[], [{ "bar": 1, "from": 0.052, "to": 0.31 }, { "bar": 2, "from": 0.31, "to": 0.55 }]] }
```

- `lines` has one list for each page of the PDF, in order: the bars on that line, from left to right. A line of words
  has none.
- `bar` counts the bars from 1 through the whole drawing, as LilyPond numbers them: a pickup belongs to bar 1, and a
  bar that a line break cuts in two has its number on both lines. A second piece in the same source goes on counting
  (its first bar after the first piece's last).
- `from` and `to` are where the bar starts and ends, as fractions of the page's width, from 0 at its left edge to 1 at
  its right. The first bar of a line starts where the line does, with its clef.
- `notae build --notation` writes them for every drawing made with LilyPond (`.ly`, MusicXML), not for chant. A library
  built before 0.23.0 has none, and its modern drawings are drawn again by the next `notae build --notation`; a build
  without `--notation` removes them until then.

## The ZIP

- Names are UTF-8, with `/` between folders.
- A name must not be absolute or contain `..`, `.`, an empty part, a backslash, a control character or a drive such as
  `C:`. Two names must not differ only in case. There are no symbolic links.
- The apps and `notae` leave out files and folders whose name starts with a dot (except `.notae`), the folder `__MACOSX`, and
  everything that is neither a PDF nor in `.notae/`.
- Entries are stored or deflated; the web app reads no other method.
- There must be no `sources/`: `notae check` and `notae unpack` refuse a package that brings it.

To make one by hand, in a folder that holds only the PDFs and `.notae/`:

```sh
zip -X -D -r ../schola.ntz .
notae check ../schola.ntz
```

`notae pack` also sorts the entries, gives them one fixed time and stores PDFs and PNGs as they are. The same library
then always gives the same file, and an update from a link fetches only what changed.

## Limits

| What | Limit | Where |
| --- | --- | --- |
| Files in a package | 100,000 | `check`, `info`, `pack`, `unpack` |
| One file, unpacked | 1 GiB | the same |
| All files, unpacked | 8 GiB | the same |
| `library.json`, `Indeks.csv`, `notae.json`, each | 64 MiB | `check`, `info`, `pack` |
| The ZIP itself | under 4 GiB and 65,535 files (no ZIP64) | the web app |
| Pages of one page set or version, repeats counted | 10,000 | `check`, `pack`, the apps |
| Versions of one score | 100 | `build`, `check`, the apps |
| Page ranges of all versions of one score | 10,000 | `build`, `check`, the apps |
| One run of a program that draws notation | 5 minutes | `build --notation` |

## What `notae check` says

Errors give exit code 1 and stop `notae pack`:

- a PDF that is missing, changed or not listed in `library.json`, or listed twice;
- an `Indeks.csv` row without a PDF, or a number used twice;
- an `Indeks.csv`, `notae.json` or `library.json` that cannot be read or breaks the rules above;
- a page set past the end of the PDF or over 10,000 pages, or only one of the two;
- versions without a name, with a name twice, past the end of the PDF, over 10,000 pages in one, over 100, or over
  10,000 ranges in all; a row with both `Wersje` and an older page column;
- a `modern_from_page` (`Zapis współczesny od strony`) that is not from 2 to the last page, when there are no page sets;
- a `library.json` that no longer matches `Indeks.csv` or `notae.json`;
- an unsafe name, a symbolic link in `.notae/`, `sources/` in a ZIP, or a package over the limits.

Warnings leave the exit code at 0:

- a PDF without a row in `Indeks.csv`, or a PDF that is a link;
- pages in neither page set, or in no version;
- a missing thumbnail or drawing, or a drawing older than its source;
- fonts with no Unicode map, which make some letters wrong in search.

## What the apps say

Android and the web app say the same. No problem keeps the scores from opening.

| Problem | What the user sees |
| --- | --- |
| An `.ntz` without `.notae/library.json`. A `.zip` or a folder without one is normal. | "Notae found no library data in this package, so titles and numbers come from the file names." |
| A `library.json` that is not valid JSON, lacks a required field, has another `version` or a `sha256` that is not one. The whole file is ignored; the sections, page sets and drawings from before stay. | "The library's .notae file could not be read; scanned without it." |
| An entry with no PDF of its path and size; an entry with bad page sets or only one, or bad versions; a `notation` without `chant` and `modern`, or a value of the wrong type in it; a `modern_from_page` that is not a page number; a bad `layout`. Each counts as one, and only that part is ignored. | "This package has 3 problems. Its scores still open." |
| A drawing that is listed but missing or broken. | "Line by line could not be opened", once the user switches it on; the PDF stays. |

Nothing is said when a page set or a version goes past the end of the PDF or over 10,000 pages, or when
`modern_from_page` is 1 or past the last page. The viewer then shows the whole PDF, without the Version choice.
`notae check` finds them all, so run it before you share a package.
