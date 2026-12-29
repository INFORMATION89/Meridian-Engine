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
- Alerts: official SMN rain alerts in Mexico and NWS alerts in the US and its territories. Near the US and Mexico border, a result can be partial if one source fails.
- Models: Open-Meteo Best Match, NOAA GFS and ECMWF IFS, plus an experimental equal-weight blend of GFS and IFS.
- Storage: optional on Android and JVM desktop. Saved forecasts keep the time they were fetched.

The blend shows where models disagree, including a temperature range. Agreement between rain models is not a calibrated probability of rain. Whether blending improves accuracy remains under evaluation.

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

## Platforms

| Platform | Artifact | Verified so far |
| --- | --- | --- |
| Android | AAR, optional SQLite storage AAR | x86_64 emulator; exact distribution package pending |
| iOS | Swift-friendly XCFramework | ARM64 simulator with the extracted package; device slice builds |
| macOS, Windows, Linux | JVM library and CLI | Runtime tested on macOS ARM64, Windows x64 and Linux x64 |

Physical Android and iOS devices, Android ARM64, native desktop libraries and final mobile notices are still unverified. An internal [macOS menu bar preview](samples/macos-preview/README.md) uses the CLI for now.

## Documentation

- [Public API design](docs/designs/API_V1_SKETCH.md)
- [Android distribution](docs/recommendations/S6_ANDROID_DISTRIBUTION.md)
- [iOS consumer example](ios-consumer)
- [Current limitations and verification notes](continue.md)
- [Project overview](PROJECT_OVERVIEW.md) and [roadmap](docs/ROADMAP.md)
- [Master plan](PLAN.md) and [specifications](docs/specs)

## Development

Build with JDK 21 and the Gradle wrapper. Read [AGENTS.md](AGENTS.md), [RULES.md](RULES.md) and [CLEAN_ROOM.md](CLEAN_ROOM.md) before changing code.

## License

Apache 2.0. See [LICENSE](LICENSE), and [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md) for dependency licenses and data attribution.

Forecast data comes from [Open-Meteo](https://open-meteo.com/), which also supplies [GeoNames](https://www.geonames.org/) place data. Mexico rain alerts come from [SMN](https://smn.conagua.gob.mx/) and US alerts from the [National Weather Service](https://www.weather.gov/). For US alerts Meridian sends the place rounded to two decimal places to NWS. Their terms apply separately from Meridian's license. The hosted Open-Meteo access is non-commercial; commercial use needs its own review.

Meridian is not an official weather warning authority.
