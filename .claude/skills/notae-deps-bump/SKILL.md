---
name: notae-deps-bump
description: Use when updating Notae dependencies - Dependabot PRs or alerts, "bump deps", "update deps minor", cargo update, Compose BOM, AGP, Kotlin, UniFFI, compileSdk, NDK, a new cargo-deny advisory, GitHub Actions version pins.
---

# Bump Notae dependencies

Dependencies come from five places. Bump each group in its own commit (`chore(deps): …`) and run the gates after each one, so a breakage points at a single group.

| Group | Where | How |
|---|---|---|
| Rust crates | `Cargo.toml` (workspace), `Cargo.lock` | `cargo update` for semver-compatible versions; edit `Cargo.toml` for a major bump |
| Android / Kotlin | `apps/notae-android/gradle/libs.versions.toml` (`composeBom`, `agp`, `kotlin`, `navigation3`, `roborazzi`, …) | edit the versions, then `./gradlew assembleDebug testDebugUnitTest` |
| SDK, NDK | `compileSdk`, `ndkVersion` in `apps/notae-android/app/build.gradle.kts` | install them with `sdkmanager`; the local runner installs its own |
| UniFFI | `uniffi = "=…"` in `crates/notae-app-core/Cargo.toml` (pinned exactly; the Gradle task `generateUniffiBindings` runs that crate's own `uniffi-bindgen`) | bump the pin, then run a Gradle build to regenerate the bindings |
| GitHub Actions | `.github/workflows/*.yml` | third-party actions stay pinned to a commit SHA with the version in a comment |

## Steps

1. **Inventory.** Run `gh pr list --author app/dependabot`. Run `cargo update --dry-run`. Check the Google Maven release notes for the BOM, AGP and Kotlin. Show the user a table of current → available versions, each marked patch, minor or major.
2. **Scope.** Patch and minor bumps are routine. A major bump, or a new dependency of any kind, needs the user's OK (global rule: no new dependencies without asking).
3. **Dependabot PRs.** If a PR is green, squash-merge it with `gh pr merge <n> --squash`. If it is red, fix it on its branch or close it in favour of a local bump commit.
4. **Licence notices.** After any Rust dependency change, regenerate `third_party_licenses.txt` with the `cargo about generate …` command in `docs/engineering-standards.md` ("Third-party license notices"), or the `licenses` gate fails. A new licence goes into both `deny.toml` and the `accepted` list in `about.toml`, with a reason. A new Android runtime library goes into `about.hbs` by hand.
5. **Gates.** Run `scripts/check.sh full`. It includes `cargo deny check` (licences and advisories) and the licence-notice check. A failing `verifyRoborazziDebug` after a Compose bump means rendering changed: look at the diff images before re-recording.
6. **Release.** Bumps ship in the next release. If the bump is the release, use `notae-release`: dependency bumps alone are a patch, a compileSdk or BOM generation step is a minor.

## Common mistakes

- Bumping everything in one commit, so a breakage can't be bisected.
- Re-recording screenshots after a Compose bump without looking at the diffs.
- Leaving the Dependabot PRs open after the same bump landed locally. Close them with a comment.
