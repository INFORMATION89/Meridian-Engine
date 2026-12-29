Meridian Android library (experimental, for development and testing)

Files
- meridian-engine-<version>.aar         the engine (forecasts, city search)
- meridian-storage-sqlite-<version>.aar optional: saves the last forecast on the device
- LICENSE, THIRD-PARTY-NOTICES.md, CREDITS.md  keep these with any app that ships Meridian

Use
1. Copy the AARs into your app (for example app/libs/) and add them with implementation(files(...)).
2. Also add the libraries Meridian needs (Ktor client, kotlinx-coroutines, kotlinx-datetime, SQLDelight runtime and Android driver). These come from Maven Central/Google as usual; the AARs do not bundle them.
3. Show the credits in CREDITS.md wherever you show the data. Check alert coverage: PARTIAL means one of the two border sources did not answer. US alert requests send the place rounded to two decimal places to NWS.

Not verified yet: physical Android devices and the ARM64 runtime. CI ran the library on an x86_64 emulator only.
