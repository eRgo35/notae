# Roadmap

Notae has one maintainer. Work is tracked in
[GitHub issues](https://github.com/eRgo35/notae/issues), one
[milestone](https://github.com/eRgo35/notae/milestones) per version plus
`Later`, and the [project board](https://github.com/users/eRgo35/projects/10).
The planned versions below are written from the open milestones whenever an
issue or milestone changes; this page is the short version.

## Released: 0.19.0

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
line-by-line music black on white. See
[`CHANGELOG.md`](CHANGELOG.md).

Notae has been on Google Play (internal testing) since 0.7.1
([`docs/android-release.md`](docs/android-release.md)).

<!-- roadmap:start: written by scripts/roadmap.sh from the open milestones; edit those, not this part. -->

## Next: 0.18.0

7 of 7 done ([milestone](https://github.com/eRgo35/notae/milestone/22)).

- [x] [#131](https://github.com/eRgo35/notae/issues/131) Native notation: 67 scores are drawn as one unbreakable line
- [x] [#132](https://github.com/eRgo35/notae/issues/132) Native notation: the Skan version shows the engraved lines
- [x] [#133](https://github.com/eRgo35/notae/issues/133) Line view: the column of lines is not centred on a wide window
- [x] [#134](https://github.com/eRgo35/notae/issues/134) View menu: "Wszystkie strony" wraps inside the Version track on a phone
- [x] [#135](https://github.com/eRgo35/notae/issues/135) Switches in Settings and ZIP import use Material default colours
- [x] [#136](https://github.com/eRgo35/notae/issues/136) Chant line drawings cut the custos at the right edge
- [x] [#137](https://github.com/eRgo35/notae/issues/137) Draw on a line-view score: the message is hard to read and its Polish is awkward

## Later

Planned, with no version yet.

0 of 2 done ([milestone](https://github.com/eRgo35/notae/milestone/18)).

- [ ] [#78](https://github.com/eRgo35/notae/issues/78) Library link: QR code and passphrase
- [ ] [#124](https://github.com/eRgo35/notae/issues/124) Web version: sets, favourites, notes, drawings and the three looks

<!-- roadmap:end -->

## Not planned

- Accounts, or a Notae-run server: sync (ADR 0008) goes only to a server the user types.
- Desktop or iOS apps.
