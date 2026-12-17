# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.23.0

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
`notae` tool ([ADR 0007](docs/adr/0007-notae-package.md)). 0.18.0 adds
end-to-end encrypted sync to the Android app
([ADR 0008](docs/adr/0008-end-to-end-encrypted-sync.md)), versions of a
score and native notation that fits the screen. 0.19.0 can show
line-by-line music black on white. 0.20.0 is half the size and opens
the schola's library link from a QR code. 0.21.0 releases the Android app
and the web app together, with the web app on par with Android. 0.22.0
redesigns the app on phones and tablets and brings that design to the web
app, and 0.22.1 polishes it. 0.23.0 adds notes on bars in Line by line,
a notation size, and One UI motion in the web app. See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.22.1

22 of 22 done ([milestone](https://github.com/eRgo35/notae/milestone/25)).

- [x] [#146](https://github.com/eRgo35/notae/issues/146) Recent: keep fewer scores (20 instead of 30)?
- [x] [#170](https://github.com/eRgo35/notae/issues/170) test(core): fastscan adroppedentrytakesitsnotationandcomesbackwithit is flaky on GitHub runners
- [x] [#171](https://github.com/eRgo35/notae/issues/171) test(web): WebKit viewer.spec 'a new look keeps the score open and its pages drawn' is flaky on GitHub runners
- [x] [#172](https://github.com/eRgo35/notae/issues/172) web: an unreadable prepared-library manifest is treated as no library
- [x] [#174](https://github.com/eRgo35/notae/issues/174) test(web): the tour test reloads before the core has stored the finished tour
- [x] [#175](https://github.com/eRgo35/notae/issues/175) test(web): WebKit sync.spec ascannedcodejoinsonceconfirmed is flaky
- [x] [#176](https://github.com/eRgo35/notae/issues/176) Verification: motion filmstrips, web phone and tablet profiles, medium-width window
- [x] [#177](https://github.com/eRgo35/notae/issues/177) Web: a first visit on a slow phone shows only "Loading library…" for seconds
- [x] [#178](https://github.com/eRgo35/notae/issues/178) Web: the welcome screen's source rows don't react to the mouse
- [x] [#179](https://github.com/eRgo35/notae/issues/179) Android: opening details on a tablet leaves a blank gap before the pane slides in
- [x] [#180](https://github.com/eRgo35/notae/issues/180) Android: Back from a set flashes the empty "no sets yet" state
- [x] [#181](https://github.com/eRgo35/notae/issues/181) Android: the rail and side panel vanish mid-transition, leaving the left edge blank
- [x] [#182](https://github.com/eRgo35/notae/issues/182) Motion: use One UI's basic curve instead of Material's emphasized
- [x] [#183](https://github.com/eRgo35/notae/issues/183) Web: the samples' composers are missing, while Android shows them
- [x] [#184](https://github.com/eRgo35/notae/issues/184) Web: a set in the side menu is indented 10 px off the labels above it
- [x] [#185](https://github.com/eRgo35/notae/issues/185) test(web): WebKit viewer.spec 'closing the score leaves the library where it was' is flaky
- [x] [#186](https://github.com/eRgo35/notae/issues/186) feat(android): Layout and Select in the ⋮ menu on every score tab
- [x] [#187](https://github.com/eRgo35/notae/issues/187) feat(web): Layout and Select in the ⋮ menu, as on Android
- [x] [#188](https://github.com/eRgo35/notae/issues/188) fix(sets): other rows make room while a piece is dragged
- [x] [#189](https://github.com/eRgo35/notae/issues/189) feat(tour): pictures and words that match the apps
- [x] [#190](https://github.com/eRgo35/notae/issues/190) feat(sets): a Relaxed look for the sets list
- [x] [#191](https://github.com/eRgo35/notae/issues/191) feat(site): a designed home page for notae.c2yz.com

## Later

Planned, with no version yet.

0 of 3 done ([milestone](https://github.com/eRgo35/notae/milestone/18)).

- [ ] [#78](https://github.com/eRgo35/notae/issues/78) Library link: QR code and passphrase
- [ ] [#124](https://github.com/eRgo35/notae/issues/124) Web version: the three looks and a non-blocking first scan
- [ ] [#173](https://github.com/eRgo35/notae/issues/173) test(web): WebKit browse.spec 'the wide library … / searches, a tap shows the pane, Escape closes it' is flaky on slow runners

<!-- roadmap:end -->

## Not planned

- Accounts, or a Notae-run server: sync (ADR 0008) goes only to a server the user types.
- Desktop or iOS apps.
