# Store kit

Everything needed to redo the Google Play listing graphics, screenshots and videos for a new release, with the same demo library and data.

| Path | What |
|---|---|
| `graphics/icon-512.png` | Play app icon: `ic_launcher_foreground.png` on `#153976`, 512×512. |
| `graphics/feature-1024x500.png` | Play feature graphic. |
| `samples/*.pdf` | Demo library: 12 public-domain hymns, engraved with LilyPond. Use these exact files: `demo-data.json` refers to them by SHA-256. |
| `samples/sources/*.ly` | LilyPond sources. Rebuild each with `lilypond -dbackend=cairo -dno-point-and-click -o "<name>" "sources/<name>.ly"` from `samples/`. Cairo gives every font a Unicode map; the default backend embeds Liberation Serif without one, and Android then reads letters like ü wrong in search ([#96](https://github.com/eRgo35/notae/issues/96)). A test in `crates/notae-app-core/tests/text_layer_rescan.rs` fails on a sample without a map. `-dno-point-and-click` keeps local file paths out of the PDFs. Rebuilding gives different PDF bytes, so update the SHA-256 keys in `demo-data.json` after a rebuild. |
| `samples/notae.json`, `samples/Indeks.csv` | The library's name, its three sections (Hymns 1–6, German chorales 7–10, Medieval carols 11–12) and the catalogue. `cargo run -q --release -p notae-cli -- build --notation docs/store/samples` writes `samples/.notae/` from them and from `sources/` (thumbnails and the **Line by line** drawings); it is not committed, so build it before the demo setup. |
| `notae-samples.ntz` | The demo library as one package: the 12 PDFs and their `.notae/` (composers, the three sections, thumbnails and the **Line by line** drawings). Use it for **From a link** (<https://raw.githubusercontent.com/eRgo35/notae/main/docs/store/notae-samples.ntz>), for Play's reviewers if they need scores to try the app, and for the web app's demo (**ZIP file** on the welcome). Rebuild it after the samples change, from a copy so `samples/` gets no `.notae/`: `cp -r docs/store/samples "/tmp/Notae samples" && cargo run -q --release -p notae-cli -- build --notation "/tmp/Notae samples" && cargo run -q --release -p notae-cli -- pack -o docs/store/notae-samples.ntz "/tmp/Notae samples"`, then `cargo run -q -p notae-cli -- check docs/store/notae-samples.ntz`. |
| `notae-samples.zip` | The 12 sample PDFs alone, with no library data: the plain-PDF fixture of the web app's tests, not a demo (it shows no composers or sections). Rebuild with `cd docs/store/samples && TZ=UTC zip -X -D ../notae-samples.zip *.pdf` after the samples change. |
| `demo-data.json` | Notae **Export sets** file: favorites, the "Christmas Midnight Mass" set and its set note. |
| `screenshots/phone/` | 1080×2160 phone screenshots (Pixel 7 emulator `notae-api35-phone` at `wm size 1080x2160`, dark theme via `adb shell cmd uimode night yes`), status bar blanked. |
| `screenshots/tablet/` | 1600×2560 tablet screenshots (Pixel Tablet emulator `notae-test-api35` in portrait via `adb shell cmd window user-rotation lock 1`, light theme via `adb shell cmd uimode night no`), status bar blanked. |
| `videos/` | Short screen recordings, status bar blanked. |

## Demo setup on a device

1. Build `.notae/` (see above), then copy the samples: `adb push docs/store/samples/. "/sdcard/Documents/Notae samples/"` and `adb shell rm -r "/sdcard/Documents/Notae samples/sources"` (the PDFs, `.notae/`, `notae.json` and `Indeks.csv` stay).
2. In Notae: **Settings → Library folder → Change → Documents/Notae samples → Use this folder → Allow**, then **Scan library**. Check that the count is 12; scan again if not.
3. `adb push docs/store/demo-data.json /sdcard/Download/` and **Settings → Import sets** that file.
4. Optional extras not in the export: open a few scores so **Recent** fills.

Demo content, if you rebuild it by hand:
- Favorites: Adeste fideles, Old Hundredth, Silent Night, Veni Emmanuel, Gaudete.
- Set **Christmas Midnight Mass**, 24 Dec 2026: 1. Adeste fideles, 2. Puer natus in Bethlehem, 3. Silent Night (set note "Verse 2: sopranos only, a little slower."), 4. text note "Homily", 5. Gaudete.
- Search screenshot query: `gott`.
- Line by line screenshot: open a score, then **Page layout and size → Line by line** (Silent Night), then **Draw**: a highlight, a red circle and the text `softly`.

## Capture

- Play rejects images over 2:1, so on a 19.5:9 phone run `adb shell wm size 1080x2160` first and `adb shell wm size reset` afterwards.
- Blank the status bar after capture (Samsung One UI ignores SystemUI demo mode, so this works on any device): read its height with `adb shell dumpsys window | grep statusBars` (122 px on the Pixel 7 emulator at 1080×2160, 48 px on the Pixel Tablet emulator; 97 px on a Galaxy S25 FE, 60 px on a Galaxy Tab S10 FE+), then
  `magick raw.png -fill "<colour at x=5 just below the bar>" -draw "rectangle 0,0,<w-1>,<h-1>" out.png`
  and for videos `ffmpeg -i raw.mp4 -vf "drawbox=x=0:y=0:w=iw:h=<h>:color=0x<hex>:t=fill" -c:v libx264 -crf 20 -pix_fmt yuv420p -an out.mp4`.
- Screenshots: `adb exec-out screencap -p > shot.png`. Videos: `adb shell screenrecord --time-limit 20 /sdcard/x.mp4`, then pull and delete it.
- Afterwards, point Notae back at the real library and scan.
