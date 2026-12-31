# Meridian — what to do next

**Updated:** 2026-12-29

**Milestone now:** The owner approved the Android capability milestone (S10, 2026-12-06). The simplified API and on-demand blend are merged. P1 is done: the owner uses the menu bar preview daily and reports it works (2026-12-30). Distributed Android qualification passes on emulators and on one phone (Pixel 7, Android 18 Beta 1); scientific blend evaluation remains open.
This file is the task list. Follow the active delivery priorities and task prerequisites; independent tasks may proceed separately. Live GitHub state wins over this file; update this file when a task finishes.

## P1. macOS menu bar preview — done (owner, 2026-12-30)

- **Goal:** a runnable private SwiftUI menu bar app for everyday engine testing. Keep it isolated from the core; use the packaged CLI's versioned JSON (forecast schema `meridian-cli/2`) through safe asynchronous subprocess calls. Prefer [MenuBarExtra](https://developer.apple.com/documentation/swiftui/menubarextra); no native engine ABI or new weather networking.
- **First slice:** condition and temperature in the menu bar; location, apparent temperature, high/low, hourly/daily forecast; manual location and refresh, bounded automatic refresh, last successful result with original timestamp and stale indicator, errors, credits, engine version and quit. Best Match default. Keep any persistence opt-in; no location tracking, alerts notifications, maps, radar, model dashboard or auto-updater.
- **Done when:** a runnable .app is available privately; deterministic JSON/error tests pass, one limited live smoke and physical Mac owner feedback are recorded separately, process cancellation/cleanup and freshness are verified, app size/idle memory/refresh latency and license contents are reported. Do not treat this as Android SDK or native engine qualification.
- **Order:** finish an already active Android qualification batch if applicable; otherwise P1 can come first. Keep Android qualification and task 38's scientific gate unchanged. No public release.
- **Evidence:** the [sample and build instructions](samples/macos-preview/README.md) record the local launch, offline tests, bundled CLI live result and measurements. The first slice stops for owner feedback. [PR #100](https://github.com/INFORMATION89/Meridian-Engine/pull/100). A follow-up on `codex/preview-hig-fixes` pins current conditions above bounded scrolling detail, shows the temperature in the menu bar and adds formatting tests; an on-screen check with fixtures passed, and dark appearance plus a live forecast are still pending.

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
Open the PR with .github/pull_request_template.md, push in 1-3 commits, and finish with the short report from AGENTS.md.
```

Follow the model attribution rule in [AGENTS.md](AGENTS.md#model-attribution). Use the `Co-Authored-By` and `Claude-Session` trailers when working in Claude Code.

**Guardrail:** do not push to a pull request while a platform CI run is in progress, unless the push fixes that run. Every push to PR #20, even a documentation-only one, starts a full run and cancels the one in progress, because GitHub checks the markdown-only path filter against the whole pull request. Plan changes, then push code and docs together in one push.

## Prior audit handoff (Opus coordinator, 2026-12-06)

- **Opus cross-check: done.** Report: `docs/reports/OPUS_AUDIT_CROSSCHECK.md`. S2 and task 33 are sound. S3 finding **A1** (should fix): `clearStoredData()` can be undone by a second engine sharing the SQLite file. A2: document lazy retention sweeping.
- **A1 and A2 fixed.** [PR #76](https://github.com/INFORMATION89/Meridian-Engine/pull/76) added the shared clear-generation token and documented lazy retention sweeping. Z2 retained the token in schema v3.
- **S4: done.** Owner approved on 2026-12-06: SMN's own CAP feed (CC BY 4.0), which today carries rain alerts only; Solstice calls them official rain alerts for now. Spec: `docs/specs/M3_ALERTS.md`, section "S4". S5 is done for desktop and the CLI (below).
- **S6: done.** Owner approved on 2026-12-06: a GitHub Release zip now (draft until the owner says public), Maven Central at v0.1. See `docs/recommendations/S6_ANDROID_DISTRIBUTION.md`. S7 is done (below).
- Network note: `severeweather.wmo.int` and `alerts.kde.org` are blocked in this environment.

## Where things stand

- **M0.2 is done.** The owner approved it on 2026-11-28. PR #20 merged the contract spike as `e351be1`. Z2 replaced it with the `io.meridian` API. The original evidence is linked from the archived M0.2 tasks.
- Owner decisions (2026-11-28): weather sources come only from Meridian, with no plug-ins from apps in v1; nothing is saved on the device unless the app turns it on; 30 days of forecast, observation and learning history.
- **M0.3 is done** (tasks 14-23; owner approved 2026-11-29). **M1 tasks 25-28 are done** (PRs #53, #54, #55 and #56 merged 2026-11-29): the Open-Meteo adapter, recorded fixtures, `MeridianEngine.create` and the packaged `meridian` CLI. All three desktop targets passed [CLI fixture CI](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46306160284). Linux also passed the live CLI check.
- PR #24 (KMP-NativeCoroutines Swift spike) is closed and kept as evidence; the Meridian-owned Swift facade replaced the need for it.
- **Android distribution qualification (2026-12-14):** the distributed AARs, not the Gradle projects, now run the standalone sample. `ci/android-package/inspect.py` checks the zip (contents, classes, manifests, licence, credits, and that `THIRD-PARTY-NOTICES.md` lists exactly the modules an app ships; it found `kotlinx-coroutines-slf4j` missing, now listed). `samples/android-app` takes `-Pmeridian.aarDir=<dir>` (lock file `gradle-aar.lockfile`); `android-sample.yml` runs it on x86_64 emulators at API 29 and 36 and uploads a debug APK. Local arm64 emulators at API 29 and 36 passed, including a live read. No engine change.
- **Next for Android:** the owner's phone test passed on a Pixel 7 (recorded on [PR #103](https://github.com/INFORMATION89/Meridian-Engine/pull/103)). The rest of A1 is in the handoff linked under "Next". Solstice can adopt the zip when its live-data milestone is ready.
- Known limits: the AAR classes are Java 21 bytecode and have no POMs; only AGP 9.3.1, Kotlin 2.4.21 and JDK 21 are tested; R8/minified builds are untested.
- Still unverified: Android ARM64 devices, physical Android/iOS devices, native desktop ABIs, and mobile release-package notices in a published release.

### Opus task audit (2026-12-04)

- Completion evidence is recorded for tasks 10–11, 15, 19, 22, 24, 30a, 31, S1, and 33. Task 22 reproduced the original report from pinned inputs in a fresh environment. A second implementation of the metrics remains unverified.
- [PR #60](https://github.com/INFORMATION89/Meridian-Engine/pull/60), [PR #72](https://github.com/INFORMATION89/Meridian-Engine/pull/72), and [PR #73](https://github.com/INFORMATION89/Meridian-Engine/pull/73) merged with “Opus review pending” in the title and no submitted GitHub reviews. The owner approved the task 33 source choice and the Codex exceptions for S2 and S3. The later independent review is linked below.
- S3's two storage cases reproduced on macOS arm64 at `380f018` with synthetic forecasts, a fixture clock, and a temporary SQLite database. After seven days plus 1 ms without store activity, a raw query still found the row. The next offline fetch returned no saved data and swept the row. In the shared-store check, a second engine paused before writing, the first engine cleared the database, and releasing the second engine's pending write restored a row. Android was outside these checks.
- Task 34b's [main-branch platform run](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47040689304/attempts/2) passed at `07c2876`. The task entries below record the evidence previously proposed in [PR #66](https://github.com/INFORMATION89/Meridian-Engine/pull/66).

### [Opus] Independent cross-check completed

- [Review and evidence](docs/reports/OPUS_AUDIT_CROSSCHECK.md) for PRs #60, #72 and #73, task 34b, and the S2 and S3 routing exceptions. [PR #76](https://github.com/INFORMATION89/Meridian-Engine/pull/76) addressed the two storage findings.

## Top goal (owner, 2026-11-29)

A **working Meridian** is the owner's most important goal, because Solstice's progress is held up by it. Meridian stays an ongoing improvement project, but the **biggest milestone** is a Meridian with all the essential features of a weather app, used by a working Solstice. Put tasks that move toward that ahead of nice-to-have work. Meridian's code still never depends on Solstice (AGENTS.md, "Product independence").

v0.1 as planned is a desktop CLI. It leaves out things a weather app needs: mobile packages for Android and iOS, saving on the device for offline use, official alerts (M3), and place search through the public API. Task 30a closed that gap with the Solstice-ready milestone below.

## Next: finish P1, then A1 (Android package) and U1 (US alerts)

**Start here:** [docs/handoffs/2026-12-29_FINISH_OPEN_PRS.md](docs/handoffs/2026-12-29_FINISH_OPEN_PRS.md) lists the open pull requests as 12 tasks, in order. The product plan is [docs/handoffs/2026-12-21_ANDROID_PACKAGE_PLAN.md](docs/handoffs/2026-12-21_ANDROID_PACKAGE_PLAN.md): the steps that close P1, then A1, which tags `v0.1.0-alpha.1` as a draft release and checks that exact zip, and U1, which adds NWS alerts for the US. Solstice 1.0 waits for both (owner, 2026-12-21). **A1.8 and A1.9 done (2026-12-30):** the owner approved `v0.1.0-alpha.1`, tagged from `main` at `cf10ee4`. Its draft release holds `meridian-android-v0.1.0-alpha.1.zip` (542,288 bytes, SHA-256 `7b72efc884818fd77c9a5d39d4a3e6f1cfcda830ae739c74022db58bd89d96a5`), which passed `inspect.py` and the sample's debug and minified tests on API 29 and API 36 ([run 52865335072](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/52865335072)). Its wind is the current blend. **A1.10 done (owner, 2026-12-31):** "Yes, Solstice can start building with v0.1.0-alpha.1. Keep it as a draft release." Solstice 1.0 waits for `v0.1.0-alpha.2`, with US alerts (U1) and the GFS daily peak wind (D-003). **U1.5 (2026-12-31):** the owner approved and #117 and #135 merged; `v0.1.0-alpha.2` is tagged from `main` at `7f98357` as a draft. Its Android zip (727,142 bytes, SHA-256 `57631603329e733e3377a4a1c7c9944b58f4ee8e401c948b044651877adbac9a`) passed `inspect.py` and the sample's debug and minified tests on API 29 and API 36 ([run 53033112649](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/53033112649)). The iOS zip (9,684,174 bytes) passed its framework tests. **A1.10 for alpha.2 done (owner, 2026-12-31):** "Yes to both": Solstice 1.0 uses `v0.1.0-alpha.2`, kept as a draft (D-005). The old progress estimates (2026-11-29) are dropped as out of date.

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

### Tasks 20-23: done 2026-11-29
Full text: `docs/history/CONTINUE_TASKS_20_28_ARCHIVE.md`.
- 20 Leakage rules and frozen split manifest. splits.json SHA-256: `77874de6cca8b5cb804f76a3fa5e0cb34832fec9316e6ed8a0398d653491f00d`. 21 Baseline report `docs/reports/m0_3_baseline/` (INDICATIVE only, 7 runs).
- 22 [Opus] Independent rerun byte-identical (`REPRODUCTION.md`). 23 Owner approved M0.3.

## First release: v0.1 (M1, plus parts of M2 and M5)

**Owner goal (2026-11-28):** a **command-line tool (CLI)** with **Open-Meteo** working, plus a **second free source**, so that blending can be tested with real data. Meridian is **open source and free only**: no paid product, paid tiers or paid services. Sources need terms that allow free, non-commercial, open-source use, and each source's licence, terms and free limits are explained to the owner in plain language for a yes or no before it is used.

**Scope of v0.1:** current, hourly and daily forecasts for any place, from two free sources, with each source shown separately and an equal-weight blend with its spread. It runs as a desktop CLI on Windows, macOS and Linux. **Not in v0.1:** official alerts (M3), station observations shown to users (M4), learning or skill weights (M7), mobile app packages, persistent on-device storage (unless task 28 shows the CLI needs it), radar.

**Rules for every release task:**
- Real network calls happen only in the adapters and in task 30's manual smoke check. Every automated test runs offline on recorded fixtures.
- **HTTP client rule (decided 2026-11-28 by Opus):** the real HTTP client keeps using the system proxy settings, because users behind a proxy would otherwise get no weather. Copy only `waitsForConnectivity = false` from the Darwin probe (fail fast when offline; Meridian's own cache handles offline). The empty `connectionProxyDictionary` stays in the test probe client only.
- Each source's credit is shown wherever its values appear (Open-Meteo: "Weather data by Open-Meteo.com", linked, CC BY 4.0).
- Stay inside free limits: a per-source request budget stops calls before the limit, and responses are cached by the M0.2 rules.
- AccuWeather only as the optional bring-your-own-key source in task AW1, never in the blend.

### M1: first forecast path (Open-Meteo)

### Tasks 24-28: done 2026-11-29 (PRs #52-#56)
Full text: `docs/history/CONTINUE_TASKS_20_28_ARCHIVE.md`. The approved spec is `docs/specs/M1_FORECAST.md`.
- 24 [Opus] M1 spec approved. Owner: now + 24 h + 10 days by default; coordinates and city names; metric with an imperial option; place lookup through Open-Meteo (GeoNames, CC BY 4.0, credit line shown).
- 25 Open-Meteo adapter. 26 Recorded fixtures and offline tests. 27 `MeridianEngine.create`. 28 The `meridian` CLI, packaged for Windows, macOS and Linux.
- **CLI scope:** `--days` stays within 1-10. S2 moves place search into the engine and adds elevation and grid-cell metadata.

### 29. Real persistent cache for the CLI — not needed for v0.1 (owner, 2026-11-29)
- **Needs:** task 24's decision.
- **Do:** if the CLI should work offline between runs, build the optional SQLDelight store behind the internal storage interface, following the O2 atomicity rules and the decision register's retention defaults. The CLI turns it on explicitly.
- **Done when:** atomicity, migration and retention tests pass, or task 24 records that v0.1 doesn't need it.

### 30. Live smoke check — done
- **Evidence:** On Debian 13 x86_64, the packaged CLI ran `meridian forecast "Mexico City"` with the JVM using the host HTTPS proxy after an earlier lookup failed in the restricted environment. Exit 0, with live current, hourly and daily data, `America/Mexico_City`, and both provider credits. [Evidence and commands in draft PR #59](https://github.com/INFORMATION89/Meridian-Engine/pull/59). Documentation check [passed](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46976715913).
- **Windows and macOS:** Windows passed in task 30b. macOS passed after the fixes in task 31b. Both results are recorded in [draft PR #59](https://github.com/INFORMATION89/Meridian-Engine/pull/59).
- **Needs:** task 28.
- **Do:** one documented manual run of the packaged CLI against the real Open-Meteo API on each desktop system, within the free limits. Include one place-name lookup per system, which also gives the geocoder its first live run. It is not part of CI.
- **Done when:** the results are recorded in the PR, including anything that differs from the fixtures.

### 30b. [Any model] Windows and macOS live checks — done
- **Needs:** task 28's packages. If they have expired, re-run the `Meridian CLI` workflow on `main` with `workflow_dispatch` to rebuild them.
- **Do:** add a manual-only workflow (`workflow_dispatch` only, never on push or pull request) that runs on `windows-2025` and `macos-26`. It builds or downloads the packaged CLI and runs `meridian --version` and `meridian forecast "Mexico City"` once per system, within the free limits. The job log records the exit code, resolved place and time zone, views and credits, and nothing else: no coordinates beyond the public test place, and no keys. Run it once, then record the results in draft PR #59 next to the Linux evidence, including any differences from the fixtures.
- **Done when:** Windows and macOS each have one recorded live run, and task 30 is marked done.
- **Result:** The [original attempt](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47034280495) passed on Windows and returned exit 4 on macOS. The macOS retest passed in task 31b.

### 30a. [Opus] Solstice-ready scope — done 2026-12-03
- Owner answers: Android first (Solstice is native Kotlin); now, hourly and 10-day; city search; my location; official alerts for Mexico; save the last forecast for offline use; pause the blend until Solstice-ready. The plan is the next section.

### 31. [Opus] Review M1 — done 2026-12-03
- **Review:** `docs/reports/M1_REVIEW.md`. M1 is sound. Elevation and grid cell move to S1 and S2. Findings R1–R4 were addressed in task 31b.
- **Needs:** tasks 25–30.
- **Do:** review the whole M1 diff: correctness, provider-terms compliance, privacy (no coordinates or keys in logs or problems), and compatibility.
- **Done when:** the review is posted and its findings are fixed or answered.

### 31b. [Any model] M1 review fixes — done 2026-12-03
- **Do:** findings R1-R4 of `docs/reports/M1_REVIEW.md` in one PR. R1: the live smoke script keeps the CLI's error sentence (fixed text, no coordinates), run macOS once more with `meridian-cli-live.yml`, and record it in PR #59. R2: `-Djava.net.useSystemProxies=true` in the launcher and jpackage options. R3: GeoNames credit after the ambiguous-place list. R4: close the geocoder's HTTP client.
- **Done when:** CLI CI passes on all three desktops and macOS has a recorded live run that passes (or a diagnosis). Then tasks 30 and 31 are done.
- **Result:** [PR #68](https://github.com/INFORMATION89/Meridian-Engine/pull/68) addressed R1–R4. [CLI CI #8](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47050143361) passed on Linux, Windows and macOS. The [macOS live retest](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47050660596/job/144061471029) returned a Mexico City forecast with exit 0. The original exit 4 remains unexplained.

### 32. Owner: approve M1 (done 2026-12-03)
- The owner ran a live Mexico City forecast on macOS and approved M1.
- **macOS download:** Extract the `meridian-cli-macos` artifact ZIP, then extract `meridian-cli-macos.tar.gz` to get the app bundle. From the extracted folder, run `./meridian.app/Contents/MacOS/meridian forecast "Mexico City"`. Use a run that publishes the tar archive. Older downloads can fail bundle signature verification.

## Solstice-ready milestone (owner approved 2026-12-03)

**Goal:** an Android app can depend on Meridian and show now, hourly and 10-day forecasts, search cities, use the phone's location, keep the last forecast offline, and show official alerts for Mexico. iOS comes after. "My location" needs only coordinates from the app; Meridian never reads the GPS itself. Proven with a standalone Android sample, never with Solstice code. Do these after tasks 31-32 and before 35-41.

- **S1. [Opus] Public API for Solstice (done 2026-12-03).** The owner approved the [design](docs/design/S1_SOLSTICE_PUBLIC_API.md), including app-owned location naming and excluding saved forecasts from cloud backups.
- **S2. Place search in the engine (done).** Shared Ktor search, CLI integration, elevation, grid-cell metadata, and attribution merged in [PR #72](https://github.com/INFORMATION89/Meridian-Engine/pull/72). The [full platform matrix](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47235887525) and [packaged CLI checks](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47235887728) passed at `59c8861`.
- **S3. On-device saving (done).** The optional SQLDelight forecast store for Android and JVM desktop merged in [PR #73](https://github.com/INFORMATION89/Meridian-Engine/pull/73). The [platform matrix](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47284145185) and [packaged CLI](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47284145092) passed at `744318a`. Independent Opus review is tracked above.
- **S4. [Opus] Mexico alerts spec. Done (owner approved 2026-12-06).** Refresh `docs/specs/M3_ALERTS.md` for SMN CAP alerts (through WMO SWIC or the FOSS Public Alert Server): terms, credit, limits. Owner yes on the source before any code.
- **S5. Mexico alerts. Done for desktop and the CLI (2026-12-06).** CAP parsing, area test, expiry, updates, bundled Mexico outline, SMN source, `getAlerts` and `getAlertsAsync`, and `meridian alerts --lat <d> --lon <d> [--lang <tag>] [--summary]`. **Live evidence:** `smn-alert-live.yml` run 47603035841 (ubuntu, windows, macOS): feed 200 `application/xml` (303,987 bytes, Atom), newest message 200 `text/xml` (2,119 bytes, CAP 1.2); the HTML page seen from the cloud build container is that environment only. Run 47624010853 exposed a bug: `coverage=covered alerts=0 problems=SOURCE_RESPONSE_INVALID` on all three OSes, because real SMN messages reach about 476 KB (polygons of tens of thousands of points) and the 256 KB per-message cap rejected them; XML parsing was correct (PR #80, cap now 2 MB). Run 47626714922 on main (clean) printed the same on ubuntu, windows and macOS: Mexico City `coverage=covered alerts=0 problems=none exit=0`, San Diego `coverage=not_covered alerts=0 problems=none exit=0`. Real redacted fixture (feed trimmed to 5 entries, newest message without `<parameter>` and `<contact>`) from record run 47624349298 is committed in `e192878` under `engine/src/desktopTest/resources/smn/` with PROVENANCE.md, with offline parser tests. **Android live read:** done in S8 (run 47635489765). **Saved alerts:** implemented by Z2.
- **S6. Android distribution approved.** Use a GitHub Release AAR archive for development and Maven Central at v0.1. Include the mobile notice files. See [the distribution decision](docs/recommendations/S6_ANDROID_DISTRIBUTION.md).
- **S7. Android package (PR #77).** `.github/workflows/android-package.yml` builds the zip on `v*` tags into a draft release only. The PR CI built the zip ([run 47600170040](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47600170040), contents listed in the log: both AARs, LICENSE, THIRD-PARTY-NOTICES.md, CREDITS.md). **Done**, apart from the owner's first `v*` tag, which has not been pushed, so the tag and draft-release path is unexercised. Nothing is public without the owner's yes.
- **S8. Android sample app. Done (2026-12-06, PR #82, merged as 1c41d85).** Standalone sample using only the public API, run on an emulator in CI: forecast, search, location by coordinates, offline last forecast, alerts.
  - **Status:** `samples/android-app` is a one-screen Kotlin app. It uses only `:engine`, `:meridian-storage-sqlite` and AndroidX test libraries already in the catalog. It shows the forecast by coordinates, place search then forecast, the last saved forecast offline, and `getAlerts` for Mexico. Its instrumented tests read `MeridianFixtures` (including `alertsEngine`) and run offline. `.github/workflows/android-sample.yml` builds it and runs them on one API 35 x86_64 emulator. A `workflow_dispatch` input `live=true` also reads live Open-Meteo and SMN for Mexico City and logs only coverage, alert count and problem codes. **Live evidence:** `android-sample.yml` dispatch with `live=true` on main at 1c41d85, [run 47635489765](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47635489765) (attempt 2; attempt 1 failed resolving the Kotlin Gradle plugin, a Maven Central download failure, before any code ran). On the API 35 x86_64 emulator: `forecast outcomes=CURRENT_CONDITIONS=Available,DAILY_FORECAST=Available,HOURLY_FORECAST=Available problems=none` and `alerts coverage=COVERED count=0 problems=none` for Mexico City. Android emulator only; ARM64 and physical devices remain unverified.
- **S9. [Opus] Solstice-ready review. Done (2026-12-06).** Report: `docs/reports/S9_SOLSTICE_READY_REVIEW.md`. No blocker for S10: S8 is merged and its live Android read is recorded. Before a public release: list the Android/iOS runtime modules in `THIRD-PARTY-NOTICES.md` (L1).
- **S10. Owner: approve Solstice-ready. Approved by the owner (2026-12-06).** Then iOS packaging, then the blend resumes at task 35.
- **I1. iOS package. Done ([PR #96](https://github.com/INFORMATION89/Meridian-Engine/pull/96), merge `dc0b7af`).** The [package run](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/49017597332) built both ARM64 slices and passed six Swift tests against the extracted framework on the simulator. The device slice compiled. Its runtime and the tag-triggered draft upload remain unverified.
  - **Do:** `.github/workflows/ios-package.yml` builds the release `MeridianShared.xcframework` (iosArm64, iosSimulatorArm64) and zips it with `LICENSE`, `THIRD-PARTY-NOTICES.md` and `CREDITS.md`. It logs the zip size and the SwiftPM checksum (`swift package compute-checksum`). On pull requests that touch it, the engine or `ios-consumer`, it unzips the package and runs the `ios-consumer` tests on the simulator against the release framework from the zip. On `v*` tags it attaches the zip to a draft release only, as S7 does.
  - **L1.** `THIRD-PARTY-NOTICES.md` inventories the Android and iOS runtime modules. Verify final notice inclusion from the exact mobile release artifacts before public distribution.
  - **Not in scope:** a public `Package.swift` with a URL `binaryTarget` (needs the owner's first `v*` tag), on-device saving for iOS (`meridian-storage-sqlite` has no iOS target; a separate task if Solstice's iOS app needs offline forecasts), physical devices.
  - **Done when:** the PR CI builds the zip, the consumer tests pass on the simulator from the zip, and the PR reports the zip contents, size, checksum and the notices diff. Nothing is published.

### Second source and blending (parts of M2 and M5)

### 33. [Opus] Choose the second free source — done 2026-12-02 (PR #60)
- **Decision:** NOAA GFS Global and ECMWF IFS HRES through one Open-Meteo service are approved for the first blend trial. See [the decision record](docs/decisions/V0_1_SECOND_FORECAST_SOURCE.md).

### 34. Second source adapter (done)
- **Merged:** [PR #61](https://github.com/INFORMATION89/Meridian-Engine/pull/61) added internal GFS and IFS requests. Both returned 10-day Mexico City forecasts, all 39 focused JVM tests passed, and the CLI fixture check passed. IFS daily UV stayed missing where the provider returned no values.
- **Platform verification:** [PR #65](https://github.com/INFORMATION89/Meridian-Engine/pull/65) fixed the manifest and Windows failures from the first run. The [full matrix](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47040689304/attempts/2) then passed on `main` at `07c2876`.

### 34b. [Any model] Platform run for task 34 (done)
- The post-fix manual run on `main` passed. See the link under task 34.

### Z. Simplification (owner request, 2026-12-06)

Plan: `docs/designs/SIMPLIFY_PLAN.md`. Goal: non-test Kotlin from 8,601 to at most 3,500 lines, with strict types and sealed results.

- **Z1. Phase 1, no public API change. Done (PR #88, merged as 4671353).** Non-test Kotlin 8,601 → 7,905; detekt, `explicitApi`, `allWarningsAsErrors`, LOC budget in CI; probes deleted; `verification` moved to `tools/verification`; iOS dropped-connection check kept as an `iosTest`.
- **Z2. Phase 2, public API rewrite. Owner approved D1 (2026-12-06).** Type sketch: `docs/designs/API_V1_SKETCH.md` (with the implementation notes at its end). Non-test Kotlin 7,905 → 3,492. **Done: PR #90, merge 04388a2.** Android, iOS/Swift (5 tests) and Windows/macOS/Linux packaging green in CI. It absorbs S5b (saved alerts), whose branch `claude/s5b-saved-alerts` was never pushed. `tools/verification` was deleted (owner direction): the M0.3 baseline evaluation reproduces at commit `4671353` with `./gradlew :tools:verification:baselineEvaluation`; `datasets/` and `docs/reports/m0_3_baseline/` stay.
- **Z3. Phase 3. Done (PR #91, merge a43a43b).** All detekt baselines deleted; legacy findings fixed or given a narrow reasoned `@Suppress`; `UnsafeCallOnNullableType`/`UnsafeCast` on; thresholds in `config/detekt.yml`. Tighter complexity limits (6/25/5, line 120) were tried and rejected: they added 347 lines (+10%).

### 35. [Opus] Blend v0.1 design. Done.
- **Design:** `docs/designs/BLEND_V0_1.md` is binding. The source catalog, fallback order and per-sample provenance of the old task 35 (PR #62) and `docs/specs/M2_PROVENANCE.md` are deferred until a second provider exists. The two approved models come from one provider in one request. The owner's 2026-12-02 source-ordering decision applies then. PR #62 was closed as superseded.
- **CLI default:** the blend is shown on request (`meridian blend`). `meridian forecast` stays Best Match by default.

### 36. Model selection and blend in the engine — done ([PR #93](https://github.com/INFORMATION89/Meridian-Engine/pull/93), merge `e1b5782`)
- **Needs:** task 35.
- **Do:** `ForecastModel`, `forecast(model = …)`, `blend()`, `Blend`/`HourSpread`, Swift facade, the design's tests, and one live smoke check that both model ids answer for Mexico City.
- **Done when:** the full CI matrix is green and the LOC budget holds or is raised only by the new code, stated in the PR.
- **Status:** implemented by Sonnet on the Opus design. Desktop tests, detekt, CLI tests and desktop-consumer pass. The live smoke check was blocked from the container (HTTP 429); Opus confirmed live that both ids answer for Mexico City and keys are `<variable>_<model id>`. See the implementation notes in `docs/designs/BLEND_V0_1.md`.

### 37. CLI blend view — done ([PR #94](https://github.com/INFORMATION89/Meridian-Engine/pull/94), merge `f3aa6e1`)
- **Needs:** task 36.
- **Do:** `meridian blend <place>` (blended hours, min–max range, model agreement), `--json` schema `meridian-cli/3`, `meridian forecast --model gfs|ifs|best`, and the docs and examples.
- **Done when:** CLI tests and the packaging matrix pass.
- **Status:** implemented by Sonnet. CLI tests, detekt, engine desktopTest and the examples pass locally. Live per-model coverage check added to `ci/cli_live_smoke.py`; Opus dispatches the live workflow. Also removed the file-wide suppress in `Blend.kt` (Z3) and fixed the single-model fixture answer. **Live:** the first run failed because Open-Meteo gives ECMWF IFS UV the unit `"undefined"`; Opus fixed the parser (`ffc2039`). [Live run 47724550156](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/47724550156) on Windows and macOS: GFS, IFS and blend each 48 hours for Mexico City, 100 % non-null temperature, precipitation, wind and cloud.

### 38. Compare the blend fairly — done ([PR #104](https://github.com/INFORMATION89/Meridian-Engine/pull/104))
- **Result (2026-12-14):** [report](docs/reports/TASK38_BLEND_EVALUATION.md). On 14 airports the blend had lower temperature errors than GFS and IFS and slightly lower hourly wind errors; its daily maximum wind is worse than GFS. Precipitation not evaluated (GHCNh SYNOP rows mix sites). No engine change. **Finding for the blend design:** this calls the blend's vector-averaged wind aggregation into question; any change (e.g. scalar speed averaging) needs its own Opus design and owner approval.
- **[Opus] Dataset recommendation (2026-12-14), approved by the owner on 2026-12-14.** Use a new matched window instead of the 2025 archive: **1 June to 30 September 2026** (rainy season, 122 daily 00 UTC runs).
  - **Forecasts:** Open-Meteo [Single Runs API](https://open-meteo.com/en/docs/single-runs-api), `models=gfs_global,ecmwf_ifs` in one call per station and run. This is the same processed data the engine blends, so the result measures what ships. A test call for `run=2026-06-01T00:00` at Mexico City returned both models. Best Match is not available per run (the API answered "model run is not available"), so the comparison is blend vs GFS vs IFS; Best Match is left out and the report says so. IFS runs in the window are all Cycle 50R1 (from 12 May 2026). CC BY 4.0, free non-commercial tier: about 6,000 calls over several days, well inside the limits.
  - **Observations:** NOAA NCEI [GHCNh](https://www.ncei.noaa.gov/products/global-historical-climatology-network-hourly), the successor of ISD (ISD stopped at 24 Aug 2025). Open, no account, from the NODD bucket [`noaa-ghcnh-pds`](https://registry.opendata.aws/noaa-ghcnh/). On 2026-12-14 its 2026 folder held 95 Mexican station files updated that day. Spot checks: Mexico City airport (`MXI0000MMMX`) has 870-1,080 reports a month all year with temperature, wind and humidity but no precipitation amounts; Tacubaya SYNOP (`MXM00076680`) has temperature and precipitation from April. Use SYNOP stations for precipitation and SYNOP plus ICAO stations for temperature and wind. Fix the station rule before looking at results: at least 80 % of hours with valid temperature in the window. Check the precipitation accumulation period in the GHCNh documentation before pairing. Not committed to Git; a download step and hash manifest pin it, as in M0.3.
  - **Why not the 2025 NCAR GFS archive (`d084001`):** it needs our own GRIB decoding and interpolation (a new tool and probably a new dependency), measures a GFS pipeline different from Open-Meteo's, and is GB-scale.
  - **Procedure:** pair each station, run and lead hour (days 1-3 hourly, days 1-10 daily) for GFS, IFS and the engine's equal-weight blend on identical pairs, with the station elevation passed to the API. Metrics: temperature and wind MAE and bias; precipitation occurrence (hit rate, false alarms, equitable threat score at 0.1 and 1 mm). Block-bootstrap by day for 95 % intervals. A gain is claimed only where the paired interval excludes zero; otherwise the report says "no detectable difference". It also states that one season and one country cannot prove the blend is better in general.
  - **Owner decision (2026-12-14): approved.** This window and GHCNh replace the M0.3 ISD 2025 observations for task 38 only; the M0.3 baseline evidence stays as recorded. Acquisition is limited to the selected stations and the window. Adaptive weights, regional corrections and learning stay behind their own gates.
- **Needs:** task 37.
- **Do:** compare the blend with each model and Best Match on the Mexico sample. Report gains and losses honestly, with sample sizes. A small sample can't prove the blend is better, and the report must say so.
- **Done when:** the report is merged and reproducible.

**Independent international follow-up (2026-12-17).** The [US and Dutch baseline](docs/reports/INTERNATIONAL.md) covers 19 stations, including six with wind. Next, replicate the peak-wind comparison on another network and season. This leaves the Mexico gate and production blend unchanged.

### AW1. Optional AccuWeather source, bring your own key (owner approved 2026-12-29)
- **Design:** [decision record](docs/decisions/ACCUWEATHER_OPTIONAL_SOURCE.md), binding. Sonnet implements it. Meridian ships no key; the app passes one. AccuWeather never enters the blend.
- **Done when:** the record's tests pass on the full matrix, the owner's manual live check with their own key passes, and the integration guide covers the key, logo and `clearStoredData()`.
- **Status:** implemented by Sonnet; engine desktopTest, CLI tests and detekt pass locally. Waiting for the full matrix, Opus review and the owner's live check.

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
