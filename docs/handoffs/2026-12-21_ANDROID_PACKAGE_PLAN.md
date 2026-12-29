# Plan: finish P1, ship the Android package (A1) and add US alerts (U1)

**Written:** 2026-12-21, from `main` at `0aa9572` and the open pull requests that day.
**For:** the owner and any agent session that picks this up. Live GitHub state wins over this page.

**Updated:** 2026-12-28, OpenAI GPT‑6 (Codex, exact assigned identifier unavailable). This update tracks the work here and in the linked PRs.

## Where things stand

- **Solstice-ready (S1 to S10) is approved and merged.** The standalone Android sample shows now, hourly and 10-day forecasts, place search, a forecast for caller-supplied coordinates, the last forecast offline and SMN rain alerts for Mexico. CI runs it on one API 35 x86_64 emulator, built from the Gradle projects.
- **The current task is P1, the macOS menu bar preview** (`continue.md`). PR #100 merged the first slice on 2026-12-12. Three follow-ups are open: #101 (launch notes), #107 (Apple HIG fixes) and #110 (search as you type, recent places in memory only). The owner's own check on the Mac has not been recorded, and P1 cannot close without it.
- **Android distribution qualification is open in [#103](https://github.com/INFORMATION89/Meridian-Engine/pull/103).** The sample builds against the released-format ZIP's AARs. Its recorded API 29 and 36 results include CI x86_64 emulators and local arm64 emulators. The current branch includes a merge from `main` that addressed the earlier README conflict. It predates current `main`. The next owner action is the phone check from the newest successful #103 artifact.
- **Android follow-ups are stacked.** [#118](https://github.com/INFORMATION89/Meridian-Engine/pull/118) adds the R8 check and shared release notes template. Local release and test APK builds passed with the inspected AARs. [#119](https://github.com/INFORMATION89/Meridian-Engine/pull/119) adds checksum-verified testing of an existing ZIP. The dev dispatch validates that path without a tag. The actual draft-release ZIP is checked in A1.9.
- **U1 approval and live provider probe are complete.** [#115](https://github.com/INFORMATION89/Meridian-Engine/pull/115) approved the public API, source and privacy rules. [#116](https://github.com/INFORMATION89/Meridian-Engine/pull/116) records the provider probe and redacted fixtures. [#117](https://github.com/INFORMATION89/Meridian-Engine/pull/117) adds engine routing, parsing, limits, partial coverage and credits. See its checks for desktop and Android live evidence. Main still has SMN only.
- **Tags and releases remain on hold.** A1.5 waits for US alerts to merge. Rain nowcasting, training, new sources and data requests remain on hold.
- **Research handoffs.** The [daily maximum wind proposal](../designs/DAILY_MAXIMUM_WIND.md) needs owner approval before implementation. The [storm test results](../research/STORM_TEST_RESULTS.md) record the Mexico stop and US unclear decisions.
- **`continue.md` is 243 lines and CI fails it above 250.** Open PRs #102, #103, #104 and #106 add 11 lines between them. Whoever merges last moves finished sections to `docs/history/` to get back under the limit.

Who does what: **Owner** steps are product decisions or need the owner's own Mac, phone or GitHub rights. **Agent** steps are for any session and follow `AGENTS.md` (Sonnet unless marked [Opus]). No agent merges, pushes a tag or publishes a release.

## Part 1. Finish P1

P1 is done when every item of its "Done when" in `continue.md` has evidence. PR #100 already covers the runnable app, the offline tests, one live smoke, size, idle memory, refresh latency and the licence files in the bundle. What remains is the owner's check and the open follow-ups.

| # | Who | Task | Done when |
|---|---|---|---|
| P1.1 | Owner | Merge #101, then #107. Both pass CI and only touch the preview and its docs. | Both are on `main`. |
| P1.2 | Agent | Rebase #110 on `main` after P1.1, re-sum `ci/loc_budget.txt` if another PR changed it, and let the macOS preview workflow run. | #110 shows only its own commits and CI passes. |
| P1.3 | Owner | Merge #110. | It is on `main`. |
| P1.4 | Agent | Build the preview from `main` with `samples/macos-preview/build.sh` and give the owner the zip with a five-step check list: menu bar label, panel layout in light and dark appearance, place search, refresh, quit. | The owner has the zip and the list. |
| P1.5 | Owner | Run the check on the Mac and report what worked and what did not, with screenshots for anything wrong. | The report is in a PR comment or a message to the agent. |
| P1.6 | Agent | Record the report in `samples/macos-preview/README.md`. Fix small problems in the same PR. Anything bigger becomes its own task in `continue.md`. | The README records the owner check, with date and macOS version. |
| P1.7 | Agent | Mark P1 done in `continue.md` and `docs/ROADMAP.md`, and move its section to `docs/history/`. | P1 reads as done and `continue.md` is under 250 lines. |

P1.1 to P1.3 and A1.1 to A1.3 below can run at the same time. They touch different files, except `continue.md` and `ci/loc_budget.txt`, where the PR that merges second rebases.

## Part 2. A1: the Android package that apps build on

### Goal

An Android app adds one versioned zip from a Meridian release and gets everything Solstice-ready proved: forecasts, place search, alerts for Mexico and the optional saved forecast, with the licence and notice files it must ship. Solstice is the first app to do this, and Solstice 1.0 waits for it (owner decision, 2026-12-21). Meridian still never depends on Solstice: every check here uses the standalone sample.

### What ships

- **Artifact:** `meridian-android-<version>.zip`, built by `android-package.yml` from a `v*` tag. It holds `meridian-engine-<version>.aar`, `meridian-storage-sqlite-<version>.aar`, `LICENSE`, `THIRD-PARTY-NOTICES.md`, `CREDITS.md` and `README.txt`.
- **Where:** a **draft** GitHub Release on this repository (S6, option A). A draft is visible only to accounts with write access. The app's repository keeps its own copy of the zip, so the draft never has to become public for Solstice to use it.
- **Later:** Maven Central at v0.1 (S6, option C, tasks 40 and 41). Versions there are permanent, so A1 does not use it.

### Versions

- **Tags:** `v0.1.0-alpha.1`, `v0.1.0-alpha.2` and so on until v0.1.0. Pre-release tags sort before `v0.1.0` and say plainly that the API can still change.
- **What changes a version:** every tag gets a new number, even for a rebuild. An app records which version it vendored, so two different zips must never share a name.
- **API changes:** any change to a public type or function lands in a PR that says so in its title, and the draft release notes list it. Before v0.1.0 a change can break apps. From v0.1.0 a breaking change needs a new minor version and owner approval.
- **A `v*` tag also runs `ios-package.yml`,** which attaches the iOS zip to the same draft release. Nothing extra to do, but expect both files.

### The contract an app relies on

The public API on `main`, documented in the README section "Using Meridian in an app" (from #103) and the zip's `README.txt`:

- **Entry point:** `Meridian.create()` or `Meridian.create(Storage.sqlite(context))`, one engine per app, `close()` at shutdown.
- **Calls:** `forecast`, `blend`, `searchPlaces`, `alerts` and `clearStoredData`, all `suspend`. Results are `Outcome.Ok` (with `fetchedAt`, `stale` and `attributions`) or `Outcome.Failed(problem)` with one of six `Problem` values. Bad input throws `IllegalArgumentException`.
- **Cache policies:** `Cache.NetworkOnly`, `Cache.PreferFresh`, `Cache.AllowStale(maxAge)`.
- **Not part of the contract:** `MeridianFixtures`, `FixtureClock` and `FixtureScenario` (test helpers only) and anything marked `@InternalMeridianApi`.
- **Build requirements:** minSdk 26, compileSdk 36, Java 21 bytecode. Tested with Android Gradle plugin 9.3.1, Kotlin 2.4.21 and JDK 21. The AARs have no POM files, so the app declares Ktor, kotlinx-coroutines, kotlinx-datetime, kotlinx-serialization and, for storage, SQLDelight itself, at the versions in `README.txt`.
- **Permissions:** the engine AAR declares `INTERNET`. Meridian never reads the location; the app passes coordinates.
- **Obligations:** show every `attributions` entry wherever its data appears, keep the licence and notice files with the app, and refresh forecast data no more than about every 15 minutes per place. With U1, alert reads may be requested more often. Meridian reuses NWS point replies for at least two minutes and applies a shared request budget.

### Tasks

| # | Who | Task | Done when |
|---|---|---|---|
| A1.1 | Agent | #103 merged `main` and addressed the original README conflict. When taking the phone-tested branch forward, reconcile it with current `main`. Fit its "Using Meridian in an app" and "Install on Android" sections into the README layout from #111 (`docs/README_TEMPLATE.md`) and follow `docs/WRITING.md`. Re-sum `ci/loc_budget.txt` if needed. Push once, in one commit, and let CI finish. | #103 has no conflicts and every check passes, including API 29 and API 36. |
| A1.2 | Owner | Install the debug APK from #103's newest "Android sample app" run (artifact `meridian-device-test-apk`) on your phone and follow `ci/android-package/DEVICE-TEST.txt`, about five minutes. Report the phone model, Android version and the four results. | The result is a comment on #103. |
| A1.3 | Owner | Merge #103. | It is on `main`. |
| A1.4 | Agent | [#118](https://github.com/INFORMATION89/Meridian-Engine/pull/118). Release and test APKs built locally with R8. Check emulator execution from the AAR package. Build the sample from the AARs with `isMinifyEnabled = true`, run its contract test against that build on API 36, and add consumer ProGuard rules to the engine AAR if anything breaks (Ktor and kotlinx-serialization are the usual cases). App release builds normally shrink code, and #103 lists this as untested. | The minified sample passes the same tests as the debug one, or the PR explains the rules it added. |
| A1.5 | Agent | **Hold until U1 merges.** Make public API changes visible. Try the ABI validation built into the Kotlin Gradle plugin (no new dependency) on `:engine` and `:meridian-storage-sqlite`, commit the API dump, and fail CI when the dump changes without being updated. If it needs a new plugin or does not support the Android target, stop and ask the owner. | A PR that changes a public signature fails until its dump is updated. |
| A1.6 | Agent | [#119](https://github.com/INFORMATION89/Meridian-Engine/pull/119). Let `android-sample.yml` test an existing zip. Add a `workflow_dispatch` input that downloads a named draft release's zip, checks its SHA-256 against the release asset, runs `ci/android-package/inspect.py` on it and runs the AAR build on API 29 and API 36. | A dispatch against a dev zip passes. The real tag is checked in A1.9. |
| A1.7 | Agent | [#118](https://github.com/INFORMATION89/Meridian-Engine/pull/118). Shared release notes template for a tag: version, changes since the last tag (public API first), SHA-256 of each zip, what was tested and on which devices, and what is still unverified. Put it in `ci/android-package/`. | The release job uses it in place of its one-line note. |
| A1.8 | Owner | Push the first tag, `v0.1.0-alpha.1`, from `main` after A1.3 to A1.7 merge (`git tag v0.1.0-alpha.1 && git push origin v0.1.0-alpha.1`). An agent can push it after your yes. | The Android package and iOS package workflows run for the tag. |
| A1.9 | Agent | Check the exact zip in the draft release. Run A1.6's dispatch against `v0.1.0-alpha.1`, confirm the zip holds both AARs, `LICENSE`, `THIRD-PARTY-NOTICES.md` and `CREDITS.md`, and that `inspect.py` finds the notice list matches what an app ships (L1). Record the results and the SHA-256 in the draft release notes and in `continue.md`. | API 29 and API 36 pass on the released zip, and the notes show the hash. |
| A1.10 | Owner | Read the draft release and say whether `v0.1.0-alpha.1` is the version Solstice should use. Keep it as a draft. | Your yes is recorded in `continue.md`. |

### Acceptance

A1 is done when:

1. A draft release `v0.1.0-alpha.1` exists with the Android zip, built by CI from a tag on `main`.
2. That exact zip, identified by its SHA-256, passes the sample's contract tests on API 29 and API 36 emulators, in a debug build and a minified release build.
3. One physical Android phone passed the device test (A1.2), recorded with its model and Android version. If A1.4 changed the engine AAR, the owner repeats the test with the APK from the tagged build.
4. `inspect.py` confirms the zip's notice file lists exactly the modules an app ships.
5. CI flags any change to the public API.
6. The owner approved that version for apps (A1.10).

Still unverified after A1, and to be said so wherever A1 is reported: iOS devices, Android devices other than the one tested, Android Gradle plugin and Kotlin versions other than the tested ones, and accuracy of the forecasts.

## Part 3. U1: US alerts, before Solstice 1.0

The owner decided on 2026-12-21 that Solstice 1.0 shows official alerts for Mexico and the US. Meridian has Mexico (SMN) today. U1 adds the US National Weather Service (NWS) as a second alert source. U1 runs alongside A1. Solstice 1.0 needs the first tag that includes it.

### Provider evidence and implementation

The approved contract and provider probe are in [M3 Alerts §U1](../specs/M3_ALERTS.md#u1-us-alerts-nws). The [desktop live workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/52443243014) and [Android live workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/52443248341) run against #117. A successful SMN answer with a failed NWS request near the border is `PARTIAL`.

### Initial planning checks on 2026-12-21

Read from the NWS documentation only. `api.weather.gov` was not reachable from the planning environment, so nothing here comes from a live response.

| Item | Finding |
|---|---|
| Service | `https://api.weather.gov/alerts/active`, filtered by `point=<lat>,<lon>`, `area=<state>`, `zone=<code>` or `region=<code>` ([alerts page](https://www.weather.gov/documentation/services-web-alerts)). |
| Format | The API picks the format from the `Accept` header. The documentation lists GeoJSON (the usual default), `application/cap+xml` and `application/atom+xml` ([API page](https://www.weather.gov/documentation/services-web-api)). The alert products themselves are CAP 1.2, the format the SMN parser already reads. |
| Rights | "The information on National Weather Service (NWS) Web pages are in the public domain, unless specifically noted otherwise" and "may be used without charge for any lawful purpose", as long as the user does not modify it and present it as official, or imply NOAA/NWS endorsement ([disclaimer](https://www.weather.gov/disclaimer)). The API page calls the data "open data, free to use for any purpose". |
| Key and User-Agent | No key and no fee. Every request needs a User-Agent that identifies the application; contact details in it are optional. The API page says an API key will replace this later. |
| Limits | The rate limit is not published. The alerts page asks for no more than one request every 30 seconds, and blocks clients that go over. |
| Area | Many NWS alerts name forecast zones or counties instead of drawing a polygon. Meridian's SMN path drops messages that have no polygon or circle, so it would miss most US alerts as written. |

### Historical questions resolved in the U1 spec

- **Point query or national feed.** `?point=` lets NWS resolve zones and counties, so zone-only alerts work, but it sends the place's coordinates to NWS. A national feed sends nothing, but Meridian would have to ship and test zone and county outlines on the device. Open-Meteo already receives the coordinates for forecasts, so the point query adds a second recipient, not a new kind of disclosure. The spec recommends one and says how far coordinates are rounded.
- **CAP or GeoJSON.** CAP reuses the SMN parser and its tests. GeoJSON carries the same fields and the zone list. Pick one and record why.
- **Coverage.** `COVERED` inside the US and its territories, using the same Natural Earth boundary approach as Mexico. Near the border (Tijuana and San Diego) both sources can apply, and the result lists alerts from both with both credits.
- **User-Agent.** Meridian's own User-Agent, as for the other sources. Letting an app add its own contact would change the public API, so it is an owner question, not a U1 default.
- **Hazards.** NWS sends every hazard, not only rain. Map severity, urgency and certainty as the original M3 proposal describes, and keep the text unchanged.

### Tasks

| # | Who | Task | Done when |
|---|---|---|---|
| U1.1 | Agent [Opus] | **Done in #115.** Add a "U1: US alerts (NWS)" section to `docs/specs/M3_ALERTS.md` in the same shape as its S4 section: source, terms, what the owner approves, request rules, processing, fixtures, live check. Answer the design questions above. | The spec PR is open with a plain-language summary for the owner. |
| U1.2 | Owner | **Approved in #115.** Scope includes the NWS source, credit and rounded-point rule. | Your yes is recorded in the spec. |
| U1.3 | Agent [Opus] | [#117](https://github.com/INFORMATION89/Meridian-Engine/pull/117). Build the NWS source in the engine, with redacted recorded fixtures (a record input on the live workflow, as SMN has), offline tests for zone-only, polygon, expired, Cancel and Update messages, border places, and a no-coordinates-logged test. Add the credit to `ci/android-package/CREDITS.md` and the README. `alerts()` keeps its signature. | Tests pass on the full platform matrix and the LOC budget change is stated in the PR. |
| U1.4 | Agent | [#117](https://github.com/INFORMATION89/Meridian-Engine/pull/117). Live check: extend `smn-alert-live.yml`, or add an NWS twin, to read Los Angeles, San Diego, Tijuana and Mexico City on ubuntu, windows and macOS, logging only coverage, counts and problem codes. Run the Android sample's live read for Los Angeles too. | One recorded live run per desktop and one Android run, with the results in the PR. |
| U1.5 | Owner | Merge U1.3, then tag the next alpha (`v0.1.0-alpha.2` if alpha.1 is already out) and repeat A1.9 and A1.10 for it. | Solstice has an approved tag with Mexico and US alerts. |

## Next owner and agent actions

1. Confirm the #103 phone results from the newest successful device-test APK. Record the model, Android version and four outcomes. Review #118 and #119 and merge the checked follow-ups into the #103 branch before merging #103 into main.
2. Review #116 and then #117. #117 needs Opus review and live evidence before merge. Reconcile #103 and #117 against current `main` in the merge order chosen by the owner.
3. Confirm the P1 Mac check after the preview follow-ups. P1.1 still starts with #101 then #107. Review #110 after those land.
4. Review the wind proposal. A1.5 resumes after U1 merges. Tags and releases remain on hold until the owner authorizes them.
