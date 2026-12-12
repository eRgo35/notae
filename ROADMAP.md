# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.17.0

0.5.0 replaced the Rust UI with a Jetpack Compose app over a UniFFI Rust core
(application id `com.c2yz.notae`, Android only). 0.6.0 added phone layouts,
0.6.1 added motion, and 0.7.0 slides between screens, shows sets as a stack of
score previews, adds score notes and set notes, and shares a set. 0.7.1 adds the
privacy policy and the open-source licenses and prepares Notae for Google Play.
0.8.0 adds Notae's own PDF viewer and drawings on the scores of a set
([ADR 0003](docs/adr/0003-in-app-viewer-and-overlays.md)) and near-instant
scans with the PC sidecar ([ADR 0004](docs/adr/0004-pc-sidecar-and-automatic-scans.md)).
0.9.0 adds the viewer's layouts and scales, zoom anywhere, the notes panel on
a tablet, and the library from a ZIP file or a link; 0.9.1 fixes small
things in that viewer. 0.9.2 follows the schola's new folder layout and
fixes bugs found in a review, and 0.10.0 fixes the rest of them and moves to
compileSdk 37 and UniFFI 0.33. 0.11.0 plays a set from piece to piece, keeps
the tablet's navigation in one place and fixes the search order; 0.12.0
turns pages on the tap, keeps Search under a chosen result, and fixes large
text and failure messages. 0.13.0 downloads the library from a link and
keeps it up to date (ADR 0005); 0.13.1 shows the download's progress, and
0.14.0 downloads only the scores that changed. 0.15.0 swipes from piece to
piece in a set and fixes what a design and accessibility review found;
0.16.0 switches a chant score between chant and modern notation and fixes
phone layouts and dialogs. 0.17.0 opens `.ntz` packages with sections, page
sets and scores drawn line by line, and replaces the PC sidecar with the
`notae` tool ([ADR 0007](docs/adr/0007-notae-package.md)). See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.17.0

Android: link and search fixes, scrollbar numbers and sections, notation page sets, app key

23 of 25 done ([milestone](https://github.com/eRgo35/notae/milestone/21)).

- [x] [#28](https://github.com/eRgo35/notae/issues/28) On-device OCR for image-only PDFs (manual, local)
- [x] [#52](https://github.com/eRgo35/notae/issues/52) Later: convert scanned schola scores into native music notation with comments
- [x] [#60](https://github.com/eRgo35/notae/issues/60) Run OCR in the background on PDFs with no text
- [x] [#80](https://github.com/eRgo35/notae/issues/80) Web version for other devices
- [x] [#82](https://github.com/eRgo35/notae/issues/82) Library link: a check can hit the server's rate limit right after another
- [x] [#83](https://github.com/eRgo35/notae/issues/83) Tests: cover the link update flow in NotaeViewModel
- [x] [#94](https://github.com/eRgo35/notae/issues/94) Library grid at 640×360: the card's bottom 4 dp is clipped; thumbnails 24 dp shorter
- [x] [#96](https://github.com/eRgo35/notae/issues/96) Search: non-ASCII letters from LilyPond PDFs come out wrong ("Cr¸ger" for "Crüger")
- [x] [#111](https://github.com/eRgo35/notae/issues/111) Scrollbar: show the top row's score number, rounded to a step, while dragging
- [x] [#112](https://github.com/eRgo35/notae/issues/112) Library: per-library sections (100s, 200s…) and scrollbar settings from the sidecar
- [x] [#113](https://github.com/eRgo35/notae/issues/113) Library link: send the app key (X-Notae-Key) with every request
- [x] [#114](https://github.com/eRgo35/notae/issues/114) Viewer: per-notation page sets (chant / modern) with arbitrary ranges from Indeks.csv
- [x] [#115](https://github.com/eRgo35/notae/issues/115) Viewer: native notation view for LilyPond and Gregorian chant (GABC), besides the PDF
- [x] [#116](https://github.com/eRgo35/notae/issues/116) Notae notes package (.ntz): a defined ZIP standard and a notae CLI to build, pack, check and manage it
- [x] [#117](https://github.com/eRgo35/notae/issues/117) Library link: an update applied under the last scan's banner is never rescanned
- [x] [#120](https://github.com/eRgo35/notae/issues/120) Add-to-set picker: the Note chip is invisible in light mode, the header jumps, and the note field does not capitalise
- [x] [#121](https://github.com/eRgo35/notae/issues/121) Bottom sheets: the drag handle is almost invisible in dark mode
- [x] [#122](https://github.com/eRgo35/notae/issues/122) Chips: a selected chip shows no press feedback
- [x] [#123](https://github.com/eRgo35/notae/issues/123) Search on a phone: the placeholder is cut off when a hardware keyboard is connected
- [x] [#125](https://github.com/eRgo35/notae/issues/125) Scan: renumbering scores fails when a new number is still held by another score
- [x] [#126](https://github.com/eRgo35/notae/issues/126) Scan: never ends when a score with a hand-set number is replaced and its old PDF is kept elsewhere
- [x] [#127](https://github.com/eRgo35/notae/issues/127) Scan: a changed score of the same size is missed after an update from a packed library
- [x] [#128](https://github.com/eRgo35/notae/issues/128) Details: lines cut off in the info card on a tablet when the buttons take two rows
- [ ] [#93](https://github.com/eRgo35/notae/issues/93) Library: measure recomposition while scrolling and in the viewer before optimising
- [ ] [#95](https://github.com/eRgo35/notae/issues/95) Check the 0.15.0 form changes on a device: keyboard keys, press feedback, sheets under the bars

## Later

Planned, with no version yet.

0 of 2 done ([milestone](https://github.com/eRgo35/notae/milestone/18)).

- [ ] [#78](https://github.com/eRgo35/notae/issues/78) Library link: QR code and passphrase
- [ ] [#124](https://github.com/eRgo35/notae/issues/124) Web version: sets, favourites, notes, drawings and the three looks

<!-- roadmap:end -->

## Not planned

- Cloud sync, accounts, or network access beyond downloading the library from its link (ADR 0005).
- Desktop or iOS apps.
