# Meridian

Meridian is an independent weather-data and forecasting library that applications can embed.

## Project status

**Experimental. Intended for development and testing.**

MER-0.1 met its CI acceptance criteria. M0.2 (public API and storage contracts) and M0.3 (forecast verification foundation) are approved.

M1 provides an experimental API and desktop CLI for current, hourly and daily forecasts from Open-Meteo. The packaged CLI passed fixture tests on Windows, macOS and Linux. A live Mexico City lookup and forecast passed on Linux. A public release package is pending. See [continue.md](continue.md) for current verification and next tasks.

All five MER-0.1 platform jobs passed. See the [CI results](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/45874428103) and the [platform validation report](docs/evidence/MER-0.1-platform-validation.md).

## Approved initial platform strategy

- **Android** uses the Kotlin Multiplatform Android target. CI exercised it on an x86_64 emulator.
- **iOS** uses a Kotlin/Native framework with a Swift facade. CI exercised it on an ARM64 simulator.
- **Windows, macOS and Linux** use one Desktop JVM artifact, tested on each operating system.

Desktop applications can bundle a compatible Java runtime. Android ARM64 runtime, physical Android and iOS devices, native desktop ABIs, and notice inclusion in final mobile packages remain **NOT TESTED**. Verify the notices before public mobile distribution. [ADR-0001: JVM-first desktop distribution](docs/decisions/ADR-0001-jvm-first-desktop.md)

The shared core uses Kotlin Multiplatform and Ktor for HTTP. The approved storage option is SQLDelight/SQLite. Rust/UniFFI and native desktop ABIs are deferred unless a consumer needs them. See [PLAN.md](PLAN.md), [ADR-0003](docs/decisions/ADR-0003-approved-production-technology-baseline.md), [PR #19](https://github.com/INFORMATION89/Meridian-Engine/pull/19), and the approved [M0.2 contract specification](docs/specs/M0_2_PUBLIC_API_STORAGE.md).

## Desktop CLI

Experimental. `meridian forecast <lat> <lon>` (or `"<place name>"`) prints current, hourly and daily forecasts. `meridian alerts --lat <lat> --lon <lon> [--lang <tag>]` prints official SMN alerts for a place in Mexico (event, severity, urgency, area, effective and expiry times, headline) and the SMN credit; outside Mexico it reports "not covered". `meridian forecast --model gfs|ifs|best` picks NOAA GFS, ECMWF IFS or Open-Meteo's best match (default). `meridian blend <place>` shows hourly values as an equal-weight blend of NOAA GFS and ECMWF IFS, with each hour's min–max temperature range and model agreement (the share of models that expect rain, not a probability or chance of rain). Run `meridian --help` for options and exit codes. Both commands show their data credits.

## Use Meridian from Kotlin

Experimental. One engine gives a forecast, place search and official alerts. Every call returns an `Outcome`: `Ok` (with the value, when it was fetched, whether it is saved data, and the credits to show) or `Failed` (with a `Problem`). Saved data is opt-in.

```kotlin
val meridian = Meridian.create(Storage.sqlite(context))          // Storage.None is the default
val here = LatLon(19.4326, -99.1332)

when (val outcome = meridian.forecast(here, Cache.AllowStale(7.days))) {
    is Outcome.Ok -> show(outcome.value.current, outcome.value.hourly, outcome.value.daily, outcome.stale, outcome.attributions)
    is Outcome.Failed -> showProblem(outcome.problem)               // OFFLINE, TIMEOUT, RATE_LIMITED, ...
}
val places = meridian.searchPlaces("Mexico City")                    // Outcome<List<Place>>
val alerts = meridian.alerts(here, language = "es")                  // Outcome<Alerts>; NOT_COVERED outside Mexico
meridian.close()
```

Details: [API v1 sketch](docs/designs/API_V1_SKETCH.md).

## Use Meridian in an Android app

Experimental. Each tagged version gets a **draft** GitHub release with `meridian-android-<version>.zip`; the owner makes it public. It holds the engine AAR, the optional `meridian-storage-sqlite` AAR (saves the last forecast on the device), `LICENSE`, `THIRD-PARTY-NOTICES.md` and `CREDITS.md`.

1. Download the zip from the release page and keep it in your repository.
2. Add the two AARs with `implementation(files(...))`, plus the libraries they need (Ktor client, kotlinx-coroutines, kotlinx-datetime, kotlinx-serialization-json, SQLDelight runtime and Android driver) from Maven Central or Google.
3. Ship `LICENSE` and `THIRD-PARTY-NOTICES.md` with your app, and show the Open-Meteo, GeoNames and SMN (Mexico alerts) credits (also returned by Meridian with every result).

**Not verified:** physical Android devices and the ARM64 runtime (CI used an x86_64 emulator), and the notices inside a final app package. Maven Central is planned at v0.1. Source: [S6 recommendation](docs/recommendations/S6_ANDROID_DISTRIBUTION.md).

## Product and architecture boundaries

- Meridian returns meteorological facts and derived weather events with evidence, provenance, quality and uncertainty. Applications handle the user interface and decide what advice and notifications to show. [ADR-0002](docs/decisions/ADR-0002-application-owned-recommendations.md)
- Meridian must build and pass its tests independently of any application that uses it.
- The engine core must not depend on UI frameworks, a consumer application's lifecycle, or any Meridian-hosted service.
- Weather values must eventually retain units, timestamps, freshness, quality information, and source provenance.
- Provider-specific data belongs inside provider adapters.
- Ordinary engine use must not require an AI provider, model, credential, or token spend.
- Applications can opt into persistent storage through Meridian's built-in options in v1. [ADR-0004](docs/decisions/ADR-0004-internal-storage-spi-v1.md)
- Network access, telemetry, analytics, and external data sharing must be explicit, documented, and separately consented to.

## Development and verification

Before making changes, read [AGENTS.md](AGENTS.md), [RULES.md](RULES.md), [PLAN.md](PLAN.md), and the active milestone specification. Implement approved specifications.

Keep ordinary tests deterministic and offline. Keep private credentials out of code, fixtures, logs and binaries.

## License

Meridian uses the [Apache License, Version 2.0](LICENSE). The project is cataloging third-party dependencies separately. Review upstream notices and the dependencies in the distribution before deciding whether Meridian needs a root `NOTICE` file.
