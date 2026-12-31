# Changelog

All notable changes to Notae are documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.1.0/),
and Notae adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).
The hand-written release notes for each version live in
[`docs/release-notes/`](docs/release-notes/).

## [Unreleased]

## [0.29.1] - 2026-12-31

See [`docs/release-notes/v0.29.1.md`](docs/release-notes/v0.29.1.md).

### Fixed

- Android: in a set read line by line, a page of words alone is as large as the words under the notes and follows
  Notation size. It was always as wide as the window: too small on a phone, too large on a tablet. On a phone its blank
  sides are cut off first; while you draw on it, the whole page shows.

## [0.29.0] - 2026-12-30

See [`docs/release-notes/v0.29.0.md`](docs/release-notes/v0.29.0.md).

### Added

- Android and web: sets are put in your own order by holding a card and dragging it, and a set can be archived: it moves under an Archive heading that folds.
- Android and web: Draw works line by line. The pen, the highlighter, the eraser and text go on the lines themselves, a mark may run over several lines, and Hide drawings hides them. They stay with their lines: a score with them keeps the line width they were made on, on every device, and black shows in the colour of the notes. Drawings on the PDF stay on the PDF.
- Android and web: Cancel (✕) in the selection bar ends selecting.
- Android: pulling down says how it went: up to date, updated, no connection; while the library downloads, the ring shows the percentage.
- Android and web: Settings › Library shows which release of the library this is, for example 2026123001, the first one of that day. `notae build` counts them.
- Web: an open set is put in order by holding and dragging its tiles in the grid, as on Android.

### Changed

- Android and web: Add in an open set is the floating button, as in the other sections.
- Android and web: the first-run tour has a new look, and ends with "Let's go!".
- Android and web: View and Sort in the ⋮ menu slide in instead of jumping.
- Android: pulling down asks the servers at most once every five seconds.

### Fixed

- Android and web: All pages line by line shows every version of a score, the chant and then the modern notation, and not only the first.
- Android: in a set read line by line, a page drawn on by hand no longer brings its blank top and bottom along.
- Android: the choices of a settings row open at its end, under the value, and not at the start of the row.

## [0.28.0] - 2026-12-30

See [`docs/release-notes/v0.28.0.md`](docs/release-notes/v0.28.0.md).

### Changed

- Android: a set is put in order in its own grid: hold a piece or a text note, drag it to its place and let go (#263). The Reorder button and its separate list are gone. A screen reader moves a piece by one place with its actions, a keyboard with Ctrl and the left or right arrow.

### Fixed

- Android: the large title and the buttons beside it move evenly into the bar as the scores scroll; on a tablet they sped up, passed their place and came back (#262).

## [0.27.0] - 2026-12-29

See [`docs/release-notes/v0.27.0.md`](docs/release-notes/v0.27.0.md).

### Changed

- Android and web: one tap (or click) opens a score everywhere, in All, Recent, Favorites and sets; its details are in the ⋮ menu, always as a sheet over the list. The details pane beside the list and the double tap are gone.
- Android and web: an open set always shows its pieces as a numbered grid of pages. The numbered list comes only while reordering, and the list of sets no longer stands beside an open set.
- Android: on a phone, an open set has Reorder in its bar.

### Added

- Android: pulling a list of scores or sets down looks for new scores (a scan of the folder, or a check of the library's link) and syncs, where sync is on.
- Android: Line by line also for a piece with words alone, and for a set of them: the pages follow one another in one column as wide as the screen, without the blank above and below.

### Fixed

- Android: details left open in a set stay closed after Notae is started again.
- Android: on a foldable and in other narrow tablet windows the grids show three scores to a row, not four, so titles no longer break mid-word.

## [0.26.3] - 2026-12-28

See [`docs/release-notes/v0.26.3.md`](docs/release-notes/v0.26.3.md).

### Fixed

- Android: in a set read Line by line, a piece without lines shows its pages without the blank above and below the text, so the next verse or piece follows right after.

## [0.26.2] - 2026-12-24

See [`docs/release-notes/v0.26.2.md`](docs/release-notes/v0.26.2.md).

### Changed

- Android and web: the message about a scan floats at the bottom of the screen, over the page, so nothing moves under a finger or the pointer when it comes or goes (#257).

## [0.26.1] - 2026-12-24

See [`docs/release-notes/v0.26.1.md`](docs/release-notes/v0.26.1.md).

### Fixed

- Android: a piece picked up where the list's edge cuts it off no longer sends a long set to its end, and pieces still making room at a drop glide on instead of jumping (#255).
- `notae build --notation` draws scores with book parts, and MusicXML scores with verse numbers, with LilyPond 2.27 (#256).

## [0.26.0] - 2026-12-24

See [`docs/release-notes/v0.26.0.md`](docs/release-notes/v0.26.0.md).

### Added

- Settings, Opening scores has Tap the sides to turn: off, a tap there no longer turns or scrolls a score (#254).
- The scale and the notation size go down to 25% (#254).

### Changed

- On a phone the sides that turn or scroll a score at a tap are half as wide (#254).

### Fixed

- Android: a piece held on the last place on screen no longer sends a long set to its end; past the edge the list scrolls slowly enough to stop at a place (#253).

## [0.25.0] - 2026-12-24

See [`docs/release-notes/v0.25.0.md`](docs/release-notes/v0.25.0.md).

### Added

- Android: Settings, Opening scores has the Notation size every score opens at line by line (#251).

### Changed

- Android: a set read line by line, or with its pages scrolled, is one column: scrolling goes on into the next piece, under a rule with its place in the set, and a tap at the edge only scrolls. A piece without lines shows its pages there. Turned pages stay as they were (#252).
- Android: a piece in a set moves only after a long press, by its handle too, so a scroll no longer moves one by accident (#249).

### Fixed

- Android: a piece held at the edge of a long set scrolls the list, and no row flickers over the first one after a drop (#249).
- Android: a new search in Add pieces shows its first result (#250).

## [0.24.4] - 2026-12-24

See [`docs/release-notes/v0.24.4.md`](docs/release-notes/v0.24.4.md).

### Changed

- Dependencies: zip 9.10.0, getrandom 0.4.4 and sqlite-wasm-vfs 0.3.1.

## [0.24.3] - 2026-12-22

See [`docs/release-notes/v0.24.3.md`](docs/release-notes/v0.24.3.md).

### Changed

- The drawing toolbar is one row of icons, and the pen and the highlighter have colors: six at hand and thirty under +, the last one of each kept. The red pen is now the pen's red. On an Android phone a second tap on the chosen pen opens its colors, and Clear page and In this set only are in the ⋮ (Redo too under 384 dp) (#247).

### Fixed

- Android: a score slides in when it opens, and out when Back closes it, as the other screens do (#248).

## [0.24.2] - 2026-12-22

See [`docs/release-notes/v0.24.2.md`](docs/release-notes/v0.24.2.md).

### Fixed

- Web: a tap on a score opens its details also while its cover comes in (#244).
- Web: Open score opens the score also when the number of its pages comes in during the press (#245).

## [0.24.1] - 2026-12-22

See [`docs/release-notes/v0.24.1.md`](docs/release-notes/v0.24.1.md).

### Fixed

- Android: a set's cards, and its rows on a phone, mark the piece just opened with a blue clock under the title instead of a badge that was cut short (#234).
- Android: a favorite piece has its star in the draggable list of a set too, and TalkBack says it (#235).
- Android: on a phone the date stands right under a set's one-line name (#236).
- Android: Reconnect your library is centred on a tablet, a disabled button keeps its look, and the Edit details and Add to set dialogs have the right titles (#237).
- Setup and PDF errors are plain sentences in English and Polish, the scan summary counts one conflict or file properly, and Polish texts use one gender for Notæ (#238).
- Web: Settings is in the ⋮ of an open set, which has one Edit set; buttons that delete or remove are red; Add to set has its title; the / hint shows only where there is a keyboard; a set's rows have straight lines between them (#239).
- Web: in a set on a phone the viewer shows the piece's title and all its buttons (#240).

### Changed

- Android: Edit details closes with Cancel only, as the other dialogs do (#241).
- Web: an open set has one ⋮ menu, with Sort by number and Sort by title in it (#242).
- Android: on a phone an open set's list stands on a white card, as the library does (#243).

## [0.24.0] - 2026-12-21

See [`docs/release-notes/v0.24.0.md`](docs/release-notes/v0.24.0.md).

### Added

- Android and web app: section and type names follow the app's language; a library's `notae.json` can give English names (`name_en` per section, `tags_en` for types), and Polish stays the fallback (#225).

### Changed

- Sets: a set's ⋮ opens a menu on a tablet, as a piece's does, and a sheet on a phone (#226); set cards count "N pieces · N notes" as the open set does (#227); an open set's ⋮ always has Edit set and Delete set, in every layout (#228); a piece's ⋮ says Add set note or Edit set note (#229); edit times read Today, Yesterday or a date, not "N days ago" (#231).

### Fixed

- Sets: the Just opened piece no longer looks selected, in the list and in the draggable list a phone and a tablet's side pane show (#232); set notes are marked in both lists as in the grid (#230).

## [0.23.1] - 2026-12-18

See [`docs/release-notes/v0.23.1.md`](docs/release-notes/v0.23.1.md).

### Removed

- The apps no longer send a library key; a library link works for anyone who has it (#222).
- Android: the schola's library links (`czyz.icu/nutki`, `/nutki-nightly`) are no longer built into the app as links it opens; the library link is the one you type. A link typed in the app works as before; a QR code scanned with the camera opens the browser (#221).

## [0.23.0] - 2026-12-17

Notae 0.23.0 brings notes on bars in Line by line, a notation size setting, a reworked ⋮ menu and Settings, and motion that follows One UI. See
[`docs/release-notes/v0.23.0.md`](docs/release-notes/v0.23.0.md).

### Added

- Android and web app: notes on bars in Line by line, kept by bar number at every width, with a list per score; in the backup with sets and favorites. `notae build --notation` writes the bar maps they need; rebuild modern notation once (#215).
- Android and web app: a notation size for Line by line, with side margins on tablets (#199); filters on Recent and Favorites (#205).
- Web app: motion like the Android app; menus and filter choosers drop down from their button, and on a phone the choosers are a bottom sheet that closes when dragged down (#214).
- `notae build --notation` draws six widths and packs each PDF with `qpdf` when it is installed.

### Changed

- The ⋮ menu holds Select, View and Sort (#207, #206); Settings is split into Library, Language, Backup and About (#212); the name is shown as Notæ (#204); tablets start in Relaxed, phones in Normal.
- Phone, Line by line: notes up to a tenth larger with about 8 dp beside them (#217).

### Fixed

- Tablet: the rail and side menu are one control (#201), the large title folds on scroll (#202), Settings comes in as one screen (#203), the details pane fades between scores (#200), a score opens from a set in one motion (#208), portrait details come up from the bottom (#211), the side menu fits "Wszystkie utwory" (#218), fades at the filter row's edges (#219), one blue card beside details (#220).
- The grid's scrollbar (#209); set cards without numbers (#210); a set note's Edit and Remove on the web (#216).

## [0.22.1] - 2026-12-17

Notae 0.22.1 polishes the 0.22.0 redesign. See
[`docs/release-notes/v0.22.1.md`](docs/release-notes/v0.22.1.md).

### Added

- Android and web app: the ⋮ menu holds Select, Layout and Settings (Sets: Layout, Export sets, Settings); the layout button left the filter row (#186, #187).
- Sets: a Relaxed look with the first pages of each set's first three pieces (#190).
- A new home page for notae.c2yz.com (#191).

### Changed

- Motion follows One UI's basic curve (#182); Recent keeps 20 scores (#146).

### Fixed

- Sets: the other rows make room while a piece is dragged (#188).
- Android: the rail and side panel stay through transitions (#181); no gap before the details pane (#179); Back from a set does not flash the empty state (#180).
- Web app: the library keeps its place by the score on screen (#185); a faster first visit on slow phones (#177); welcome rows react to the mouse (#178); samples show composers (#183); side-menu sets line up (#184); an unreadable prepared library is reported (#172).
- Flaky tests (#170, #171, #174, #175).

## [0.22.0] - 2026-12-16

Notae 0.22.0 redesigns the Android app on phones and tablets and brings the same design to the web app. See
[`docs/release-notes/v0.22.0.md`](docs/release-notes/v0.22.0.md).

### Added

- Phone: a redesigned library with a collapsing title, filters by section and composer, and a compact, normal or relaxed layout; Recent keeps 20 scores.
- Phone and tablet: press and hold selects scores, to favorite, add to a set or share them together.
- Sets: reorder by press and drag, sort from the menu, search the sets.
- Settings: a new structure; the library source is one choice of folder, link or ZIP; Open scores in is a three-way switch.
- A welcome screen to choose the library source or join sync, and a short first-run tour.
- Tablet: a side menu that folds into a rail, library and details side by side at 38/62 from 960 dp, sets side by side, and Settings as list and detail.
- Drawings on any score, synced; In this set only keeps a set's marks to itself.
- Web app: the phone and tablet design, selection, the welcome and tour, drawing, page thumbnails and smooth page turns.

### Fixed

- Web app: the folded rail shows its icons; nothing is wider than a 375 px phone; the list no longer runs under the details pane; each score opens at Fit; the tour closes at once and talks about clicks too; a library folder is never deleted when none is on record.
- A scan stores its last part before it reports itself done.
- Web app: screens no longer stutter; the database's writes no longer hold up the screen (#166).
- Web app: a tap on the outer third of a page while the score opens turns the page (#168).
- Web app: Escape and Back end a selection or a drag first; a double click opens the score it was aimed at.
- Bottom sheets always slide in; scrollbars are inset and do not jump.
- Drawing: lines not yet saved stay where they were drawn when In this set only is switched.
- Web app in Safari: the library kept under Search and the viewer is hidden from assistive technology.
- Web app: a search typed just before Search closed no longer filters the library behind it.

## [0.21.0] - 2026-12-15

Notae 0.21.0 releases the Android app and the web app together; the web app now does what the
Android app does. See [`docs/release-notes/v0.21.0.md`](docs/release-notes/v0.21.0.md).

### Added

- Web app: the open-source licenses open in the app from Settings, and Settings shows the version.
- Web app: the library sidebar collapses to an icon rail, remembered per orientation.
- Web app: the licenses screen takes focus and wraps long lines; the sidebar toggle and rail buttons are labelled for assistive technology; the set drag handle is out of the tab order.
- Web app: a set is reordered by dragging a row by its handle, as on Android; the arrows stay.
- Web app: a library opens from a folder in Chrome and Edge, replacing the library like a ZIP; its errors speak of the folder.
- Web app: `scripts/deploy-web.sh vX.Y.Z` builds a tagged release and deploys it from this PC.

### Fixed

- Web app: on a phone, the bottom bar's section buttons have names for screen readers (they were read as "button").

## [0.20.0] - 2026-12-14

Notae 0.20.0 is half the size and opens the schola's library link from a QR code. See
[`docs/release-notes/v0.20.0.md`](docs/release-notes/v0.20.0.md).

### Added

- Scanning a QR code with the schola's library link (`https://czyz.icu/nutki`), or tapping that link, opens Notae with the link filled in; the download starts when you tap **Download** (#78).
- The web app syncs end-to-end encrypted with the same codes and server as the Android app, under **Settings → Sync**: create or join with the 24 words or the QR code, a switch per kind, **Turn off sync** and **Delete data on the server**. It also gets a **Language** setting and the **White background** switch of the line-by-line view.
- The sync server answers web apps (CORS), ends a pull page at 8 MiB and stops its database growing past 4 GiB.

### Changed

- `notae build --notation` writes all lines of a LilyPond drawing into one file that shares its fonts, so the drawings take a fraction of the space. It no longer needs `pdfunite`. The next build draws every score again.
- The Android release is built with R8, which drops unused code and shortens names: the APK is half the size (8 MB instead of 16 MB). The bundle carries the mapping, so Play's crash reports stay readable (#138).

### Fixed

- A second tap on **Create code** or **Join** while the first is still running no longer starts another sync code.

## [0.19.0] - 2026-12-14

Notae 0.19.0 can show line-by-line music black on white. See
[`docs/release-notes/v0.19.0.md`](docs/release-notes/v0.19.0.md).

### Added

- The View menu of a score shown line by line has a **White background** switch: black music on white, in the light and the dark theme, instead of the app's colours. The choice applies to every score and stays on the device; it does not sync.

### Fixed

- A refused sync code is explained in the app's language: the Polish app showed the reason in English.

## [0.18.0] - 2026-12-14

Notae 0.18.0 adds end-to-end encrypted sync to the Android app, versions of a score and native notation that fits the screen. See
[`docs/release-notes/v0.18.0.md`](docs/release-notes/v0.18.0.md).

### Added

- A score can have named versions, such as `Chorał: 1-2; Współczesny: 3-5` or `Cyfrowa: 1-2; Skan: 3-4`, from the new `Wersje` column of `Indeks.csv`. The viewer's View menu offers them under **Version**, with **All pages**, on Android and the web; the name last chosen applies to every score, and one without it opens its first version. Libraries with the older chant and modern columns show them as the versions Chant and Modern. `notae check` reports versions without a name, named twice or past the end of the PDF.
- Native notation fits the screen: `notae build --notation` draws every score at four line widths (60, 120, 180 and 270 mm), and **Line by line** shows the one that fits the window and the zoom, so pinching re-wraps the music. The lines take the app's colours, light or dark. The new setting **Native notation** opens scores line by line when the library has them; a score with hand drawings still opens as its PDF. Libraries drawn by 0.17.0 still open; run `notae build --notation` again to draw the new widths.

- End-to-end encrypted sync in the Android app, off until you turn it on in **Settings → Sync**. You type the address of a sync server (there is no default), create a chain on one device (24 words and a QR code) and join the others by typing, pasting or scanning it; the camera permission is asked only at the scan. Favorites, sets, score notes, drawings, recent scores and some settings sync, each kind with its own switch; the server cannot read them. **Turn off sync** keeps your data, **Delete data on the server** removes the chain. The web app gets sync in a later release. See [ADR 0008](docs/adr/0008-end-to-end-encrypted-sync.md).

## [0.17.0] - 2026-12-12

Notae 0.17.0 opens `.ntz` library packages with sections, page sets and scores
drawn line by line, and replaces the PC sidecar with the `notae` tool. See
[`docs/release-notes/v0.17.0.md`](docs/release-notes/v0.17.0.md).

### Added

- Dragging the library's scrollbar shows the top row's score number, rounded down to a multiple of ten, in a bubble beside the thumb; TalkBack reads it as the scrollbar's state (#111).
- `notae check`, `notae pack` and `notae unpack` validate a library folder or ZIP, write it as a reproducible `.ntz` package (with `--exclude 600-899`), and extract one safely. `check` also finds what `unpack` refuses and page numbers that the viewer ignores. As in the apps, hidden files and folders and `__MACOSX` hold no scores (#116).
- The viewer shows each notation's own pages when the library gives them (`Strony chorałowe`, `Strony współczesne`), also when the two overlap, and the View menu's Notation choice gains **All pages** (#114).
- When the library's package gives sections, All scores and a composer's scores get a heading above each section, in the grid and the list, with the scores outside them last under **Other**; the scrollbar's bubble names the section, as `Boże Narodzenie · 310`, and rounds numbers down to the library's own step. Previous and Next in the details, and the web app's list, follow the same order (#112).
- Notae opens `.ntz` packages as it does ZIP files, from the device or a link. The scan's banner says when a package has problems and then stays until it is closed, and an `.ntz` without library data says so after the import, also when a short link leads to it; its scores still open. The web app takes `.ntz` files too (#116).
- **Line by line** in the View menu shows a score that has native notation in the library as one scrolling column of lines as wide as the screen, with zoom, in the chosen notation. It is off until you switch it on; drawings stay with the PDF (#115).
- `notae build --notation` draws each score line by line from its source in `sources/`, `.ly` files with LilyPond and `.tex` files that use Gregorio with LuaLaTeX, into `.notae/notation/`. Only changed sources are drawn again. It runs the code in `sources/`, so use it only with sources you trust; `notae unpack` refuses a package that brings a `sources/` folder (#115).
- `notae build --notation` also draws MusicXML, such as MuseScore and Audiveris export: a `.musicxml` or `.mxl` file in `sources/` is converted with LilyPond's `musicxml2ly` and drawn as modern notation. Page size and line breaks are LilyPond's, not those of the export. If a score also has a `.ly` file, that one is drawn. Notae checks a MusicXML file first and does not draw one with anything in it that it does not know. Still use only sources from people you trust (#52).
- `notae ocr` fills the empty `Tekst OCR` cells of `Indeks.csv` for scores whose PDF has no text, using Tesseract, and changes no other byte of the file (#116).
- `notae` works from the library folder like cargo: the folder of `build`, `check`, `pack` and `ocr` defaults to the current one, and `pack` without `-o` writes `<folder name>.ntz` there. New commands: `init` writes `Indeks.csv` and `notae.json` for a folder of PDFs, `info` describes a library or package, `doctor` lists the external programs and who needs them, and `clean` removes what `build` writes (#116).
- The web app's viewer also shows each notation's own pages, with **All pages** in its View menu, and has **Line by line**, without zoom. Its library shows the package's section headings, its banner says when a package has problems, and an `.ntz` without library data says so after the import, also when a short link leads to it (#80).
- In the web app's viewer the arrow keys, Space, Home and End scroll the pages and the lines without a click on them first (#80).
- The package format is described in [`docs/package-format.md`](docs/package-format.md), and the README shows the way from a folder of PDFs to a package (#116).

### Changed

- A library link's requests to the Notae library servers (`files.c2yz.com`, `czyz.icu`) carry the app key `X-Notae-Key`; other hosts never get it (#113).
- In Settings, the hint under **PDFs without searchable text** says that `notae ocr` on a PC adds the text. Text recognition stays on the PC and is no longer planned for the device (#28, #60).
- **Breaking:** the `notae-sidecar` PC tool is now `notae` (`apps/notae-cli`): run `notae build <folder>`. It also reads `notae.json` (library layout) and the `Strony chorałowe` and `Strony współczesne` page-set columns of `Indeks.csv` (#116).

### Fixed

- Grid pages are as tall again as before titles took two lines; on a phone on its side a whole card fits between the system bars (#94).
- A scrollbar drag that starts between two rows no longer stops at once (#111).
- Dragging a scrollbar to its end reaches the end of the list, also in one fast move, and the list no longer shakes when the thumb moves slowly (#111).
- Music symbols in a PDF's own text layer, as LilyPond's Cairo backend writes them, no longer reach the index or show as boxes in search snippets (#96).
- On a narrow window the search field keeps its placeholder and hides the Ctrl K hint, also with a hardware keyboard (#123).
- In Safari the web app no longer stops with an error when it is reloaded quickly or taken over by another tab while the old page still closes its files; it waits for them (#80).
- In the web app, closing a score returns to the library or Search where it was scrolled, and with the details beside the library the opened score stays in view when the grid loses columns (#80).
- The web app's Welcome screen no longer offers to pick a folder: it speaks of a ZIP or .ntz file, and says Notae keeps a copy in the browser and nothing is uploaded (#80).
- In the web app's grid a long title breaks at a syllable with a hyphen where the browser knows the language's hyphenation, and anywhere only when a word still does not fit (#80).
- In the web app's View menu a second choice made right after the first no longer undoes it (#80).
- A selected chip shows a pressed state in light and dark (#122).
- A bottom sheet's drag handle stands out from the sheet by at least 3:1 in light and dark (#121).
- New score numbers from the library data apply whatever their order, also when scores trade numbers. A number that another score keeps counts as a number conflict in the scan's summary instead of an unreadable file, and the score that wanted it keeps its own number and gets its title, text and thumbnail (#125).
- A scan ends when a score with a hand-set number was replaced and its old PDF is kept elsewhere in the library: the old PDF keeps the number, the new one gets its number from the library data or its file name (#126).
- A score that changed but kept its size is read again after an update from a package made by `notae pack`: it gets its new title, text, thumbnail and drawings, and the banner no longer reports a package problem (#127).
- A library opened as a folder no longer lists PDFs in hidden places, such as `.Trash-1000/`, or in `__MACOSX/` in its root, as ZIP imports already did not. Scores listed from there leave the library; their favorites, notes, sets and drawings are kept, but details edited by hand are not, as for a deleted PDF (#116).
- In the add-to-set picker the unselected Note chip has a visible shape in light mode, the header stays put when you switch between Scores and Note on a phone, and the note field starts sentences with a capital (#120).
- On a tablet in landscape the details' info card shows every line whole when the buttons take two rows or the text is large, and a label such as Kompozytor no longer breaks inside the word (#128).

## [0.16.0] - 2026-12-05

Notae 0.16.0 switches a chant score between chant and modern notation and
fixes phone layouts and dialogs. See [`docs/release-notes/v0.16.0.md`](docs/release-notes/v0.16.0.md).

### Added

- The viewer's View menu switches a score between chant and modern notation when the library's `Indeks.csv` has the `Zapis współczesny od strony` column; rebuild `.notae/` with the new `notae-sidecar` (#99). The top bar names the notation shown.

### Fixed

- A phone in portrait keeps two readable grid columns, in the library and in Sets (#97).
- ZIP and link dialogs float above the navigation bar; a dialog's backdrop also dims a 3-button navigation bar (#98, #100).
- In the dark theme dialogs stand out from the screen behind them (#101).
- The View menu opens below its button, scrolls visibly, and is easier to use with TalkBack; English percentages read "50%" (#108).
- The ZIP import's link field stays readable above the keyboard on a phone on its side (#103).
- Sets on a phone on its side show readable names; the last set and an open set's last item clear the floating button (#104, #105).
- A file named `.zip` that is not a ZIP says so instead of "sets file is damaged" (#106).
- Polish one-letter words stay with the next word (#102).

## [0.15.0] - 2026-12-02

Notae 0.15.0 fixes what a design and accessibility review found and swipes
from piece to piece in a set. See [`docs/release-notes/v0.15.0.md`](docs/release-notes/v0.15.0.md).

### Changed

- In a set, a swipe past a piece's last page opens the next piece, and past its first page the previous one (#66).
- On a tablet the score's ⋮ opens a menu at the button; the details have labelled Edit details and Add to set… (#87, #89).
- On a phone the viewer's page count sits under the title and Show drawings is in the View menu (#86).
- Grid titles take two lines; a phone on its side gets three columns; empty sections show their own icon (#87).
- Forms open the right keyboard, hints have more contrast, chips show press feedback, the New set caption is gone (#88).
- Settings: a labelled Import button for a ZIP, one text size; the file status in details is plain words (#89).

### Fixed

- Dialog and sheet backdrops cover the system bars and the cutout (#67, #85).
- A score whose PDF changed stays in Recent (#84).
- No banner after an automatic startup scan that changed nothing (#91).
- Back on a bare All scores plays the system's back-to-home preview (#90).
- Store writes no longer run on the main thread (#92).
- Labels stay whole in Polish and at large text; TalkBack hears favorites, page numbers and headings.

## [0.14.0] - 2026-12-02

Notae 0.14.0 updates a library from a link by downloading only the scores
that changed. See [`docs/release-notes/v0.14.0.md`](docs/release-notes/v0.14.0.md).

### Changed

- A library kept up to date from a link now downloads only the scores that changed, not the whole ZIP: Notae reads
  the ZIP's table of contents and fetches the changed entries with range requests, then replaces those files and
  deletes the ones that left the ZIP (#81).

## [0.13.1] - 2026-11-30

Notae 0.13.1 shows how far a library download is and tidies the ZIP import
row. See [`docs/release-notes/v0.13.1.md`](docs/release-notes/v0.13.1.md).

### Fixed

- Downloading the library from a link shows how far it is („10 MB of 84 MB”),
  in the dialog and in Settings for an update; Notae asks for the ZIP
  uncompressed, as a server that gzips it on the fly drops its size.

### Changed

- Settings → Library folder: Import scores from a ZIP is a row like the
  folder's, its label on the left and an import button on the right.

## [0.13.0] - 2026-11-30

Notae 0.13.0 downloads your library from a link and keeps it up to date. See
[`docs/release-notes/v0.13.0.md`](docs/release-notes/v0.13.0.md).

### Added

- **From a link** downloads the ZIP in Notae, and with **Keep up to date**
  Notae checks the link for a newer ZIP when it opens on Wi-Fi (at most hourly)
  and replaces the library's scores once no score is open; notes, favorites,
  sets and drawings stay. Settings shows the link, its last check, **Check
  now** and **Stop updating** (#54, ADR 0005).

### Changed

- Notae has the `INTERNET` and `ACCESS_NETWORK_STATE` permissions, used only
  for the library link; the privacy policy says what is sent.

## [0.12.0] - 2026-11-30

Notae 0.12.0 turns the page the moment you tap, brings Search back with your
results, explains failures in plain words, and holds up at large font sizes.
See [`docs/release-notes/v0.12.0.md`](docs/release-notes/v0.12.0.md).

### Changed

- A search result opens its details above Search: Back returns to the same
  query, scope and place in the results, and Previous/Next step through the
  hits (#76).
- Failure banners say what happened in plain words, in English and Polish,
  and offer the next step (Choose folder, Try again); the technical detail
  goes to the log (#71).

### Fixed

- A tap on the page's edge turns at once instead of waiting for a possible
  double tap, every fast tap counts, and the whole width responds: the outer
  thirds turn, the middle shows the bars (#69, #70).
- At large font sizes list rows grow instead of clipping, grid titles wrap to
  two lines and hyphenate with their composer under them, the details' buttons
  stack, and the banner's buttons move under its text on a phone (#72, #75,
  #77).
- A list row without a number or composer centres its title (#73).
- The empty "Scan library" card no longer flashes over the results when the
  first scan finishes (#74).

## [0.11.0] - 2026-11-28

Notae 0.11.0 plays a set from start to end, keeps the tablet's navigation in
one place, and fixes the search order and small things found in a review of
the whole app. See
[`docs/release-notes/v0.11.0.md`](docs/release-notes/v0.11.0.md).

### Added

- Turning past the last page of a piece in a set opens the next piece, and
  back from the first page the previous one at its last page; the viewer
  shows the set and the place in it, and says when the set starts or ends.
- The add picker shows each score's first page, lists recently opened scores
  first with no search, and no longer opens the keyboard over its list.
- Empty states offer the next step: New set, Add pieces, and a scanning state
  on All scores.
- The release workflow uploads the AAB to Google Play's internal testing
  track when the `PLAY_SERVICE_ACCOUNT_JSON` secret is set.

### Changed

- On a tablet a navigation rail replaces the side panel when it is hidden or
  the details are open, instead of a row of chips; composers moved from the
  panel to a composer filter above the scores.
- The composer filter lists each person a composer field names, without
  their part („opr.”, „sł.”, „muz.”).
- Settings puts the choices first and About last; the maintenance counts have
  plainer names and an explanation, and Scan library moved there from the
  tablet's header.
- „From desktop” reads „From the catalogue”; a score's number in a set reads
  „No. 16”; Open score shows a page unless scores open in another app.
- Reorder and Share are off on an empty set.

### Fixed

- Search in All ranks title matches above composer, tag and lyric matches,
  and equally good title matches keep the number order.
- A longer query no longer leaves its best matches scrolled off above the
  search results.

## [0.10.0] - 2026-11-27

Notae 0.10.0 fixes the rest of the bugs found in the 0.9.2 review and moves
to the newer Android and UniFFI toolchain. See
[`docs/release-notes/v0.10.0.md`](docs/release-notes/v0.10.0.md).

### Fixed

- Choosing another library folder during a scan no longer lets two workers
  write the index at once: the new one waits for the old one to stop
  ([#61](https://github.com/eRgo35/notae/issues/61)).
- A sets, favorites or notes file that could not be read is kept as
  `<name>.corrupt` before the next change replaces it
  ([#62](https://github.com/eRgo35/notae/issues/62)).
- An exact title with Polish capitals, such as „Święty Boże”, ranks first
  also in a search with a limit
  ([#63](https://github.com/eRgo35/notae/issues/63)).
- A rescan of a library with more than 32,766 PDFs removes deleted files
  instead of failing ([#64](https://github.com/eRgo35/notae/issues/64)).

### Dependencies

- Compose BOM 2026.11.01, which builds against Android 17 (compileSdk 37;
  the target SDK stays 36).
- UniFFI 0.33.0, with Java 8 compatible Kotlin bindings for Android 8 to 8.1.

## [0.9.2] - 2026-11-27

Notae 0.9.2 follows the schola's new folder layout and fixes bugs found in a
review. See [`docs/release-notes/v0.9.2.md`](docs/release-notes/v0.9.2.md).

### Changed

- The app and the sidecar tool skip `sources/`, `skany/` and `inne/` in the
  library root, so transcription sources, original scans and other material
  are not listed as scores. A ZIP import does not unpack them either.

### Fixed

- A ZIP made on Polish Windows keeps its Polish file names on a device, and a
  ZIP with `\` between folders no longer stops the library from opening.
- A ZIP shared while another one is unpacking is ignored instead of starting
  a second import into the same folder.
- Saving a score's details marks only the fields you changed as yours, so the
  PC sidecar can still update the others.
- Favorites, sets, notes and preferences reach the disk before they replace
  the old file, so a power cut cannot leave an empty file.
- The viewer closes a score that was still opening when you moved on, and
  keeps its page when the app is recreated (for example when dark mode turns
  on).
- A scale outside 25–400 % is kept within that range, so it survives a
  restart.
- The sidecar tool reports a catalogue number used twice, and removes old
  thumbnails only after `library.json` is written.

### Dependencies

- Rust dependencies, Android Gradle Plugin 9.5.3, Navigation 3 1.2.2,
  Robolectric 4.18.1, Roborazzi 1.79.0 and Gradle 9.9.3.

## [0.9.1] - 2026-11-23

Notae 0.9.1 fixes small things in the 0.9.0 viewer. See
[`docs/release-notes/v0.9.1.md`](docs/release-notes/v0.9.1.md).

### Fixed

- Pinch zoom reaches from half the fit page to four times the printed size,
  whatever scale is chosen.
- A still two-finger tap at the edge no longer turns the page.
- Switching from 1 to 2 pages keeps the page you are on (page 4 stays 4 on the
  3–4 spread).
- In Scroll, a pinch keeps the point under the fingers also across.
- A new layout starts at its scale from the first frame.
- Pinching no longer composes the pages again on every frame.

## [0.9.0] - 2026-11-23

Notae 0.9.0 lets you choose how the viewer lays out pages, zoom anywhere,
keep the notes beside the score on a tablet, and import the library from a
ZIP file or a link. See [`docs/release-notes/v0.9.0.md`](docs/release-notes/v0.9.0.md).

### Added

- **Import scores from a ZIP**, on the welcome screen and in Settings →
  Library folder: choose a ZIP file, or paste a link that opens in the browser
  with steps for downloading it. A ZIP shared to or opened with Notae imports
  too, after asking when a library is open. The PDFs are unpacked into Notae's
  private storage, so no folder access is asked; a newer ZIP replaces them and
  keeps favorites, sets, notes and drawings. Choosing a folder again deletes
  the copy.
- **View menu** in the viewer: Pages (turned) or Scroll (one under another),
  1 or 2 pages on screen, and the scale — fit page(s), fit width, fit height or
  50–200 % of the printed size. Remembered on the device; until you choose,
  the viewer behaves as in 0.8.0.
- On a tablet in landscape the notes open as a panel beside the score.

### Fixed

- Pinch zoom works anywhere on the page, also at the edges and while drawing.
- Page turns slide: the page follows the finger, and a tap on the edge, an
  arrow key or a pedal turns with the same animation.
- Switching to a library whose scores reuse the numbers of the old one no
  longer fails those scores until the next scan.
- Zoomed or 200 % pages render within a memory budget instead of crashing on
  very large bitmaps.

## [0.8.0] - 2026-11-23

Notae 0.8.0 opens scores in its own viewer, lets you draw on the scores in a
set, scans almost instantly and fixes layouts on phones, foldables and
tablets. See [`docs/release-notes/v0.8.0.md`](docs/release-notes/v0.8.0.md).

### Added

- **PC sidecar tool** (`apps/notae-sidecar`) reads `Indeks.csv` and the PDFs
  in a library folder and writes `.notae/library.json` and one thumbnail per
  PDF in `.notae/thumbnails/`.
- Notae reads `.notae/` when it scans. Titles, numbers, composers, tags and
  lyrics from the PC fill in new scores, and the PC thumbnails are used
  instead of rendering them on the tablet. A field you edited on the tablet
  keeps your edit. A broken `library.json` is ignored and the scan banner
  says so.
- **In-app PDF viewer.** Scores open in Notae: one page, or two side by side
  on a tablet in landscape, pages at full width on a phone on its side. Tap
  the edges, swipe, or use the arrow and Page keys to turn; pinch to zoom and
  double-tap to fit. From a set, Previous and Next move between pieces and
  Notes shows the score and set notes. The screen stays on while it shows.
- **Drawings on scores in a set.** Pen, red pen, highlighter, eraser and text
  boxes, with undo and redo. A stylus draws and a finger moves the page once a
  stylus has been seen. Drawings are kept per set, never change the PDF, can
  be hidden, and warn when the PDF has changed since. Removing a drawn-on
  piece from a set asks first.
- **Settings → Open scores in**: Notae or the system's PDF app. After the
  update a one-time hint says where to change it.
- **Include drawings** when sharing a set; backups carry drawings too.

### Changed

- Notae scans when you pick a folder and when it starts with a library open.
  **Rescan** stays.
- A scan does not read a file again when its path, size and modified time are
  the same and its note is finished. A missing thumbnail is rebuilt.
- The first scan after updating from 0.7.1 reads every file once (its hash
  and its text); later scans are fast. With a `.notae/` sidecar from the PC,
  the first scan is fast too.

### Fixed

- Layouts across window sizes: in short windows (a phone on its side, split
  screen) the library uses a slim rail, the details open alone and keep their
  title and actions in view, and the welcome, the add picker and the metadata
  editor keep their buttons in view. Screen titles stay on one line, header
  actions move into a menu instead of squeezing the title, and the grid
  sizes its columns so a full row fits, with three columns on foldables and
  small tablets. A tablet keeps both panes when the keyboard opens.

## [0.7.1] - 2026-11-12

Notae 0.7.1 links the privacy policy, lists the open-source licenses and
comes to Google Play. See
[`docs/release-notes/v0.7.1.md`](docs/release-notes/v0.7.1.md).

### Added

- **Privacy policy** in Settings, under About Notae, opens the privacy policy
  ([`PRIVACY.md`](PRIVACY.md), published at <https://notae.c2yz.com/privacy/>)
  in your browser. Notae still has no network access; the browser fetches the
  page.
- **Open-source licenses** in Settings, under About Notae, shows Notae's
  license and the licenses of the Rust crates and Android libraries it
  includes, with where to get the source of the MPL-2.0 crates. The notices
  are generated with cargo-about and checked against `Cargo.lock` by
  `scripts/check.sh full` and CI.

### Changed

- **Google Play.** Notae is on Google Play (internal testing) with Play App
  Signing. Google Play signs the Play app with its own key (certificate
  SHA-256
  `C9:29:70:28:91:42:32:BD:DA:2B:CB:41:BF:AC:9F:34:07:1C:08:66:4F:BE:BD:1C:57:1B:9B:39:BD:66:D3:E8`);
  the release key that signs the GitHub APK is Play's upload key. The GitHub
  APK keeps the release key and updates earlier GitHub installs in place, but
  it and the Play app do not update each other.
- The release workflow also keeps the AAB as a workflow artifact for upload to
  Google Play ([`docs/android-release.md`](docs/android-release.md)).

## [0.7.0] - 2026-11-11

Notae 0.7.0 slides instead of fading, shows each set as a stack of its scores,
adds notes on scores and sets, and lets you share a set. See
[`docs/release-notes/v0.7.0.md`](docs/release-notes/v0.7.0.md).

### Added

- **Score notes and set notes.** A score note is written on a score and shown
  wherever it opens in the details. A set note belongs to one occurrence of a
  score in a set and is shown in the details when the score is opened from
  that set; rows with a set note are marked. The note editor is four lines
  tall and grows with the text; saving it blank clears the note.
- **Share a set** with the toolbar icon in the set or **Share** in the set's
  ⋮ menu: **Share set** or **Share set with notes** sends a `.notae-set` file
  and a readable list through Android's share sheet. PDFs and personal score
  notes are never sent.
- **Receive a shared set:** opening the file in Notae (Open with, Share to, or
  **Import sets** in Settings) shows a review first: how many scores matched
  and which did not. Scores that did not match stay in the set as placeholders
  showing the sender's number and title, and keep them when you share the set
  on. Matching by number and title happens once, at import; afterwards a
  placeholder links up only when a scan finds the same file (the same content
  or the same path), and then shows your library's number and title. If the set already exists, the review names it; choose
  **Replace**, which keeps your set notes where the file has none, or
  **Keep both**.
- **Set artwork is a stack of the set's first score previews**, in A4
  proportions at every size. Small tiles show a mini stack; a set with only
  text notes shows a note page; an empty set shows an outline.

### Changed

- **Switching sections slides** in the order of the rail or bottom bar. Deeper
  screens slide in from the end without fading. Back, the arrow and the back
  gesture (under the finger) run that in reverse: the screen leaves to the end
  and the one below comes back from the start. Search instead fades in,
  dropping a little from the top, and fades out rising, from its arrow, the
  Back key or the back gesture alike. Only the content
  moves: the rail or bottom bar and the top bars stay where they are. What
  differs between the two screens' bars fades through in halves, the old
  fading out over the first 150 ms and the new fading in over the next 150 ms,
  never both at once. Beside the list on a wide tablet only the details pane
  slides, over a list already in its new width. The tablet's side panel
  slides in and out, and the library moves with it at its new width, so the
  grid changes its columns once; the chips that stand in for the hidden panel
  fade through as it goes or comes. Setup and loading still fade. This corrects 0.6.1,
  where section changes faded through and deeper screens faded as they slid.
- **Back from another section** (Sets, Favorites, Recent, a composer) returns
  to All scores first; Back on All scores leaves the app as before.
- The set's **Notes** field is now called **Description**; **Text note** rows
  are unchanged.
- **Export sets** now includes score notes (export format v2). Exports from
  earlier versions still import.
- The sets file is stored in format v2. Earlier files are read and upgraded.
  **Downgrading to 0.6.x is not supported**: 0.6.x cannot read the new file.

## [0.6.1] - 2026-11-02

Notae 0.6.1 adds the motion a current Android app has and fixes screens that
looked wrong in 0.6.0. See [`docs/release-notes/v0.6.1.md`](docs/release-notes/v0.6.1.md).

### Added

- **Screen transitions:** a deeper screen slides in from the end and Back
  reverses it; the back gesture shrinks the screen it leaves; switching
  sections fades through (0.7.0 changed this to sliding). The details pane
  slides in beside the list, and
  Previous and Next slide the details between scores.
- **Dialogs and sheets animate** in and out. Sheets close when dragged down,
  and follow the back gesture.
- **State changes fade** (selection, press, enabled) as in 0.3.0; the bottom
  bar's pill grows from the icon and the details star pops when it turns on.
- **Lists animate** when items are added, removed, filtered or reordered;
  thumbnails fade in; grid, list, reorder and empty states cross-fade; the
  operation banner and the PDF error expand and collapse.
- **Phone chrome:** the large title snaps fully open or folded when the finger
  lifts, the toolbar title fades in, and the floating button grows in and out.
- **Haptics** when a row is picked up, moved past another and dropped in
  reorder mode, and on the details star.

### Fixed

- Dark mode: the details' info card was black inside its card, and pages
  without a thumbnail were bright grey blocks.
- A portrait tablet stacks the details (page, title, info) instead of leaving
  the bottom of the card empty.
- The welcome screen is centred on tall screens; Settings' language rows are
  no taller than its other rows.
- Launch shows the app's background colour (also in Android 12's splash).
- Back closes the phone's composer sheet instead of leaving the app.
- A dropped row in reorder mode no longer jumps back before it moves, and
  moving the first visible row no longer scrolls the list.

## [0.6.0] - 2026-11-02

Notae 0.6.0 runs on phones as well as tablets, with layouts in the style of
Samsung's One UI. See [`docs/release-notes/v0.6.0.md`](docs/release-notes/v0.6.0.md).

### Added

- **Phone layouts** (windows under 600 dp): a bottom bar with the sections, a
  large title that folds into the toolbar, Search and a ⋮ menu (Scan library,
  grid or list, Settings), a composer filter in a bottom sheet, New set and Add
  as floating buttons, and Done at the bottom while reordering. The details put
  Previous, Open score and Next in a bottom bar. Edit details and Add pieces
  take the whole screen.
- **A navigation rail** between 600 and 840 dp (a small tablet, or a phone on
  its side), with the composers as chips.

### Changed

- The app no longer declares itself tablet only.
- Dialogs use One UI's text buttons split by a divider; on a phone they float
  at the bottom of the screen.
- Score and set grids fit two columns on a phone; set rows show when they were
  edited under the date.

## [0.5.0] - 2026-11-01

Notae 0.5.0 is a new Android app: the same library, search, favorites and sets,
rebuilt in Jetpack Compose over the Rust core. See
[`docs/release-notes/v0.5.0.md`](docs/release-notes/v0.5.0.md).

### Changed

- **New application id `com.c2yz.notae`.** 0.5.0 installs beside 0.3.0 and
  0.4.0 instead of updating them, and starts with no library. To keep your
  favorites and sets, use **Export sets** in the old app's Settings, then
  **Import from a previous Notae** on 0.5.0's first screen (or **Import sets**
  in Settings later). Pick the score folder again; the PDFs are rescanned.
  Only favorites and sets move across: edited details (number, title,
  composer, tags) and the Recent list are not carried over, so keep the old
  app installed until you have checked the new one.
- The UI is Jetpack Compose (Android 8.0, API 26, or newer; tablets only), and
  the Rust core is a library the app calls through UniFFI. The app is built
  with Gradle and cargo-ndk, with 16 KB-aligned native code.
- GitHub CI runs every Rust gate, the Gradle gates (lint, unit and screenshot
  tests, Roborazzi verify, the release build and a 16 KB alignment check).
  `scripts/check.sh full` runs the Gradle gates too.
- Releases are built, signed and verified by `.github/workflows/release.yml`
  from a pushed `vX.Y.Z` tag, which attaches the APK to the GitHub Release.

### Removed

- The desktop indexer (`notae-index` CLI) and its Tesseract OCR, and the
  sidecar import of its `.notae/manifest.json`. Scanned PDFs without a text
  layer are found by file name only (number and title) until on-device OCR
  exists ([#28](https://github.com/eRgo35/notae/issues/28)).
- The Slint UI and its `cargo-apk2` build, the vendored Slint backend patch,
  and `scripts/release.sh`, `scripts/build-apk.sh` and
  `scripts/prepare-release-keystore.sh`.
- The only `unsafe` code: every crate now forbids it.

## [0.4.0] - 2026-10-31

Maintenance release: tooling and documentation only, no app changes. The APK
is functionally v0.3.0. See
[`docs/release-notes/v0.4.0.md`](docs/release-notes/v0.4.0.md).

### Added

- `ROADMAP.md` and `GLOSSARY.md`, and a "Development workflow" section in
  `CONTRIBUTING.md`.

### Changed

- Quality gates and releases run on the maintainer's PC: `scripts/check.sh`
  (`fast` or `full`) runs the gates, an opt-in pre-push hook runs the fast
  ones, and `scripts/release.sh vX.Y.Z` builds, signs, verifies and publishes
  a release from its tag. The APK build helpers moved from `.github/scripts/`
  to `scripts/`.
- GitHub CI runs one cached job (fmt, Clippy, tests) and skips changes that
  touch only Markdown or `docs/`. The weekly audit uses the prebuilt
  `cargo-deny` binary.

### Removed

- The GitHub release workflow (`release.yml`), which held the signing key in
  repository secrets, and the Android arm64 compile job in CI (it runs in
  `scripts/check.sh full` and in every release).
- The unused `apps/notae-android/.cargo/config.toml` with machine-specific NDK
  linker paths; `cargo-apk2` configures the linker itself.
- `docs/superpowers/IMPLEMENTATION-STATE.md`, replaced by `ROADMAP.md` and the
  milestones.

### Security

- The repository is public. Its history was rewritten on 2026-10-31 to remove
  local paths, a device serial number, a personal screenshot and committed
  agent reports, and every commit was re-signed; all commit hashes changed and
  the release tags moved to the rewritten commits. Secret scanning with push
  protection is enabled.

## [0.3.0] - 2026-10-30

Polish UI, Favorites and Sets for preparing the music for each Mass. Verified
with host tests and on the Android tablet emulator; **not yet run on the
Galaxy Tab S10 FE+**. See
[`docs/release-notes/v0.3.0.md`](docs/release-notes/v0.3.0.md).

### Added

- Polish UI: every screen, dialog and status message is translated into Polish.
- Language in Settings: **System default**, **English** or **Polski**. The
  choice also follows Android's per-app language setting.
- Favorites: **Add to favorites** in a piece's ⋮ sheet stars it, and the new
  **Favorites** section lists starred pieces, newest first.
- Sets, such as one for each Mass or service: create, edit (name, optional
  date and notes) and delete a set from the new **Sets** section. Deleting asks
  for confirmation.
- Inside a set, pieces show in the set's own order with their position
  numbers. Add pieces from **Add**, or with **Add to set…** in a piece's ⋮
  sheet, and remove them with **Remove from set**. The same piece may appear
  more than once, and each copy keeps its own place.
- A piece that is no longer in the library keeps its place in a set, shown as
  "Missing from library". When a rescan finds a replaced PDF at the same path,
  its favorite and set entries are re-linked to it.
- **Export sets** in Settings saves favorites and all sets to one JSON file
  through Android's save dialog, for moving them to the next Notae app.
  Favorites and sets are stored in the app's private storage, never in the
  library folder.

### Changed

- Dependencies: `sha2` 0.11, `pollster` 1.0, `serde_json` and the GitHub
  Actions group updated; `pulldown-cmark` 0.13.5 for RUSTSEC-2026-0414.

## [0.2.2] - 2026-10-19

Follow-up to v0.2.1: Polish `ł`/`Ł` search
([#35](https://github.com/eRgo35/notae/issues/35)), import review spacing
([#34](https://github.com/eRgo35/notae/issues/34)), a phone-friendly library
grid and a ⋮ overflow action sheet. Verified with host tests and software
renders; **not yet run on a phone or emulator**, and the issues above are
awaiting verification on the Galaxy Tab S10 FE+. See
[`docs/release-notes/v0.2.2.md`](docs/release-notes/v0.2.2.md) for the full text,
including known limitations.

### Added

- `.github/scripts/build-apk.sh [release|dev]` builds the arm64 APK locally and
  prints its path and size: `release` runs the exact command of the Release
  workflow (release key required), `dev` is a quicker debug-signed build with
  the new `apk-dev` Cargo profile. The shipped `release` profile is unchanged.
  See [`docs/android-release.md`](docs/android-release.md).

### Changed

- Library on phones: the grid shows two outlined cards per row (three only on a
  wider screen) with a thumbnail, title and number · composer, like the Google
  Drive app, instead of one tile as large as the whole screen. Windows 600 px
  wide or more, such as the tablet, keep their layout.
- Item actions: every card and list row, including Recent, ends with a visible
  48 px **More actions** (⋮) button that opens a bottom sheet with **Open
  score**, **Score details** and **Edit details**. It replaces both the Info
  icon (#26) and the long-press menu, which is removed; the button is also the
  route TalkBack users had no gesture for. Tapping a card still opens the PDF.
- Index schema version 2 ([#35](https://github.com/eRgo35/notae/issues/35)):
  the search index folds `ł`/`Ł` to `l`/`L` as it is written, and existing
  indexes are migrated in place the first time this build opens them. The
  upgrade is forward-only: older builds refuse a version 2 index. The sidecar
  format is unchanged (`SIDECAR_SCHEMA_VERSION` stays `2`).
- On-device OCR ([#28](https://github.com/eRgo35/notae/issues/28)) is accepted
  in `docs/adr/0001-on-device-ocr.md` (2026-10-19) as a manual, foreground step
  started from Settings. Documentation only: it is not implemented, and no OCR
  runs on Android.

### Fixed

- Import review ([#34](https://github.com/eRgo35/notae/issues/34)): the entries
  of the "Review desktop import" sheet are separated by a gap, and a divider
  separates the "On device" and "From desktop" values inside each entry.
- Search ([#35](https://github.com/eRgo35/notae/issues/35)): the Polish letters
  `ł` and `Ł` now match `l` and `L`, so `palka`, `Galuszka`, `czesci stale`,
  `zmartwychwstal` and `lodz` find `Pałka`, `Gałuszka`, `części stałe`,
  `zmartwychwstał` and `Łódź` in titles, composers, tags and lyrics, in every
  Search scope. Queries typed with the diacritics keep working, and titles and
  lyric snippets are still shown in their original spelling. `l` and `ł` are
  now one letter for search, so `lodz` also finds a score titled `Lodz`.

## [0.2.1] - 2026-10-18

Follow-up to v0.2.0 from the first tablet feedback (issues
[#10](https://github.com/eRgo35/notae/issues/10),
[#26](https://github.com/eRgo35/notae/issues/26),
[#27](https://github.com/eRgo35/notae/issues/27),
[#29](https://github.com/eRgo35/notae/issues/29),
[#30](https://github.com/eRgo35/notae/issues/30),
[#31](https://github.com/eRgo35/notae/issues/31),
[#32](https://github.com/eRgo35/notae/issues/32),
[#17](https://github.com/eRgo35/notae/issues/17),
[#33](https://github.com/eRgo35/notae/issues/33)). Verified with host tests and
an Android API 35 x86_64 tablet emulator; **the issues above are awaiting
verification on the Galaxy Tab S10 FE+** and stay open until the maintainer has
tested them. See [`docs/release-notes/v0.2.1.md`](docs/release-notes/v0.2.1.md)
for the full text, including known limitations.

### Added

- TalkBack support ([#17](https://github.com/eRgo35/notae/issues/17)): Notae
  now publishes Slint's accessibility tree to Android (an
  `AccessibilityNodeProvider` on the activity's content view), so TalkBack and
  `uiautomator` see labelled buttons, the Search field, Settings rows and the
  other controls, and their actions (click, focus, set text, selection,
  scroll) reach the app. Nothing is tracked while no accessibility service is
  connected, and any failure in the bridge is logged and ignored instead of
  affecting the app.
- On-device OCR for image-only PDFs: a design proposal only so far
  ([#28](https://github.com/eRgo35/notae/issues/28), `docs/adr/0001-on-device-ocr.md`).
  No OCR runs on Android.

### Changed

- Library ([#26](https://github.com/eRgo35/notae/issues/26)): tapping a card or
  row opens the PDF directly in every section and in both layouts, and the card
  Edit (pencil) icon is replaced by an **Info** icon that opens the full-width
  score preview. Metadata is edited from the preview's **Edit details**; the
  long-press menu offers **Open score** and **Score details**.
- Settings ([#29](https://github.com/eRgo35/notae/issues/29)): the Library
  maintenance Scan button is gone (the Library header owns the only Scan
  action) and the maintenance card has the same density as the other Settings
  cards.
- Motion ([#31](https://github.com/eRgo35/notae/issues/31), follow-up to
  [#10](https://github.com/eRgo35/notae/issues/10)): changing between Welcome,
  Library, Search and Settings is a fade-through with a short shared-axis
  slide, the preview and the Library cross-fade, and the sidebar slides and
  fades when it is expanded or collapsed. The leaving view stays visible while
  it fades out and cannot be tapped. Disabled when Android animations are off.
- Image-only PDFs ([#33](https://github.com/eRgo35/notae/issues/33)): interim
  behaviour until on-device OCR is decided. They stay in the library and are
  searchable by title and metadata; the "No text yet" badge and the
  "Text unavailable" copy are gone, and Settings → Library maintenance shows
  **PDFs without extractable text** as a plain count.

### Fixed

- Scan progress ([#30](https://github.com/eRgo35/notae/issues/30)): the bar no
  longer shows a pre-filled stretch before real counts exist; it is an empty
  track with a moving segment until "Reading PDF text and thumbnails: N of M"
  has a total.

- Hardware keyboard ([#32](https://github.com/eRgo35/notae/issues/32)): text
  typed on a physical keyboard now honours the active keyboard layout, so the
  Polish letters (AltGr and Shift+AltGr) can be typed. Slint 1.18.1 ignored the
  layout and modifiers. The fix is upstream Slint pull request #13112, applied
  as a vendored copy of `i-slint-backend-android-activity` 1.18.1 under
  `vendor/` (see `vendor/README.md`, which also lists the removal condition).

### Removed

- The "Needs details" section, sidebar item, chip and count
  ([#27](https://github.com/eRgo35/notae/issues/27)).
- The "Text pending" section and the "No text yet" badge
  ([#33](https://github.com/eRgo35/notae/issues/33)).

### Documentation

- README presentation layer with refreshed emulator screenshots,
  `CONTRIBUTING.md`, `SECURITY.md`, issue and pull request templates
  ([#6](https://github.com/eRgo35/notae/issues/6)).
- Release notes for v0.2.1, an implementation state update and the Library,
  Settings and motion contracts in `docs/android-debugging.md`.

### Known limitations

- Motion on the tablet is unconfirmed: the emulator shows the transitions, but
  the Galaxy Tab S10 FE+ has not been checked, including whether its animator
  scale is non-zero (the app logs `notae: motion animator_duration_scale=...
  animations_enabled=...` at startup for this).
- The "enormous" maintenance card of #29 could not be reproduced on the
  emulator; the only excess height found (the 48 px Scan icon) is removed.
- On-device OCR ([#28](https://github.com/eRgo35/notae/issues/28)) is a design
  proposal only (`docs/adr/0001-on-device-ocr.md`); nothing runs OCR on Android.
- Polish input from a hardware keyboard ([#32](https://github.com/eRgo35/notae/issues/32))
  is verified on the emulator with the Polish layout only; Samsung Keyboard,
  Gboard and the keyboard cover on the Galaxy Tab S10 FE+ are not.
- TalkBack ([#17](https://github.com/eRgo35/notae/issues/17)) is verified
  through `uiautomator` and accessibility actions on the emulator, not with
  TalkBack on the tablet. There is no TalkBack action for a long press, so the
  long-press menu is not reachable that way; its two actions are available as
  the card's default action (open) and its Info button.

## [0.2.0] - 2026-10-17

Works through the twenty tablet-feedback issues (#1 to #20) and repairs the CI
pipeline (#21). Verified with host tests and an Android API 35 x86_64 tablet
emulator; **not yet accepted on the Galaxy Tab S10 FE+**. See
[`docs/release-notes/v0.2.0.md`](docs/release-notes/v0.2.0.md) for the full
text, including known limitations.

### Added

- Grid and list library layouts, switched from the header and remembered
  (#14).
- Full-width score preview with previous/next browsing (#15).
- Collapsible sidebar, remembered separately for portrait and landscape;
  portrait starts collapsed (#20).
- One themed, draggable, auto-hiding scrollbar on Library, preview, Search,
  Settings and Welcome (#19).
- Item actions: an Edit icon on every card and row, and a long-press menu with
  Open score, Score details and Edit details (#17).
- Short 120/220 ms transitions between views, sheets and options, disabled when
  Android animations are off (#10).
- A microphone action in Search when Android provides a speech recognizer (#5).
- A Ctrl K hint inside the search field when a hardware keyboard is attached
  (#4).
- A signed arm64 release workflow that builds the APK from version tags and
  attaches it, with a `.sha256`, to the GitHub Release; a weekly dependency
  advisory audit; Dependabot configuration (#21).
- README presentation layer with emulator screenshots (#6).

### Changed

- Opening a score from Recent launches the PDF directly (#16).
- Settings redesigned: library folder, Library maintenance with indexed count
  and last scan, a more informative About, no pending-text paragraph and no
  privacy card; the Scan icon is gone from the Settings header
  (#8, #9, #11, #12).
- A scan reports the phase it is really in (Scanning library, Indexing N PDFs,
  Reading PDF text and thumbnails N of M, Checking for a desktop sidecar) and
  completion only after the sidecar check; "Text pending" wording now says what
  to do next (#18).
- Higher-contrast launcher icon with rounded legacy masks (#7).
- Compact Welcome spacing (#8).

### Fixed

- The app no longer flashes an intermediate screen before All scores on startup
  (#1).
- Polish letters (ą ć ę ł ń ó ś ź ż) type into Search and are found by
  full-text search (#13).
- The search field is focused once after the transition settles, so the first
  tap should no longer show a stray cursor handle (#2).
- Scope chips no longer shift when pressed (#3).
- CI restored: host quality gates and the Android arm64 compile (#21).

### Removed

- The Scan button in Search (#5) and the "Press Ctrl K" sentence (#4).

### Known limitations

- TalkBack cannot operate the item actions and menus: Slint's Android backend
  publishes no accessibility tree (#17).
- The signed arm64 APK is verified (version, signature, SHA-256) but has not
  been launched on an arm64 device by the release process.
- Installing over a debug-key build requires uninstalling it first, which
  deletes the app's private data; see
  [`docs/android-release.md`](docs/android-release.md).

[Unreleased]: https://github.com/eRgo35/notae/compare/v0.21.0...HEAD
[0.21.0]: https://github.com/eRgo35/notae/compare/v0.20.0...v0.21.0
[0.20.0]: https://github.com/eRgo35/notae/compare/v0.19.0...v0.20.0
[0.19.0]: https://github.com/eRgo35/notae/compare/v0.18.0...v0.19.0
[0.18.0]: https://github.com/eRgo35/notae/compare/v0.17.0...v0.18.0
[0.17.0]: https://github.com/eRgo35/notae/compare/v0.16.0...v0.17.0
[0.16.0]: https://github.com/eRgo35/notae/compare/v0.15.0...v0.16.0
[0.15.0]: https://github.com/eRgo35/notae/compare/v0.14.0...v0.15.0
[0.14.0]: https://github.com/eRgo35/notae/compare/v0.13.1...v0.14.0
[0.13.1]: https://github.com/eRgo35/notae/compare/v0.13.0...v0.13.1
[0.13.0]: https://github.com/eRgo35/notae/compare/v0.12.0...v0.13.0
[0.12.0]: https://github.com/eRgo35/notae/compare/v0.11.0...v0.12.0
[0.11.0]: https://github.com/eRgo35/notae/compare/v0.10.0...v0.11.0
[0.10.0]: https://github.com/eRgo35/notae/compare/v0.9.2...v0.10.0
[0.9.2]: https://github.com/eRgo35/notae/compare/v0.9.1...v0.9.2
[0.9.1]: https://github.com/eRgo35/notae/compare/v0.9.0...v0.9.1
[0.9.0]: https://github.com/eRgo35/notae/compare/v0.8.0...v0.9.0
[0.8.0]: https://github.com/eRgo35/notae/compare/v0.7.1...v0.8.0
[0.7.1]: https://github.com/eRgo35/notae/compare/v0.7.0...v0.7.1
[0.7.0]: https://github.com/eRgo35/notae/compare/v0.6.1...v0.7.0
[0.6.1]: https://github.com/eRgo35/notae/compare/v0.6.0...v0.6.1
[0.6.0]: https://github.com/eRgo35/notae/compare/v0.5.0...v0.6.0
[0.5.0]: https://github.com/eRgo35/notae/releases/tag/v0.5.0
[0.4.0]: https://github.com/eRgo35/notae/releases/tag/v0.4.0
[0.3.0]: https://github.com/eRgo35/notae/releases/tag/v0.3.0
[0.2.2]: https://github.com/eRgo35/notae/releases/tag/v0.2.2
[0.2.1]: https://github.com/eRgo35/notae/releases/tag/v0.2.1
[0.2.0]: https://github.com/eRgo35/notae/releases/tag/v0.2.0
