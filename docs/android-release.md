# Android release

Notae ships one Android artifact: a signed arm64 APK attached to the GitHub Release of a `vX.Y.Z` tag together with a `.sha256` file. `.github/workflows/release.yml` builds, signs, verifies and publishes it when the tag is pushed. Releases are signed only with the maintainer's dedicated release key; the build never falls back to the debug key.

Since 0.5.0 the app id is `com.c2yz.notae` (0.3.0 and 0.4.0 were `org.notae.android`), so 0.5.0 installs beside the old app instead of updating it.

## Where releases are built

`release.yml` runs on GitHub when a `v*` tag is pushed. It reads the release key from four repository Actions secrets, and the library link's key from a fifth:

| Secret | Meaning |
| --- | --- |
| `NOTAE_KEYSTORE_BASE64` | The keystore file (`.jks` or `.p12`), base64-encoded. |
| `NOTAE_KEYSTORE_PASSWORD` | The keystore's password. |
| `NOTAE_KEY_ALIAS` | The key's alias (`notae-release`). |
| `NOTAE_KEY_PASSWORD` | The key's password. |
| `NOTAE_LIBRARY_KEY` | The library-link key (`X-Notae-Key`), from Vaultwarden. Not a signing secret, but kept out of git. The build reads it as the Gradle property `notaeLibraryKey` (letters and digits only); locally, set `notaeLibraryKey` in the Gradle user home's `gradle.properties`, or leave it out and the app sends no key. |

Set or replace one with `gh secret set <NAME> --repo eRgo35/notae` (for the keystore: `base64 -w0 notae-release.jks | gh secret set NOTAE_KEYSTORE_BASE64 --repo eRgo35/notae`). Never commit the keystore, the passwords or the base64 text to the repository.

## One-time setup: the release key

Run these on a trusted machine, not in CI and not inside the repository. Use JDK 17 or newer.

```sh
keytool -genkeypair -v \
  -keystore notae-release.jks -storetype PKCS12 \
  -alias notae-release -keyalg RSA -keysize 4096 -validity 10000 \
  -dname "CN=Notae, O=Notae"
```

Choose strong passwords when prompted. `keytool` also accepts a separate key password for JKS keystores; PKCS12 uses one password for both.

**Back the keystore up now, before using it.** Android installs only accept an update signed with the same key, so losing `notae-release.jks` or its passwords means every user must uninstall and reinstall, losing their app data. Store at least two copies (for example an encrypted password manager attachment and an offline encrypted drive) together with the alias and both passwords.

### Expected signing certificate

The release certificate's SHA-256 fingerprint is public and pinned in `release.yml` (`NOTAE_RELEASE_CERT_SHA256`):

```text
BE:27:CD:78:17:66:C5:C2:8A:9D:B1:06:C0:7B:05:1C:EE:E4:E0:00:31:05:96:45:95:E2:A8:48:F3:71:F6:01
```

`scripts/verify-release-apk.sh` compares it with the `Signer #1 certificate SHA-256 digest` from `apksigner verify --print-certs`, and the workflow compares the AAB's certificate (`keytool -printcert -jarfile`) with it too, so a wrong or substituted keystore stops the release before any upload. Rotating the key means updating that value in a reviewed commit. Check a keystore yourself with `keytool -list -v -keystore notae-release.jks -alias notae-release`.

### How the keystore is used

The Gradle build (`apps/notae-android/app/build.gradle.kts`) signs the release build only when all four of these variables are set, and otherwise writes an unsigned `app-release-unsigned.apk`, which is what `scripts/check.sh full` and CI build:

| Variable | Meaning |
| --- | --- |
| `NOTAE_RELEASE_KEYSTORE` | Path to the keystore (`.p12` or `.jks`). |
| `NOTAE_KEYSTORE_PASSWORD` | The keystore's password. |
| `NOTAE_KEY_ALIAS` | The key's alias. |
| `NOTAE_KEY_PASSWORD` | The key's password. |

`release.yml` decodes `NOTAE_KEYSTORE_BASE64` into the runner's temporary directory, passes the path and the three other secrets to `./gradlew assembleRelease bundleRelease` only, and deletes the file after the build, whatever its outcome.

## Cutting a release

1. On `main`, bump `[workspace.package] version` in the root `Cargo.toml` and the `version = "…"` of every internal path dependency in the crates' `Cargo.toml` files, then regenerate the lockfile (`cargo update --workspace`). The Gradle build reads `versionName` from that version and derives `versionCode` as `(1 << 24) | major << 16 | minor << 8 | patch` (`apps/notae-android/buildSrc/src/main/kotlin/VersionCode.kt`, the formula every release has used), so the code rises with every semantic-version increase. Version 0.2.2 is `16777730`, 0.5.0 is `16778496`.
2. Check the version's milestone (`vX.Y.Z`): every issue in it is closed, and any that is not is moved to the next version's milestone (create it if needed; `docs/agents/issue-tracker.md`). Update the released-versions paragraph of `ROADMAP.md`; its planned part follows the milestones by itself. Add `docs/release-notes/vX.Y.Z.md`. It becomes the hand-written section of the GitHub Release; GitHub's generated notes are appended after it. State what was and was not verified on a physical device. From 0.21.0 the notes have a "Web app" section that describes the web changes of that release (the web app is released with the Android app, so it no longer says it is updated separately).
3. Run `scripts/check.sh full`, then commit (`chore(release): vX.Y.Z`), push `main` and wait for CI to pass.
4. Tag that commit and push the tag:

   ```sh
   git tag -a vX.Y.Z -m "Notae vX.Y.Z"
   git push origin vX.Y.Z
   ```

5. `release.yml` then:
   - refuses, before building anything, when a release secret is missing, the tag is not `vMAJOR.MINOR.PATCH`, does not equal `v` plus the workspace version at the tag, has no release notes at the tag, is not on `main`, or is on a commit `ci.yml` has not passed on (step 3's run; it does not run the gates again);
   - builds the signed release APK and AAB;
   - runs `scripts/verify-release-apk.sh`, which checks `versionName`, `versionCode`, `apksigner verify` (v2 scheme), that the certificate is not the Android debug certificate and that it equals the pinned fingerprint, and writes `notae-X.Y.Z-arm64.apk` plus `.sha256`; then checks the AAB's certificate;
   - keeps the APK, its checksum and `notae-X.Y.Z.aab` as workflow artifacts (the AAB is for a store upload; it is not attached to the release);
   - publishes the GitHub Release with the hand-written notes followed by GitHub's generated notes, and the APK and its `.sha256` attached.
   - closes the `vX.Y.Z` milestone, which rewrites the roadmap's planned part (`roadmap.yml`).
6. Check the assets: `gh release view vX.Y.Z --json assets -q '.assets[].name'` lists `notae-X.Y.Z-arm64.apk` and `notae-X.Y.Z-arm64.apk.sha256`.

To retry a failed run after fixing the cause on `main`, delete the tag locally and on `origin` (and the release, if one was created), tag the fixed commit and push the tag again.

The gates include `cargo deny check` with advisories. If a new advisory lands after the last green `main` commit, the release stops at the gates; add a reasoned `deny.toml` ignore or upgrade on `main` and release a new patch version.

### Web app

The web app ships with every release, but GitHub Actions cannot reach the server, so it is deployed by hand from this PC after the Android release has passed:

```sh
scripts/deploy-web.sh --dry-run vX.Y.Z   # optional: builds and lists what it would ship
scripts/deploy-web.sh vX.Y.Z
```

Prerequisites: `pnpm`, `gh`, `wasm-bindgen` at the locked version, the VPN, and sudo on bastion (the dry run needs the last two as well: `deploy.sh` rsyncs the stage and runs `apply.sh` over `ssh -t sudo`). The Rust wasm build is cold each time, because it happens in a fresh worktree.

The script refuses unless the tag exists and `release.yml` succeeded for it. It builds the tag in a temporary worktree (wasm core, lint, typecheck, tests, production build, with `apps/notae-web/.env.local` copied in; the key is never printed). Vite inlines the key's value into `dist/` (the app sends it as `X-Notae-Key`) and the script only checks that the variable name `VITE_NOTAE_KEY` is absent, which is why the build is made only on this PC and never attached to a release. The script then runs `~/work/c2yz.com/notae-app/deploy.sh` on the result. That asks for sudo on bastion, so it needs the maintainer at the keyboard; in Claude Code run it as `! scripts/deploy-web.sh vX.Y.Z`. Afterwards open app.notae.c2yz.com, check that Settings shows the version, and record the deploy in the c2yz-infra changelog.

### Local builds

```sh
cd apps/notae-android
./gradlew assembleDebug     # app/build/outputs/apk/debug/app-debug.apk: arm64-v8a and x86_64, debug key
./gradlew assembleRelease   # app/build/outputs/apk/release/app-release-unsigned.apk: arm64-v8a, unsigned
```

The Gradle build compiles the Rust core with cargo-ndk (NDK r28c, 16 KB pages) and generates the Kotlin bindings with UniFFI; `ANDROID_HOME` (or `sdk.dir` in `local.properties`) must point at the SDK. A debug build is signed with the SDK's debug key and is not update-compatible with a release. Verify any APK with `scripts/verify-release-apk.sh APK vX.Y.Z dist`, or manually with `aapt2 dump badging`, `apksigner verify --print-certs` and `sha256sum`. The published APK is the one `release.yml` builds from the tag.

## Google Play

Since 0.7.1 Notae is also on Google Play, with [Play App Signing](https://support.google.com/googleplay/android-developer/answer/9842756) and a Google-generated app signing key. There are two keys:

| Key | Held by | Signs | Certificate SHA-256 |
| --- | --- | --- | --- |
| Release key | GitHub secrets and the maintainer's backups | the GitHub APK, and the AAB uploaded to Play (it is Play's **upload key**) | `BE:27:CD:78:17:66:C5:C2:8A:9D:B1:06:C0:7B:05:1C:EE:E4:E0:00:31:05:96:45:95:E2:A8:48:F3:71:F6:01` |
| App signing key | Google Play | every APK Play installs | `C9:29:70:28:91:42:32:BD:DA:2B:CB:41:BF:AC:9F:34:07:1C:08:66:4F:BE:BD:1C:57:1B:9B:39:BD:66:D3:E8` |

So the GitHub APK and the Play app do not update each other; switching between them needs **Export sets**, uninstall, install, **Import from a previous Notae**. GitHub installs keep updating in place from GitHub releases.

With the `PLAY_SERVICE_ACCOUNT_JSON` secret set, the `play` job of `release.yml` uploads the AAB to the **internal testing** track and rolls it out, named `X.Y.Z`, without release notes. It calls the Play Developer API with `curl`, authenticated by a service account. The track and status are `PLAY_TRACK` and `PLAY_RELEASE_STATUS` at the top of the job. Promoting a release to production stays a manual step in Play Console. If the upload fails, fix the cause and re-run only the failed `play` job. To upload a tag released earlier, for example one cut before the secret was set, run the workflow by hand: `gh workflow run release.yml -f tag=vX.Y.Z`. It only runs the `play` job, with the AAB from that tag's successful release run.

One-time setup of the service account:

1. In [Google Cloud Console](https://console.cloud.google.com/), pick or create a project and enable the **Google Play Android Developer API** (APIs & Services → Library).
2. In **IAM & Admin → Service accounts**, create a service account (for example `notae-play-upload`) with no project roles. Under **Keys → Add key → Create new key → JSON**, download its key.
3. In Play Console, **Users and permissions → Invite new users**, invite the service account's e-mail. Under **App permissions**, add Notae with **Release apps to testing tracks** only, and send the invitation. It can take up to a day before the API accepts the account.
4. Add the whole JSON file as a repository Actions secret: `gh secret set PLAY_SERVICE_ACCOUNT_JSON < key.json`. Then delete the downloaded file.

Without the secret, the `play` job only leaves a notice, and the AAB is uploaded by hand:

1. Download the AAB: `gh run download <run-id> -n notae-vX.Y.Z -D dist-X.Y.Z`.
2. In Play Console, **Test and release → Testing → Internal testing** (or the track in use) **→ Create new release**, upload `dist-X.Y.Z/notae-X.Y.Z.aab`, name it `X.Y.Z`, add release notes and roll it out.

The service account key can only release to testing tracks; if it leaks, delete the key in Google Cloud and remove the user in Play Console.

If the upload key ever leaks, Google can reset it for Play without users reinstalling, but GitHub users are still on the same key, so treat it as a leak of the release key.

### Data safety for sync (0.18.0)

Notae 0.18.0 adds end-to-end encrypted sync to a server the user types, and a camera for scanning a QR code. The answers stay "No data collected" by the developer. Check them in Play Console before rolling 0.18.0 out to a testing track that is reviewed or to production.

1. Open **Policy and programs → App content**, find **Data safety** and click **Manage**.
2. Under **Data collection and security**, **Does your app collect or share any of the required user data types?** stays **No**. Do not tick any data type. Notae's developer receives nothing: the records are end-to-end encrypted and go only to a server the user types. Google excludes data that is "unreadable by you or anyone other than the sender and recipient" and data sent at the user's own choice to a server the developer does not run.
3. Camera: do not add a data type for it. The camera frames are processed on the device only (to find a QR code) and are never stored or sent.
4. Click **Next**, check the **Preview**, then **Save** and **Submit**. The privacy policy URL on **App content → Privacy policy** stays `https://notae.c2yz.com/privacy/`; it carries the new Sync section.
5. The release adds the `CAMERA` permission to the manifest. Play needs no special declaration form for it (not like SMS or all-files access). Under **Release → Production** (or the testing track), the new release may show "this release adds a permission": that is only a note.
6. Do not enter the maintainer's own sync server address anywhere in the store listing; Notae has no default server.

## Local runner

CI and release jobs can run on the maintainer's own Linux machine instead of GitHub's, which is about four times
faster since its toolchains and caches stay warm. `scripts/setup-local-runner.sh` sets up a self-hosted runner,
labelled `notae`, as the system user `notae-runner` (home `/opt/notae-runner`, no sudo, its own rustup and
Android SDK, never the maintainer's), as a systemd service:

```sh
sudo scripts/setup-local-runner.sh "$(gh api -X POST repos/eRgo35/notae/actions/runners/registration-token --jq .token)"
gh variable set LOCAL_RUNNER --body on
```

- Jobs go to it only for pushes to `main`, tags and manual runs, and only while the repository variable
  `LOCAL_RUNNER` is `on` (`ci.yml`, `release.yml`). Pull requests and the web job always run on GitHub's machines.
- The repository requires approval before any outside contributor's pull request runs a workflow, since a pull
  request can change the workflow it runs.
- When the machine is off, `gh variable set LOCAL_RUNNER --body off` sends everything back to GitHub; jobs queued
  for the runner can be cancelled and re-run.
- It runs three instances, so a run's jobs go side by side. Each keeps its Rust builds in `/opt/notae-runner/target-N` and `~/.gradle` between runs, and uploads no caches to GitHub.
- The release key and Play key are written to the job's temporary folder and deleted at the end of the step, as on
  GitHub's machines. The disk clean-up steps run only on GitHub's machines.
- To remove it: `sudo scripts/setup-local-runner.sh --remove "$(gh api -X POST repos/eRgo35/notae/actions/runners/remove-token --jq .token)"`.

## Debug-key and release-key installs are incompatible

The Galaxy Tab S10 FE+ currently has a **debug-key** install of Notae. Android refuses to update an app with a different signing key, so installing the release-signed APK requires uninstalling the debug build first, and uninstalling **deletes the app's private data**: preferences, the SAF folder grant and the local index. The index can be rebuilt by scanning again and the PDFs are untouched, but export or back up anything you need first (note edits live only in the app index). Never `adb install -r` a release APK over the debug install; keep emulator experiments on a scratch AVD. After the move to the release key, upgrades between release builds work in place.

## Release tags and the history rewrite

On 2026-10-31, after the repository became public, its history was rewritten to remove local paths, a device serial number, a personal screenshot and agent reports, and every commit was re-signed. All commit hashes changed and the tags `v0.2.0` to `v0.3.0` were moved to the rewritten commits, keeping their names, messages and dates. `v0.2.0`, `v0.2.2` and `v0.3.0` are signed again; `v0.2.1` was never signed. The published APKs are unchanged: the rewrite touched only documentation and an unused Cargo config, never source code. Before the rewrite, `v0.2.1` pointed at a commit outside `main`, left behind when the v0.2.1 work was first re-signed on 2026-10-18; the rewrite merged it with its identical counterpart, so every release tag is now on `main`. Release tags must point at commits on `main`. On 2026-11-13 `v0.7.1` was moved, before its GitHub Release was published, to the commit that restored the release-key APK; the app code is the same as in the AAB uploaded to Google Play.
