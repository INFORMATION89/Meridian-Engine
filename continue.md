# Meridian — what to do next

**Updated:** 2026-11-29  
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
- **Next is M0.3** (verification foundation; tasks 14-17 done, task 18 done). The M0.3 spec is on `main` as a draft: `docs/specs/M0_3_VERIFICATION_FOUNDATION.md`. No M1 work (providers, algorithms) before M0.3 is approved.
- **Who is doing what (2026-11-29):** the "Meridian Sonnet" session has tasks 20 and 21, one PR each, with done tasks moved to `docs/history/` in task 21's PR. The "Opus tasks from continue.md" session reviews and merges those PRs, then does task 22 and drafts the plain-language summary for task 23. The owner approves M0.3 (task 23).
- PR #24 (KMP-NativeCoroutines Swift spike) is closed and kept as evidence; the Meridian-owned Swift facade replaced the need for it.
- Never verified: Android ARM64 runtime, physical Android/iOS devices, native desktop ABIs, mobile release-package notices.

## M0.2 tasks

All 13 tasks are done (2026-11-28). Their results are archived in `docs/history/CONTINUE_M0_2_TASKS_ARCHIVE.md`; do not read it unless you need old evidence.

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

### 17. Store issued forecast snapshots — done 2026-11-29 (merged; CI run 46204369971)
- **Built:** `engine/src/commonMain/kotlin/io/meridian/verification/` (`ForecastSnapshot.kt`, `ForecastSnapshotArchive.kt`): internal record contracts and an append-only in-memory archive on the M0.2 sample shape. Tests: `commonTest/.../ForecastSnapshotArchiveTest.kt` (all targets) and `desktopTest/.../CommittedSampleSnapshotTest.kt` (ingests the 21 committed Open-Meteo snapshots).
- **Darwin transport test (CI limitation fixed):** the old transport check used a refused port (`127.0.0.1:8766`), whose refusal NSURLSession sometimes delivered about 5 s late, after the probe's 5 s timeout (runs 46181727364 and 46203234843, 1 red in 5 Apple runs after the 5b settings). Replaced by a deterministic endpoint: `ci/fixture_server.py` `/drop` accepts the request and closes the connection without a response, and the Darwin test points at `127.0.0.1:8765/drop` with the same assertion and timeout (the Opus session's design). The refused-port case is dropped from the Darwin test; the Android and desktop consumers still use it and have passed.
- **Facts used:** Open-Meteo says hourly values are "an instantaneous value for the indicated hour" and that "some variables like precipitation are calculated from the preceding hour as an average or sum" (https://open-meteo.com/en/docs), so hour T precipitation is the interval [T-1h, T); the first step of a run has no value and is `Missing(NOT_PROVIDED)`.
- **Needs:** task 16 and the M0.2 result shape (done).
- **Do:** define the engine-neutral verification record contracts (spec section 9 step 1) and store issued forecast snapshots that keep their original issue, valid and lead times, using the M0.2 feature, series and sample shape. A stored snapshot is never silently replaced or revised, and a reanalysis or later forecast cannot stand in for it. Re-ingesting the same run is idempotent.
- **Done when:** deterministic offline tests show the times survive a round trip, a second ingest of the same run changes nothing, and an attempt to replace a snapshot fails or creates a new versioned record.

### 18. Observation quality control and matching — done 2026-11-29 (PRs #43, #44; follow-up: condition 9 kept as FLAGGED, `isd-qc-v2`)
- **Needs:** tasks 16 and 17.
- **Do:** implement the observation records and quality controls (spec section 4.1) and the forecast–observation matching rules (section 4.2). Both are deterministic and versioned. Every accepted, rejected and unmatched case carries a machine-readable reason.
- **Done when:** boundary and rejection-reason tests cover each rule, a rerun gives identical results, and the rule versions appear in the output.

### 19. [Opus] Design the chronological splits and leakage rules — done 2026-11-29
- **Result:** `docs/design/M0_3_SPLITS_AND_LEAKAGE.md`: as-issued boundary, a split manifest with a sealed held-out period that has not been downloaded (runs 27 July to 2 August 2025), common-case comparison, and the 21 tests task 20 implements.
- **Needs:** tasks 17 and 18.
- **Do:** design the "as of issue time" information boundary (spec section 5.1), the chronological splits with an untouched held-out period (5.2) and the fair-comparison rules (5.3). Write the test cases task 20 must implement.
- **Done when:** the design note is merged, with a test list for task 20.

### 20. Implement and test the leakage rules
- **Needs:** task 19.
- **Do:** implement task 19's design (`docs/design/M0_3_SPLITS_AND_LEAKAGE.md`): the as-issued boundary, `datasets/m0_3_mexico_sample/splits.json`, the held-out seal, the common-case intersection and diurnal persistence, with the test list in its section 4. Record the frozen `splits.json` SHA-256 here.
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
