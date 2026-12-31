Meridian Android library (experimental, for development and testing)

Files
- meridian-engine-<version>.aar         the engine (forecasts, place search, alerts for Mexico and the US)
- meridian-storage-sqlite-<version>.aar optional: saves the last forecast on the device
- LICENSE, THIRD-PARTY-NOTICES.md, CREDITS.md  keep these with any app that ships Meridian

Requirements (the versions this package was checked with)
- minSdk 26 or newer, compileSdk 36 or newer
- Android Gradle plugin 9.3.1, Kotlin 2.4.21, JDK 21 (the classes are Java 21 bytecode; older tools are not tested)
- Nothing to add to your manifest: the engine AAR declares the INTERNET permission.

Install
1. Copy the AARs into your app's libs folder, for example app/libs/.
2. Add them and the libraries they need. The AARs have no POM, so Gradle cannot find these
   libraries by itself; they come from Maven Central and Google as usual.

      dependencies {
          implementation(files("libs/meridian-engine-<version>.aar"))
          implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
          implementation("org.jetbrains.kotlinx:kotlinx-datetime:0.7.1")
          runtimeOnly("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
          runtimeOnly("io.ktor:ktor-client-core:3.6.1")
          runtimeOnly("io.ktor:ktor-client-android:3.6.1")

          // Only if you use the storage AAR:
          implementation(files("libs/meridian-storage-sqlite-<version>.aar"))
          runtimeOnly("app.cash.sqldelight:runtime:2.4.1")
          runtimeOnly("app.cash.sqldelight:android-driver:2.4.1")
      }

3. Create an engine. Nothing touches the network or disk until you call it.

      Meridian.create(Storage.sqlite(context)).use { meridian ->       // or Meridian.create()
          val forecast = meridian.forecast(LatLon(19.4326, -99.1332)) // a suspend call
      }

   Optional AccuWeather forecasts need your user's own API key, and Meridian ships none:
   Meridian.create(storage, accuWeatherKey = usersKey), then
   meridian.forecast(location, model = ForecastModel.ACCUWEATHER). Wherever that data appears,
   show AccuWeather's name and logo linked to accuweather.com. When the user removes the key,
   create an engine without it and call clearStoredData().

4. Read "Using Meridian in an app" in the repository's README for errors, caching and refresh.

5. Show the credits in CREDITS.md wherever you show the data. Each result also carries them
   in `attributions`. Check alert coverage. PARTIAL means one of the two border sources
   did not answer. US alert requests send the place rounded to two decimal places to NWS.

A working example is samples/android-app in the Meridian repository; build it against an
unzipped copy of this package with -Pmeridian.aarDir=<folder with the two AARs>.

Verification
- CI runs the sample, built from these AARs, on x86_64 emulators at API 29 and API 36.
- Not verified: physical Android devices, ARM64 devices, and builds with R8/minification.
