# Phone redesign after the maintainer's video review (v0.22.0)

Approved by the maintainer on 2026-12-15 ("Akceptuję"), from the mockups in the artifact "Notae phone redesign (One UI)" (boards 1–12). Issues: parent #139, sub-issues #140–#156. Research: Samsung's One UI design guide and the maintainer's recording (`~/Documents/signal-2026-12-15-17-08-18-999-review/`).

## Intent

The Android app should feel like a Samsung app on a phone: text that moves instead of fading, long press for actions, sheets that slide and drag, one consistent margin, and settings with a logical structure. The tablet layout follows in a later release; this one must not break it.

## Goals

1. **Library filters (#140).** A row of chips under the title on All scores and composer views: **section** (the library's number ranges, e.g. Pieśni), **composer** (the existing sheet), **sort** (by number, the default, or by title), and a **layout** button. The section and composer filters combine.
2. **Title motion (#141).** On the phone the large title moves and shrinks into the toolbar position as the list scrolls, as one element; no crossfade between two titles. Snap on release stays.
3. **Long press (#142).** Long press on a score tile or row enters selection mode: the top bar shows "N selected" and Select all, tiles show check circles, a bottom bar offers Favorite, Add to set, Share and Details (Details only with one selected). Back or deselecting everything leaves the mode. The ⋮ buttons on score tiles go away on the phone. On Sets, long press on a set opens its actions sheet.
4. **Sheets (#143).** Every bottom sheet slides in (never appears at once) and drags by its handle; fix the case where the score actions sheet shows without its animation.
5. **Sets (#144, #145).** The New set button is a round 56 dp button at the bottom end above the navigation bar; the grid uses the same 12 dp margins as the library. A sort chip: Recently edited (default), Name, Date.
6. **Recent (#146).** Recent keeps 20 scores (was 30).
7. **Layout setting (#147, #148).** Three layouts, chosen in Settings and from the layout button: **Compact** (a list with small covers), **Normal** (a grid showing the top half of each first page), **Relaxed** (a grid of whole pages, today's grid). The library ⋮ menu loses Scan library and the list/grid item; it keeps Settings.
8. **Scrollbars (#149).** The scrollbar sits inside the content margin, follows the scroll smoothly and fades out about a second after scrolling stops.
9. **Settings (#150–#152).** A main screen of short cards:
   - **Library**: a row with the source and status, opening the Library screen.
   - **Sync**: a row with its state and a switch, opening the Sync screen.
   - **Opening scores**: a three-way segmented switch, Notae / Line by line / Other app (Notae = open in Notae without native notation, Line by line = Notae with native notation, Other app = system app), then **White page** (switch) and **Default scale** (dropdown: Fit page, Fit width, Fit height, and the percentages the viewer offers).
   - **Library view**: Layout (segmented Compact / Normal / Relaxed).
   - **General**: Language (dropdown), Sets and favorites (Export and Import on one row), About Notae (a row opening an About screen with version, build, licence, repository, privacy policy and licences).
   - **Settings › Library**: one choice of source, Folder on this device / Link / ZIP file; only the chosen source shows its options (folder: Change; link: the address, Check now, Stop updating, status; ZIP: Import). Below, a **Library status** row opening the maintenance facts and Scan library.
   - **Settings › Sync**: on/off at the top, then Sync now, Your code, Add device (show the QR) and Delete on server as four icon actions, then the per-kind switches; the explanation moves behind an info button. When sync is off the screen offers Create and Join as today.
10. **A set (#153, #154).** On the phone a set shows as rows (cover, title, number) on the plain background, and press-and-drag reorders in place; there is no separate reorder mode on the phone. The set's ⋮ menu offers Sort (by number, by title) which reorders the set once, plus Edit set and Share.
11. **Score details (#155).** On the phone, Details opens a sheet over the library: cover, number and section, title, composer, tags, file and versions, Open score, Favorite, Add to set, Edit (the existing metadata editor), and the score note. The full-screen details stay on tablets.
12. **Welcome (#156).** The first screen asks "Where are your scores?" with three cards (Folder on this device, Link, ZIP file) and, under "Already use Notae?", **Join sync** (scan a code) and **Restore a backup** (.ntz, shown when available). Choosing Link opens a screen with the address, Keep up to date, a "Also sync with my other devices?" card (Join sync / Not now) and Download.

## Non-goals

- The tablet redesign (next release). Tablet layouts may pick up shared components but must keep working and keep their Roborazzi baselines unless a shared component changes on purpose.
- Search at the bottom of the screen: search stays in the toolbar (the bottom bar is taken by navigation).
- The web app: it keeps compiling and working with the core changes (a third layout is drawn as its grid; new actions are not sent), and adopts the redesign in a later release (follow-up issue).

## Constraints

- Core changes in Rust with tests; Kotlin through UniFFI; no new dependencies; no `unwrap`/`expect` in production code; strings in English and Polish (the web build reads the Android strings, so keys it uses must not be renamed or removed).
- Light and dark, Polish and English, large text (1.3) on the phone; Roborazzi baselines re-recorded only for screens changed on purpose.
- Motion uses the app's `NotaeMotion` tokens.

## Core (Rust) changes

- `RECENT_LIMIT` 30 → 20.
- `LibraryView` gains `Relaxed`; `Grid` is the Normal (cropped) grid. Existing users on `Grid` keep `Grid`.
- Section filter: a new action to choose a library section (by index into `library_layout.sections`, or none), stored in UI prefs, applied to All and composer views together with the composer.
- Score sort: a new action and pref, Number (default) or Title; Title ignores section grouping.
- Sets sort: a new action and pref, Edited (default), Name, Date.
- Sort a set's items once: a new action taking the set id and Number or Title.
- Adding several scores to a set at once, if the existing `AddToSet` cannot (decided in the plan from the code).

## Approaches considered

- **Settings sub-screens as core routes vs Kotlin-local state.** Routes are core-driven ("Kotlin never pushes one"), but sub-screens of Settings carry no core state. Chosen: Kotlin-local sub-screen state inside Settings with its own back handling; cheaper, and nothing else needs to know.
- **Long press: selection mode vs a context sheet.** The research shows Samsung's stock apps enter selection mode; the approved mockup shows it. Chosen: selection mode.
- **Details on phone: sheet vs screen.** Approved mockup: a sheet. The tablet keeps its screen.

## Left to the builder

Exact dp values within the 12 dp grid, motion durations from `NotaeMotion`, string wording beyond the mockups, how the title moves (offset and scale of one text node is expected).
