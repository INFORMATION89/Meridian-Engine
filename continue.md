# Meridian — what to do next

**Updated:** 2026-11-28  
**Milestone now:** M0.2 public API and storage contracts. After it: M0.3 verification foundation. M1 (first real weather provider) needs both approved.  
This file is the task list. Do the tasks in order unless a task says it can run in parallel. Live GitHub state wins over this file; update this file when a task finishes.

## Models

- **Sonnet** does every task unless it is marked **[Opus]**.
- **[Opus]** tasks need Opus. If Opus is unavailable, Sonnet may do it and the PR title says "Opus review pending".
- A Sonnet task switches to Opus if it turns out to change a public type, cancellation or concurrency rules, or storage atomicity, or if a failure survives two diagnoses. Say so in the PR.
- **Owner** tasks are decisions only you make. No agent approves, merges or adds a dependency.

## How to start a session

Use the **Meridian-Engine** cloud environment (it allows `dl.google.com` for Android builds). Paste:

```text
Repository: INFORMATION89/Meridian-Engine. Read AGENTS.md, then continue.md. Do task <N> only.
Open the PR with .github/pull_request_template.md, push in 1-3 commits, and finish with the AGENTS.md report.
```

Every commit ends with the model's `Co-Authored-By` and `Claude-Session` lines, and every PR fills in the `## Model` section.

## Where things stand

- `main` has the M0.1 platform proof only.
- **PR #20** holds all M0.2 code (`engine/.../contractspike/WeatherContractSpike.kt` and tests). It has a merge conflict in `PLAN.md`, so CI has not run on its latest fix (`ffae2e6`).
- **PR #20 is the only open PR.** Everything else was merged or closed on 2026-11-28.
- The two M0.2 designs are on `main` as proposals: `docs/design/M0_2_SAMPLE_PROVENANCE.md` (O1) and `docs/design/M0_2_LIFECYCLE_CANCELLATION.md` (O2). Their decisions still need your answers (task 1).
- The M0.3 spec is on `main` as a draft: `docs/specs/M0_3_VERIFICATION_FOUNDATION.md`.
- PR #24 (KMP-NativeCoroutines Swift spike) is closed and kept as evidence for task 7.
- Never verified: Android ARM64 runtime, physical Android/iOS devices, native desktop ABIs, mobile release-package notices.

## M0.2 tasks

### 1. Owner: decide the two designs
- **Do:** answer the decision lists in `docs/design/M0_2_SAMPLE_PROVENANCE.md` section 11 and `docs/design/M0_2_LIFECYCLE_CANCELLATION.md` section 8: approve, change or reject each item. Tell a Sonnet session your answers; it records them in both docs, changes "Status: design proposal" to "Status: approved" with any changes, and opens one PR.
- **Done when:** that PR is merged.
- Can run in parallel with tasks 2 and 3.

### 2. Get PR #20 building again
- **Do:** on PR #20's branch (`docs/m0-2-api-storage-proposal`), merge `origin/main` (no rebase, no force-push). Resolve `PLAN.md` by keeping main's section 16 and re-adding the M0.2 lines main lacks. Change no code. Push and wait for all 5 CI jobs.
- **If the Apple/iOS job fails:** find the failing Swift test and why. Fix the cause without skipping or weakening any test. After two failed diagnoses, stop: the task goes to Opus.
- **Done when:** one fully green CI run on PR #20, and the PR description gives the root cause and the run link.

### 3. Dependency diagram
- **Do:** on a new branch from `main`, write `docs/evidence/M0.2-dependency-report/DIAGRAM.md` from the files already in that folder. Show that the engine depends on no Solstice code, UI framework, hosted service or AI. Add a short table of Android, iOS and JVM interop limits taken from the M0.1 results in `docs/evidence/MER-0.1-platform-validation.md`.
- **Done when:** the doc is merged and every arrow in it matches the generated report.
- Can run any time.

### 4. Freshness and offline behaviour
- **Needs:** tasks 1 and 2.
- **Do:** on PR #20, implement O2 design sections 6a (freshness and expiry), 6b (`StorageOption.none()` and `inMemory()`), 6d (stale limit measured from expiry, clock rule) and 6e (R1: report every storage problem; R2: normalise cache coordinates). Add tests F1–F11 from O2 design section 7, keeping and adapting the existing tests as that table says.
- **Done when:** all 5 CI jobs pass, and test F8 (offline through the public API) runs in the JVM, Android and Swift consumers.

### 5. Engine lifecycle, concurrency and errors
- **Needs:** task 4.
- **Do:** on PR #20, implement O2 design sections 1 (close), 2 (features fetched concurrently), 4 (all-or-nothing writes), 5 (timeouts and the new error codes) and 6c (make `WeatherSource` and `WeatherClock` internal, and add `MeridianFixtures`). Add tests L1–L14.
- **Done when:** all 5 CI jobs pass, and no consumer uses `WeatherSource` directly.

### 6. Java and Android cancellation
- **Needs:** task 5.
- **Do:** on PR #20, add `fetchAsync(): CompletableFuture<WeatherResult>` for JVM and Android callers (O2 design section 3). Add tests L15 (desktop consumer) and L16 (Android consumer).
- **Done when:** both tests pass in CI.

### 7. Swift cancellation facade
- **Needs:** task 5. Can run in parallel with task 6.
- **Do:** on PR #20, build the Meridian-owned cancellable handle (O2 design section 3.1, option C): a small Kotlin `iosMain` function returning a `Cancellable`, plus a Swift `async throws` wrapper. Add test L17, modelled on PR #24's cancellation test.
- **If L17 fails twice:** stop. **[Opus]** diagnoses. If it still fails, the owner decides whether to adopt KMP-NativeCoroutines (PR #24).
- **Done when:** L17 passes on the Apple CI job.

### 8. Per-sample time and provenance
- **Needs:** tasks 1 and 5.
- **Do:** on PR #20, replace `WeatherFeatureData` with the approved shape from the O1 design (feature → series → sample with shared provenance). Update the fixtures and all three consumers. Add tests 1–9 from O1 design section 10.
- **Done when:** all 5 CI jobs pass, and no public `data class` remains in the contract.

### 9. Update the spec to match what was built
- **Needs:** task 8.
- **Do:** on PR #20, update `docs/specs/M0_2_PUBLIC_API_STORAGE.md` and `docs/recommendations/M0_2_PUBLIC_API_STORAGE_PROPOSAL.md` to the approved designs, including the public type sketch. Update `PLAN.md` section 16. Documentation only.
- **Done when:** the spec, proposal and code describe the same types and behaviour.

### 10. [Opus] Decision register
- **Needs:** task 9.
- **Do:** on a new branch from `main`, write `docs/decisions/M0_2_DECISION_REGISTER.md`. It lists the six M0.2 decisions (spec section 8): request/result shape, error and partial-result boundary, cache/history categories and retention defaults (one per category, no single global value), pre-1.0 API versioning, persistence-schema versioning, and the Swift facade. For each, give a recommendation, the alternatives and the consequences, and mark which are already settled by tasks 1 and 7.
- **Done when:** the owner has answered every open item in the PR.

### 11. [Opus] Final review of PR #20
- **Needs:** tasks 2–10.
- **Do:** review PR #20's whole diff for correctness, hidden assumptions, missing boundary tests, privacy (no coordinates or secrets in problems or logs) and compatibility. Post findings as one PR review.
- **Done when:** the review is posted.

### 12. Fix the review findings
- **Needs:** task 11.
- **Do:** on PR #20, fix or answer every finding from task 11. Run the full CI and add the per-target results table that `AGENTS.md` requires to the PR description.
- **Done when:** every finding is fixed or answered, and CI is fully green.

### 13. Owner: approve M0.2
- **Do:** approve and merge PR #20 and the task 10 register.
- **Done when:** M0.2 is marked complete in `PLAN.md`.

## M0.3 tasks (after M0.2)

The detail comes from the draft M0.3 spec, `docs/specs/M0_3_VERIFICATION_FOUNDATION.md`. Each task below gets its full definition here once task 14 approves the spec.

14. **Owner:** review the draft M0.3 spec and approve it (change its status line from "Draft" to "Approved").
15. **[Opus]** Recommend the sample forecast and observation datasets and check their licences. Using a dataset is an owner decision.
16. Build a versioned sample dataset with provenance and an integrity manifest.
17. Store issued forecast snapshots that keep their original issue, valid and lead times, using the task 8 shape.
18. Observation quality control and forecast–observation matching: deterministic, versioned, and explaining accepted, rejected and unmatched cases.
19. **[Opus]** Design chronological splits and "as of issue time" rules that prevent data leakage.
20. Implement and test task 19's rules.
21. Run one offline baseline evaluation and report the metrics, sample counts, exclusions, coverage and uncertainty.
22. **[Opus]** Reproduce task 21's report independently from its documented inputs.
23. **Owner:** approve M0.3. Then M1's first provider can be planned.
