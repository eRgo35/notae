# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.24.1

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
a notation size, and One UI motion in the web app; 0.23.1 stops
building the schola's library links and a library key into the apps; 0.24.0
shows section and type names in the app's language and makes sets
consistent across layouts, and 0.24.1 fixes what a UI review of both apps
found. See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.24.1

Fixes after 0.24.0

10 of 10 done ([milestone](https://github.com/eRgo35/notae/milestone/31)).

- [x] [#234](https://github.com/eRgo35/notae/issues/234) Sets: the 'Just opened' badge is cut short on narrow grid cards
- [x] [#235](https://github.com/eRgo35/notae/issues/235) Set list: the favorite star is missing in the draggable list
- [x] [#236](https://github.com/eRgo35/notae/issues/236) Set cards on a phone: a gap between a one-line name and its date
- [x] [#237](https://github.com/eRgo35/notae/issues/237) Small UI slips on Android: disabled buttons, dialog titles, the reconnect screen
- [x] [#238](https://github.com/eRgo35/notae/issues/238) Wording: raw errors in English, plurals and mixed genders
- [x] [#239](https://github.com/eRgo35/notae/issues/239) Web: slips in an open set, dialogs and Settings
- [x] [#240](https://github.com/eRgo35/notae/issues/240) Web: in a set on a phone the viewer's bar loses the title and cuts off its last button
- [x] [#241](https://github.com/eRgo35/notae/issues/241) Edit details: only Cancel, no ✕
- [x] [#242](https://github.com/eRgo35/notae/issues/242) Web: one ⋮ in an open set, with the sorting in it
- [x] [#243](https://github.com/eRgo35/notae/issues/243) Phone: an open set's list on a white card

## Next: 0.25.0

Web test stability

0 of 4 done ([milestone](https://github.com/eRgo35/notae/milestone/30)).

- [ ] [#193](https://github.com/eRgo35/notae/issues/193) test(web): WebKit viewer.spec 'closing the score leaves the library where it was' is still flaky
- [ ] [#196](https://github.com/eRgo35/notae/issues/196) test(web): Firefox viewer.spec 'keys and taps on the outer thirds turn the pages' is flaky
- [ ] [#197](https://github.com/eRgo35/notae/issues/197) test(web): perf.spec 'nolongtaskover200msonfilterdetailssettings' is flaky
- [ ] [#198](https://github.com/eRgo35/notae/issues/198) test(web): go back to no Playwright retries once the flaky tests are fixed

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
