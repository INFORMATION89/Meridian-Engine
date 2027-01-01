Meridian iOS framework (experimental, for development and testing)

Files
- MeridianShared.xcframework  release build, static, iosArm64 + iosSimulatorArm64 (Kotlin dependencies are linked in)
- LICENSE, THIRD-PARTY-NOTICES.md, CREDITS.md  keep these with any app that ships Meridian

Use
1. Unzip, then add MeridianShared.xcframework to your Xcode target (Frameworks, Libraries) or as a SwiftPM binaryTarget with a local path.
2. Show the credits in CREDITS.md wherever you show the data. Check alert coverage: PARTIAL means one of the two border sources did not answer. US alert requests send the place rounded to two decimal places to NWS.
3. Air quality comes from airQuality(). Show both of its credits: Open-Meteo and Copernicus.
4. AccuWeather forecasts are optional. They need your user's own API key, and Meridian ships none. Wherever that data appears, show AccuWeather's name and logo, linked to accuweather.com.

Not verified yet: physical iOS devices. CI ran the tests on the iOS simulator only. There is no on-device saving on iOS.
