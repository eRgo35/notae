# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.23.1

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
building the schola's library links into the Android app. See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.23.0

Merged into v0.22.0 (one release, maintainer 2026-12-15)

1 of 25 done ([milestone](https://github.com/eRgo35/notae/milestone/24)).

- [x] [#217](https://github.com/eRgo35/notae/issues/217) Phone line-by-line view: music too large and − keeps the same narrow line
- [ ] [#192](https://github.com/eRgo35/notae/issues/192) test(web): WebKit layout.spec 'the library at 960 with the pane open lays out beside the pane' is flaky
- [ ] [#194](https://github.com/eRgo35/notae/issues/194) test(web): WebKit browse.spec 'back from a score opened near the top keeps the place' is flaky
- [ ] [#195](https://github.com/eRgo35/notae/issues/195) test(web): WebKit sets.spec 'the rows a dragged row passes glide out of its way' is flaky
- [ ] [#199](https://github.com/eRgo35/notae/issues/199) feat(viewer): a notation size setting for the line-by-line view
- [ ] [#200](https://github.com/eRgo35/notae/issues/200) fix(details): switching scores in the tablet details pane overlaps the old and new content
- [ ] [#201](https://github.com/eRgo35/notae/issues/201) fix(tablet): the rail jumps and the side menu breaks the screen when it opens and closes
- [ ] [#202](https://github.com/eRgo35/notae/issues/202) fix(tablet): the library's large title no longer collapses on scroll
- [ ] [#203](https://github.com/eRgo35/notae/issues/203) fix(tablet): the transition into and out of Settings overlaps the library (regression)
- [ ] [#204](https://github.com/eRgo35/notae/issues/204) feat(brand): show the name as Notæ in the apps
- [ ] [#205](https://github.com/eRgo35/notae/issues/205) feat(library): the section and composer filters on Recent and Favorites
- [ ] [#206](https://github.com/eRgo35/notae/issues/206) fix(library): Sets puts its sort chip beside the title; put it in the filter row as elsewhere
- [ ] [#207](https://github.com/eRgo35/notae/issues/207) fix(library): the ⋮ menu looks like Samsung Notes' menu
- [ ] [#208](https://github.com/eRgo35/notae/issues/208) fix(tablet): opening a score from a set and going back runs several half-transitions at once
- [ ] [#209](https://github.com/eRgo35/notae/issues/209) fix(library): the grid's scrollbar is in the wrong place and drawn over the tiles
- [ ] [#210](https://github.com/eRgo35/notae/issues/210) fix(sets): drop the numbered badges on the set cards' thumbnails
- [ ] [#211](https://github.com/eRgo35/notae/issues/211) fix(tablet): in portrait the set beside the details pane is squeezed and cut
- [ ] [#212](https://github.com/eRgo35/notae/issues/212) feat(settings): split General into Language, Backup and About; updates as rows under Library
- [ ] [#213](https://github.com/eRgo35/notae/issues/213) feat(site): landing page variant V1 (theme icon, Play coming soon, compact footer, depth, motion)
- [ ] [#214](https://github.com/eRgo35/notae/issues/214) feat(web): screen transitions like the Android app
- [ ] [#215](https://github.com/eRgo35/notae/issues/215) feat(viewer): text notes on bars in the line-by-line view, with a list per score
- [ ] [#216](https://github.com/eRgo35/notae/issues/216) test(web): Library 'back in a long section it is drawn in parts again' fails in most full runs
- [ ] [#218](https://github.com/eRgo35/notae/issues/218) Side menu: "Wszystkie utwory" wraps to two lines on the tablet
- [ ] [#219](https://github.com/eRgo35/notae/issues/219) Library beside details: the filter row is cut at the pane's edge instead of scrolling
- [ ] [#220](https://github.com/eRgo35/notae/issues/220) Set beside score details: two cards highlighted blue at once

## Next: 0.24.0

0 of 4 done ([milestone](https://github.com/eRgo35/notae/milestone/28)).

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
