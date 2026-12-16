# 0003. In-app PDF viewer, notes and drawing overlays

- **Status:** Accepted (2026-11-09; maintainer decision after tablet testing of 0.6.1)
- **Issues:** #46 (viewer), #47 (notes), #48 (drawings), #51 (sharing a set); parent #45
- **Supersedes:** "Not planned: viewing or annotating PDFs inside Notae" in `ROADMAP.md`, and the README statements that Notae hands every PDF to another viewer and has "no in-app PDF viewing or annotation, by design". The README changes when #46 ships.

## Context

Until 0.6.1, Notae opened every score in another app (`ACTION_VIEW`, usually Samsung Notes). On the tablet, leaving Notae for each score breaks the flow through a set. Notes and markings can't belong to a set either, because the other app knows nothing about sets.

## Decision

1. **Notae has its own viewer** (#46), rendered with `PdfRenderer`. It is the default on new installs and after updating from 0.6.x, with a one-time hint after the update. Settings keeps the old behaviour as an option: open scores in the system's default app.
2. **The library stays read-only.** Score notes, set notes and drawings never change a PDF. They live in Notae's private storage, keyed by the score's content key (SHA-256), and are drawn over the page.
3. **Notes at two levels** (#47): a **score note**, shown wherever the score opens, and a **set note** on one occurrence of the score in a set, shown after the score note when opened from that set. The set-wide field is renamed **set description**; Text notes are unchanged.
4. **Drawings belong to one occurrence of a score in a set** (#48), like set notes. A score-wide drawing layer is not part of this decision. _Amended in 0.23.0, see below._
5. **Sharing a set** (#51) can include its set notes and, once #48 lands, its drawings. Score notes are never shared, but they are in the user's own Export sets backup.

## Options considered

- **Keep handing PDFs to another app** (0.6.1): no viewer to maintain, but no notes or drawings per set, and the user leaves Notae for every score. Kept as the Settings option.
- **Write annotations into a copy of the PDF**: other viewers could show them, but copies would double the library, drift from the original and break file identity. Rejected.
- **Overlays in Notae's storage**: the PDF and its identity stay untouched, and overlays can be per set and shared. Chosen.

## Consequences

- Notae now has to keep up a viewer: paging, zoom and a screen that stays on, on phones and tablets.
- The sets file and the export format get new fields (set notes on set items, score notes, drawings), with a schema version bump and migration.
- If a score's PDF changes (new content key), its notes and drawings are kept, but the drawings may no longer line up and the user is warned.
- No network access is added: sharing uses Android's share sheet.

## Amendment (2026-12-15, 0.23.0): marks belong to the score

Issue #161; spec `docs/superpowers/specs/2026-12-15-tablet-and-web-redesign-design.md` (approved answer 2).

- **Marks are saved on the score** and show in every PDF view of it: the library viewer and every set holding it. They are stored by content key in `score-overlays/<content key>.json`, with the library path so a rescan re-links them to a replaced PDF (the old content key stays in the marks, so the "PDF changed" warning still shows).
- **Set-only is the exception.** Opened from a set, the drawing toolbar has **In this set only**: on, the set item gets its own copy of the score's marks and later strokes go there (`overlays/<set id>/<item id>.json`, the file decision 4 introduced); off, after the app confirms, the item's own marks are deleted and the score's show again. An item's own marks win over the score's for that item. The item file is the set-only state: it stays while empty (switched on with no marks, or every mark erased) and syncs like any item drawing; an item file that cannot be read keeps the item set-only, so a save never lands on the score.
- **Old drawings stay set-only.** Everything drawn before 0.23.0 was drawn in a set, so those files keep working unchanged as items' own marks; nothing is migrated.
- **Sync** carries the score's marks as drawing records keyed `score:<content key>`, not a new kind, so a 0.22.0 device ignores them (its drawing keys are `<set id>/<item id>`) instead of failing.
- **Export** is schema 4 with `score_overlays` when there are score marks, else schema 3 as before, so 0.22.0 can import it; schema 1–3 files still import. When both have a score's marks, the newer wins.
- **Re-link** after a rescan moves a score's marks to the new content key; if that key already has marks, the two merge page by page with the later time, and the old key gets a sync tombstone.
- **Sharing a set** carries, for each piece, the marks it shows there (its own, else the score's); the receiver keeps them as that set's own marks. The shared file format is unchanged (version 3).
