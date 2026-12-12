# Glossary

The domain terms Notae's code, docs and issues use. Use these words; avoid the synonyms listed.

- **Library**: the one folder of PDFs the user picks (a Storage Access Framework grant on Android), or the PDFs of a ZIP the user imported, unpacked into Notae's private storage (a **ZIP library**, from 0.9.0). On the web app the library lives in the browser's storage. Notae never modifies the PDFs in a folder; importing another ZIP replaces a ZIP library's PDFs. _Avoid:_ collection, catalogue (for the folder).
- **Score / piece**: one PDF in the library and its one record in the index. The UI says "score"; the favorites and sets code says "piece". _Avoid:_ note, song, file (except for the PDF itself).
- **Number** and **title**: parsed from a file named `<number> - <title>.pdf`. Other names work and have no number.
- **Details**: the editable metadata of a score (number, title, composer, tags). Edits live in the index and never rename the PDF.
- **File identity**: the SHA-256 content hash that keeps a renamed or moved PDF one record.
- **Scan**: walking the library to build or refresh the index. Starts when a folder is picked and when the app starts with a library open, or when the user taps Rescan; never in the background. _Avoid:_ sync.
- **Index**: the SQLite database (with FTS5 search) built from a library. On Android it is private to the app.
- **Sidecar**: the `.notae/` folder the `notae build` command of the PC tool writes into the library (`library.json`, `thumbnails/`). Notae reads it from 0.8.0 and never writes it. The 0.3.0 sidecar (`index.sqlite`, `manifest.json`) is ignored.
- **Modern notation split**: the optional `modern_from_page` of a score in the sidecar (from the `Zapis współczesny od strony` column of `Indeks.csv`). A PDF with `2 ≤ modern_from_page ≤ page count` has chant on the pages before it and modern notation from it on; the viewer's Notation setting (Chant / Modern / All pages, remembered) shows one part or the whole PDF. Page sets (`chant_pages`, `modern_pages`), when given, are used instead.
- **Text layer**: text embedded in a PDF, read on-device on Android 15 and later.
- **Lyrics**: the searchable page text of a score, from its text layer or from OCR. The code calls it page text (`SearchScope::Text`). _Avoid:_ content.
- **Scope**: which fields a search looks at: All, Titles, Composers, Lyrics or Tags (`SearchScope`).
- **Favorite**: a starred score, listed newest first in Favorites.
- **Set**: a named, ordered list of references to scores, for example one per Mass, with an optional date and set description. A score can be in several sets, and more than once in the same set. _Avoid:_ playlist, setlist.
- **Set description**: the free text about a whole set (occasion, time, cantor). _Avoid:_ set notes.
- **Text note**: a free-text row placed between scores in a set.
- **Score note**: the user's own note on a score, shown wherever the score opens. Private: never shared with others.
- **Set note**: a note on one occurrence of a score in a set, shown after the score note when the score is opened from that set. A score that appears twice in a set has two set notes.
- **Drawing**: the user's marks (pen, highlighter, text) on the pages of one occurrence of a score in a set, kept apart from the PDF and drawn over it. _Avoid:_ annotation (for the PDF format's own annotations), edit.
- **Viewer**: Notae's own screen for reading a score's pages. The alternative, chosen in Settings, is the system's default app. _Avoid:_ preview (the thumbnail and details layout).
- **Recent**: the scores opened most recently.
- **Web app**: Notae in a browser, installable as a PWA at `app.notae.c2yz.com`. The same Rust core as Android runs in a Worker; data stays in that browser. _Avoid:_ website, online version.
- **Driver**: how the core's work gets run: `Threads` (own worker threads, Android) or `Pump` (the host calls `pump()`, each queued command runs to completion; the web app).
