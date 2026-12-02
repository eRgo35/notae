# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.15.0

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
piece in a set and fixes what a design and accessibility review found. See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.15.0

Viewer and composer fixes left from v0.14.0

12 of 13 done ([milestone](https://github.com/eRgo35/notae/milestone/19)).

- [x] [#65](https://github.com/eRgo35/notae/issues/65) Viewer: zoomed pages in Scroll may run out of bitmap memory on the tablet
- [x] [#66](https://github.com/eRgo35/notae/issues/66) Viewer: a swipe past a piece's last page does not open the set's next piece
- [x] [#67](https://github.com/eRgo35/notae/issues/67) Composer sheet: the scrim leaves the system inset strips uncovered on a phone on its side
- [x] [#84](https://github.com/eRgo35/notae/issues/84) Recent: a score whose PDF changed drops out of Recent
- [x] [#85](https://github.com/eRgo35/notae/issues/85) Overlays: the scrim of dialogs and sheets leaves the system bar and cutout strips undimmed
- [x] [#86](https://github.com/eRgo35/notae/issues/86) Viewer on a phone: the top bar squeezes the piece title to one letter
- [x] [#87](https://github.com/eRgo35/notae/issues/87) Library: the score ⋮ menu, grid titles and short windows on the tablet
- [x] [#88](https://github.com/eRgo35/notae/issues/88) Forms and sheets: keyboard options, placeholder contrast, press feedback, sheets under the bars
- [x] [#89](https://github.com/eRgo35/notae/issues/89) Details, Settings and Welcome: missing actions, developer wording, headings
- [x] [#90](https://github.com/eRgo35/notae/issues/90) Back at the root is always intercepted, so the predictive back-to-home animation never plays
- [x] [#91](https://github.com/eRgo35/notae/issues/91) Startup scan: no "Finished: No changes" banner after an automatic scan that changed nothing
- [x] [#92](https://github.com/eRgo35/notae/issues/92) Store writes fsync on the UI thread
- [ ] [#68](https://github.com/eRgo35/notae/issues/68) Composer filter: composers separated by commas stay one entry

## Later

Planned, with no version yet.

0 of 10 done ([milestone](https://github.com/eRgo35/notae/milestone/18)).

- [ ] [#28](https://github.com/eRgo35/notae/issues/28) On-device OCR for image-only PDFs (manual, local)
- [ ] [#52](https://github.com/eRgo35/notae/issues/52) Later: convert scanned schola scores into native music notation with comments
- [ ] [#60](https://github.com/eRgo35/notae/issues/60) Run OCR in the background on PDFs with no text
- [ ] [#78](https://github.com/eRgo35/notae/issues/78) Library link: QR code and passphrase
- [ ] [#80](https://github.com/eRgo35/notae/issues/80) Web version for other devices
- [ ] [#82](https://github.com/eRgo35/notae/issues/82) Library link: a check can hit the server's rate limit right after another
- [ ] [#83](https://github.com/eRgo35/notae/issues/83) Tests: cover the link update flow in NotaeViewModel

<!-- roadmap:end -->

## Not planned

- Cloud sync, accounts, or network access beyond downloading the library from its link (ADR 0005).
- Desktop or iOS apps.
