---
name: notae-release
description: Use when releasing Notae - "release 0.x.y", "wydaj wersję", "cut a patch", "release to gh and play store / internal testing", a failed release.yml or play job, a tag to redo - or when the local GitHub Actions runner (LOCAL_RUNNER, notae-runner) is off, queued, or needs setup.
---

# Release Notae

`docs/android-release.md` is the source of truth. This skill is the order of the steps and the checks to make between them. Never echo signing secrets or keystore passwords.

## Before you start

- The user names the version. Bugfixes are a patch, features or minor dependency bumps are a minor. If the user didn't name it, ask.
- Releasing needs the user's explicit OK, given in this session.
- The local runner is off (`LOCAL_RUNNER=off`, units disabled since 2026-12-17, at the maintainer's request): `release.yml` runs on GitHub's machines and only builds, signs and publishes. Don't turn the runner back on.

## Steps

1. **Milestone.** In `vX.Y.Z`, close what is done and move anything still open to the next milestone (`docs/agents/issue-tracker.md`).
2. **Bump.** Set `[workspace.package] version` in the root `Cargo.toml`, and set `version = "…"` on every internal path dependency in `crates/*/Cargo.toml` (`grep -n 'path = "' crates/*/Cargo.toml`; the sidecar's path dependency has no version and stays that way). Then run `cargo update --workspace`.
3. **Notes.** Write `docs/release-notes/vX.Y.Z.md` (follow the previous file), add a `CHANGELOG.md` section, and update the released-versions paragraph of `ROADMAP.md`. Never edit between the `roadmap:start` and `roadmap:end` markers. Say what was and was not checked on a device; `notae-ui-verify` produces that list.
4. **Gates.** `ANDROID_HOME=~/Android/Sdk scripts/check.sh full`.
5. **Commit.** Commit `chore(release): vX.Y.Z`, `git fetch && git merge origin/main` (roadmap.yml commits to main). Don't push yet. GitHub runs no gates (CI removed 2026-12-17 at the maintainer's request).
6. **Tag.** `git tag -a vX.Y.Z -m "Notae vX.Y.Z" && git push --atomic origin main vX.Y.Z`: both go or neither, so a main the roadmap bot moved cannot leave the tag alone on GitHub (0.26.1). If it is refused, `git fetch && git merge origin/main` and push again. The pre-push hook (`scripts/pre-push-gates.sh`, linked as `.git/hooks/pre-push`) runs `scripts/check.sh full` first (~10–20 min) and stops the push on a failure; check the link exists before tagging.
7. **Watch `release.yml`.** It checks the tag against the version, the notes and CI, builds and verifies the signed APK and AAB, publishes the GitHub Release, uploads the AAB to Play **internal testing** (`play` job), and closes the milestone.
8. **Confirm.** `gh release view vX.Y.Z --json assets -q '.assets[].name'` lists the `-arm64.apk` and its `.sha256`, and the `play` job passed.
8b. **Web app.** Once the Android release has passed, the user runs `! scripts/deploy-web.sh vX.Y.Z` (it builds the tag and deploys with sudo on bastion, so you cannot run it; `--dry-run` first if wanted, though it still needs the VPN and sudo on bastion, because `deploy.sh` rsyncs the stage and runs `apply.sh` over `ssh -t sudo`). Prerequisites: pnpm, gh, wasm-bindgen at the locked version, the VPN, sudo on bastion; the Rust wasm build is cold each time. Then check that app.notae.c2yz.com Settings shows the version, and record the deploy in the c2yz-infra changelog. The release notes need a "Web app" section from 0.21.0.
9. **Play Console.** When the user wants more than internal testing (closed testing, production, Data safety after a new permission), list the clicks in the **English** Console UI. Promoting a release is the user's job, not yours.

## When it fails

| Symptom | Fix |
|---|---|
| release.yml refuses: version, notes or CI | fix it on main, delete the tag locally and on origin (and the release, if one was made), tag again |
| `cargo deny` advisory at the gates | upgrade, or add a reasoned `deny.toml` ignore, on main, then release a new patch |
| only `play` failed | re-run that job; for an older tag, `gh workflow run release.yml -f tag=vX.Y.Z` |
| `deploy-web.sh` says release.yml is not successful after a re-run started with `workflow_dispatch` | its `--branch` filter does not see dispatch runs; re-run the failed job inside the tag's own run instead |
| jobs stay queued | check `gh variable get LOCAL_RUNNER` is `off` |
| runner needs reinstalling or updating | `sudo scripts/setup-local-runner.sh "$(gh api -X POST repos/eRgo35/notae/actions/runners/registration-token --jq .token)"`; the user runs it, because it needs sudo |

## Common mistakes

- Pushing a tag from a checkout without the pre-push hook: the gates don't run.
- Forgetting the internal path-dependency versions, so `Cargo.lock` is not regenerated.
- Pushing without pulling first and losing the race with the roadmap bot.
