# Meridian — what to do next

**Updated:** 2026-12-02  
**Milestone now:** M1 live verification, with M2 source selection in design review. M1 tasks 24–28 are merged. Task 30 needs the Windows and macOS live runs (task 30b). Task 35 needs the platform run for task 34 (task 34b) and an Opus contract review. Tasks 30b and 34b can be done by any model, including ChatGPT.  
This file is the task list. Do the tasks in order unless a task says it can run in parallel. Live GitHub state wins over this file; update this file when a task finishes.

## Models

- **Sonnet** does every task unless it is marked **[Opus]**.
- **ChatGPT (Codex)** may do any task marked **[Any model]**, and any Sonnet task, under the same rules. It fills in the PR's `## Model` section and never does **[Opus]** or **Owner** tasks.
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
- **M0.3 is done** (tasks 14-23; owner approved 2026-11-29). **M1 tasks 25-28 are done** (PRs #53, #54, #55 and #56 merged 2026-11-29): the Open-Meteo adapter, recorded fixtures, `MeridianEngine.create` and the packaged `meridian` CLI. All three desktop targets passed [CLI fixture CI](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46306160284). Linux also passed the live CLI check.
- PR #24 (KMP-NativeCoroutines Swift spike) is closed and kept as evidence; the Meridian-owned Swift facade replaced the need for it.
- **Next work:** finish task 30, then review the Solstice-ready scope (30a). In parallel, run the task 34 platform workflow on `main` and review the task 35 public contract.
- Still unverified: Windows and macOS live CLI runs, Android ARM64 runtime, physical Android/iOS devices, native desktop ABIs, and mobile release-package notices.

## Top goal (owner, 2026-11-29)

A **working Meridian** is the owner's most important goal, because Solstice's progress is held up by it. Meridian stays an ongoing improvement project, but the **biggest milestone** is a Meridian with all the essential features of a weather app, used by a working Solstice. Put tasks that move toward that ahead of nice-to-have work. Meridian's code still never depends on Solstice (AGENTS.md, "Product independence").

v0.1 as planned is a desktop CLI. It leaves out things a weather app needs: mobile packages for Android and iOS, saving on the device for offline use, official alerts (M3), and place search through the public API. Task 30a decides how to close that gap.

## Historical progress estimates (Opus, 2026-11-29)

These estimates predate the Linux live run and named-model work.
- Open-Meteo CLI working: ~80% (left: tasks 30-32).
- v0.1 release: ~35% (left: tasks 30-41).
- All of Meridian (M0-M10): ~15%.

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

### Tasks 14-19: done 2026-11-28 to 2026-11-29
Full text: `docs/history/CONTINUE_M0_3_TASKS_14_19_ARCHIVE.md`.
- 14 Owner approved the plan (Mexico first). 15 Datasets chosen: `docs/decisions/M0_3_DATASET_ADMISSION.md`.
- 16 Sample dataset: `datasets/m0_3_mexico_sample/` (observations never committed). 17 Forecast snapshot archive (`ForecastSnapshot*.kt`).
- 18 Observation QC and matching (`isd-qc-v2`, `match-v1`). 19 Splits and leakage design: `docs/design/M0_3_SPLITS_AND_LEAKAGE.md`.

### 20. Implement and test the leakage rules — done 2026-11-29
- **Result:** `AsIssuedBoundary.kt`, `ChronologicalSplits.kt`, `FairComparison.kt` (package `io.meridian.verification`, all `internal`); frozen `datasets/m0_3_mexico_sample/splits.json`; 20 tests in `LeakageAndSplitsTest` (commonTest) plus test 17 in `CommittedSplitsTest` (desktopTest).
- **Frozen hash:** splits.json SHA-256: `77874de6cca8b5cb804f76a3fa5e0cb34832fec9316e6ed8a0398d653491f00d`. Changing `splits.json` breaks `CommittedSplitsTest` on purpose; the held-out period (27 July to 2 August 2025) stays undownloaded and opens only in `FINAL_EVALUATION` mode with this hash.
- **Choices:** a persistence reference is applied to temperature only, so the intersection is per quantity (a method is judged on the quantities it applies to); a wrong manifest hash is refused with the same `HELD_OUT_SEALED` code.

### 21. Run one baseline evaluation — done 2026-11-29
- **Result:** `docs/reports/m0_3_baseline/` (`report.md`, `manifest.json`, `README.md`); command `./gradlew :engine:baselineEvaluation -Pout=docs/reports/m0_3_baseline`; code `BaselineMetrics.kt`, `BaselineEvaluation.kt`, `BaselineReport.kt`, desktop `BaselineEvaluationMain.kt`. Tests: `BaselineEvaluationTest` (commonTest), `CommittedBaselineReportTest` (desktopTest; reruns only where the local observations exist). Development period only, adaptive methods off, 7 runs so every row is INDICATIVE at best (no ranking). Opus task 22 reproduces it.
- **Needs:** tasks 18 and 20.
- **Do:** run one offline baseline evaluation with the metrics the spec defines (sections 6 and 7). Report the sample counts, exclusions, coverage, uncertainty and stratified results, plus what is not measured. Produce the report with one documented command and record the artefact manifest, parameters and versions. Keep every adaptive method disabled.
- **Done when:** the report is reproducible from the documented inputs, code and parameters (a rerun gives identical output), and it states its limits plainly.

### 22. [Opus] Reproduce the baseline independently — done 2026-11-29
- **Result:** a fresh-container rerun from the pinned inputs was byte-identical. Review fixed three differences (no metric changed): the fair-comparison table counted precipitation in the forecast totals; Limits now states that 1 of 7 runs has no persistence reference; new `fetch.py observations` retrieves the local NCEI files without rewriting committed files. Details: `docs/reports/m0_3_baseline/REPRODUCTION.md`.
- **Not done:** a second, separately written metric computation from the raw observations (blocked by session permissions).

### 23. Owner: approve M0.3 — done 2026-11-29
- **Result:** the owner said yes to M0.3 from the plain-language summary.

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

### 24. [Opus] Refresh and approve the M1 spec — done 2026-11-29
- **Result:** `docs/specs/M1_FORECAST.md` approved, facts re-checked 2026-11-29. Short variable lists (9 current, 11 hourly, 8 daily; at most 3 call weights per request), `timezone=auto`, `wind_speed_unit=ms`, 2-decimal coordinates, one HTTP call per engine request, cache 15 min current / 60 min hourly and daily, in-memory budget 10/min, 100/h, 1,000/day by weight, bounded retries, contract additions (`DAILY_FORECAST`, nine quantities, six units, `PROBABILITY_WITHIN`, `WmoWeatherCode`), CLI commands, flags, text/JSON, exit codes and credit line.
- **Owner answers:** default view now + 24 h + 10 days; coordinates and city names; metric with an imperial option; no saving in v0.1 (task 29 not needed).
- **Place names:** the owner said yes to the Open-Meteo place lookup (GeoNames data, extra credit line; spec section 9). GeoNames data is CC BY 4.0 (confirmed 2026-11-29); the credit line ships with every named-place output.
- **Needs:** M0.3 approved (task 23).
- **Do:** update `docs/specs/M1_FORECAST.md`: re-check Open-Meteo's forecast endpoint, variables, units, weather codes, errors and terms; map every field onto the M0.2 sample model; fix the request budget and cache rules; and define the CLI (commands, flags, text and JSON output, exit codes, where the credit appears). Bring the owner only product questions (for example what the CLI shows by default), in plain language.
- **Done when:** the spec is marked approved and the owner has answered any product questions.

### 25. Open-Meteo adapter — done 2026-11-29 (PR #53)
- **Needs:** task 24.
- **Do:** build the internal Open-Meteo `WeatherSource`: a real Ktor client per platform following the HTTP client rule, mapping into the M0.2 feature, series and sample shape (units, weather codes, nulls become `Missing`, interval precipitation), typed errors (HTTP, 429 with bounded backoff, timeouts, invalid responses), the request budget, and provenance with the credit. Add kotlinx-datetime as an internal dependency for daily bounds in the place's time zone (already approved for M1), with its version and licence recorded.
- **Done when:** the adapter passes the task 26 tests on every target.

### 26. Recorded fixtures and offline tests — done 2026-11-29 (PR #54)
- **Needs:** task 25 (can be built alongside it).
- **Do:** record the fixtures in the M1 spec once (Mexico City, Berlin across a daylight-saving change, New York, Sydney, Tromsø in June, a response with nulls, an HTTP 400), with their provenance, and write the spec's tests: every unit conversion and weather-code row, hours aligned across daylight saving, daily dates in the place's zone, nulls kept as missing, unexpected units become problems, errors and timeouts become problems, stale cache marked stale, the budget guard stops at its limit.
- **Done when:** all tests pass offline on the full CI matrix.

### 27. Public engine factory — done 2026-11-29 (PR #55)
- **Needs:** task 25.
- **Do:** add the real way to create an engine (for example `MeridianEngine.create(config)`), with the configured sources and a `StorageOption`, replacing demo-only creation for real use. Keep the experimental marker and record the change in the API changelog.
- **Done when:** JVM, Android and Swift consumers get an Open-Meteo forecast from fixtures through the public factory.

### 28. The CLI — done 2026-11-29 (PR #56)
- **Known gaps:** `--days` accepts 1-10 (the public API has no forecast_days control; accepted by Opus). No elevation is passed and the grid cell is left out of the header for named places; task 31 decides. The real geocoder has never run live. The JSON schema `meridian-cli/1` is frozen with the examples in `meridian-cli/src/test/resources/examples`.
- **Needs:** tasks 24 and 27.
- **Do:** add a `meridian-cli` JVM module following M1 spec section 8: `meridian forecast` for a latitude and longitude and a place name (spec section 9), with current, hourly and daily views, metric and imperial units, text and JSON output, the source credit on every output, clear plain-language errors, and documented exit codes. Package it for Windows, macOS and Linux with the existing jpackage setup.
- **Done when:** CI builds and runs the packaged CLI on all three desktop systems against fixtures, and the output matches recorded examples.

### 29. Real persistent cache for the CLI — not needed for v0.1 (owner, 2026-11-29)
- **Needs:** task 24's decision.
- **Do:** if the CLI should work offline between runs, build the optional SQLDelight store behind the internal storage interface, following the O2 atomicity rules and the decision register's retention defaults. The CLI turns it on explicitly.
- **Done when:** atomicity, migration and retention tests pass, or task 24 records that v0.1 doesn't need it.

### 30. Live smoke check — Linux passed
- **Evidence:** On Debian 13 x86_64, the packaged CLI ran `meridian forecast "Mexico City"` with the JVM using the host HTTPS proxy after an earlier lookup failed in the restricted environment. Exit 0, with live current, hourly and daily data, `America/Mexico_City`, and both provider credits. [Evidence and commands in draft PR #59](https://github.com/INFORMATION89/Meridian-Engine/pull/59). Documentation check [passed](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46976715913).
- **Pending:** Run the same check on Windows and macOS. The [CI packages](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46306160284#artifacts) are scheduled to expire December 6, 2026.
- **Needs:** task 28.
- **Do:** one documented manual run of the packaged CLI against the real Open-Meteo API on each desktop system, within the free limits. Include one place-name lookup per system, which also gives the geocoder its first live run. It is not part of CI.
- **Done when:** the results are recorded in the PR, including anything that differs from the fixtures.

### 30b. [Any model] Windows and macOS live checks — urgent, CI packages expire 2026-12-06
- **Needs:** task 28's packages. If they have expired, re-run the `Meridian CLI` workflow on `main` with `workflow_dispatch` to rebuild them.
- **Do:** add a manual-only workflow (`workflow_dispatch` only, never on push or pull request) that runs on `windows-2025` and `macos-26`. It builds or downloads the packaged CLI and runs `meridian --version` and `meridian forecast "Mexico City"` once per system, within the free limits. The job log records the exit code, resolved place and time zone, views and credits, and nothing else: no coordinates beyond the public test place, and no keys. Run it once, then record the results in draft PR #59 next to the Linux evidence, including any differences from the fixtures.
- **Done when:** Windows and macOS each have one recorded live run, and task 30 is marked done.

### 30a. [Opus] Solstice-ready scope
- **Needs:** task 30. Proposed starting scope: Android first, with current, hourly and daily forecasts, public place search, and opt-in offline access to the last forecast. Owner decisions still needed on first-release alerts and iOS packaging.
- **Do:** list the essential weather-app features Meridian must provide for a working Solstice: forecasts, place search through the public API, mobile packages for Android and iOS, on-device saving for offline use, and alerts if needed. Compare them with tasks 31-41 and milestones M2-M5. Propose a "Solstice-ready" milestone and a reordered task list that puts those features before nice-to-have work. Explain it to the owner in plain language with a recommendation. Solstice stays a consumer only: prove each feature with a standalone sample, not with Solstice code.
- **Done when:** the owner approves the milestone and this file and `PLAN.md` are updated.

### 31. [Opus] Review M1
- **Needs:** tasks 25–30.
- **Do:** review the whole M1 diff: correctness, provider-terms compliance, privacy (no coordinates or keys in logs or problems), and compatibility.
- **Done when:** the review is posted and its findings are fixed or answered.

### 32. Owner: approve M1
- **Do:** the agent gives the owner a plain-language summary and a way to try the CLI. On yes, the agent merges.

### Second source and blending (parts of M2 and M5)

### 33. [Opus] Choose the second free source — done 2026-12-02 (PR #60)
- **Decision:** NOAA GFS Global and ECMWF IFS HRES through one Open-Meteo service are approved for the first blend trial. See [the decision record](docs/decisions/V0_1_SECOND_FORECAST_SOURCE.md).
- **Needs:** can start any time after task 24.
- **Do:** compare free candidates such as AccuWeather's free tier, MET Norway (Yr), and a second model from Open-Meteo. Check terms (free and non-commercial use, caching, redistribution, keys, rate limits), Mexico coverage, and **independence**: a source fed by the same model as the first adds little to a blend. Explain the options to the owner in plain language with pros, cons and a recommendation.
- **Done when:** the owner has chosen, and an admission record like `docs/decisions/M0_3_DATASET_ADMISSION.md` is merged.

### 34. Second source adapter
- **Merged:** [PR #61](https://github.com/INFORMATION89/Meridian-Engine/pull/61) added internal GFS and IFS requests. Both returned 10-day Mexico City forecasts, all 39 focused JVM tests passed, and the CLI fixture check passed. IFS daily UV stayed missing where the provider returned no values.
- **Pending:** No platform run was found for the PR head or the merge commit. Run [MER-0.1 platform proof](https://github.com/INFORMATION89/Meridian-Engine/actions/workflows/m0-1-platform-proof.yml) on `main` and record the run before marking task 34 done.
- **Needs:** task 33.
- **Do:** the same as tasks 25 and 26 for the second source, including its fixtures, credit and limits. If it needs an API key, the user supplies it through configuration and it is never stored in the repository.
- **Done when:** its tests pass on the full matrix.

### 34b. [Any model] Platform run for task 34
- **Needs:** PR #61 merged (done).
- **Do:** start `MER-0.1 platform proof` on `main` with `workflow_dispatch`. If it passes, record the run link under task 34 and mark task 34 done. If it fails, fix the cause in a PR, following the two-diagnosis rule.
- **Done when:** the full matrix passes on `main`, with the run linked here.

### 35. Source catalog and fallback (M2 slice)
- **Owner approved 2026-12-02:** each consuming app can order the Meridian sources it enables. Best Match is the default if no custom order is supplied.
- **Review:** [PR #62](https://github.com/INFORMATION89/Meridian-Engine/pull/62) proposes per-feature fallback with typed reasons, model provenance, source-specific cache keys, and one shared Open-Meteo budget. Its [documentation check](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46976495040) passed. Public contract review and task 34 platform verification are pending.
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
- **Archive gap:** the existing Mexico baseline uses 2025 observations. Open-Meteo Single Runs lists GFS coverage from April 2026. As recorded in the [model decision](docs/decisions/V0_1_SECOND_FORECAST_SOURCE.md), review a bounded 2025 NOAA GFS archive extract or propose a new matched evaluation window.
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
