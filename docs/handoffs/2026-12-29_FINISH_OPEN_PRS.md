# Finish the open pull requests, then P1 and A1

**Written:** 2026-12-29, after #101, #102 and #107 merged (`main` at `cb7e334`). Live GitHub state wins over this page.
**Replaces:** the board in the 2026-12-19 handoff (#108). The product plan is still [2026-12-21_ANDROID_PACKAGE_PLAN.md](2026-12-21_ANDROID_PACKAGE_PLAN.md).

Do the tasks in order. Merge only what the owner has approved in your session. When a pull request isn't approved, get it green, say so and go on. Mark a task done here when it finishes.

## Rules for every pull request here

- Merge with a merge commit, because several branches build on each other. Merge the current `main` into a branch before you merge that branch.
- `ci/loc_budget.txt` conflicts each time. Set it to the total `python3 ci/loc_budget.py` prints after the merge, and check that it grew only by the branch's own lines: #109 +32, #110 +368, #117 +953, #104 +408.
- #109, #110, #114, #116, #117, #118 and #106 had CI running or queued when this page was written. Read the result before changing anything. Rerun runner and dependency download failures with `gh run rerun <id> --failed`.
- On this Mac, set `JAVA_HOME=/opt/homebrew/opt/openjdk@21/libexec/openjdk.jdk/Contents/Home` and `ANDROID_HOME=$HOME/Library/Android/sdk`. Work outside Google Drive, in a git worktree.
- Leave `.codex-attachments/` and `app-icon.svg` in the owner's checkout alone.

## Tasks

| # | Model | Task | Done when |
|---|---|---|---|
| 1 | Sonnet | **Menu bar app.** #110 (place search), then #114 (Help button). #114 contains #110, so its diff shrinks to one commit. Take it out of draft. | Both are green, and merged if approved. |
| 2 | Sonnet | **CLI output, #109.** After #110 it conflicts in `Cli.kt` as well as the budget. Keep #110's saved-place commands and #109's column alignment and terminal styling. Run `:meridian-cli:test` and `:meridian-cli:detekt`. | Both features work, the tests pass, and it is merged if approved. |
| 3 | Opus | **Minified Android check, #118.** Commit `7f035ee` keeps the classes the test app calls. Read the API 29 and API 36 jobs. If they pass, link the run in the description and take it out of draft. If they fail, diagnose from that log. Do not keep Ktor, SQLDelight, serialization or Meridian's internals just to turn it green: if one breaks, the AAR needs a consumer rule. | The minified sample passes the contract tests on both API levels. |
| 4 | Sonnet | **Test an existing zip, #119.** Take it out of draft after #118. Both change `android-sample.yml` and merge cleanly today. | Green, and merged if approved. |
| 5 | Sonnet | **US alerts groundwork, #116.** The live check and fixtures. #117 builds on it. | Green, and merged if approved. |
| 6 | Opus | **Review US alerts, #117.** The title says "Opus review pending". Check the public types (`endsAtEpochMillis`, `AlertCoverage.PARTIAL`), storage and saved reads, cancellation, the shared request budget, and that a failed source never reads as "no alerts". Compare with U1 in `docs/specs/M3_ALERTS.md`. Fix what you find. | The review is posted and its findings are fixed or answered. The owner decides on the merge. |
| 7 | Sonnet | **Data reports, #105 and #106.** Reports, scripts and tests only. | Green, and merged if approved. |
| 8 | Opus | **Blend report, #104.** Change its base to `main`. Resolve `ci/loc_budget.txt`, `continue.md` and `docs/ROADMAP.md`. Run `:tools:verification:test`, `:engine:desktopTest` and `:engine:detekt`. Changing the base may not start CI, but the push does. Do not change how the blend handles wind. | Green against `main`, and merged if approved. |
| 9 | Opus | **Wind proposal, #120.** Review it, resolve `docs/handoffs/2026-12-21_ANDROID_PACKAGE_PLAN.md`, and correct the line that says #118 is parked. Explain the proposal to the owner in plain words. | The review is posted. The owner decides on the proposal. |
| 10 | Sonnet | **Shared agent rules, #121.** It merges cleanly after the others. If it merges, follow the new `AGENTS.md` from then on. | Green, and merged if approved. |
| 11 | Sonnet | **API change check, A1.5** in the Android plan. New pull request. Stop and ask if it needs a new dependency. | Changing a public signature fails CI until its dump is updated. |
| 12 | Sonnet | **Close P1**, steps P1.4, P1.6 and P1.7 in the Android plan. Build the menu bar app from `main` and give the owner the zip and the five-step check. | The owner has the zip. P1 closes after the owner's report. |

## State on 2026-12-30

Checked by Claude Opus 5.5 against live GitHub state.

- **Done:**
  - 1: #110 and #114 merged.
  - 2: #109 merged.
  - 3: #118 merged.
  - 7: #105 and #106 merged.
  - 8: #104 merged.
  - 10: #121 merged.
- **Green, waiting for the owner's merge:**
  - 4: #119.
  - 5: #116. One duplicate job was cancelled; the rest passed.
  - 11: #126.
- **6, done:** the [Opus review of #117](https://github.com/INFORMATION89/Meridian-Engine/pull/117#issuecomment-8217443070) is posted.
  - Commit `8a81ee2` fixes a timeout that showed as "rate limited" for two minutes.
  - Two judgment calls are listed in the review for the owner.
  - It is still a draft and needs `main` merged in before it merges.
- **9, done:** the [Opus review of #120](https://github.com/INFORMATION89/Meridian-Engine/pull/120#issuecomment-8217469343) is posted.
  - `main` is merged into #120.
  - Commit `c92365e` brings the Android plan's status up to date.
  - The owner decides on the wind proposal.
- **12, P1.4 done:** the menu bar app was built from `main` at `5a42c3e`.
  - The preview checks passed, with CLI 0.1.0 packaged locally on macOS arm64.
  - The zip (`a5ef178d…`) went to the owner with the five-step check.
  - P1.6 and P1.7 wait for the owner's report (P1.5).

## Only the owner

- Check the menu bar app on the Mac (P1.5).
- Approve the tag `v0.1.0-alpha.1` after tasks 3, 4, 6 and 11 (A1.8). An agent then checks the exact zip (A1.9).
- Decide on #117, the wind proposal in #120, and closing #108, which this page replaces.

The phone test (A1.2) is done: all four checks passed on a Pixel 7 with Android 18 Beta 1, recorded on #103. Repeat it only if task 3 changes the engine AAR.

## Not in this batch

The final release review and v0.1.0 (tasks 39 to 41 in `continue.md`) wait for this work.
