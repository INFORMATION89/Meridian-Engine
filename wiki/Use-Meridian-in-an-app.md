# Use Meridian in an app

Meridian is a Kotlin Multiplatform library. Your app asks it for a forecast, a place or the alerts for a coordinate, and decides how to show them. Meridian has no screens of its own and never reads the device location: your app passes the coordinates.

```kotlin
val meridian = Meridian.create()
try {
    val places = meridian.searchPlaces("Mexico City")
    val forecast = meridian.forecast(LatLon(19.4326, -99.1332))
    val alerts = meridian.alerts(LatLon(19.4326, -99.1332), language = "es")
    // Each call returns Outcome.Ok or Outcome.Failed.
} finally {
    meridian.close()
}
```

Create one `Meridian` for the whole app and close it when the app shuts down. Every result carries the time it was fetched and the sources it came from.

## Where it runs

| Platform | What you add | Tested on |
| --- | --- | --- |
| Android 8 (API 26) and later | AAR, plus an optional AAR for saved forecasts | Emulators only so far |
| iOS | Swift-friendly XCFramework | Simulator only so far |
| macOS, Windows, Linux | JVM library | macOS (Apple silicon), Windows x64, Linux x64 |

The library is experimental and its API can change before version 0.1.0. There is no published package yet.

AccuWeather is an optional second forecast source that works only with your user's own API key. Meridian ships none. The [README](https://github.com/INFORMATION89/Meridian-Engine/blob/main/README.md#optional-accuweather-with-the-users-own-key) explains how to pass the key, the AccuWeather logo your app must show and what to do when the user removes the key.

## What your app has to do

- Show the source credits that come with each result wherever you show that data.
- Ship Meridian's license and third-party notices with your app.
- Ask for a new forecast no more than about every 15 minutes for the same place.

The [README](https://github.com/INFORMATION89/Meridian-Engine/blob/main/README.md) has the build steps and the full API notes.
