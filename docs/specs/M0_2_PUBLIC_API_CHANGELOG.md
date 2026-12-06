# M0.2 public API changelog (pre-1.0)

**Status:** record of changes to the experimental contract in PR #20, from the first prototype (CI #266, head `b32f5ab`) to the head `6c4a065`. The whole contract is under the `@ExperimentalWeatherContractSpike` opt-in marker and is not a stable API; these changes are breaking by design while the contract is pre-1.0. Behaviour is described in [`M0_2_PUBLIC_API_STORAGE.md`](M0_2_PUBLIC_API_STORAGE.md); the reasons are in the [O1](../design/M0_2_SAMPLE_PROVENANCE.md) and [O2](../design/M0_2_LIFECYCLE_CANCELLATION.md) designs. The original M0.2 changes were approved on 2026-11-28. The S1 design was approved on 2026-12-03.

## Result model (task 8)

- **Removed:** `WeatherFeatureData`, `WeatherValue`, `SourceProvenance`, `WeatherVariable`.
- **Added:** `FeatureData` (feature, optional `TimeZoneId`, list of `Series`), `Series` (quantity, unit, statistic, vertical reference, method, samples), `Sample` (valid time, value, quality, provenance, derived `forecastLeadMillis`), `ValidTime` (`At`, `Interval`, `LocalDay`), `SampleValue` (`Present`, `Missing` with a `MissingReason`), `QualityState`, `Provenance`, `SourceIdentity`, `Retrieval`, `NativeResolution`, `Derivation` (`Native`, `Transformed`, `Combined`), `Contribution`, `MethodId`, `DataNature`, `TransformationKind`, `TimeStatistic`, `CalendarDate`, `TimeZoneId`, and the open id sets `Quantity` and `VerticalReference`.
- **Changed:** `WeatherUnit` gains `MILLIMETRES`. `FeatureData.freshness` is the least fresh retrieval behind the data.
- **Plain classes:** no public `data class` remains. `GeoCoordinates`, `WeatherRequest`, `WeatherResult`, `WeatherProblem`, `FeatureOutcome` and its cases are plain classes with value equality (through the public base class `ValueObject`); `copy` and `componentN` are gone. Result types have internal constructors; consumers build only `GeoCoordinates` and `WeatherRequest`.
- **Not included:** uncertainty (deferred), unit conversion.

## Outcomes and errors (tasks 4 and 5)

- `FeatureOutcome.Unavailable` and `FeatureOutcome.Failed` hold a list of `problems`; `problem` returns the first. Every storage problem during a request is now reported next to the source outcome.
- New `WeatherProblemCode` values: `CACHE_EXPIRED`, `TIMEOUT`, `SOURCE_RESPONSE_INVALID`, `INTERNAL_ERROR`. An unexpected exception from a source is now `INTERNAL_ERROR` (it was `TRANSPORT_FAILURE`) and carries no message.
- `WeatherRequest` gains an optional `timeoutMillis`: a deadline for each source call that can only shorten the 15 s default.
- `EngineClosedException` is new; `fetch` declares it with `@Throws` so Swift receives an error.

## Freshness and storage (task 4)

- **Behaviour change:** `maxStaleAgeMillis` is measured from expiry, not from fetch time. Data is fresh while `now < expiresAt`, stale-but-usable until `expiresAt + maxStaleAgeMillis`, and expired after that; expired data is never returned (`Unavailable` with `CACHE_EXPIRED`).
- **Added:** `StorageOption` with `none()` (default) and `inMemory()`. Cache policies other than `NETWORK_ONLY` with `none()` behave like `NETWORK_ONLY`.
- **Behaviour change:** cache coordinates are normalised (`-0.0` to `0.0`) and rounded to 2 decimals (about 1.1 km).

## Engine lifecycle and sources (tasks 5 to 7)

- **Added:** the engine is `AutoCloseable`. `close()` is idempotent, cancels in-flight requests and never waits; interrupted callers get `EngineClosedException`.
- **Behaviour change:** the features of one request run concurrently, outcomes keep a fixed order, a source call has a 15 s default deadline, and a cancelled fetch never writes to the cache.
- **Removed from the public API:** `WeatherSource` and `WeatherClock` are internal, and the engine has no public constructor. Weather sources come only from Meridian modules. Consumers get engines from `WeatherContractDemo.createEngine()` and `MeridianFixtures.engine(...)`.
- **Added for consumers' tests:** `MeridianFixtures`, `FixtureClock`, `FixtureScenario` (`ALL_AVAILABLE`, `SOURCE_FAILS`, `AVAILABLE_THEN_FAILS`, `SOURCE_WAITS_UNTIL_CANCELLED`) and `FixtureObserver`.
- **Added (Java and Android):** `FetchAsync.fetchAsync(engine, request)` returns a `CompletableFuture`; cancelling it cancels the source call.
- **Added (Swift):** `MeridianSwift.fetch(...)` and `FetchHandle` in the framework, and the Swift package function `fetchWeather(engine:request:)` with `MeridianFetchError`. No new dependency.

## Open-Meteo source (task 25)

- **Added:** `WeatherFeature.DAILY_FORECAST`; `Quantity` and `WeatherUnit` values and `TimeStatistic` values needed by the M1 field table (spec section 6.3); public `WeatherCondition` and `WmoWeatherCode` (WMO code to condition).
- **Doc change:** `FeatureData.timeZone` may be set on any feature when the source knows the zone; it is still required for `LocalDay` samples.
- **Behaviour:** `MeridianFixtures` returns `Unavailable(SOURCE_UNAVAILABLE)` for `DAILY_FORECAST`. The Open-Meteo source is internal; consumers do not construct it. Access to it comes through the public factory (task 27).

## Public engine factory (task 27)

- **Added:** `MeridianEngine.create(config)`, `EngineConfig(sources, storage)` and `EngineSource.openMeteo()`. All are under the `ExperimentalWeatherContractSpike` marker, which stays.
- **Behaviour:** v0.1 takes exactly one source per engine (more is rejected). Default storage is `StorageOption.none()`. The engine still has no public constructor and `WeatherSource` stays internal.
- **Added for consumers' tests:** `MeridianFixtures.openMeteoEngine(clock, storage)`: the real Open-Meteo source reading a fixed, network-free response, built through the factory.

## Not API changes, recorded for completeness

- **CI:** a `changes` job skips the macOS Apple/iOS job only when the whole pull request touches nothing but Android, desktop or documentation files (`android-consumer`, `desktop-consumer`, `engine/src/androidMain`, `desktopMain`, `desktopTest`, `docs`, `*.md`). Common code, build files, CI scripts, the workflow itself and manual runs always run it. The Opus review checks this rule in task 11.
- **Test client:** the Darwin probe sets `waitsForConnectivity = false` and an empty proxy dictionary (test evidence code only; the M1 HTTP client keeps system proxies).


## Shared place search (S2)

- `PlaceSearchRequest`, `PlaceSearchResult`, `Place`, `Attribution`, and `GridCell` use value equality and remain experimental. The engine exposes suspending `searchPlaces` and Java-friendly `searchPlacesAsync` on desktop and Android. Search uses the engine's existing cancellation and close behavior.
- `WeatherRequest.elevationMeters` optionally supplies elevation to Open-Meteo. Cache keys distinguish elevations in 10-metre steps.
- `WeatherResult.attributions` and `PlaceSearchResult.attributions` carry the applicable provider credits. `NativeResolution.gridCell` optionally identifies the model grid point. Cached grid coordinates use two decimal places.
- Place search shares the forecast request budget and keeps queries and results transient. The CLI uses the same engine search path with live and fixture data.

## Optional on-device forecast storage (S3)

- Android apps can opt in with `SqliteStorage.persistent(context)` from `meridian-storage-sqlite`. JVM desktop apps opt in with `SqliteStorage.persistent(appId)`. Pass the returned `StorageOption` to `EngineConfig`.
- `WeatherContractEngine.clearStoredData()` and the JVM/Android `clearStoredDataAsync()` delete saved forecasts. An in-flight request started before a successful clear cannot repopulate the same engine's store.
- Request `CachePolicy.ALLOW_STALE` with the desired stale age when fetching a forecast to use offline. A saved record expires at the forecast's expiry plus that age, with a maximum retention of seven days from the original fetch. An expired record inside the database retention window can report `CACHE_EXPIRED` if a later request permits a shorter stale period. Once swept, it is a cache miss.
- The optional store uses a versioned SQLite database. Each committed row holds one complete, checksummed feature record, the rounded cache identity, and the retention cutoff. Android stores it in the app's no-backup directory. Schema versions newer than this implementation are left in place. An unreadable record is treated as a storage failure; a corrupt payload is removed if it still matches the inspected record.

## Clear generation shared across engines (A1)

- No public type changed. `clearStoredData()` now also stops in-flight writes of other engines or processes that share the same SQLite file: the clear generation lives in the database (schema version 2, table `store_state`) and a write made under an older generation is dropped inside the same transaction.
- Databases at version 1 migrate in place and keep their records. A missing generation row means generation 0.
- Records past retention are deleted at the next use of the store; there is no background job.

## Official alerts for Mexico (S5)

- New experimental types: `AlertRequest`, `AlertResult`, `OfficialAlert`, `AlertId`, `AlertCoverage` (`COVERED`, `NOT_COVERED`, `UNKNOWN`), `AlertSeverity`, `AlertUrgency`, `AlertCertainty`, `AlertCategory`, `AlertMessageType`, `AreaPrecision`. Constructors of results are internal. They follow S1 section 7.
- New engine methods: suspending `getAlerts` and Java-friendly `getAlertsAsync` (desktop and Android), with the same cancellation and close behaviour as `fetch`.
- Source: SMN's CAP feed, credit in `AlertResult.attributions`. The place's coordinates are never sent; the area test runs on the device. The feed is read at most every 15 minutes per engine and each message is downloaded once, at most 20 per read.
- Alerts are kept in memory only in this version. Nothing is written to the on-device store, so `ALLOW_STALE` helps only while the engine is alive.
