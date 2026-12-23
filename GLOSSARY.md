# Glossary

The domain terms Notae's code, docs and issues use. Use these words; avoid the synonyms listed.

- **Library**: the one folder of PDFs the user picks (a Storage Access Framework grant on Android), or the PDFs of a ZIP the user imported, unpacked into Notae's private storage (a **ZIP library**, from 0.9.0). On the web app the library lives in the browser's storage. Notae never modifies the PDFs in a folder; importing another ZIP replaces a ZIP library's PDFs. _Avoid:_ collection, catalogue (for the folder).
- **Score / piece**: one PDF in the library and its one record in the index. The UI says "score"; the favorites and sets code says "piece". _Avoid:_ note, song, file (except for the PDF itself).
- **Number** and **title**: parsed from a file named `<number> - <title>.pdf`. Other names work and have no number.
- **Details**: the editable metadata of a score (number, title, composer, tags). Edits live in the index and never rename the PDF.
- **File identity**: the SHA-256 content hash that keeps a renamed or moved PDF one record.
- **Sync**: the optional, end-to-end encrypted copy of favorites, sets, notes, drawings, recent scores and some settings between a person's devices, through a server they type. A **chain** is the set of devices that share one **sync code** (24 words, or a QR code of it); the code gives the chain id, the token and the keys. A **record** is one encrypted item (a favorite, a set, a note) on the server; a **tombstone** is a record that says the item was deleted. _Avoid:_ account, backup, cloud.
- **Scan**: walking the library to build or refresh the index. Starts when a folder is picked and when the app starts with a library open, or when the user taps Rescan; never in the background. _Avoid:_ sync.
- **Index**: the SQLite database (with FTS5 search) built from a library. On Android it is private to the app.
- **Package**: a library in one file named `.ntz`: a ZIP of the PDFs and the sidecar, written by `notae pack`. A plain `.zip` with the same content works the same. See `docs/package-format.md`. _Avoid:_ archive, bundle.
- **Sidecar**: the `.notae/` folder that the PC tool's `notae build` writes into the library (`library.json`, `thumbnails/`, `notation/`). Notae reads it from 0.8.0 and never writes it. The 0.3.0 sidecar (`index.sqlite`, `manifest.json`) is ignored.
- **Section**: a named run of score numbers, such as "Boże Narodzenie" for 300 to 399, from the library's `notae.json`. The library shows it as a heading above its scores, with the scores outside every section last under "Other", and in the scrollbar's bubble. In the code, `LibrarySection` is something else: a place in the sidebar, such as All scores or Recent.
- **Version** (in Polish, "Wersja"): a named set of a score's PDF pages, such as `Chorał: 1-2` or `Skan: 3-4` (`versions`, from the `Wersje` column of `Indeks.csv`). The viewer's Version choice lists a score's versions and **All pages**; the name last chosen applies to every score, and a score without it shows its first version.
- **Page set**: the older way to give two versions, chant and modern, such as `1-2,5` (`chant_pages` and `modern_pages`, from the `Strony chorałowe` and `Strony współczesne` columns). A score has both sets or neither, and they may overlap. The apps show them as the versions Chant and Modern.
- **Modern notation split**: the older way to say the same for a PDF with chant first and modern notation after it: `modern_from_page`, the page where the modern notation starts (from the `Zapis współczesny od strony` column), from 2 to the last page. Page sets win over it.
- **Line by line** (in Polish, "Widok nut"): the viewer's view of a score's **native notation** as one scrolling column of lines as wide as the screen, in the app's colours. Native notation is a PDF with one line of music per page, drawn on the PC from the score's source (LilyPond, MusicXML or Gregorio) by `notae build --notation` at six line widths; the viewer shows the one that fits the window and the zoom. The setting **Native notation** (in Polish, "Nuty natywnie") opens scores in it. Hand drawings are not shown in it: a score with them opens as its PDF. In a set, on Android, the pieces follow one another in the same column, and one without native notation shows its pages there. _Avoid:_ Notes view (notes are text).
- **Text layer**: text embedded in a PDF, read on-device on Android 15 and later.
- **Lyrics**: the searchable page text of a score, from its text layer or from OCR. The code calls it page text (`SearchScope::Text`). _Avoid:_ content.
- **Scope**: which fields a search looks at: All, Titles, Composers, Lyrics or Tags (`SearchScope`).
- **Favorite**: a starred score, listed newest first in Favorites.
- **Set**: a named, ordered list of references to scores, for example one per Mass, with an optional date and set description. A score can be in several sets, and more than once in the same set. _Avoid:_ playlist, setlist.
- **Set description**: the free text about a whole set (occasion, time, cantor). _Avoid:_ set notes.
- **Text note**: a free-text row placed between scores in a set.
- **Score note**: the user's own note on a score, shown wherever the score opens. Private: never shared with others.
- **Bar note** (in Polish, "Notatka"): the user's own text on one bar of a score in **Line by line**, kept by the bar's number, so it stays on its bar at every width and on every device. Shown as a numbered marker above the bar and in the score's list of notes. Private: never shared with others. _Avoid:_ comment, annotation.
- **Set note**: a note on one occurrence of a score in a set, shown after the score note when the score is opened from that set. A score that appears twice in a set has two set notes.
- **Drawing**: the user's marks (pen, highlighter, text) on the pages of a score, kept apart from the PDF and drawn over it. They belong to the score and show wherever it opens, in the library or in any set; a set item with **In this set only** has its own marks instead, which show only there (every drawing made before 0.23.0 is of this kind). _Avoid:_ annotation (for the PDF format's own annotations), edit.
- **Viewer**: Notae's own screen for reading a score's pages. The alternative, chosen in Settings, is the system's default app. _Avoid:_ preview (the thumbnail and details layout).
- **Recent**: the scores opened most recently.
- **Web app**: Notae in a browser, installable as a PWA at `app.notae.c2yz.com`. The same Rust core as Android runs in a Worker; data stays in that browser. _Avoid:_ website, online version.
- **Driver**: how the core's work gets run: `Threads` (own worker threads, Android) or `Pump` (the host calls `pump()`, each queued command runs to completion; the web app).
