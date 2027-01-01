# Meridian

An open-source Kotlin Multiplatform weather library and CLI. It fetches forecasts, searches for places and reads official weather alerts, talking to weather providers directly from the device, so no Meridian account or backend is needed.

```kotlin
val meridian = Meridian.create()
try {
    val forecast = meridian.forecast(LatLon(19.4326, -99.1332))
    println(forecast)
} finally {
    meridian.close()
}
```

**Status:** experimental. The API can change, and there is no stable release yet.

## What it does

- Forecasts: current conditions, apparent temperature, hourly and daily values, up to 10 days when the provider has them.
- Place search: city names or coordinates, backed by GeoNames through Open-Meteo.
- Air quality: US and European indexes and main pollutants, with pollen in Europe in season. These are modelled values, not station readings.
- Alerts: official SMN rain alerts in Mexico and NWS alerts in the US and its territories. Near the US and Mexico border, a result can be partial if one source fails.
- Models: Open-Meteo Best Match, NOAA GFS and ECMWF IFS, plus an experimental equal-weight blend of GFS and IFS.
- Storage: optional on Android and JVM desktop. Saved forecasts keep the time they were fetched.

The blend shows where models disagree, including a temperature range. The daily peak wind comes from GFS alone, and is empty for a day when GFS does not have all 24 hours. Hourly wind is still blended. Agreement between rain models is not a calibrated probability of rain. Whether blending improves accuracy remains under evaluation.

## Try it

Build with JDK 21 and the Gradle wrapper:

```sh
./gradlew :meridian-cli:installDist
```

Then run the launcher at `meridian-cli/build/install/meridian/bin/meridian` (`.bat` on Windows):

```sh
meridian forecast "Mexico City"
meridian forecast "Mexico City" --json
meridian forecast "Mexico City" --model gfs
meridian blend "Mexico City"
meridian alerts --lat 19.4326 --lon -99.1332 --lang es
```

CI builds are attached to successful runs of the [Meridian CLI workflow](https://github.com/INFORMATION89/Meridian-Engine/actions/workflows/meridian-cli.yml). They expire after a while, and the macOS download contains an inner tar archive that preserves the app-image layout.

`--fixtures` runs against recorded data instead of live providers. `meridian --help` lists the options and exit codes.

## Use

In a Kotlin app:

```kotlin
val meridian = Meridian.create() // persistence is off by default
try {
    val places = meridian.searchPlaces("Mexico City")
    val forecast = meridian.forecast(LatLon(19.4326, -99.1332))
    val alerts = meridian.alerts(LatLon(19.4326, -99.1332), language = "es")
    // Handle Outcome.Ok or Outcome.Failed for each call.
} finally {
    meridian.close()
}
```

For alerts, show the returned attributions and check coverage. A `PARTIAL` result contains alerts from the sources that answered and may omit others. Near a warning boundary, the rounded NWS point can fall on the other side by up to about 0.75 km.

The consuming app keeps the interface, refresh policy and settings. Meridian returns the data with its source and fetch time attached. With storage enabled, `Cache.AllowStale` reads the last saved forecast, still stamped with when it was fetched.

### Using Meridian in an app

- **One engine per app.** Create it once (`Meridian.create()`, or `Meridian.create(Storage.sqlite(context))` on Android to save forecasts). Creating it does no network or disk work. Call `close()` at shutdown: it is safe to call twice, and calls still running then throw `EngineClosedException`.
- **Calls are `suspend`.** Call them from any coroutine scope, including the UI's; reading the providers' responses happens off your thread. Cancelling your coroutine cancels the request and saves nothing.
- **Check input first.** An out-of-range `LatLon`, a place query shorter than 2 or longer than 100 characters, a `limit` outside 1–10 or a bad language tag throws `IllegalArgumentException`.
- **Failures are results.** A call returns `Outcome.Failed(problem)` with `OFFLINE`, `TIMEOUT` (15 s), `RATE_LIMITED`, `SOURCE_ERROR`, `BAD_RESPONSE`, `STORAGE_ERROR` or `KEY_REJECTED` (AccuWeather only) instead of throwing. (`clearStoredData()` is the exception: it throws `IllegalStateException` if it cannot clear.)
- **Say how old data is.** `fetchedAt` is when the data was originally fetched; `stale = true` means the network failed and you got the saved copy.
- **Pick a cache policy.** `NetworkOnly` (default) always asks. `PreferFresh` reuses a saved forecast under 15 minutes old, else asks, and does not fall back if that fails. `AllowStale(maxAge)` asks first and falls back to a saved forecast up to `maxAge` old (kept 7 days at most). A typical app uses `AllowStale(7.days)` to refresh and `PreferFresh` when reopening. Saved data is keyed by coordinates rounded to two decimals, stays in Android's no-backup folder, and `clearStoredData()` wipes it for every engine sharing it.
- **Expect gaps.** Every weather value can be `null`, and so can `Forecast.current`: show a dash, never 0. Units are in the names (°C, km/h, mm, %). An hour's rain and gusts cover the hour before its `time`; `Day.date` is in the place's `timeZone`. Words and icons for `WeatherCondition` are yours.
- **Check alert coverage.** SMN supplies official rain alerts for Mexico and NWS supplies alerts for the US and its territories. Outside both regions Meridian returns `NOT_COVERED` without making a request. `COVERED` with an empty list means there are no current alerts. Meridian drops expired alerts and preserves the official text. Avoid implying that either source endorses your app.
- **Show the credits.** Display every entry of `attributions` wherever the data appears. Open-Meteo's free service is for non-commercial use.
- **Refresh modestly.** Meridian has no scheduler; your app decides when to ask, for example no more than every 15 minutes per place. A built-in Open-Meteo budget (about three forecasts a minute) returns `RATE_LIMITED` when exceeded.
- **Bring the location.** Meridian never reads GPS; pass the coordinates your app has.

#### Optional: AccuWeather with the user's own key

Meridian ships no AccuWeather key. If your user has one from [AccuWeather's developer site](https://developer.accuweather.com/), pass it when you create the engine and ask for that model:

```kotlin
val meridian = Meridian.create(Storage.None, accuWeatherKey = usersKey) // or your own storage
val forecast = meridian.forecast(location, model = ForecastModel.ACCUWEATHER)
```

From Swift it is `Meridian.companion.create(storage:accuWeatherKey:)` with the model `.accuweather`. Without a key, keep using `create(storage:)`.

- **The key.** Meridian keeps it in memory only and sends it only to AccuWeather, over HTTPS. Storing it safely is your app's job. AccuWeather advises against keys inside client apps, so decide whether to put your own server in between. A missing or refused key gives `KEY_REJECTED`.
- **Credit.** Every screen that shows this data must show AccuWeather's name and logo (at least 70 px wide), linked to [accuweather.com](https://www.accuweather.com/). Drawing the logo is your app's job.
- **Removing the key.** Close the engine, create one without the key and call `clearStoredData()`.
- **Limits.** Each refresh uses three calls from the user's plan, four the first time for a place. The forecast covers 12 hours and 5 days. Some values can be `null`.
- **AccuWeather's terms.** The user's plan is bound by the [terms of use](https://developer.accuweather.com/documentation/terms-of-use). Do not mix this data with other weather data, change it, or use it to train machine learning. It is never part of `blend()`.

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

## What leaves the device

Meridian makes these requests:

- Forecasts and blends, from Open-Meteo: the place, rounded to two decimal places.
- Air quality, from Open-Meteo: the place, rounded to two decimal places.
- Place search, from Open-Meteo's geocoding: the text you typed.
- AccuWeather, only with your own key: the place, rounded to two decimal places. The key goes only to AccuWeather.
- US alerts, from NWS: the place, rounded to two decimal places.
- Mexico alerts, from SMN: no location. Meridian downloads SMN's national feed and checks your place on the device.

Meridian has no telemetry, analytics or crash reporting.

## Platforms

| Platform | Artifact | Verified so far |
| --- | --- | --- |
| Android | AAR, optional SQLite storage AAR | The distribution zip runs on API 29 and 36 emulators; physical devices pending |
| iOS | Swift-friendly XCFramework | ARM64 simulator with the extracted package; device slice builds |
| macOS, Windows, Linux | JVM library and CLI | Runtime tested on macOS ARM64, Windows x64 and Linux x64 |

Physical Android and iOS devices, Android ARM64 devices, native desktop libraries and final mobile notices are still unverified. An internal [macOS menu bar preview](samples/macos-preview/README.md) uses the CLI for now.

Also unverified or missing:

- Only Android Gradle plugin 9.3.1, Kotlin 2.4.21 and JDK 21 are tested.
- The iOS device slice has not run on a device.
- iOS has no saving on the device.
- There is no public `Package.swift`.
- The CLI and the Mac app are not signed with a developer certificate and not notarized.
- Alerts near the Canada border use a 1 km tolerance.

## Documentation

- [Public API design](docs/designs/API_V1_SKETCH.md)
- [Android distribution](docs/recommendations/S6_ANDROID_DISTRIBUTION.md): a zip on GitHub releases; Maven Central comes later, after an app using Meridian ships (D-008)
- [iOS consumer example](ios-consumer)
- [Current limitations and verification notes](continue.md)
- [Project overview](PROJECT_OVERVIEW.md) and [roadmap](docs/ROADMAP.md)
- [Master plan](PLAN.md) and [specifications](docs/specs)

## Development

Build with JDK 21 and the Gradle wrapper. Read [AGENTS.md](AGENTS.md), [RULES.md](RULES.md) and [CLEAN_ROOM.md](CLEAN_ROOM.md) before changing code.

Public API dumps live in `engine/api` and `meridian-storage-sqlite/api`. CI runs `checkKotlinAbi` on both modules and fails when a public signature changes. After an intended public API change, run `./gradlew :engine:updateKotlinAbi :meridian-storage-sqlite:updateKotlinAbi` and commit the updated dump.

## License

Apache 2.0. See [LICENSE](LICENSE), and [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) for dependency licenses and data attribution.

Forecast data comes from [Open-Meteo](https://open-meteo.com/), which also supplies [GeoNames](https://www.geonames.org/) place data. Air quality comes from the [Copernicus Atmosphere Monitoring Service](https://atmosphere.copernicus.eu/) through Open-Meteo. Mexico rain alerts come from [SMN](https://smn.conagua.gob.mx/) and US alerts from the [National Weather Service](https://www.weather.gov/). For US alerts Meridian sends the place rounded to two decimal places to NWS. Their terms apply separately from Meridian's license. The hosted Open-Meteo access is non-commercial; commercial use needs its own review.

Meridian is not an official weather warning authority.
