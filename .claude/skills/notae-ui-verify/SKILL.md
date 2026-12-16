---
name: notae-ui-verify
description: Use when a Notae UI feature or layout fix is built and needs checking before merge or release - "test it on the tablet", "check it on phone", "walkthrough", "audit the screens", "check again with impeccable and unslop", screenshots, Roborazzi baselines, toolbars wrapping or wrong heights.
---

# Verify a Notae UI change on tablet and phone

A change is verified when it has been seen running on both emulators (and, for the web app, in the phone, tablet and desktop browsers), its motion has been seen frame by frame, it has been critiqued by impeccable and unslop-anything, and the Roborazzi baselines match. Unit tests alone do not count.

Samsung's One UI guidelines are mirrored in `docs/oneui/` (gitignored; mirror them again with `wget --mirror` from `developer.samsung.com/one-ui/` if the folder is missing). The numbers they give: window classes Compact < 600 dp, Medium 600–840, Expanded ≥ 840; two panes 42/58 from 600 dp and 38/62 from 960 dp (50/50 on foldables); side margins at least 24 dp; bottom navigation with fewer than 4 tabs (5 at most), no swiping between them; motion 100–500 ms on the One UI basic curve `[0.22, 0.25, 0, 1]`.

House style (memory: notae-ui-style): Samsung One UI look, blue accent (never teal), light and dark, a single search (icon plus Ctrl K), local-first with no sync or review surfaces. Critique findings that contradict this are dropped, not "fixed".

## 1. Targets

| AVD | Device | Use |
|---|---|---|
| `notae-test-api35` | Pixel Tablet 2560×1600, 320 dpi | main target (the user has a Galaxy Tab S10 FE+) |
| `notae-api35-phone` | Pixel 7 1080×2400, 420 dpi | phone checks |
| `notae-api35-tablet` | tablet holding a real library | **never** start or wipe it |

The AVDs live in `~/.local/share/android/avd`, so the emulator needs both variables:

```sh
export ANDROID_HOME=$HOME/Android/Sdk ANDROID_USER_HOME=$HOME/.local/share/android ANDROID_AVD_HOME=$HOME/.local/share/android/avd
A=$ANDROID_HOME/platform-tools/adb
nohup $ANDROID_HOME/emulator/emulator -avd notae-test-api35 -no-snapshot-save -no-boot-anim -no-audio >/dev/null 2>&1 &
nohup $ANDROID_HOME/emulator/emulator -avd notae-api35-phone -no-snapshot-save -no-boot-anim -no-audio >/dev/null 2>&1 &
$A devices    # wait until sys.boot_completed is 1 on each serial; always pass -s <serial>, never restart adb
```

Build and install: `(cd apps/notae-android && ./gradlew -q assembleDebug)`, then `$A -s <serial> install -r apps/notae-android/app/build/outputs/apk/debug/app-debug.apk`. If a device has no library, push the real one with `$A -s <serial> push schola /sdcard/Documents/` and pick that folder in the app. See `docs/android-debugging.md` for crashes and logcat.

## 2. Walk through it on the devices

Use mobile-mcp: `mobile_list_elements_on_screen` to read the screen, `mobile_batch_commands` for known sequences, and a screenshot only to judge how it looks. Go through the changed screens and the screens around them, in this matrix:

- tablet landscape and portrait, phone portrait and landscape
- light and dark: `$A -s <serial> shell cmd uimode night yes|no`
- Polish (the user's language) and English
- large text: `$A -s <serial> shell settings put system font_scale 1.3`, then set it back to `1.0`
- a Medium window like a Galaxy Z Fold's main screen (673 × 900 dp), on the test tablet: `$A -s <serial> shell wm size 1346x1800`, then `wm size reset`. The tablet in portrait is 800 dp wide, also Medium. Never use a new AVD for it.

On every screen, look for the layout failures this app has had before: a title squeezed to "Ni…", pills or buttons wrapping letter by letter, toolbars floating or set at odd heights, actions pushed off screen, short-and-wide windows getting tablet chrome, and Back taking more than one press.

The checklist in `docs/android-debugging.md` → "UI verification" covers the core flows (folder pick, scan, sections, viewer, details, search scopes, settings, sets, export/import, TalkBack names). Run the parts of it that the change touches.

## 3. Motion

Any change that adds or changes a transition, an animated size or position, or scrolling needs all of these. Saying a transition "works" without one of them is not allowed.

1. **A motion test with geometry.** In `ScreenMotionTest` (or next to it): pause the clock, step it, and assert where things are mid-motion (what stays still, what comes from which edge). Add its filmstrip, then **open the filmstrip PNG and describe it frame by frame**: anything that snaps, jumps a frame, overlaps, flashes, or moves the wrong way is a finding.
2. **Tokens.** New animation specs use `NotaeMotion` (`short()` for state changes, `medium()` for things that move, `long()` for a screen) or the `Tokens.motion*Millis`. A raw `tween`/`spring` in the diff needs a reason in a comment (a drag release, an indeterminate bar). Check durations stay inside 100–500 ms. For Material 3 motion questions use `compose-expert` (its `material3-motion.md`).
3. **On the device.** Watch it once on each emulator. For a recording to look at, use mobile-mcp `mobile_start_screen_recording`/`mobile_stop_screen_recording`, or `$A -s <serial> shell screenrecord /sdcard/m.mp4` and `ffmpeg -i m.mp4 -vf fps=30 frame_%03d.png`. The emulator records at an uneven rate, so a stutter in the video is not proof of jank; the test's filmstrip is the evidence for the motion itself.
4. **Scrolling.** For a changed list or grid: `$A -s <serial> shell dumpsys gfxinfo com.c2yz.notae reset`, scroll it with `mobile_swipe_on_screen` a few times, then `dumpsys gfxinfo com.c2yz.notae` and report "Janky frames" and the 90th/99th percentile. On the emulator only a clear jump against `main` counts.

For the web app, `e2e/motion.spec.ts` holds the motion tests; the same rules apply.

## 4. The web app

For a change to `apps/notae-web`:

- `pnpm -C apps/notae-web e2e --project phone --project tablet` (Galaxy S24 and Galaxy Tab S9 with touch, `e2e/devices.spec.ts`), and the desktop projects as `scripts/check.sh` runs them.
- Run the `jury` skill on the production build (`pnpm -C apps/notae-web build`, then its `serve.mjs dist`). Use its measurements: screenshots at desktop and throttled phone, horizontal overflow, tap targets, axe, keyboard focus, reduced motion, FPS. Its Awwwards scores are for marketing sites; leave them out of the report. It loads each page fresh, so it sees a first visit with an empty library; library screens are checked by `devices.spec.ts` and the walkthrough. Playwright isn't resolvable from the app (pnpm), so run it with `NODE_PATH=$(ls -d $PWD/node_modules/.pnpm/playwright-core@*/node_modules)` from `apps/notae-web`. On the throttled phone the WASM can still be loading for the whole run: open the `m-*.png` frames before trusting its phone numbers.

## 5. Critique

Run both skills on the screenshots and the changed Compose files:

- `impeccable`: use its native playbooks (`reference/audit.native.md`, `reference/adapt.native.md`), and read `reference/craft-floor.md` before editing any UI.
- `unslop-anything`: use `review`, then `treat` for the fixes the user accepts. Its working folder `.unslop-anything/` is gitignored.

## 6. Screenshots in the repo

```sh
cd apps/notae-android
./gradlew verifyRoborazziDebug                                        # differences land in app/build/outputs/roborazzi
./gradlew recordRoborazziDebug                                        # only when a visual change is intended
./gradlew recordRoborazziDebug --tests '*LayoutMatrixScreenshotTest*' # captures every window size
```

Commit any re-recorded baselines in their own `test(ui): …` commit. Finish with `scripts/check.sh fast`.

## 7. Report

Put each finding on its own row: screen, device and orientation, what is wrong, and the screenshot path. Each finding that will be fixed becomes a GitHub issue (see `notae-fix-batch`). Say plainly which parts of the matrix you did not run.

## Common mistakes

- Testing on one device only. The phone and the short landscape windows are where layouts break.
- Starting or wiping `notae-api35-tablet`.
- Leaving `font_scale` at 1.3 or night mode on, so the next session starts in that state.
- Re-recording baselines to make `verifyRoborazziDebug` pass when the change was not meant to be visual.
- Calling a transition done from the code alone, without its filmstrip having been opened and described.
- Leaving `wm size` overridden on the test tablet.
