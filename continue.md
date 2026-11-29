# Meridian — what to do next

**Updated:** 2026-11-28  
**Milestone now:** M0.2 public API and storage contracts. After it: M0.3 verification foundation. M1 (first real weather provider) needs both approved.  
This file is the task list. Do the tasks in order unless a task says it can run in parallel. Live GitHub state wins over this file; update this file when a task finishes.

## Models

- **Sonnet** does every task unless it is marked **[Opus]**.
- **[Opus]** tasks need Opus. If Opus is unavailable, Sonnet may do it and the PR title says "Opus review pending".
- Implementing an approved design is Sonnet work, even when it touches cancellation or concurrency; escalate only for changes beyond the approved design.
- A Sonnet task switches to Opus if it turns out to change a public type, cancellation or concurrency rules, or storage atomicity, or if a failure survives two diagnoses. Say so in the PR.
- **Owner** tasks are product decisions only you make. The owner doesn't code: the agent makes every technical decision itself and records why. It asks the owner only big product, privacy, legal or cost questions, in plain language with pros, cons and a recommendation. No agent merges or adds a new dependency without the owner's OK.

## How to start a session

Use the **Meridian-Engine** cloud environment (it allows `dl.google.com` for Android builds). Paste:

```text
Repository: INFORMATION89/Meridian-Engine. Read AGENTS.md, then continue.md. Do task <N> only.
Open the PR with .github/pull_request_template.md, push in 1-3 commits, and finish with the AGENTS.md report.
```

Every commit ends with the model's `Co-Authored-By` and `Claude-Session` lines, and every PR fills in the `## Model` section.

**Guardrail:** do not push to a pull request while a platform CI run is in progress, unless the push fixes that run. Every push to PR #20, even a documentation-only one, starts a full run and cancels the one in progress, because GitHub checks the markdown-only path filter against the whole pull request. Plan changes, then push code and docs together in one push.

## Where things stand

- **M0.2 is done.** The owner approved it on 2026-11-28 and PR #20 is merged into `main` as `e351be1`. `main` has the M0.1 platform proof, the M0.2 contract spike (`engine/.../contractspike/`, behind the `@ExperimentalWeatherContractSpike` marker), the O1 and O2 designs, the decision register ([PR #37](https://github.com/INFORMATION89/Meridian-Engine/pull/37)) and ADR-0004.
- Owner decisions (2026-11-28): weather sources come only from Meridian, with no plug-ins from apps in v1; nothing is saved on the device unless the app turns it on; 30 days of forecast, observation and learning history.
- **Next is M0.3** (verification foundation, task 14: the owner's approval of the M0.3 plan). The M0.3 spec is on `main` as a draft: `docs/specs/M0_3_VERIFICATION_FOUNDATION.md`. No M1 work (providers, algorithms) before M0.3 is approved.
- PR #24 (KMP-NativeCoroutines Swift spike) is closed and kept as evidence; the Meridian-owned Swift facade replaced the need for it.
- Never verified: Android ARM64 runtime, physical Android/iOS devices, native desktop ABIs, mobile release-package notices.

## M0.2 tasks

### 1. Decide the two designs — done 2026-11-28
- Recorded in O1 design section 11 and O2 design section 8.

### 2. Get PR #20 building again — done 2026-11-28
- **Result:** all 5 jobs green on `161bcd6`: [run 46175663626](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46175663626). Root cause: `localhost` resolving to `::1` (the fixture server is IPv4-only), plus a first-request delay of 2.5 s or more in a fresh simulator process (the warm-up needed 3 attempts, 9.7 s), absorbed by the bounded warm-up. The reason for the delay is not explained.
- The notes below are kept as history.
- **Needs:** PR #34 merged first (it changes `PLAN.md` again; merging `main` before it means resolving twice).
- **Done when:** one fully green 5-job CI run on PR #20's head, and the PR description follows the template and gives the root cause with the run link.

**What is known (from CI run 46088942543, head `d138dca`, Apple job only):**
- `xcodebuild test` exited 65: 11 Swift tests ran with 4 failures. All Gradle/Kotlin tests passed, and the other 4 jobs passed.
- The failures are all **M0.1 Darwin probe tests** in `ios-consumer/Tests/MeridianSwiftConsumerTests/ProbeUseTests.swift`, not M0.2 contract code:
  - `testDarwinEngineMapsEmptyAndPartialResponses` got `TIMEOUT` instead of `EMPTY_RESPONSE` (34.9 s);
  - `testDarwinEngineMapsHttpAndMalformedResponses` failed both bare `XCTAssertTrue`s (10.1 s);
  - `testDarwinEngineMapsTimeoutAndTransportFailures` failed the transport assertion (37.6 s).
- These were the **first three network tests in alphabetical order**. Every network test after them passed, and the same tests passed in CI #266. So the likely cause is that requests stall for the first ~80 s of a fresh simulator test process. The fixture server's `BrokenPipe` errors fit this: the client had already given up before the server wrote headers.
- The partial-response URL used `localhost`, which went to `::1` and was refused (the server binds IPv4 only).
- Two tests took far longer than their 5 s `withTimeout` budgets. That suggests the Darwin request or `client.close()` does not end promptly after a timeout. This is a second suspect; it is not yet proven.
- Commit `ffae2e6` (already on the branch, never run in CI) adds a bounded 60 s warm-up in `setUp()` and switches `partial.json` to `127.0.0.1`.

**Update (2026-11-28), from fixing the same tests on `main` (PRs #34 and #35):**
- There were two causes. (1) `localhost` resolved to `::1`, which the IPv4-only fixture server refuses; switching to `127.0.0.1` fixed that (run 46158043170 was green). (2) Even with IPv4, the first Darwin request in a fresh simulator test process sometimes stalls past its timeout while later ones pass (run 46159079112). `main` now has the bounded one-time warm-up for this.
- PR #20's warm-up (`ffae2e6`) **does not compile**. The package uses Swift 6, which rejects `private static var fixtureWarmedUp`. `main` fixes it with `nonisolated(unsafe)` (PR #35). When you merge `main` in step 1, keep main's version of that line.
- Keep the diagnostics in step 2 anyway, so any remaining failure explains itself.

**Steps:**
1. **Merge.** `git fetch origin main docs/m0-2-api-storage-proposal && git checkout docs/m0-2-api-storage-proposal && git merge origin/main`. The only conflict is the `PLAN.md` section 16 status list: take main's side of that hunk completely (PR #20's old bullets there are out of date). Check that `grep -rn '<<<<<<<\|>>>>>>>' .` finds nothing.
2. **Add diagnostics in the same push**, so a red Apple run explains itself. Do not change any response or any expected value.
   - `ci/fixture_server.py`: prefix each log line with a millisecond wall-clock timestamp. Catch `BrokenPipeError`/`ConnectionResetError` around `send_response`/`end_headers` as well as the body write, and log `client gone before headers: <path>`.
   - `ProbeUseTests.swift`: replace each bare `XCTAssertTrue(try await IosKtorProbe.shared.verifyXFailure(url:))` with `XCTAssertEqual(try await IosKtorProbe.shared.fixtureFailureCode(url:timeoutMillis:), "<CODE>", "<what>")`, using the same URL, the same timeout (5 000 ms, and 50 ms for `/slow`) and the code that `verifyXFailure` checks. This is the exact comparison `verifyFixtureFailure` already makes, so the test stays as strict while showing the actual code. Also print how long each probe call took.
   - In the warm-up, print how many attempts it needed and how long they took.
3. **Check locally** (Linux): `./gradlew :engine:desktopTest :desktop-consumer:installDist` and `python3 -m py_compile ci/fixture_server.py`. The Swift tests run only on the Apple CI job.
4. **Push once** (no `[skip ci]`), then fix PR #20's description to the template headings (`## Task`, `## Model`, `## Summary`, `## Decisions`, `## Checks run`, `## Not run`, `## Limitations`, `## Sources consulted`). Otherwise the hygiene check fails. Keep the existing content under those headings.
5. **If all 5 jobs pass:** record the root cause in the PR description: a stall in a fresh simulator process, fixed by the warm-up, plus the `localhost`-to-`::1` issue. Include the warm-up attempt count from the log and the run link. Done.
6. **If Apple fails again,** read the new timestamps and codes, and pick the case that matches:
   - *Warm-up needed many attempts, or never succeeded:* the stall is real and longer or permanent. Check the Ktor Darwin engine's documented configuration (`HttpClient(Darwin) { engine { configureSession { … } } }`) for `waitsForConnectivity` and the session's timeouts, and set them explicitly in `IosKtorProbe` so a refused or unreachable connection fails fast.
   - *A call took much longer than its timeout:* `client.close()` or cancellation is slow on Darwin. Measure the time with and without `close()`, and fix the cause in `IosKtorProbe`/`FixtureHttpProbe`.
   - *The server logged the request late:* the problem is in the fixture server. Fix it there.
   - Run CI again after one fix.
7. **Stop rules:** never skip, disable or weaken a test, and never raise a timeout just to get green. After two failed diagnoses (two red Apple runs after step 4), stop and hand the task to **[Opus]** with both runs' evidence. If a fix would change public M0.2 types, cancellation semantics or storage behaviour, stop and hand it to Opus.

### 3. Dependency diagram — done 2026-11-28
- **Result:** `docs/evidence/M0.2-dependency-report/DEPENDENCY_BOUNDARIES.md` (on `main`). It covers both points: the engine depends on no Solstice code, UI framework, hosted service or AI (boundary-check table, from `engine-dependencies.txt`), and a table of Android, iOS and JVM interop limits from `docs/evidence/MER-0.1-platform-validation.md`. Its limits are stated there: 1,396 unresolved nodes in the Linux report, and `dependencyInsight` run for the desktop runtime classpath only.

### 4. Freshness and offline behaviour — done 2026-11-28
- **Result:** all 5 jobs green on `d6464fd`: [run 46177063391](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46177063391). F8 passed in the desktop consumer (Linux job), the Android emulator (10 tests) and Swift (12 tests, 0 failures). Cache coordinates round to 2 decimals (about 1.1 km) from `b7f1cbe`; that commit is not yet in a CI run. The Apple warm-up needed 5 attempts and 23 s in this run (1 attempt in run 46173922879, 3 in 46175663626), so the first-request delay varies a lot; the warm-up is bounded at 60 s.
- **Needs:** tasks 1 and 2.
- **Do:** on PR #20, implement O2 design sections 6a (freshness and expiry), 6b (`StorageOption.none()` and `inMemory()`), 6d (stale limit measured from expiry, clock rule) and 6e (R1: report every storage problem; R2: normalise cache coordinates). Add tests F1–F11 from O2 design section 7, keeping and adapting the existing tests as that table says.
- **Done when:** all 5 CI jobs pass, and test F8 (offline through the public API) runs in the JVM, Android and Swift consumers.

### 5. Engine lifecycle, concurrency and errors — done 2026-11-28
- **Result:** all 5 jobs green on `a470ef7`: [run 46179492566](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46179492566). Tests L1 to L6 and L9 to L13 are new; L7, L8 and L14 are the kept tests; L12 adapts the redaction test (unexpected exceptions are now `INTERNAL_ERROR`). `WeatherSource` and `WeatherClock` are internal and no consumer uses them. The engine has no public constructor now; consumers get engines from `WeatherContractDemo.createEngine()` and `MeridianFixtures.engine(...)`. The fixture source is not yet closed by consumers' calls beyond `close()`; the real HTTP client ownership comes with M1.
- **Needs:** task 4.
- **Do:** on PR #20, implement O2 design sections 1 (close), 2 (features fetched concurrently), 4 (all-or-nothing writes), 5 (timeouts and the new error codes) and 6c (make `WeatherSource` and `WeatherClock` internal, and add `MeridianFixtures`). Add tests L1–L14.
- **Done when:** all 5 CI jobs pass, and no consumer uses `WeatherSource` directly.

### 5b. Darwin warm-up: try the documented session settings, and fail loudly — done 2026-11-28
- **Result (run 1 of 2):** setting `waitsForConnectivity = false` and an empty `connectionProxyDictionary` in the probe client changed the numbers a lot. Warm-up needed 1 attempt in 142 ms (earlier runs: 1 to 5 attempts, 1.2 s to 23.3 s). A refused connection reached the client immediately (it took about 15 s before, run 46181727364). The whole Swift suite ran in 0.33 s (earlier 11 s to 70 s). All 5 jobs green: [run 46182928247](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46182928247). The warm-up now `XCTFail`s with attempt timings after 60 s.
- **Likely cause (not proven):** system proxy discovery or waiting for connectivity on the CI simulator. The loopback fixtures never need either. Only the settings are changed together, so which one matters is unknown.
- **Run 2 of 2:** [run 46184658210](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46184658210): warm-up 1 attempt in 264 ms, whole suite (15 tests) in 0.8 s. Both runs with the new settings agree (142 ms and 264 ms, against 1.2 s to 23 s before). Task 5b is done. Which of the two settings matters is still unknown (they were changed together); only worth testing if the proxy setting ever needs to be dropped from the probe.
- **Original text:**
- **Needs:** task 5.
- **Do:** (a) in `IosKtorProbe`, try the documented Darwin engine session settings (`HttpClient(Darwin) { engine { configureSession { ... } } }`): set `waitsForConnectivity = false` explicitly and check `timeoutIntervalForRequest`. Measure the warm-up attempts over 2 CI runs against today's baseline (1, 3 and 5 attempts; up to 23.3 s of the 60 s bound). (b) Whatever the outcome, make the warm-up fail loudly: if 60 s pass without a good response, `XCTFail` with the attempt timings, instead of carrying on into confusing test failures. (c) If the cause is still unexplained after (a), record it in the PR and here as a known CI limitation of the simulator, with the measured numbers. That is acceptable; do not spend more time on it.
- **Done when:** the warm-up fails loudly, and the measured attempts are recorded.

### 6. Java and Android cancellation — done 2026-11-28
- **Result:** all 5 jobs green on `4c26b3d`: [run 46180687652](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46180687652). L15 runs in the desktop consumer (Linux and Windows jobs) and L16 in the Android instrumentation test. `fetchAsync(engine, request)` is in `FetchAsync.kt`, duplicated in the desktop and Android source sets because the two JVM targets share no intermediate source set. Consumers observe a source call through the new `FixtureObserver` and the `SOURCE_WAITS_UNTIL_CANCELLED` scenario.
- **Needs:** task 5.
- **Do:** on PR #20, add `fetchAsync(): CompletableFuture<WeatherResult>` for JVM and Android callers (O2 design section 3). Add tests L15 (desktop consumer) and L16 (Android consumer).
- **Done when:** both tests pass in CI.

### 7. Swift cancellation facade — done 2026-11-28
- **Result:** option C works, no new dependency. All 5 jobs green on `b2f43c8`: [run 46182928247](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46182928247); L17 (`testSwiftTaskCancellationReachesTheKotlinSourceCall`) and the closed-engine test passed. The run before it ([46181727364](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46181727364), head `2894b48`) was red only because of two M0.1 Darwin probe tests (see 5b), while L17 passed there too. Swift side: `fetchWeather(engine:request:)` in `ios-consumer/Sources/MeridianSwiftConsumer/MeridianFetch.swift`; Kotlin side: `MeridianSwift.fetch` in `engine/src/iosMain/.../SwiftFacade.kt`.
- **Needs:** task 5. Can run in parallel with task 6.
- **Do:** on PR #20, build the Meridian-owned cancellable handle (O2 design section 3.1, option C): a small Kotlin `iosMain` function returning a `Cancellable`, plus a Swift `async throws` wrapper. Add test L17, modelled on PR #24's cancellation test.
- **If L17 fails twice:** stop. **[Opus]** diagnoses. If it still fails, ask the owner in plain language whether to add the KMP-NativeCoroutines library (proven in PR #24). It is a new dependency.
- **Done when:** L17 passes on the Apple CI job.

### 8. Per-sample time and provenance — done 2026-11-28
- **Result:** all 5 jobs green on the first run of `fd3714b`: [run 46184658210](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46184658210). `WeatherFeatureData` is replaced by feature, series and sample with shared provenance (`SampleModel.kt`); no public `data class` remains (only the internal `FeatureCacheKey`). O1 tests 1 to 8 are in `SampleModelTest.kt`; test 9 (read one sample's valid time, value and provider id) runs in the desktop consumer, the Android instrumentation test and Swift. Apple suite: 15 tests, 0 failures.
- **Needs:** tasks 1 and 5.
- **Do:** on PR #20, replace `WeatherFeatureData` with the approved shape from the O1 design (feature → series → sample with shared provenance). Update the fixtures and all three consumers. Add tests 1–9 from O1 design section 10.
- **Done when:** all 5 CI jobs pass, and no public `data class` remains in the contract.

### 9. Update the spec to match what was built — done 2026-11-28
- **Result:** `docs/specs/M0_2_PUBLIC_API_STORAGE.md`, `docs/recommendations/M0_2_PUBLIC_API_STORAGE_PROPOSAL.md` and `PLAN.md` section 16 now describe the built result model, freshness states, lifecycle, errors, `StorageOption`, the Java and Swift cancellation facades and the evidence runs. The public API changelog is `docs/specs/M0_2_PUBLIC_API_CHANGELOG.md` (it includes the CI `changes` job).
- **Needs:** task 8.
- **Do:** on PR #20, update `docs/specs/M0_2_PUBLIC_API_STORAGE.md` and `docs/recommendations/M0_2_PUBLIC_API_STORAGE_PROPOSAL.md` to the approved designs, including the public type sketch. Update `PLAN.md` section 16. Documentation only.
- **Done when:** the spec, proposal and code describe the same types and behaviour.

### 10. [Opus] Decision register — done 2026-11-28
- **Result:** merged as [PR #37](https://github.com/INFORMATION89/Meridian-Engine/pull/37): `docs/decisions/M0_2_DECISION_REGISTER.md`. The owner chose 30 days of forecast, observation and learning history.
- **Needs:** task 9.
- **Do:** on a new branch from `main`, write `docs/decisions/M0_2_DECISION_REGISTER.md`. It covers the six M0.2 decisions (spec section 8): request/result shape, error and partial-result boundary, cache/history categories and retention defaults (one per category, no single global value), pre-1.0 API versioning, persistence-schema versioning, and the Swift facade. Decide each technical item and record the reason; mark the ones already settled by tasks 1 and 7. Bring the owner only the product items (how long each kind of data is kept on the device), in plain language with pros, cons and a recommendation.
- **Done when:** the register is merged with the owner's answers to the product items.

### 11. [Opus] Final review of PR #20 — done 2026-11-28
- **Result:** the review is posted on [PR #20](https://github.com/INFORMATION89/Meridian-Engine/pull/20) (at `f49833b`). Task 12 fixes its findings.
- **Needs:** tasks 2–10.
- **Do:** review PR #20's whole diff for correctness, hidden assumptions, missing boundary tests, privacy (no coordinates or secrets in problems or logs) and compatibility. Post findings as one PR review.
- **Done when:** the review is posted.

### 12. Fix the review findings — done 2026-11-28
- **Result:** all 5 jobs and the `changes` job green on `acb5d09`: [run 46199345067](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46199345067). Fixes: cancellation rule (a `CancellationException` from a source or store is rethrown only when the request itself was cancelled), `MeridianSwift.fetch` catches `Throwable`, `timeoutMillis` wording. L7 and L8 now cancel the caller for real (agreed with Opus). The per-target table is in the PR #20 description.
- **Needs:** task 11.
- **Do:** on PR #20, fix or answer every finding from task 11. Run the full CI and add the per-target results table that `AGENTS.md` requires to the PR description.
- **Done when:** every finding is fixed or answered, and CI is fully green.

### 13. Owner: approve M0.2 — done 2026-11-28
- **Result:** the owner approved M0.2 on 2026-11-28; PR #20 is merged as `e351be1`; M0.2 is marked complete in `PLAN.md` (section 16 and the milestone table).
- **Do:** the agent gives the owner a plain-language summary of what M0.2 delivers and its known limits. The owner says yes or no; on yes, the agent merges PR #20.
- **Done when:** M0.2 is marked complete in `PLAN.md`.

## M0.3 tasks (approved 2026-11-28; first region Mexico)

The detail comes from the approved M0.3 spec, `docs/specs/M0_3_VERIFICATION_FOUNDATION.md` (section 9 is the implementation sequence, section 10 the acceptance criteria). First variables: near-surface air temperature and precipitation, where the dataset supports compatible matching.

**Rules for every M0.3 task:**
- Offline and deterministic: the same inputs and parameters give the same bytes. No network access in tests.
- No live provider adapters and no general downloader. Only the one chosen sample is retrieved, by a short documented step.
- Large or restricted data stays out of Git. Commit only a small fixture the licence permits, with its provenance and terms recorded.
- Nothing adaptive is enabled: no blending, adaptive weights, corrections or local learning. AI is not needed to ingest, match, compute or reproduce.
- Tasks 16 onward depend on task 15's dataset choice and on the owner's yes to that dataset's licence.

### 14. Owner: approve the M0.3 plan — done 2026-11-28
- **Result:** the owner approved the plan and chose Mexico as the first region. The spec status line says so.

### 15. [Opus] Choose the datasets — done 2026-11-28
- **Result:** `docs/decisions/M0_3_DATASET_ADMISSION.md`. Forecasts: Open-Meteo Single Runs (ECMWF IFS, from 2024-03-14; CC BY 4.0, credit "Weather data by Open-Meteo.com"; a small extract may be committed). Observations: NOAA ISD Mexican stations (current records end August 2025). By owner decision these are **never committed**: they are downloaded by a documented step and pinned by an integrity manifest, and CI tests use synthetic observation fixtures.

### 16. Build the sample dataset — done 2026-11-28 ([PR #40](https://github.com/INFORMATION89/Meridian-Engine/pull/40), merged)
- **Result:** `datasets/m0_3_mexico_sample/` (README, `manifest.json`, `fetch.py`, offline tests). Issued forecasts: seven 00Z ECMWF IFS HRES single runs (14 to 20 July 2025), three points (Mexico City, Guadalajara, Veracruz), committed with the Open-Meteo credit. Observations: NCEI ISD data service files for the same stations, never committed, pinned by hash in the manifest (`fetch.py build` re-creates them; `verify` checks them offline). Synthetic observation fixture for tests. A CI job verifies the manifest offline.
- **Notes for later tasks:** the legacy path `www.ncei.noaa.gov/data/global-hourly/access/` now redirects to an AWS bucket that the environment does not allow; the NCEI data service API (`/access/services/data/v1`) on the allowed host is used instead. `single-runs-api.open-meteo.com` had to be added to the environment allowlist (done, with approval). ISD precipitation (`AA1`) appears only on some reports.
- **Needs:** task 15 and the owner's yes to the dataset's licence.
- **Do:** build a versioned sample of issued forecasts and observations for Mexico, with provenance and an integrity manifest (file hashes, dataset and schema versions, source and licence, retrieval date, row counts). Keep large or restricted files outside Git; commit only a fixture the licence allows.
- **Done when:** the manifest verifies offline, the licence and provenance are recorded, and a test fails if any file is changed.

### 17. Store issued forecast snapshots — in progress 2026-11-28
- **Built:** `engine/src/commonMain/kotlin/io/meridian/verification/` (`ForecastSnapshot.kt`, `ForecastSnapshotArchive.kt`): internal record contracts and an append-only in-memory archive on the M0.2 sample shape. Tests: `commonTest/.../ForecastSnapshotArchiveTest.kt` (all targets) and `desktopTest/.../CommittedSampleSnapshotTest.kt` (ingests the 21 committed Open-Meteo snapshots).
- **Darwin transport test (CI limitation fixed):** the old transport check used a refused port (`127.0.0.1:8766`), whose refusal NSURLSession sometimes delivered about 5 s late, after the probe's 5 s timeout (runs 46181727364 and 46203234843, 1 red in 5 Apple runs after the 5b settings). Replaced by a deterministic endpoint: `ci/fixture_server.py` `/drop` accepts the request and closes the connection without a response, and the Darwin test points at `127.0.0.1:8765/drop` with the same assertion and timeout (the Opus session's design). The refused-port case is dropped from the Darwin test; the Android and desktop consumers still use it and have passed.
- **Facts used:** Open-Meteo says hourly values are "an instantaneous value for the indicated hour" and that "some variables like precipitation are calculated from the preceding hour as an average or sum" (https://open-meteo.com/en/docs), so hour T precipitation is the interval [T-1h, T); the first step of a run has no value and is `Missing(NOT_PROVIDED)`.
- **Needs:** task 16 and the M0.2 result shape (done).
- **Do:** define the engine-neutral verification record contracts (spec section 9 step 1) and store issued forecast snapshots that keep their original issue, valid and lead times, using the M0.2 feature, series and sample shape. A stored snapshot is never silently replaced or revised, and a reanalysis or later forecast cannot stand in for it. Re-ingesting the same run is idempotent.
- **Done when:** deterministic offline tests show the times survive a round trip, a second ingest of the same run changes nothing, and an attempt to replace a snapshot fails or creates a new versioned record.

### 18. Observation quality control and matching
- **Needs:** tasks 16 and 17.
- **Do:** implement the observation records and quality controls (spec section 4.1) and the forecast–observation matching rules (section 4.2). Both are deterministic and versioned. Every accepted, rejected and unmatched case carries a machine-readable reason.
- **Done when:** boundary and rejection-reason tests cover each rule, a rerun gives identical results, and the rule versions appear in the output.

### 19. [Opus] Design the chronological splits and leakage rules
- **Needs:** tasks 17 and 18.
- **Do:** design the "as of issue time" information boundary (spec section 5.1), the chronological splits with an untouched held-out period (5.2) and the fair-comparison rules (5.3). Write the test cases task 20 must implement.
- **Done when:** the design note is merged, with a test list for task 20.

### 20. Implement and test the leakage rules
- **Needs:** task 19.
- **Do:** implement task 19's rules: the as-issued input boundary and the chronological splits.
- **Done when:** offline tests prove that information after a forecast's issue time cannot enter its input set and that the held-out period stays untouched, and a deliberately leaking example is caught.

### 21. Run one baseline evaluation
- **Needs:** tasks 18 and 20.
- **Do:** run one offline baseline evaluation with the metrics the spec defines (sections 6 and 7). Report the sample counts, exclusions, coverage, uncertainty and stratified results, plus what is not measured. Produce the report with one documented command and record the artefact manifest, parameters and versions. Keep every adaptive method disabled.
- **Done when:** the report is reproducible from the documented inputs, code and parameters (a rerun gives identical output), and it states its limits plainly.

### 22. [Opus] Reproduce the baseline independently
- **Needs:** task 21.
- **Do:** reproduce task 21's report from its documented inputs, code and parameters only.
- **Done when:** the result matches, or every difference is explained and fixed.

23. **Owner:** approve M0.3 from a plain-language summary. Then M1's first provider can be planned.

## First release: v0.1 (M1, plus parts of M2 and M5)

**Owner goal (2026-11-28):** a **command-line tool (CLI)** with **Open-Meteo** working, plus a **second free source**, so that blending can be tested with real data. Meridian is **open source and free only**: no paid product, paid tiers or paid services. Sources need terms that allow free, non-commercial, open-source use, and each source's licence, terms and free limits are explained to the owner in plain language for a yes or no before it is used.

**Scope of v0.1:** current, hourly and daily forecasts for any place, from two free sources, with each source shown separately and an equal-weight blend with its spread. It runs as a desktop CLI on Windows, macOS and Linux. **Not in v0.1:** official alerts (M3), station observations shown to users (M4), learning or skill weights (M7), mobile app packages, persistent on-device storage (unless task 28 shows the CLI needs it), radar.

**Rules for every release task:**
- Real network calls happen only in the adapters and in task 30's manual smoke check. Every automated test runs offline on recorded fixtures.
- **HTTP client rule (decided 2026-11-28 by Opus):** the real HTTP client keeps using the system proxy settings, because users behind a proxy would otherwise get no weather. Copy only `waitsForConnectivity = false` from the Darwin probe (fail fast when offline; Meridian's own cache handles offline). The empty `connectionProxyDictionary` stays in the test probe client only.
- Each source's credit is shown wherever its values appear (Open-Meteo: "Weather data by Open-Meteo.com", linked, CC BY 4.0).
- Stay inside free limits: a per-source request budget stops calls before the limit, and responses are cached by the M0.2 rules.
- No AccuWeather or other source code before the owner's yes in task 33.

### M1: first forecast path (Open-Meteo)

### 24. [Opus] Refresh and approve the M1 spec
- **Needs:** M0.3 approved (task 23).
- **Do:** update `docs/specs/M1_FORECAST.md`: re-check Open-Meteo's forecast endpoint, variables, units, weather codes, errors and terms; map every field onto the M0.2 sample model; fix the request budget and cache rules; and define the CLI (commands, flags, text and JSON output, exit codes, where the credit appears). Bring the owner only product questions (for example what the CLI shows by default), in plain language.
- **Done when:** the spec is marked approved and the owner has answered any product questions.

### 25. Open-Meteo adapter
- **Needs:** task 24.
- **Do:** build the internal Open-Meteo `WeatherSource`: a real Ktor client per platform following the HTTP client rule, mapping into the M0.2 feature, series and sample shape (units, weather codes, nulls become `Missing`, interval precipitation), typed errors (HTTP, 429 with bounded backoff, timeouts, invalid responses), the request budget, and provenance with the credit. Add kotlinx-datetime as an internal dependency for daily bounds in the place's time zone (already approved for M1), with its version and licence recorded.
- **Done when:** the adapter passes the task 26 tests on every target.

### 26. Recorded fixtures and offline tests
- **Needs:** task 25 (can be built alongside it).
- **Do:** record the fixtures in the M1 spec once (Mexico City, Berlin across a daylight-saving change, New York, Sydney, Tromsø in June, a response with nulls, an HTTP 400), with their provenance, and write the spec's tests: every unit conversion and weather-code row, hours aligned across daylight saving, daily dates in the place's zone, nulls kept as missing, unexpected units become problems, errors and timeouts become problems, stale cache marked stale, the budget guard stops at its limit.
- **Done when:** all tests pass offline on the full CI matrix.

### 27. Public engine factory
- **Needs:** task 25.
- **Do:** add the real way to create an engine (for example `MeridianEngine.create(config)`), with the configured sources and a `StorageOption`, replacing demo-only creation for real use. Keep the experimental marker and record the change in the API changelog.
- **Done when:** JVM, Android and Swift consumers get an Open-Meteo forecast from fixtures through the public factory.

### 28. The CLI
- **Needs:** tasks 24 and 27.
- **Do:** add a `meridian-cli` JVM module: `meridian forecast` for a latitude and longitude, with current, hourly and daily views, text and JSON output, the source credit on every output, clear plain-language errors, and documented exit codes. Package it for Windows, macOS and Linux with the existing jpackage setup.
- **Done when:** CI builds and runs the packaged CLI on all three desktop systems against fixtures, and the output matches recorded examples.

### 29. Real persistent cache for the CLI (only if task 24 says the CLI needs it)
- **Needs:** task 24's decision.
- **Do:** if the CLI should work offline between runs, build the optional SQLDelight store behind the internal storage interface, following the O2 atomicity rules and the decision register's retention defaults. The CLI turns it on explicitly.
- **Done when:** atomicity, migration and retention tests pass, or task 24 records that v0.1 doesn't need it.

### 30. Live smoke check
- **Needs:** task 28.
- **Do:** one documented manual run of the packaged CLI against the real Open-Meteo API on each desktop system, within the free limits. It is not part of CI.
- **Done when:** the results are recorded in the PR, including anything that differs from the fixtures.

### 31. [Opus] Review M1
- **Needs:** tasks 25–30.
- **Do:** review the whole M1 diff: correctness, provider-terms compliance, privacy (no coordinates or keys in logs or problems), and compatibility.
- **Done when:** the review is posted and its findings are fixed or answered.

### 32. Owner: approve M1
- **Do:** the agent gives the owner a plain-language summary and a way to try the CLI. On yes, the agent merges.

### Second source and blending (parts of M2 and M5)

### 33. [Opus] Choose the second free source
- **Needs:** can start any time after task 24.
- **Do:** compare free candidates such as AccuWeather's free tier, MET Norway (Yr), and a second model from Open-Meteo. Check terms (free and non-commercial use, caching, redistribution, keys, rate limits), Mexico coverage, and **independence**: a source fed by the same model as the first adds little to a blend. Explain the options to the owner in plain language with pros, cons and a recommendation.
- **Done when:** the owner has chosen, and an admission record like `docs/decisions/M0_3_DATASET_ADMISSION.md` is merged.

### 34. Second source adapter
- **Needs:** task 33.
- **Do:** the same as tasks 25 and 26 for the second source, including its fixtures, credit and limits. If it needs an API key, the user supplies it through configuration and it is never stored in the repository.
- **Done when:** its tests pass on the full matrix.

### 35. Source catalog and fallback (M2 slice)
- **Needs:** task 34.
- **Do:** let the engine hold several sources: enable or disable each one in the configuration, per-source limits, request planning, and fallback when one fails, with the reasons exposed (spec `docs/specs/M2_PROVENANCE.md`). Each value keeps its own source in its provenance.
- **Done when:** tests cover one source failing, both failing, rate limits, and partial success.

### 36. [Opus] Blend design for v0.1
- **Needs:** task 35.
- **Do:** refresh `docs/specs/M5_BLEND.md` for v0.1: equal weights only, wind blended through its u and v components, daily values made from blended hours, spread (range and standard deviation), and model agreement that is never called a probability. Decide with the owner whether the CLI shows the blend by default or only on request.
- **Done when:** the design is approved.

### 37. Blend and spread
- **Needs:** task 36.
- **Do:** implement task 36 with the M5 spec's tests (the hand-worked blend, wind at 350° and 10° blending to 0°, missing hours renormalising, agreement versus probability, spread) and per-sample contributors in the provenance. Add the CLI blend view showing contributors and spread.
- **Done when:** tests pass on the full matrix.

### 38. Compare the blend fairly
- **Needs:** task 37 and M0.3 done.
- **Do:** use the M0.3 harness to compare the blend with each source on the Mexico sample, extending the sample with the second source if its terms allow. Report gains and losses honestly, with sample sizes. A small sample can't prove the blend is better, and the report must say so.
- **Done when:** the report is merged and reproducible.

### 39. [Opus] Final release review
- **Needs:** tasks 31–38.
- **Do:** review the whole release: licences and credits, privacy, the README, and known limits.
- **Done when:** the findings are fixed or answered.

### 40. Release preparation
- **Needs:** task 39.
- **Do:** version 0.1.0, changelog, a CLI usage README, the notice files with every source credit and dependency licence, CI-built packages for Windows, macOS and Linux, and a draft GitHub release. Nothing is published.
- **Done when:** the draft release and packages exist and pass a last smoke check.

### 41. Owner: approve and publish v0.1.0
- **Do:** the agent summarises the release in plain language. On yes, the agent publishes the GitHub release. Publishing is the owner's decision only.
