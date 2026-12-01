---
name: notae-fix-batch
description: Use when a list of Notae bugs, UI findings, review findings or screenshots needs to be turned into fixes - "turn those into issues and fix them", "fix with concurrent subagents", "which open issues are already solved", "close resolved issues", a bugfix or quality-of-life round before a patch or minor release.
---

# Fix a batch of Notae findings

The loop is findings → issues → parallel fixes in worktrees → merge → re-verify → summary → release on the user's OK. For bugfix, stability, performance and quality-of-life rounds, the user approves the spec and plan up front. Anything that changes product behaviour or design is still a STOP-and-ask.

## 1. Sweep the open issues first

`gh issue list --state open --json number,title,body,labels,milestone`. For each issue, check it against current `main` (code, tests, a device if needed). Close the ones already solved with `gh issue close <n> --comment "Fixed in vX.Y.Z by <sha>: …"`. Ask the user before closing anything that is only partly done.

## 2. One issue per finding

Each issue gets the screen, device and orientation, steps, expected and actual results, and a screenshot path or description. Apply the triage label (`docs/agents/triage-labels.md`), set the target milestone (`vX.Y.Z`), and set the board status to Ready (`docs/agents/issue-tracker.md`). Findings that share one root cause go into one issue.

## 3. Fix in parallel

Use `superpowers:subagent-driven-development`, one subagent per independent issue, each with `isolation: "worktree"`, at most around 4 at a time. Each brief carries:

- the issue number and body, and the files involved
- TDD: a failing test first (Kotlin tests under `apps/notae-android/app/src/test`, Rust tests under `crates/*/tests`)
- the commit style: `fix(scope): …` with `Fixes #<n>`, no attribution trailer
- the gates: `scripts/check.sh fast`, plus `./gradlew testDebugUnitTest verifyRoborazziDebug` from `apps/notae-android` for UI work
- the rules: no new dependencies, no `unwrap` or `expect` in production code, no `unsafe`, and no Roborazzi re-records unless the change is meant to be visual

Fixes that touch the same file run one after another, not in parallel.

## 4. Merge and re-verify

Merge each branch into a `fix/<theme>` branch, or into main when the user works directly on main. Run `scripts/check.sh full` once on the result. Then run `notae-ui-verify` on every screen the batch touched, on both tablet and phone, and include its impeccable and unslop-anything pass.

## 5. Summary, then wait

| # | Issue | Fix (commit) | Test | Verified on device |
|---|---|---|---|---|

Also list what was not fixed and why. Then stop and wait for the user's OK before `notae-release`.

## Common mistakes

- Fixing first and filing the issues afterwards, which leaves no milestone trail for the roadmap.
- Running parallel subagents on the same Compose file, which causes merge conflicts in layout code.
- Calling the batch done after unit tests alone, without the device walkthrough.
