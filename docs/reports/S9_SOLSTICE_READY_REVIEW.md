# S9: Solstice-ready review

Written before US alerts and AccuWeather. For the current data flows see V0_1_RELEASE_REVIEW.md.

**Reviewer:** Opus coordinator, 2026-12-06. **Base:** `main` at ce65623 (after #83), plus PR #82 (S8 Android sample) at 7bb7b65, which is under review.
**Scope:** licences, credits, privacy, and the per-target report from AGENTS.md for the Solstice-ready slice (PLAN.md, "Solstice-ready"). This is an engineering review, not legal advice.

## 1. Verdict

Solstice-ready meets its gate **once PR #82 merges and its live Android read is recorded**. The gate is: the standalone sample runs on an Android emulator in CI with forecasts, place search, a caller-supplied location, offline last forecast and Mexico alerts. Nothing found here blocks the owner's S10 decision. Section 5 lists two things to fix before any **public** release. Neither is a Solstice-ready blocker.

## 2. Licences

| Item | Licence | Where recorded | Status |
|---|---|---|---|
| Meridian | Apache-2.0 | `LICENSE` | OK |
| Kotlin stdlib, coroutines, serialization, datetime, kotlinx-io | Apache-2.0 | `THIRD-PARTY-NOTICES.md` | OK |
| Ktor 3.6.1 (CIO on desktop, Android engine, Darwin engine) | Apache-2.0 | `THIRD-PARTY-NOTICES.md` | Android and Darwin engine modules are not named (finding L1) |
| SQLDelight 2.4.1 (JDBC/SQLite driver, Android driver, native driver) | Apache-2.0 | `THIRD-PARTY-NOTICES.md` | Android and native drivers are not named (L1) |
| SLF4J API 2.0.19 (desktop only) | MIT | full text in `THIRD-PARTY-NOTICES.md` | OK |
| Xerial SQLite JDBC 3.53.4.0 (desktop only) | Apache-2.0 + Zentus BSD-style text + SQLite public domain | full text in `THIRD-PARTY-NOTICES.md` | OK |
| Natural Earth 1:10m Mexico outline (bundled, simplified) | Public domain | `THIRD-PARTY-NOTICES.md`, generator in `engine/tools/` | OK |
| Sample app (PR #82) | Only AndroidX basics already in the build; no new dependency | PR #82 | OK |

CI runs `dependency-license-audit` (CycloneDX inventory plus strict dependency verification) on every PR to main. It passed on #83 and #82. No copyleft or unknown licence is in the runtime graph. The project stays free and open source. Nothing adds a paid service or tier.

**L1 (low):** the runtime inventory in `THIRD-PARTY-NOTICES.md` is titled "observed in the desktop packages". It does not list the Android-only and iOS-only modules: `ktor-client-android`, `ktor-client-darwin`, `sqldelight android-driver` and `native-driver` with its AndroidX SQLite dependencies. They are all Apache-2.0, so no obligation is missed. The Android zip ships this file, however, so it should name what an Android app actually pulls in. Fix: add an "Android and iOS runtime modules" list generated from the audit's inventory, not by hand. AGENTS.md already says mobile notice inclusion must be verified before public distribution.

## 3. Credits (attribution)

Every result carries its credit text in `attributions`. The Android zip ships `CREDITS.md` with these rows:

| Data | Credit text | Licence | Check |
|---|---|---|---|
| Forecasts (Open-Meteo) | "Weather data by Open-Meteo.com" | CC BY 4.0 | Returned on forecast results; listed |
| Place search (GeoNames via Open-Meteo) | "Location data based on GeoNames" | CC BY 4.0 | Returned on search results; listed |
| Mexico alerts (SMN) | "Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0" | CC BY 4.0 | Checked by `SmnAlertServiceTest`; listed |

**C1 (owner awareness, not a blocker):** Open-Meteo's free API is for **non-commercial use only**, and `CREDITS.md` says so. Solstice and Meridian are free and non-commercial, so this fits. If Solstice ever became commercial, it would need Open-Meteo's paid plan, which needs a separate owner decision.

**C2 (Solstice's job):** Solstice must show these credits wherever it shows the data. For alerts it must also not present Meridian as an official SMN channel. Meridian filters and orders alerts but does not change their text. It must also call them official rain alerts, per the S4 decision. The README and `CREDITS.md` say this. Meridian cannot enforce it.

## 4. Privacy

What leaves the device, by request:

| Request | Host | What is sent | Notes |
|---|---|---|---|
| Forecast | `api.open-meteo.com` | latitude and longitude **rounded to 2 decimals** (about 1 km), optional elevation rounded to whole metres, feature list, `User-Agent: Meridian/0.1.0 (+repo URL)` | `OpenMeteoSource.buildUrl` |
| Place search | `geocoding-api.open-meteo.com` | the text the user typed, language, result count | The query is user text; Solstice should not send searches it did not ask for |
| Mexico alerts | `smn.conagua.gob.mx` | **no location at all**: Meridian fetches the national feed and filters on the device | Coordinates never reach SMN |

- **No analytics, no telemetry, no account, no API key.** The engine installs no HTTP logging and writes nothing to the console. The live CI workflows log only coverage, counts and problem codes, never coordinates or alert text.
- **Saved data (opt-in only):** forecast records keyed by coordinates rounded to 2 decimals. On Android the database is in `noBackupFilesDir`, so it stays out of cloud backups. Records are kept for 7 days at most. `clearStoredData()` deletes everything right away, across engines (A1). Saving alerts (S5b, PR pending) stores no coordinates and no CAP `<parameter>` or `<contact>` data.
- **Fixtures:** the committed SMN fixture is trimmed and redacted, and `PROVENANCE.md` documents it.

**P1 (low, Solstice's job):** search text goes to Open-Meteo as typed. Solstice's privacy notice should name Open-Meteo (forecasts and search) and SMN (alerts, with no location sent).

No privacy finding blocks Solstice-ready.

## 5. Per-target report (AGENTS.md format)

Toolchain on all targets: Kotlin 2.4.21, Ktor 3.6.1, SQLDelight 2.4.1, kotlinx-coroutines 1.11.0, JDK 21 (Temurin) for builds. Evidence comes from CI on PR #82 head 7bb7b65 (main plus the sample) and PR #83, plus the live runs named below.

| Target | Host / runner | Build | Artifact loaded and run | Tests run | Packaging | Label |
|---|---|---|---|---|---|---|
| Android (androidTarget, x86_64 emulator, API 35) | ubuntu-24.04 | PASS | Yes: the sample app and the consumer probe run on the emulator | `android` instrumentation suite; `android-sample` (S8) instrumented tests on fixtures: forecast, search, coordinates, offline last forecast, alerts | AAR zip (engine 523,386 B, storage 30,943 B) via `android-package.yml`; the draft release path has not been exercised (no `v*` tag yet) | **CI-verified on emulator.** Not verified: ARM64 runtime, physical devices. Live Android read: **done** (run 47635489765: forecast available, Mexico City alerts `coverage=COVERED problems=none`) |
| iOS (iosSimulatorArm64) | macos-26 | PASS on #83 | Yes: Swift XCTest consumer on the simulator | common Kotlin tests and the Swift consumer suite | No iOS package yet (after S10) | **CI-verified on simulator only.** Not verified: devices, packaging. The flaky `/drop` test is fixed (#85: NSURLSession retries the GET, so the test waits 20 s; CI shows `code=TRANSPORT`) |
| Linux desktop (JVM) | ubuntu-24.04 | PASS | Yes: CLI app-image | `desktopTest`, CLI tests, live CLI and SMN checks | jpackage app-image with a bundled JRE | **CI-verified, live-verified** |
| Windows desktop (JVM) | windows-2025 | PASS | Yes | as Linux | jpackage app-image (`--win-console`) | **CI-verified, live-verified** |
| macOS desktop (JVM) | macos-26 | PASS | Yes | as Linux | jpackage `.app` | **CI-verified, live-verified**. Unsigned and not notarized |

Live evidence: `smn-alert-live.yml` run 47626714922 gave Mexico City `coverage=covered problems=none` and San Diego `coverage=not_covered` on all three desktop OSes. Runs 47603035841 and 47624010853 led to the 2 MB message cap fix (#80). The Open-Meteo live CLI checks are in `meridian-cli-live.yml` (earlier runs, see continue.md).

Known CI noise, not a product defect: Maven Central HTTP 429 during dependency resolution. Re-running the failed job clears it.

## 6. Before public release (not Solstice-ready blockers)

1. **L1:** list the Android and iOS runtime modules in `THIRD-PARTY-NOTICES.md` from the audit inventory, and verify that the Android zip ships it (AGENTS.md: mobile notice inclusion).
2. The owner creates the first `v*` tag, which makes a **draft** release, and decides whether to make it public. Maven Central publishing is planned for v0.1, and that is an owner decision.

## 7. What the owner decides at S10

Approve Solstice-ready. #82 is merged (1c41d85) and its live Android read showed Mexico City covered (run 47635489765). iOS packaging comes next, and then the blend resumes at task 35.
