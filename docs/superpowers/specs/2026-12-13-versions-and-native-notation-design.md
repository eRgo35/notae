# Versions of a score, and native notation in the app's colours

- **Status:** Decided by the maintainer, 2026-12-13 (0.18.0)
- **Builds on:** [notation toggle](2026-12-05-notation-toggle-design.md), [the `.ntz` package](2026-12-12-ntz-package-design.md), ADR 0007
- **Reference:** [`docs/package-format.md`](../../package-format.md)

## A. Versions

A score can have named **versions**, each a set of its PDF's pages: `Chorał: 1-2; Współczesny: 3-5`, or
`Cyfrowa: 1-2; Skan: 3-4`. The general version replaces the Chant / Modern notation switch.

**Catalogue.** `Indeks.csv` gets a column `Wersje`: `Name: ranges; Name: ranges`, the ranges written as the page
sets are (`1-2,5`). Names are trimmed, not empty and unique in the row. A row that fills in both `Wersje` and an old
column (`Zapis współczesny od strony`, `Strony chorałowe`, `Strony współczesne`) is an error: one says which pages
each version has.

**`library.json`.** Each entry may have `versions: [{"name": "Chorał", "pages": [[1, 2]]}, …]`, in order. `version`
stays 1: the field is optional and older apps ignore it. A row with `Wersje` gets only `versions`; a row with the old
columns gets the old fields, as in 0.17.0.

**Old libraries.** The apps keep reading `modern_from_page`, `chant_pages` and `modern_pages`. They become two
versions named with the app's strings for Chant and Modern, Chant first. Polish names them `Chorał` and
`Współczesny`, as the schola's `Wersje` does, so the remembered name carries across.

**Check.** `notae check` and `notae build` report, each as one problem as for page sets: an empty or repeated name,
pages past the end of the PDF, over 10,000 pages in one version (repeats counted), and ranges that are not ranges. A
page in no version is a warning, as for page sets.

**Viewer.** The View menu's Notation group becomes **Version** (Wersja): the score's version names, then **All
pages**. It is shown only for a score with at least two valid versions; a score with fewer shows every page, with no
choice. A version past the end of the PDF or over 10,000 pages makes the score's versions invalid, as page sets are
today.

**Remembered choice.** The name of the last version chosen applies to every score; one without a version of that
name opens its first version. **All pages** is remembered the same way. There is no per-score memory. The old
`viewer_notation` preference is not carried over.

**Drawings and versions (rule).** Native notation stays drawn per kind, chant and modern, and `notation` keeps its
form. A drawing stands only for the version it was engraved from: with both drawings, **version 1 shows the chant and
version 2 the modern**; with one drawing, version 1 only. **Every other version shows its PDF pages**, also with Native
notation on (a `Skan` after `Cyfrowa`, say). **All pages**, and a score with fewer than two valid versions, show
version 1's drawing. The core decides this once: the viewer's `notes.by_version` lists each version's drawings by its
place, and both apps take the one for the version on screen. Old fields become `[Chant, Modern]` in that order, so line
by line works as in 0.17.0; the schola's chant pieces, converted to `Chorał; Współczesny`, work the same. (Amended in
0.18.0, #132: the first rule gave the modern drawing to every version after the first. Amended 2026-12-30: All pages
shows every version's drawing, one after another; see `2026-12-30-drawing-on-lines-design.md`.)

**Schola.** A script in the schola repository fills `Wersje`: a PDF with a scan of the same name in `skany/` and more
pages than the scan gets `Cyfrowa: 1-k; Skan: k+1-n`, the scan being the last pages; a chant piece 6xx with
`Zapis współczesny od strony` = k gets `Chorał: 1-(k-1); Współczesny: k-n` and loses the old cell. Page counts come
from `pdfinfo`.

## B. Native notation in the app's colours

**Widths.** `notae build --notation` draws every source at four line widths. One dp (Android) or one CSS pixel (web)
counts as 1/160 inch, Android's reference density, so a window's width in millimetres is `dp × 0.15875`:

| Width | For | Window |
| --- | --- | --- |
| 60 mm | phone, portrait | 360–430 dp ≈ 57–68 mm |
| 120 mm | phone in landscape, tablet in portrait | 730–900 dp ≈ 116–143 mm |
| 180 mm | tablet in landscape | 1130–1370 dp ≈ 180–217 mm |
| 270 mm | large screen | 1700 dp and over ≈ 270 mm and over |

The music keeps its printed size (LilyPond's staff, Gregorio's), so on each screen the notes come out near the size
of print. Wider than 270 mm would make lines too long to read across.

**Files.** `.notae/notation/<sha256>/<kind>-<width>.pdf`, such as `chant-60.pdf`, one line of music per page, as now.
The entry's `notation` gets `widths: [60, 120, 180, 270]`. Without `widths` the files are the 0.17.0 `chant.pdf` and
`modern.pdf`, which the apps keep reading. 0.17.0 apps do not find the new files and say that line by line could not
be opened.

**Drawing.** LilyPond gets the width through `notae-lines.ly` and its `\break`s are dropped, so lines break anew at each
width; Gregorio gets the page width. A drawing whose `widths` differ from the four is not current, so `--notation`
draws everything again once; without `--notation` the old drawings stay.

**The app draws the lines in its colours:** white becomes transparent and black the theme's text colour, over the
app's background; in dark mode the notes are light on dark. No colour choice.

**Zoom.** The window's width in millimetres divided by the zoom picks the widest drawing that fits, or the narrowest
when none does; that drawing fills the window's width. Pinching moves between drawings in steps, and the verses wrap
again. Old single-width files are shown as now.

**A drawing wider than its width (#131, #133).** A drawing's page is its lines' width and 3.5 mm on each side. A page
more than 1.25 times the width it was drawn for has lines that did not break: the apps do not use it but take the next
width that fits, else show the PDF. A page wider than its lines, but within that, keeps the lines where they are drawn,
on its left: the lines and their margins fill the window, centred in it, and the rest of the page passes the right
edge, to be panned to.

**Setting.** Settings gets **Native notation** (Nuty natywnie), off at first. When it is on, a score with drawings
opens line by line; one without shows its PDF. The View menu's line-by-line switch still turns it off for the score
on screen. Hand drawings belong to PDF pages: a set piece with hand drawings opens its PDF, and tapping Draw in the
line view switches to the PDF; both say so in a short message.

Android and the web app both do this, by extending their line-by-line view; there is no second path.
