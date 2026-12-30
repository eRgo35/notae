# 0007. The Notae package (`.ntz`) and the `notae` tool

- **Status:** Accepted (2026-12-12; maintainer decisions for 0.17.0)
- **Issues:** #116 (package and tool), #112 (sections), #114 (page sets), #115 (native notation), #52 (MusicXML), #28 and #60 (text recognition)
- **Supersedes:** ADR 0001 (OCR on the device).
- **Builds on:** ADR 0004 (the PC sidecar) and ADR 0005 (the library from a link).
- **Design:** [`docs/superpowers/specs/2026-12-12-ntz-package-design.md`](../superpowers/specs/2026-12-12-ntz-package-design.md)
- **Reference:** [`docs/package-format.md`](../package-format.md)

## Context

Until 0.16.0 a library was prepared partly by hand: `notae-sidecar` wrote `.notae/`, a separate script made the ZIP,
and nothing checked the result before it reached the tablets. Sections, page sets and native notation each need a
place in the library. Scans had no text to search, and OCR on the device (ADR 0001) was accepted but never built.

## Decision

1. **A Notae package is a ZIP named `.ntz`.** It holds the PDFs and `.notae/`. A plain `.zip`, or a folder with the
   same content, stays supported and works the same.
2. **`.notae/library.json` stays the one file the apps read.** The new fields (`layout`, `chant_pages`,
   `modern_pages`, `notation`) are optional and `version` stays 1, so 0.16.0 still reads the file. `notae.json` and
   `Indeks.csv` are read only by the PC tool.
3. **The apps warn and never refuse.** What is wrong with a package is left out and counted in the scan's banner; the
   scores still open. Only the PC tool refuses: `notae pack` writes nothing while there are errors.
4. **One PC tool, `notae`** (`apps/notae-cli`), with the commands `init`, `build`, `check`, `pack`, `unpack`, `ocr`,
   `info`, `doctor` and `clean`. Like cargo, it works on the current folder unless it is given another.
   `notae-sidecar` was renamed, with no alias. No command changes the scores, `notae.json` or `sources/`. Only `ocr`
   changes `Indeks.csv`, and only its empty `Tekst OCR` cells.
5. **Page sets win over the split column.** `Strony chorałowe` and `Strony współczesne` say which pages each notation
   shows, and the two may overlap. A score without them uses `Zapis współczesny od strony`, as before. The viewer gets
   a third choice, **All pages**, so every page can be reached.
6. **Native notation is drawn on the PC, as a PDF with one line of music per page.** The apps draw no notation
   themselves: **Line by line** shows that PDF with the code they already have for PDFs. The score's own PDF stays the
   default and the fallback. Since 0.18.0 each source is drawn at several line widths (four until 0.22, then
   six: 60, 75, 90, 110, 165 and 270 mm, finely stepped for phones and wider apart for tablets, to keep the package
   small), the apps pick the one that fits the window, the zoom and the
   notation size and show it in their own colours, and the setting **Native
   notation** opens scores in it. Since 0.23.0 LilyPond also writes where each bar is on each line, a bar map beside
   each modern drawing, so that a note on a bar keeps to its bar at every width (#215).
7. **`sources/` can hold code.** A `.ly` file is a program for LilyPond and a `.tex` file one for LuaLaTeX, so
   `notae build --notation` is for trusted sources only. Without the flag nothing in `sources/` is run. `pack` leaves
   `sources/` out and `unpack` refuses a package that brings it.
8. **Text recognition (OCR) happens only on the PC**, with Tesseract, through `notae ocr`. It fills `Tekst OCR`, and
   the text reaches the apps in `library.json`. The apps do no OCR.
9. **MusicXML is imported on the PC.** `musicxml2ly` converts it to LilyPond, which draws it as modern notation. A
   MusicXML file is checked before it is drawn. A scan goes through a program such as Audiveris first. Comments pinned
   to a note (#52) are not planned.

## Options considered

**The format**

- **Optional fields in `library.json`, and one hand-written `notae.json` for the tool:** chosen. The apps keep reading
  one file, and older versions ignore the new fields.
- **A second manifest that the apps read beside `library.json`:** rejected. Three programs would have to keep two
  files in step.
- **A SQLite package:** rejected. It ties the PC tool to the app's schema, as ADR 0004 already found.

**Native notation**

- **A PDF with one line per page:** chosen. The fonts are embedded, and both apps can already show it with zoom and
  dark mode.
- **SVG:** rejected. The files were larger in the trial (180 to 323 KB against 106 KB), the fonts must be on the device
  or turned into outlines, and Android would need a new library.
- **Drawing LilyPond, GABC or MusicXML in the apps:** rejected. It needs a music engraver on Android and one on the web.

**Text recognition**

- **Tesseract on the PC:** chosen. The library is prepared there anyway, once for every device, and a wrong word can
  be corrected in `Indeks.csv`.
- **Tesseract in the Android app (ADR 0001):** dropped. It would add about 6 MB to the app and a native build to keep
  up, and every device would repeat the work.

**The tool**

- **An alias for `notae-sidecar`:** rejected. One maintainer uses the tool, and the old name no longer says what it does.

## Consequences

- The PC tool uses two new crates, `zip` and `clap`. Neither reaches the Android app or the web app.
- The tool runs other programs (poppler, Tesseract, LilyPond, LuaLaTeX with Gregorio, qpdf) and names a missing one only
  when a command needs it; without qpdf, the drawings are kept uncompressed. `notae doctor` lists them all.
- The line breaks are fixed on the PC, so a narrow phone shows smaller notes rather than shorter lines. Drawings belong
  to the pages of the score's PDF and are not shown in the line-by-line view. (Amended 2026-12-30: lines have drawings
  of their own, kept with the lines of the width they were made on; see
  `docs/superpowers/specs/2026-12-30-drawing-on-lines-design.md`.)
- The same library always gives the same package, byte for byte, so an update from a link fetches only what changed.
- `notae unpack` does not give the maintainer's folder back: a package has no `Indeks.csv`, `notae.json` or `sources/`.
- A library nobody prepares on a PC has no text for its scans. Titles, composers and tags can still be searched.
- The glossary gains **Package**, **Section**, **Page set** and **Line by line**.
