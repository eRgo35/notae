# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.16.0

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
phone layouts and dialogs. See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.16.0

Viewer notation switch (chant/modern); phone grid and dialog fixes

12 of 12 done ([milestone](https://github.com/eRgo35/notae/milestone/20)).

- [x] [#97](https://github.com/eRgo35/notae/issues/97) Library grid on a phone: three narrow columns with cut titles while the link banner shows
- [x] [#98](https://github.com/eRgo35/notae/issues/98) Dialogs over every screen sit under the navigation bar on a phone (link download progress)
- [x] [#99](https://github.com/eRgo35/notae/issues/99) Viewer: switch between chant notation and modern notation
- [x] [#100](https://github.com/eRgo35/notae/issues/100) Dialogs on a phone with 3-button navigation: the navigation bar stays light under the dim scrim
- [x] [#101](https://github.com/eRgo35/notae/issues/101) Dark theme: dialog card barely stands out from the dimmed screen
- [x] [#102](https://github.com/eRgo35/notae/issues/102) Polish: a lone "w" at the end of a line in the ZIP replace dialog
- [x] [#103](https://github.com/eRgo35/notae/issues/103) Import sheet on a phone in landscape: the link field hides behind the keyboard
- [x] [#104](https://github.com/eRgo35/notae/issues/104) Sets grid on a phone in landscape: four columns cut set names
- [x] [#105](https://github.com/eRgo35/notae/issues/105) Sets grid on a phone: the New set button covers the second row's title
- [x] [#106](https://github.com/eRgo35/notae/issues/106) Opening a non-ZIP file named .zip from outside the app says the sets file is damaged
- [x] [#107](https://github.com/eRgo35/notae/issues/107) Flaky test: restartingwithasavedrootscans hangs 30 s about 1 run in 15
- [x] [#108](https://github.com/eRgo35/notae/issues/108) Viewer View menu: too tall since the Notation group — covers the toolbar, hides how it scrolls, and doesn't show the current notation

## Later

Planned, with no version yet.

0 of 11 done ([milestone](https://github.com/eRgo35/notae/milestone/18)).

- [ ] [#28](https://github.com/eRgo35/notae/issues/28) On-device OCR for image-only PDFs (manual, local)
- [ ] [#52](https://github.com/eRgo35/notae/issues/52) Later: convert scanned schola scores into native music notation with comments
- [ ] [#60](https://github.com/eRgo35/notae/issues/60) Run OCR in the background on PDFs with no text
- [ ] [#78](https://github.com/eRgo35/notae/issues/78) Library link: QR code and passphrase
- [ ] [#80](https://github.com/eRgo35/notae/issues/80) Web version for other devices
- [ ] [#82](https://github.com/eRgo35/notae/issues/82) Library link: a check can hit the server's rate limit right after another
- [ ] [#83](https://github.com/eRgo35/notae/issues/83) Tests: cover the link update flow in NotaeViewModel
- [ ] [#93](https://github.com/eRgo35/notae/issues/93) Library: measure recomposition while scrolling and in the viewer before optimising
- [ ] [#94](https://github.com/eRgo35/notae/issues/94) Library grid at 640×360: the card's bottom 4 dp is clipped; thumbnails 24 dp shorter
- [ ] [#95](https://github.com/eRgo35/notae/issues/95) Check the 0.15.0 form changes on a device: keyboard keys, press feedback, sheets under the bars
- [ ] [#96](https://github.com/eRgo35/notae/issues/96) Search: non-ASCII letters from LilyPond PDFs come out wrong ("Cr¸ger" for "Crüger")

<!-- roadmap:end -->

## Not planned

- Cloud sync, accounts, or network access beyond downloading the library from its link (ADR 0005).
- Desktop or iOS apps.
