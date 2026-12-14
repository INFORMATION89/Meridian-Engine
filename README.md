# Meridian

**An open-source weather engine for apps and tools.**

Meridian gives developers a shared way to access forecasts, search for places, retrieve official weather alerts and handle unavailable weather data. It runs on the device and connects directly to approved weather providers, without requiring a Meridian account or hosted backend.

The long-term goal is to make existing weather models more useful through transparent comparison, regional evaluation and evidence-based improvements.

[Try the CLI](#try-meridian) · [Build an app](#build-with-meridian) · [Roadmap](wiki/Roadmap.md) · [Project overview](PROJECT_OVERVIEW.md)

> **Development preview:** Meridian is experimental. Development artifacts are available through GitHub Actions, but no public stable release is available yet. API compatibility and forecast accuracy improvements are not guaranteed.

## What you can do today

| Capability | Availability |
| --- | --- |
| Weather forecasts | Current conditions, apparent temperature, hourly and daily forecasts (up to 10 days where available) |
| Place search | Search cities and resolve locations with GeoNames through Open-Meteo |
| Official alerts | SMN rain alerts in Mexico; coverage limitations are explicit |
| Compare forecasts | Open-Meteo Best Match, NOAA GFS and ECMWF IFS; an experimental equal-weight blend of GFS and IFS |
| Offline forecasts | Optional local storage on Android and JVM desktop; saved data retains its original fetch time |
| Understand the result | Units, timestamps, source credits, freshness and typed failure states |

The blend exposes model disagreement, including a temperature range. Rain model agreement is not a calibrated precipitation probability. Whether blending improves accuracy remains under evaluation.

## Try Meridian

The command-line interface is the simplest way to use the engine today. Download a development build from a successful [Meridian CLI workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/workflows/meridian-cli.yml), or build it from source with JDK 21 and the checked-in Gradle wrapper.

```sh
./gradlew :meridian-cli:installDist
```

On macOS and Linux the launcher is at `meridian-cli/build/install/meridian/bin/meridian` (use the corresponding `.bat` launcher on Windows).

```sh
meridian forecast "Mexico City"
meridian forecast "Mexico City" --json
meridian forecast "Mexico City" --model gfs
meridian blend "Mexico City"
meridian alerts --lat 19.4326 --lon -99.1332 --lang es
```

These examples assume the launcher is on your PATH. Use `--fixtures` for recorded or synthetic test data instead of live requests. Run `meridian --help` for options and exit codes. Development artifacts may expire; macOS downloads contain an inner tar archive that preserves the app-image structure.

## Build with Meridian

Meridian is a Kotlin Multiplatform library with an experimental public API. A consumer owns its interface, refresh policy and user settings. Meridian supplies the weather data.

```kotlin
val meridian = Meridian.create() // no persistence by default
try {
    val places = meridian.searchPlaces("Mexico City")
    val forecast = meridian.forecast(LatLon(19.4326, -99.1332))
    val alerts = meridian.alerts(LatLon(19.4326, -99.1332), language = "es")
    // Handle Outcome.Ok or Outcome.Failed for each result.
} finally {
    meridian.close()
}
```

Results carry source credits and freshness information. Applications may explicitly enable supported storage and request a saved forecast using `Cache.AllowStale`.

| Platform | Integration path | Current verification |
| --- | --- | --- |
| Android | Kotlin library (AAR), optional SQLite storage AAR | Distributed AARs run on API 29 and 36 emulators; physical devices pending |
| iOS | Swift-friendly XCFramework | ARM64 simulator tested against extracted package; device slice builds |
| macOS, Windows, Linux | JVM library and packaged CLI | macOS ARM64, Windows x64 and Linux x64 runtime tested |

Physical Android/iOS devices, Android ARM64 devices, native desktop libraries and final mobile consumer notice inclusion remain unverified. The macOS preview will initially use the existing CLI, not a native Meridian framework.

- [Public API design](docs/designs/API_V1_SKETCH.md)
- [Android distribution](docs/recommendations/S6_ANDROID_DISTRIBUTION.md): experimental ZIP with engine AAR, optional storage AAR, notices and credits. Local AARs require their runtime dependencies to be declared (see below); Maven Central is planned for v0.1.
- [iOS consumer](ios-consumer): example Swift integration. Development frameworks are available through the [iOS package workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/workflows/ios-package.yml).
- [Verification and current limitations](continue.md)

### Using Meridian in an app

- **One engine per app.** Create it once (`Meridian.create()`, or `Meridian.create(Storage.sqlite(context))` on Android to save forecasts). Creating it does no network or disk work. Call `close()` at shutdown: it is safe to call twice, and calls still running then throw `EngineClosedException`.
- **Calls are `suspend`.** Call them from any coroutine scope, including the UI's; reading the providers' responses happens off your thread. Cancelling your coroutine cancels the request and saves nothing.
- **Check input first.** An out-of-range `LatLon`, a place query shorter than 2 or longer than 100 characters, a `limit` outside 1–10 or a bad language tag throws `IllegalArgumentException`.
- **Failures are results.** A call returns `Outcome.Failed(problem)` with `OFFLINE`, `TIMEOUT` (15 s), `RATE_LIMITED`, `SOURCE_ERROR`, `BAD_RESPONSE` or `STORAGE_ERROR` instead of throwing. (`clearStoredData()` is the exception: it throws `IllegalStateException` if it cannot clear.)
- **Say how old data is.** `fetchedAt` is when the data was originally fetched; `stale = true` means the network failed and you got the saved copy.
- **Pick a cache policy.** `NetworkOnly` (default) always asks. `PreferFresh` reuses a saved forecast under 15 minutes old, else asks, and does not fall back if that fails. `AllowStale(maxAge)` asks first and falls back to a saved forecast up to `maxAge` old (kept 7 days at most). A typical app uses `AllowStale(7.days)` to refresh and `PreferFresh` when reopening. Saved data is keyed by coordinates rounded to two decimals, stays in Android's no-backup folder, and `clearStoredData()` wipes it for every engine sharing it.
- **Expect gaps.** Every weather value can be `null`, and so can `Forecast.current`: show "—", never 0. Units are in the names (°C, km/h, mm, %). An hour's rain and gusts cover the hour before its `time`; `Day.date` is in the place's `timeZone`. Words and icons for `WeatherCondition` are yours.
- **Alerts are Mexico's official rain alerts (SMN).** Elsewhere the result is `NOT_COVERED` and no request is made. `COVERED` with an empty list means no current alerts. Expired alerts are removed and the text is not altered. Do not present your app as an official SMN channel.
- **Show the credits.** Display every entry of `attributions` wherever the data appears. Open-Meteo's free service is for non-commercial use.
- **Refresh modestly.** Meridian has no scheduler; your app decides when to ask, for example no more than every 15 minutes per place. A built-in Open-Meteo budget (about three forecasts a minute) returns `RATE_LIMITED` when exceeded.
- **Bring the location.** Meridian never reads GPS; pass the coordinates your app has.

### Install on Android

Get `meridian-android-<version>.zip` from the [Android package workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/workflows/android-package.yml) (no public release yet). It needs minSdk 26, compileSdk 36, and was checked with Android Gradle plugin 9.3.1, Kotlin 2.4.21 and JDK 21. Copy the AARs to `app/libs/`, then:

```kotlin
dependencies {
    implementation(files("libs/meridian-engine-<version>.aar"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
    runtimeOnly("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    runtimeOnly("io.ktor:ktor-client-core:3.6.1")
    runtimeOnly("io.ktor:ktor-client-android:3.6.1")

    // Optional: save the last forecast on the device.
    implementation(files("libs/meridian-storage-sqlite-<version>.aar"))
    runtimeOnly("app.cash.sqldelight:runtime:2.4.1")
    runtimeOnly("app.cash.sqldelight:android-driver:2.4.1")
}
```

The engine AAR adds the `INTERNET` permission to your app. Show the credits from `CREDITS.md`, and keep the licence and notice files with your app. The zip's `README.txt` has a first call; [the sample app](samples/android-app) is a complete example.

## Built around privacy and evidence

- **Local-first:** no required Meridian server, account, analytics or AI service. Live weather queries go to approved providers; persistence is opt-in.
- **Transparent:** consuming apps receive source information and freshness. Missing values are not invented and saved weather is not presented as fresh.
- **Independent:** the engine can be used without Solstice or any other application.
- **Evidence-led:** changes to forecasting methods require reproducible comparison with observations before claims of improved accuracy.

## Where we're going

The [macOS menu bar preview](samples/macos-preview/README.md) is available for internal testing with a locally built app. Android package qualification is also a priority, so [Solstice](https://github.com/INFORMATION89/solstice-rebuild) can adopt the engine when its live-data milestone is ready.

Scientific work continues separately as suitable datasets become available: model evaluation, regional corrections, observations and later precipitation nowcasting. A usable preview is not proof of better forecasts or a stable release.

## Project documentation

| Looking for | Start here |
| --- | --- |
| Product direction and delivery status | [Project overview](PROJECT_OVERVIEW.md) · [Roadmap](wiki/Roadmap.md) |
| Next engineering tasks and test evidence | [Continuation notes](continue.md) |
| Architecture and acceptance gates | [Master plan](PLAN.md) · [Specifications](docs/specs) |
| Contributing | [Project rules](RULES.md) · [Clean-room policy](CLEAN_ROOM.md) · [Agent instructions](AGENTS.md) |

## License and data sources

Meridian is released under the [Apache License 2.0](LICENSE). See [third-party notices](THIRD-PARTY-NOTICES.md) for dependency licenses and data attribution.

Forecasts are currently supplied through [Open-Meteo](https://open-meteo.com/), with location data based on [GeoNames](https://www.geonames.org/) and official Mexico rain alerts from [SMN](https://smn.conagua.gob.mx/). Provider terms apply independently of the engine's open-source license. The approved hosted Open-Meteo access is non-commercial; commercial use requires separate review.

Meridian is not an official weather warning authority.
