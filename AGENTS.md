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
| A list of bugs or findings to fix, or sweeping solved issues | `notae-fix-batch` |
| Dependabot, dependency or SDK bumps | `notae-deps-bump` |
| Cutting a release (GitHub and Play internal), the local CI runner | `notae-release` |
| Compose and Android specifics | `android-skills:*` (`adaptive`, `navigation-3`, `edge-to-edge`, `jetpack-compose-performance`) |
| Before claiming work is done | `superpowers:verification-before-completion` |
| The server side of the library link (files.c2yz.com, czyz.icu) | `c2yz-infra` |

The project skills live in `.claude/skills/`. The schola library has its own list in `schola/AGENTS.md`.

## Engineering standards

Use the workspace-pinned Rust 1.98.1 toolchain. Run the quality gates with `scripts/check.sh` (`fast` while working, `full` before merging; the gates are listed in `docs/engineering-standards.md`). GitHub runs no gates: pushing a `v*` tag runs `scripts/check.sh full` here first (`scripts/pre-push-gates.sh` as the pre-push hook; install it with `ln -sf ../../scripts/pre-push-gates.sh .git/hooks/pre-push`). Releases are built by `.github/workflows/release.yml` from a pushed `vX.Y.Z` tag (`docs/android-release.md`). Production code must avoid unchecked `unwrap`/`expect`; the test suite may use them for fixtures and assertions. Keep `unsafe` forbidden; no crate has an exception (the Kotlin app reaches the Rust core through UniFFI).

Use Conventional Commits: `<type>(optional-scope): imperative summary` (for example, `fix(search): preserve result panel height`). No mandatory Git hook is installed.

## graphify

This project can have a knowledge graph at graphify-out/ (gitignored, local to each checkout; build it with `graphify update .`, offline, about 20 s). Local git hooks rebuild it after commits, checkouts and merges where `graphify hook install` was run. Free-text `graphify query` misses links between the Rust core and the apps more than the exact lookups do: check its answers with `rg`.

When the user types `/graphify`, use the installed graphify skill or instructions before doing anything else.

Rules:
- When graphify-out/graph.json exists, use the graph before your first grep, search or source-file read for a codebase question, and put this rule in every subagent prompt that explores code. For a precise structural lookup, run a terse `file:line` command — `graphify def NAME`, `graphify callers NAME` / `graphify callees NAME` (add `--depth 3` for callers of callers), `graphify chain FROM TO`, `graphify importers FILE`, `graphify tests NAME`, or `graphify outline FILE`; `callers` already cross-checks with rg, so do not grep again to confirm. Use `graphify query "<question>"` for a broad question about how a feature spans files. Read raw files only for the lines these commands point to. Use `graphify path "<A>" "<B>"` for relationships and `graphify explain "<concept>"` for focused concepts. When the answer is under a Markdown heading, `graphify section "<heading>"` prints that section's text, so the .md need not be opened. These return a scoped subgraph, usually much smaller than GRAPH_REPORT.md or raw grep output.
- Dirty graphify-out/ files are expected after hooks or incremental updates; dirty graph files are not a reason to skip graphify. Only skip graphify if the task is about stale or incorrect graph output, or the user explicitly says not to use it.
- If graphify-out/wiki/index.md exists, use it for broad navigation instead of raw source browsing.
- Read graphify-out/GRAPH_REPORT.md only for broad architecture review or when query/path/explain do not surface enough context.
- After modifying code, run `graphify update .` to keep the graph current (AST-only, no API cost).
