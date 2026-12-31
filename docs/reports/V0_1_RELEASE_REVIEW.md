# v0.1 release review (task 39)

**Date:** 2026-12-31. **Reviewer:** Claude Opus 5.5, with evidence gathered by Claude Sonnet 5.6 (read-only, `main` at `7f98357` plus the task page). No builds ran, and no release zip was downloaded for this review. The zips' own checks are in `continue.md` (A1.9, U1.5).

**Verdict:** no finding blocks the alpha drafts Solstice uses. Before a **public** v0.1.0, fix R1 to R4 (tasks T3 to T5) and answer O1.

## Must fix before v0.1.0 is public

- **R1. Data credits are incomplete in the shipped notices.**
  - `THIRD-PARTY-NOTICES.md` (data section, lines 144–147) credits only SMN and the Mexico outline, yet `README.md:149` points readers there for data attribution. Open-Meteo, GeoNames, NWS, AccuWeather and the US outline (Natural Earth, public domain; `engine/.../alerts/UsBoundaryData.kt`) are missing.
  - `ci/android-package/CREDITS.md` and `ci/ios-package/CREDITS.md` have no AccuWeather row, and the iOS `README.txt` doesn't mention it.
  - `ci/android-package/inspect.py:43–46` checks the Open-Meteo, GeoNames and SMN credits but not NWS.
- **R2. The CLI packages ship without the licence and notices.** `meridian-cli/build.gradle.kts` adds `LICENSE` and `THIRD-PARTY-NOTICES.md` to the install folder, but `meridian-cli.yml` runs jpackage with `--input .../lib` only, so neither file is in the app image. Apache 2.0 and the CC BY sources need them in the distribution.
- **R3. The README doesn't say what leaves the device.** The code sends forecast and AccuWeather coordinates rounded to two decimals, place-search text to Open-Meteo, and no telemetry. The README states the rounding only for NWS (`README.md:65`). `wiki/Where-the-data-comes-from.md:14–16` omits forecast rounding and AccuWeather.
- **R4. Docs that contradict the code.**
  - `README.md:22–25` describes `blend()` but not that the daily peak wind is GFS alone, empty without 24 GFS hours (D-003).
  - `docs/DECISIONS.md` D-002 reads as live, though its fix failed the gate (#132) and D-003 replaced it. The code keeps the vector mean hourly.
  - `docs/specs/M1_FORECAST.md:139` gives 60 minutes for hourly and daily freshness; the code uses 15.
  - `docs/specs/M3_ALERTS.md:43` lists an `UNKNOWN` coverage that doesn't exist (the enum has `PARTIAL`). `M3_ALERTS.md:34` gives the old 256 KB per-message cap; `:53` gives the current 2 MB.
  - `THIRD-PARTY-NOTICES.md:40` lists SQLite JDBC for the desktop images, but the CLI doesn't ship it. Lines 88–89 still say two modules have "not yet [been] observed in a packaged artifact".
  - `docs/reports/S9_SOLSTICE_READY_REVIEW.md:43–52` predates NWS and AccuWeather. It needs a note pointing to this review, not a rewrite.

## Known limits to state in the README

Already stated: physical Android and iOS devices, Android ARM64, native desktop libraries, final mobile notices, blend accuracy, Open-Meteo's non-commercial terms, and NWS rounding.

Missing:
- only the tested Android toolchain (AGP 9.3.1, Kotlin 2.4.21, JDK 21)
- the iOS device slice's runtime is unverified
- no saving on the device for iOS
- no public `Package.swift`
- the CLI and Mac app are unsigned and not notarized
- the 1 km Canada border tolerance for alerts

## Owner question

- **O1. Maven Central at v0.1.** Answered 2026-12-31: Maven Central waits until an app using Meridian ships (D-008). The S6 decision, `continue.md` S6 and `README.md:135` say Android ships on Maven Central at v0.1. Task 40 and `PLAN.md` don't list it. It needs:
  - the Sonatype namespace for the owner's account
  - a signing key
  - `maven-publish` set-up with group and version coordinates and POM metadata
  - sources and javadoc jars
  - a publish workflow

  The first two are the owner's accounts. Recommendation: keep the GitHub Release zip for v0.1.0, which Solstice already uses, and move Maven Central to v0.2. That needs the owner's yes, because it changes S6.

## For task 40 (release preparation)

- There's no Gradle `version` or `group`. `0.1.0` is hard-coded in `SourceHttp.kt:18` (User-Agent) and `meridian-cli` `Cli.kt:47`.
- There's no `CHANGELOG.md`, though task 40 and `PLAN.md` expect one.
- The CLI packages are built only on pull requests and manual runs, and kept for 7 days. No tag job attaches them to a release, so the alpha drafts hold the Android and iOS zips only.

## Checked and fine

- The licence is Apache 2.0.
- The Android runtime modules match the AAR lock file. The iOS modules match the engine lock file. The bundled Java runtime is covered.
- No logging, telemetry, analytics or crash reporting in the engine or storage code.
- The AccuWeather key stays in memory, goes only in the `Authorization` header to AccuWeather, never enters storage keys, and redirects stay on the same host.
- The README's cache rules, timeouts, retention, coverage values, `create` overloads and forecast lengths match the code.
