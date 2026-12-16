# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.22.0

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
app. See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.22.0

Phone UI redesign after the maintainer's video review (One UI)

26 of 31 done ([milestone](https://github.com/eRgo35/notae/milestone/23)).

- [x] [#140](https://github.com/eRgo35/notae/issues/140) Library: filter by section and other common filters, not only by composer
- [x] [#141](https://github.com/eRgo35/notae/issues/141) Collapsing title: the large title should move into the toolbar, not crossfade
- [x] [#142](https://github.com/eRgo35/notae/issues/142) Long press opens an item's actions everywhere
- [x] [#143](https://github.com/eRgo35/notae/issues/143) Bottom sheets: always slide in, and drag up and down by the handle
- [x] [#144](https://github.com/eRgo35/notae/issues/144) Sets: the New set button and the card margins do not line up
- [x] [#145](https://github.com/eRgo35/notae/issues/145) Sets: sort and search within the sets
- [x] [#147](https://github.com/eRgo35/notae/issues/147) Library layout setting: compact (list), normal, relaxed
- [x] [#148](https://github.com/eRgo35/notae/issues/148) Library menu: drop Scan library and make the list/grid switch easy to reach
- [x] [#149](https://github.com/eRgo35/notae/issues/149) Scrollbars: inset correctly and do not jump
- [x] [#150](https://github.com/eRgo35/notae/issues/150) Settings: redesign the screen with a logical structure
- [x] [#151](https://github.com/eRgo35/notae/issues/151) Settings: the library source is one choice of folder, link or ZIP
- [x] [#152](https://github.com/eRgo35/notae/issues/152) Settings: Open scores in as a three-way switch, with the viewer defaults
- [x] [#153](https://github.com/eRgo35/notae/issues/153) Set view: a nicer background behind the covers
- [x] [#154](https://github.com/eRgo35/notae/issues/154) Set: reorder by long press and drag; sort in the menu
- [x] [#155](https://github.com/eRgo35/notae/issues/155) Score details: rethink or remove the screen
- [x] [#156](https://github.com/eRgo35/notae/issues/156) Welcome screen: choose the library source and join sync
- [x] [#159](https://github.com/eRgo35/notae/issues/159) Tablet: bring the phone redesign to the large screen
- [x] [#160](https://github.com/eRgo35/notae/issues/160) Tablet landscape: library and details panes have wrong proportions
- [x] [#161](https://github.com/eRgo35/notae/issues/161) Viewer: research drawing and notes on scores with a finger or pen
- [x] [#162](https://github.com/eRgo35/notae/issues/162) Tablet: Settings as list and detail
- [x] [#163](https://github.com/eRgo35/notae/issues/163) Tablet: preview a score in a pane without opening it
- [x] [#164](https://github.com/eRgo35/notae/issues/164) First-run tour: short intro screens
- [x] [#165](https://github.com/eRgo35/notae/issues/165) Tablet: side menu that folds into a rail
- [x] [#167](https://github.com/eRgo35/notae/issues/167) Web: library shows 0 scores right after a ZIP import (flaky e2e)
- [x] [#168](https://github.com/eRgo35/notae/issues/168) Web: tapping the right third doesn't turn the page at 375 px (viewer.spec.ts:167)
- [x] [#169](https://github.com/eRgo35/notae/issues/169) test(android): RecreationTest phone process-death test times out under load
- [ ] [#139](https://github.com/eRgo35/notae/issues/139) Phone UI redesign after the maintainer's video review
- [ ] [#146](https://github.com/eRgo35/notae/issues/146) Recent: keep fewer scores (20 instead of 30)?
- [ ] [#157](https://github.com/eRgo35/notae/issues/157) Web: adopt the v0.22.0 phone redesign
- [ ] [#158](https://github.com/eRgo35/notae/issues/158) Tablet UI redesign after the maintainer's video review
- [ ] [#166](https://github.com/eRgo35/notae/issues/166) Web: smooth transitions, no stutter

## Next: 0.22.1

2 of 6 done ([milestone](https://github.com/eRgo35/notae/milestone/25)).

- [x] [#170](https://github.com/eRgo35/notae/issues/170) test(core): fastscan adroppedentrytakesitsnotationandcomesbackwithit is flaky on GitHub runners
- [x] [#171](https://github.com/eRgo35/notae/issues/171) test(web): WebKit viewer.spec 'a new look keeps the score open and its pages drawn' is flaky on GitHub runners
- [ ] [#172](https://github.com/eRgo35/notae/issues/172) web: an unreadable prepared-library manifest is treated as no library
- [ ] [#173](https://github.com/eRgo35/notae/issues/173) test(web): WebKit browse.spec 'the wide library … / searches, a tap shows the pane, Escape closes it' is flaky on slow runners
- [ ] [#174](https://github.com/eRgo35/notae/issues/174) test(web): the tour test reloads before the core has stored the finished tour
- [ ] [#175](https://github.com/eRgo35/notae/issues/175) test(web): WebKit sync.spec ascannedcodejoinsonceconfirmed is flaky

## Later

Planned, with no version yet.

0 of 2 done ([milestone](https://github.com/eRgo35/notae/milestone/18)).

- [ ] [#78](https://github.com/eRgo35/notae/issues/78) Library link: QR code and passphrase
- [ ] [#124](https://github.com/eRgo35/notae/issues/124) Web version: the three looks and a non-blocking first scan

<!-- roadmap:end -->

## Not planned

- Accounts, or a Notae-run server: sync (ADR 0008) goes only to a server the user types.
- Desktop or iOS apps.
