# Public API v1 sketch (Z2, owner decision D1 approved 2026-12-06)

Replaces `io.meridian.contractspike`. This sketch is binding on names and shapes; bodies and docs are the implementer's. Everything not listed here is `internal`.

## Rules

- Package `io.meridian`. No `@Experimental…` marker, no `ValueObject`, no string ids for closed sets.
- Results are `data class`es with `internal` constructors where callers must not build them.
- Closed sets are `enum class` or `sealed interface`. No `Any`, no nullable `Boolean`.
- Units are fixed and in the property name (°C, mm, km/h, %, degrees). Missing values are `null`.
- Time is `kotlin.time.Instant`; calendar dates are `kotlinx.datetime.LocalDate`.

## Types

```kotlin
public class Meridian internal constructor(/* source, alerts, geocoder, store, clock */) : AutoCloseable {
    public companion object {
        public fun create(storage: Storage = Storage.None): Meridian
    }
    public suspend fun forecast(location: LatLon, cache: Cache = Cache.NetworkOnly): Outcome<Forecast>
    public suspend fun searchPlaces(query: String, language: String? = null, limit: Int = 5): Outcome<List<Place>>
    public suspend fun alerts(location: LatLon, language: String? = null, cache: Cache = Cache.NetworkOnly): Outcome<Alerts>
    public suspend fun clearStoredData()
    override fun close()            // later calls throw EngineClosedException
}

public data class LatLon(val latitude: Double, val longitude: Double)   // init validates range

public sealed interface Cache {
    public data object NetworkOnly : Cache
    public data object PreferFresh : Cache          // saved data if still fresh, else network
    public data class AllowStale(val maxAge: Duration) : Cache   // network, then saved data up to maxAge
}

public sealed interface Outcome<out T> {
    public data class Ok<T>(val value: T, val fetchedAt: Instant, val stale: Boolean,
                            val attributions: List<Attribution>) : Outcome<T>
    public data class Failed(val problem: Problem, val attributions: List<Attribution>) : Outcome<Nothing>
}

public enum class Problem { OFFLINE, TIMEOUT, RATE_LIMITED, SOURCE_ERROR, BAD_RESPONSE, STORAGE_ERROR }

public data class Forecast(val timeZone: String, val current: Current?, val hourly: List<Hour>, val daily: List<Day>)
public data class Current(val time: Instant, val temperatureC: Double?, val apparentTemperatureC: Double?,
    val humidityPercent: Double?, val precipitationMm: Double?, val windKmh: Double?, val windDirectionDegrees: Double?,
    val gustKmh: Double?, val cloudPercent: Double?, val condition: WeatherCondition?, val isDay: Boolean?)
public data class Hour(val time: Instant, val temperatureC: Double?, val apparentTemperatureC: Double?,
    val precipitationProbabilityPercent: Double?, val precipitationMm: Double?, val windKmh: Double?,
    val windDirectionDegrees: Double?, val gustKmh: Double?, val cloudPercent: Double?, val uvIndex: Double?,
    val condition: WeatherCondition?, val isDay: Boolean?)
public data class Day(val date: LocalDate, val maxTemperatureC: Double?, val minTemperatureC: Double?,
    val precipitationMm: Double?, val precipitationProbabilityPercent: Double?, val maxWindKmh: Double?,
    val maxGustKmh: Double?, val uvIndexMax: Double?, val condition: WeatherCondition?,
    val sunrise: Instant?, val sunset: Instant?)

public data class Place(val name: String, val admin1: String?, val country: String?, val countryCode: String?,
    val location: LatLon, val timeZone: String?, val population: Long?)

public data class Alerts(val coverage: AlertCoverage, val alerts: List<OfficialAlert>)
// AlertCoverage, OfficialAlert and the CAP enums stay as they are (data class, no ValueObject).
// AlertCoverage.UNKNOWN goes away: a failed feed is Outcome.Failed.

public data class Attribution(val text: String, val url: String, val licence: String, val licenceUrl: String)
public class Storage internal constructor(/* factory */) { public companion object { public val None; public val InMemory } }
// meridian-storage-sqlite keeps its own `Storage.sqlite(...)` factory through the internal API.
public class EngineClosedException : IllegalStateException
public enum class WeatherCondition { /* unchanged */ }
public object MeridianFixtures { public fun create(scenario: FixtureScenario, clock: ...): Meridian }  // smallest set the sample/Swift tests need
```

## What goes

`WeatherRequest`/`WeatherFeature` (one call returns all three parts; Open-Meteo answers them in one HTTP request), per-request timeouts and elevation, `WeatherResult` per-feature maps, the four `FeatureOutcome`s, `WeatherProblem` lists, the provenance model (`Provenance`, `Derivation`, `Contribution`, `MethodId`, `NativeResolution`, `Retrieval`, `SourceIdentity`, `Quantity`, `VerticalReference`, `ValidTime`, `SampleValue`, `Series`, `Sample`, `FeatureData`, `GridCell`, `TimeZoneId`, `CalendarDate`), `ValueObject`, `EngineConfig`/`EngineSource`, `WeatherContractDemo`, the Java `*Async` wrappers (Solstice is Kotlin), `PlaceSearchRequest` (validation moves into `searchPlaces`; language checked as a simple BCP 47 shape, not the full RFC grammar).

## Kept behaviour (must not regress)

- Cache keys round coordinates to 2 decimals; saved data is opt-in and kept at most 7 days; `clearStoredData` wins against in-flight writes across engines (the clear-generation token stays, with **one** `write` signature).
- SMN fetch limits, CAP parsing, area test and attribution texts.
- Privacy: no HTTP logging; the geocoder sends only the query, language and count.
- Saved alerts (absorbs S5b): `alerts(cache = …)` saves the filtered alert list for the rounded location through the same store, with no CAP `<parameter>` or `<contact>` data; same 7-day limit and clear rules.
- SQLite: a schema version bump drops old records (opt-in cache, nothing to migrate).

## Implementation notes (Z2)

Decisions the sketch left to the implementation. Names and shapes are as sketched.

- **Failures.** A source throws one internal `SourceException(Problem)`; the engine maps it, a 15 s deadline (`TIMEOUT`) and any other exception (`SOURCE_ERROR`) to `Outcome.Failed`. Storage trouble never hides fetched data. `STORAGE_ERROR` is returned only when the network failed and a saved copy was needed but could not be read (it replaces the network problem then). Saving is best effort: a failed write is ignored.
- **Cache.** `PreferFresh` serves saved data younger than 15 minutes (`stale = false`). `AllowStale(maxAge)` tries the network first, then saved data up to `maxAge` old, measured from `fetchedAt` (`stale = true`). Records are kept 7 days whatever `maxAge` says. A network success is saved whenever storage is on.
- **Alerts.** A saved alert list is filtered at read time, so alerts that expired after saving never show. An incomplete SMN read (a message download failed, or more than 20 new messages) is `Failed` (`RATE_LIMITED` for the 20-message limit; the next read continues). A message that is not usable (not CAP, no expiry, over the size limit) is skipped for good. The feed's `changes` note ("filtered to the place and ordered; their text is not altered") moved from `Attribution` (no `changes` field in the sketch) to the CLI text and the `alerts` KDoc.
- **HTTP.** One `SourceHttp` serves Open-Meteo and SMN (before: two copies). Retry policy is Open-Meteo's: 429 up to two retries (waits `Retry-After` up to 5 s, else 1 s then 2 s), one retry for 5xx and for transport errors, same-host redirects only, 2 MB body cap.
- **Open-Meteo.** Wind is requested in m/s and converted to km/h. Values outside their range are `null`. A wrong unit, a short array, an unknown time zone, or a missing or empty hourly or daily time series is `BAD_RESPONSE`. An invalid response cannot replace a saved forecast. `current` is `null` when the response has none.
- **Storage.** `Storage.sqlite(...)` is an extension on `Storage.Companion` (desktop: `appId`; Android: `Context`). Schema version 3 deletes older records. The internal `MeridianStorageInternals.Backend` has one `write` with the clear-generation token; the in-memory store implements it too, so the engine has no generation of its own.
- **Swift.** `MeridianSwift` has `forecast`, `alerts` and `searchPlaces` (callbacks plus a `CallHandle`) and `allowStale(maxAgeMillis:)`, because Swift cannot build a Kotlin `Duration`.
- **Fixtures.** `MeridianFixtures.create(scenario, clock, storage = None, observer = null)`: the real adapters on built-in sample responses; the scenarios only change the forecast source.
- **CLI.** `--timeout` is kept as a deadline around each call. JSON schema is `meridian-cli/2` (see `docs/specs/MERIDIAN_CLI_JSON_SCHEMA.md`).
- **Outcome bound.** `Outcome<out T : Any>` and `Ok<out T : Any>`: an unbounded `T` exports to Objective-C as nullable, so Swift would see `value` as optional. Every result type is non-null.
