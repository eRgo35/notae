# Viewer: switch between chant notation and modern notation

## Intent

Since 5 December 2026 each Gregorian chant piece in the schola library (600–632) is one PDF: first the chant notation (Gregorio, from GABC), then the same piece in modern notation (LilyPond). The modern part always starts on a new page. In the viewer the user wants to switch between the two notations and see only the chosen one. The choice is remembered, like the View settings, and lives in the viewer's View menu.

## Goals

- Pieces that have two notations show a **Notation** choice in the View menu: **Chant** or **Modern**. The viewer then shows only that part's pages.
- The choice is stored like the layout, pages and scale settings (`ui_prefs`, across pieces and restarts) and applies to every two-notation piece.
- The page count ("Page X of Y") and turning pages, including turning into the next or previous piece of a set, cover only the shown part.

## Non-goals

- No per-piece memory. One global choice, as the user asked.
- No change to thumbnails, search, details or the PDF itself. Thumbnails keep showing page 1 (chant).
- No detection from the PDF's text or bookmarks. Approaches B and C were rejected (below).
- Opening in the system's PDF app is unchanged: it gets the whole file.

## Anti-goals

- A piece without a split, or with a bad split value, must look and behave exactly as today: no Notation group, all pages.
- Drawings on a set's piece must stay on the page they were drawn on, whichever part is shown.

## Constraints

- The split comes from the schola's catalogue, `Indeks.csv`. The schola side (a separate agent) fills it in. The app only reads it.
- `library.json` stays version 1. The new field is optional and additive, so 0.15.0 apps ignore it (`SidecarFile` has no `deny_unknown_fields`).
- Rust 1.98.1, no new dependencies, no `unwrap`/`expect` in production, no `unsafe`. The Kotlin app reaches the core through UniFFI.

## Approaches

- **A. A column in `Indeks.csv` → a field in `library.json` → index → viewer.** Chosen by the user. The data is explicit, the split is the schola's decision, and the sidecar tool stays generic.
- B. The sidecar finds the split by searching the PDF text for "zapis współczesny". Rejected: a generic tool would depend on a Polish footer string and would break silently when the subtitle changes.
- C. PDF bookmarks read by the sidecar. Rejected: it needs a new PDF dependency in Rust, Android's `PdfRenderer` cannot read bookmarks, and it is the most work.

## Design

**Catalogue → sidecar.** `Indeks.csv` gets an optional column **`Zapis współczesny od strony`**: the 1-based page where the modern notation starts (for example `3` for 604). An empty cell means one notation. `notae-sidecar` reads it into `CsvRow` (a value that is not a positive integer is an error, as `ID` is) and writes it as the optional `SidecarEntry.modern_from_page` (`u32`, 1-based, omitted when absent).

**Core.** The value is stored with the score's other sidecar (provenance) data in the index, through a new schema migration. It reaches the viewer as an optional field on the viewer's row (`modern_from_page`). A new pref `viewer_notation = chant | modern` (default `chant`) is added to `ui_prefs`, exposed in `LayoutPrefs`, and changed by an action alongside `SetViewerLook`.

**Viewer.** The split is valid when `2 ≤ modern_from_page ≤ pageCount`. Only then does the View menu show a **Notation** group (Chant / Modern, radio rows like the other groups) and the viewer shows a page range: Chant = pages 1…k−1, Modern = pages k…n (k = `modern_from_page`). This is a thin `PageSource` wrapper (offset + count) over the opened PDF, so `PageArea`, the rows, the page count and turning past the ends need no change. Drawings keep absolute PDF page indices: the wrapper maps a shown index to the PDF index for `PageDrawings`, clearing a page and adding text. Switching notation goes to the first page of the chosen part. A piece opened with a stored choice opens on that part.

**Strings.** PL and EN: group title "Zapis" / "Notation", rows "Chorałowy" / "Chant" and "Współczesny" / "Modern".

**Schola handover (not in this repo's code).** Add the column to `Indeks.csv` for 600–632 (values such as 2 for 600–602 and 3 for 603–606), rebuild the sidecar and publish the ZIP. Pass this to the schola agent with the column's name and meaning.

**Existing installs.** Skip the field when absent. Entries without it then keep their digest (`entry_digest`, `sidecar_applied`). Entries that gain it get a new digest, so the next scan re-applies them. Republishing the ZIP is enough.

**Calls made while writing (check these):** switching notation resets the zoom. A stored split is dropped when the PDF no longer matches its sidecar entry, as the other sidecar data is. A value of `1` passes the sidecar but the app ignores it.

## Left to the builder

- The migration's exact shape and where `modern_from_page` sits in the index tables.
- Names of the action, the enum and the UniFFI fields, following the code's existing patterns.
- How the View menu orders the new group (suggested: first, above Layout).
- The tests: CSV parsing, sidecar round trip, migration, the pref round trip, the page range wrapper (count, index mapping, invalid splits) and a Roborazzi shot of the menu with the group.
