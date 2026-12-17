## Agent skills

### Issue tracker

Issues live as GitHub Issues, managed with `gh`. See `docs/agents/issue-tracker.md`.

### Triage labels

Use `needs-triage`, `needs-info`, `ready-for-agent`, `ready-for-human`, and `wontfix`. See `docs/agents/triage-labels.md`.

### Domain docs

Use the single-context root `GLOSSARY.md` and `docs/adr/` layout. See `docs/agents/domain.md`.

## Skills to use in this repo

Use these every time the task matches, so each session works the same way.

| Task | Skill(s) |
|---|---|
| Any Notae task, first: status, where to start, web deploy, the schola library, Play steps, house rules, and `learn` when the maintainer corrects the work | `notae` |
| A new feature or behaviour change | `superpowers:brainstorming` → `superpowers:writing-plans` → `superpowers:subagent-driven-development` (worktrees, parallel where independent) → `superpowers:finishing-a-development-branch` |
| Open design questions before a plan | `mattpocock-skills:grilling` |
| Code: features and fixes | `superpowers:test-driven-development`; `superpowers:systematic-debugging` for bugs |
| Checking any UI change on the tablet and phone emulators (motion frame by frame, the web app on phone, tablet and desktop), with `impeccable`, `unslop-anything` and `jury` | `notae-ui-verify` |
| Compose APIs, Material 3 motion, adaptive layout | `compose-expert` |
| Where a symbol is defined, who calls it, what a file holds (Rust, Kotlin, Svelte, TS) | `graphify` CLI: `graphify update .` (offline, ~20 s), then `graphify def|callers|callees|outline|importers <name>`; free-text `graphify query` is weaker, check its answer with `rg` |
| A list of bugs or findings to fix, or sweeping solved issues | `notae-fix-batch` |
| Dependabot, dependency or SDK bumps | `notae-deps-bump` |
| Cutting a release (GitHub and Play internal), the local CI runner | `notae-release` |
| Compose and Android specifics | `android-skills:*` (`adaptive`, `navigation-3`, `edge-to-edge`, `jetpack-compose-performance`) |
| Before claiming work is done | `superpowers:verification-before-completion` |
| The server side of the library link (files.c2yz.com, czyz.icu) | `c2yz-infra` |

The project skills live in `.claude/skills/`. The schola library has its own list in `schola/AGENTS.md`.

## Engineering standards

Use the workspace-pinned Rust 1.98.1 toolchain. Run the quality gates with `scripts/check.sh` (`fast` while working, `full` before merging; the gates are listed in `docs/engineering-standards.md`). GitHub CI runs the same gates plus a 16 KB alignment check. Releases are built by `.github/workflows/release.yml` from a pushed `vX.Y.Z` tag (`docs/android-release.md`). Production code must avoid unchecked `unwrap`/`expect`; the test suite may use them for fixtures and assertions. Keep `unsafe` forbidden; no crate has an exception (the Kotlin app reaches the Rust core through UniFFI).

Use Conventional Commits: `<type>(optional-scope): imperative summary` (for example, `fix(search): preserve result panel height`). No mandatory Git hook is installed.
