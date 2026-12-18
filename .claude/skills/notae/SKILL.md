---
name: notae
description: Use when working on the Notae repo or the schola library in it and no narrower notae-* skill obviously fits - "jaki jest stan projektu", "co dalej", "overview", "what's open", "start on #n", "wdróż web", "deploy app.notae.c2yz.com", "przebuduj nutki / sidecar", "push schola", "promote to Alpha", "Play notes", "remember this", "zapamiętaj", or when the maintainer corrects how the work was done.
---

# Notae: the front door

Notae is an Android app (Compose over a Rust core through UniFFI), a web/PWA app (the same core in WASM, Svelte 5) and the `notae` PC tool, all in this repo. `schola/` is a separate git repo (Forgejo) with the maintainer's real score library; it is gitignored here.

This skill routes each task to the right procedure and holds the house rules. The specialised skills own their procedures: follow them, don't restate them. `lessons.md` next to this file holds new lessons that are not yet rules (see `learn`).

At the start of a task, read `lessons.md` too. It is short.

## Commands

The maintainer may name a command (`status`, `release 0.18.0`, `learn …`) or just describe the task. Pick the matching row.

| Command | When | Procedure |
|---|---|---|
| `status` | "jaki jest stan", "co dalej", "anything else to do?", "jak tam?" | below |
| `start <task or #n>` | a new feature, a bug, an issue to build | below |
| `verify` | a UI change is built | `notae-ui-verify` (tablet **and** phone, impeccable, unslop-anything, Roborazzi) |
| `fix` | a list of findings, "close what's solved" | `notae-fix-batch` |
| `release X.Y.Z` | "wydaj", "release to gh and play" | `notae-release`, then `play` |
| `play` | Alpha promotion, Play notes, Data safety, store listing | below |
| `web-deploy` | "wdróż web", update app.notae.c2yz.com | below |
| `library` | schola sources or Indeks.csv changed, "przebuduj nutki", "push schola" | below |
| `deps` | Dependabot, "bump deps" | `notae-deps-bump` |
| `server` | files.c2yz.com, czyz.icu, bastion, apex `schola-sync` | load `c2yz-infra` first, always |
| `learn <lesson>` | the maintainer corrects you, or a step failed or changed | below |

### status

Read-only. Collect, then answer in one short table plus "waiting on you" lines:

```sh
git fetch -q origin && git status -sb
git log --oneline "$(git describe --tags --abbrev=0 origin/main)"..origin/main   # unreleased on main
git worktree list && git branch --no-merged main                     # work not yet merged
gh issue list --state open --json number,title,milestone --jq '.[]|"#\(.number) [\(.milestone.title // "none")] \(.title)"'
gh api repos/eRgo35/notae/milestones --jq '.[]|"\(.title): \(.open_issues) open, \(.closed_issues) closed"'
gh pr list && gh run list -L 5 && gh variable get LOCAL_RUNNER
git -C schola status -sb && git -C schola log --oneline origin/main..   # unpushed = not published
grep -n -i notae ~/.claude/skills/c2yz-infra/open-items.md            # server items (read only)
```

Also read `CHANGELOG.md` `[Unreleased]`. Say which open issues have no milestone (they are not planned). Don't fix anything during `status`.

### start

1. Find or file the issue, with a milestone; move it on the board to In progress (the commands are in `docs/agents/issue-tracker.md`). Commits say `Refs #n`, the finishing one `Fixes #n`.
2. Read `GLOSSARY.md` and the ADRs that touch the area (`docs/agents/domain.md`). Say so if the work contradicts one.
3. Pick the workflow from the table in `AGENTS.md`:
   - a feature or behaviour change: `superpowers:brainstorming` → `writing-plans` → `subagent-driven-development` in worktrees → `finishing-a-development-branch`. Specs and plans go to `docs/superpowers/specs|plans/`.
   - a bugfix, stability, performance or quality-of-life round: the maintainer approves spec and plan up front; go straight to `notae-fix-batch`.
   - every code change: `superpowers:test-driven-development` (see the test fail first), `superpowers:systematic-debugging` for bugs.
4. Parallel subagents: up to 5 for Notae work, 3 for schola. Files that overlap (the same Compose screen) go one after another.
5. Gates: `scripts/check.sh` while working, `scripts/check.sh full` before merging (`ANDROID_HOME=~/Android/Sdk`).
6. UI changed: `verify`. Visible features changed before a release: refresh the store screenshots (`docs/store/README.md`).

### play

`release.yml` uploads only to **internal testing**. Promoting to closed testing (Alpha) is the maintainer's click, never yours. After each release:

- remind them to promote it (Internal testing → Promote release → Closed testing (Alpha));
- offer release notes to paste, `<pl-PL>` and `<en-US>`, at most 500 characters each;
- give Console steps with the names of the **English** UI;
- if the release touched the network or permissions, say that Data safety needs a look (ADR 0005: network use stays limited to the library link).

### web-deploy

The app at app.notae.c2yz.com is static files on bastion. A deploy is a server change: load `c2yz-infra` and get the maintainer's go first.

1. Build from the **main checkout** at the commit to ship (usually the release tag). Only the main checkout has `apps/notae-web/.env.local`, which holds the library key. Check it exists with `test -s`; never print, cat or copy it. Without it, imports from a link get 404. If the main checkout has uncommitted changes or sits on another commit, ask before stashing or checking anything out.
2. `pnpm -C apps/notae-web wasm && pnpm -C apps/notae-web build` (a fresh checkout has no WASM module, so `build` alone fails).
3. Ask the maintainer to open sudo: `! ssh -t bastion.c2yz.com sudo -v` (lasts about 20 minutes).
4. `~/work/c2yz.com/notae-app/deploy.sh --dry-run apps/notae-web/dist`. If the nginx config would change, stop and show it.
5. Show the dry run's result and wait for "go" (a request to hurry is not a go). Then `~/work/c2yz.com/notae-app/deploy.sh apps/notae-web/dist`. It keeps `html.prev` for rollback (the commands are in the script's header).
6. Check the live site: import from `czyz.icu/nutki`, open a score, look for blocked requests. Record the deploy as `c2yz-infra` describes.

### library

`schola/` is the maintainer's real library. Its own skills (`schola-catalog`, `schola-engrave`, in `schola/.claude/skills/`) own the catalogue and source work.

1. Rebuild the sidecar from the Notae repo: `cargo run -p notae-cli -- build --notation schola` (`--notation` draws the line-by-line views from `sources/`; drop it when no source changed). Then `cargo run -p notae-cli -- check schola`; it must be clean.
2. Commit in `schola/` on `main`, in English Conventional Commits.
3. **Push only when the maintainer says so.** A push to Forgejo is a publish: apex `schola-sync` mirrors to Drive and builds `schola.zip` (`czyz.icu/nutki`) and `schola-full.zip` (`czyz.icu/nutki-nightly`). If the ZIPs come out wrong, the fix is on apex: `server`.
4. After the sync, import the link in the app or web app and check that no warning appears.

### learn

Run it when the maintainer corrects how you worked ("czy sprawdzałeś…?", "nie tak", "always…", "why didn't you…"), when a procedure step failed or no longer matches the code, or when they say "zapamiętaj" / "remember".

1. Fix the problem at hand first.
2. Append one line to `lessons.md` (format at the top of that file): date, rule, why, source.
3. If the same lesson is already there, or the correction is about a rule this file already has (the rule did not bind), it is now confirmed twice: fold it into this file (a House rule, a Known pitfall, or, for a rule that did not bind, a check inside the step where it was missed), delete it from `lessons.md`, and mention it in your report.
4. If the lesson belongs to a narrower skill (`notae-release`, `notae-ui-verify`, a schola skill, `c2yz-infra`), fix that skill's step instead and log it here only as a pointer.
5. When a rule here contradicts the code or a newer decision, the code wins: change or delete the rule.

Commit lesson changes as `docs(skills): …`. Keep this file under about 250 lines; prune before adding.

## House rules

Each rule comes from the maintainer's instructions, memory or a past correction.

1. **Simplest thing that meets the ask.** No speculative flags or abstractions. *Why:* global CLAUDE.md.
2. **Ask on real ambiguity or a design choice; don't pick silently.** Give lettered options (A/B/C) so the answer can be "A tak, B nie". *Why:* CLAUDE.md; that is how the maintainer answers.
3. **No new dependency without asking**, Rust crate, npm package or Gradle library. Name each one and why, and keep working on what doesn't need it while you wait. *Why:* CLAUDE.md; the sync prototype waited for the maintainer's OK on its crates.
4. **Server changes only through `c2yz-infra`:** read-only survey, plan, explicit "go", back up, change, record. Ask before any deletion, even inside an approved plan. *Why:* the maintainer asked "czy użyłeś skilla infrastruktury?" after it was skipped.
5. **Secrets:** never read, print or copy `~/Documents/notaeLibrary.key`, `.env.local`, `gradle.properties`, keystores or signing passwords. Pipe values; check presence with `test -s`. *Why:* "nie czytaj go pod żadnym pozorem".
6. **A push of `schola` publishes to every singer.** Commit freely, push only on the maintainer's word. *Why:* `schola/AGENTS.md`.
7. **UI work is checked on tablet and phone**, light and dark, Polish and English. *Why:* "czy sprawdzałeś layout na telefonie czy tylko na tablecie?"
8. **Release clean:** turn every finding of a device check into an issue and fix it before releasing, without asking which. Release only with the maintainer's OK in this session. *Why:* "rozwiąż wszystkie znajdowane drobne poprawki i potem zrób pełne wydanie".
9. **Branches are integrated locally; GitHub `main` gets the result.** Merge agent branches into local main with `--no-ff` (in `finishing-a-development-branch`, pick the local merge, not a pull request). Push main when the maintainer says so or as part of `release`. To catch up with origin use `git fetch && git merge origin/main`, not `git pull --rebase`, which flattens the merges. Pull before pushing: `roadmap.yml` commits to main. *Why:* "manage all branches here locally"; memory notae-fix-all-findings.
10. **Commits:** Conventional Commits in English, short plain imperative (`fix(web): keep the library where it was when a score closes`), `Refs #n` / `Fixes #n`, no attribution or Co-Authored-By lines. Commit or push only when the task or the maintainer says so. *Why:* AGENTS.md, git log.
11. **Talk in the maintainer's language** (Polish or English, whichever they wrote), in plain words, short. Progress answers are a small table of what is done, running and waiting on them, with an ETA when asked. Refer to the maintainer as "the maintainer" (they/them) in files. *Why:* "oke jak tam?", "whats the eta" come up in most sessions.
12. **Keep the plan live:** milestones, the board and `ROADMAP.md` change while working, not afterwards; never edit between the `roadmap:` markers. *Why:* the maintainer asked for it on 2026-11-30 (`docs/agents/issue-tracker.md`).
13. **Product direction is settled:** local-first with no accounts in the apps; business logic in the Rust core, not Kotlin or TypeScript; One UI look with a blue accent; network only for the library link. Ask before changing any of these. *Why:* ADRs 0002, 0005, 0006; memory.
14. **Production code:** no `unwrap`/`expect`, no `unsafe`; tests may unwrap. *Why:* AGENTS.md.
15. **Gate tests are reproducible.** A test in the gates must pass the same way on any machine: hold animations (pause WAAPI, as `caughtLeaving` does) instead of sampling frames or racing timers, and repeat new e2e tests 10× in the WebKit container before committing. A check that depends on timing or hardware is not a gate test: write it as a manual or agent check in the verify spec. A flaky test is first suspected of a real bug (0.23.0: two web races behind one "flaky" set test). *Why:* "don't write stupid ci tests if you know they might fail"; "tests should be reproducable" (2026-12-18).

## Known pitfalls

Each of these happened before.

- **Shared scratch folders get cleaned by other agents.** The emulator backups were lost that way. Keep anything you must restore (emulator libraries, server backups) in a folder of your own, and tell subagents not to delete what they didn't create.
- **A subagent's "tests pass" is a claim.** Check yourself that the new test failed before the fix, and re-run the full gate after re-recorded screenshots.
- **Flaky is not "slow machine".** WebKit failures blamed on a slow disk were a real race. Repeat the test (30+ runs) before calling it the environment.
- **Docs and skills go stale when the CLI changes.** `notae-sidecar` became `notae`; the schola skill kept the old command. After renaming a command, `grep -rn` the skills and docs.
- **Android env:** set `ANDROID_HOME=~/Android/Sdk`. The AVDs are in `~/.local/share/android/avd`; don't create new ones, and never start or wipe `notae-api35-tablet`.
- **Signing:** the GitHub release key and Play's app signing key stay separate. A proposal to use one key for both was rolled back.
- **Compatibility on servers:** before removing an old path (the `Notae/` User-Agent), check that Alpha testers have a release that no longer needs it.
- **Only the internal track is automatic.** Don't report a release as "on the Play Store" until the maintainer has promoted it.

## Done means

- Gates passed (`fast`, or `full` before a merge or release) and the output was read.
- UI changes went through `verify`; say which parts of the matrix were not run.
- Issues, milestone and board match the work.
- Scratch files deleted; worktrees and branches this session created and merged are removed. Ask before removing any other worktree or branch.
- `learn` was run for any correction in this session.
- `superpowers:verification-before-completion` before saying "done".
