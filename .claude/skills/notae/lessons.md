# Lessons not yet confirmed

The `learn` command in `SKILL.md` appends here. One line per lesson, newest at the bottom:

`- YYYY-MM-DD: <rule, imperative> | why: <what went wrong or what the maintainer said> | source: <session date, issue, commit or quote>`

When a lesson comes up a second time, fold it into `SKILL.md` and delete its line here. Delete a line when the code or a newer decision makes it wrong.

- 2026-12-17: Tag a release only after reading a green CI conclusion in its own step; never chain `git tag` after a watch whose exit code is not checked | why: v0.22.1 was tagged on red CI and the tag had to be deleted | source: session 2026-12-17
- 2026-12-17: anything put to the maintainer for acceptance (agent choices, fix variants, "already as built") goes on an artifact board with real screenshots and mockups of each option, never only as a text list | why: the maintainer accepted agent choices from a text table, then said they must see screenshots and mockups | source: session 2026-12-17, "jak coś do akceptacji to muszę widzieć screenshot i mockupy w artefaktach"
- 2026-12-17: a test that measures timing, frame counts or pixels during a paused animation must be reliable in every browser the gates run, or that part is left out there; repeat new e2e tests 10× in the WebKit container before committing | why: three new 0.23.0 tests failed every time in WebKit and blocked the release; the maintainer said "don't write stupid ci tests if you know they might fail" | source: session 2026-12-17
