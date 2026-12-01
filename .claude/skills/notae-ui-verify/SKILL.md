---
name: notae-ui-verify
description: Use when a Notae UI feature or layout fix is built and needs checking before merge or release - "test it on the tablet", "check it on phone", "walkthrough", "audit the screens", "check again with impeccable and unslop", screenshots, Roborazzi baselines, toolbars wrapping or wrong heights.
---

# Verify a Notae UI change on tablet and phone

A change is verified when it has been seen running on both emulators, critiqued by impeccable and unslop-anything, and the Roborazzi baselines match. Unit tests alone do not count.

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

On every screen, look for the layout failures this app has had before: a title squeezed to "Ni…", pills or buttons wrapping letter by letter, toolbars floating or set at odd heights, actions pushed off screen, short-and-wide windows getting tablet chrome, and Back taking more than one press.

The checklist in `docs/android-debugging.md` → "UI verification" covers the core flows (folder pick, scan, sections, viewer, details, search scopes, settings, sets, export/import, TalkBack names). Run the parts of it that the change touches.

## 3. Critique

Run both skills on the screenshots and the changed Compose files:

- `impeccable`: use its native playbooks (`reference/audit.native.md`, `reference/adapt.native.md`), and read `reference/craft-floor.md` before editing any UI.
- `unslop-anything`: use `review`, then `treat` for the fixes the user accepts. Its working folder `.unslop-anything/` is gitignored.

## 4. Screenshots in the repo

```sh
cd apps/notae-android
./gradlew verifyRoborazziDebug                                        # differences land in app/build/outputs/roborazzi
./gradlew recordRoborazziDebug                                        # only when a visual change is intended
./gradlew recordRoborazziDebug --tests '*LayoutMatrixScreenshotTest*' # captures every window size
```

Commit any re-recorded baselines in their own `test(ui): …` commit. Finish with `scripts/check.sh fast`.

## 5. Report

Put each finding on its own row: screen, device and orientation, what is wrong, and the screenshot path. Each finding that will be fixed becomes a GitHub issue (see `notae-fix-batch`). Say plainly which parts of the matrix you did not run.

## Common mistakes

- Testing on one device only. The phone and the short landscape windows are where layouts break.
- Starting or wiping `notae-api35-tablet`.
- Leaving `font_scale` at 1.3 or night mode on, so the next session starts in that state.
- Re-recording baselines to make `verifyRoborazziDebug` pass when the change was not meant to be visual.
