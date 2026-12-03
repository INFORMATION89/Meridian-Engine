# S1: public API for Solstice-ready

**Status:** approved by the owner 2026-12-03 (answers in section 9).
**Builds on:**
- the M0.2 contract (`docs/specs/M0_2_PUBLIC_API_STORAGE.md`, O1 and O2 designs, ADR-0004, the decision register);
- the M1 spec;
- the M1 review (`docs/reports/M1_REVIEW.md`);
- the historical M3 alerts proposal.

**Scope:** the public types an Android app needs for these features:
- forecasts now, hourly and over 10 days;
- city search;
- forecasts for the phone's location;
- the last forecast offline;
- official alerts for Mexico.

The design covers Kotlin on Android and the JVM, and stays Swift-friendly for the later iOS work. It approves no new source (alerts need S4) and no new dependency beyond the SQLDelight baseline already approved in ADR-0003.

## 1. Rules kept from M0.2

- Everything stays behind `@ExperimentalWeatherContractSpike` in `io.meridian.contractspike` until the first stable release.
  - Every public change gets an entry in `docs/specs/M0_2_PUBLIC_API_CHANGELOG.md`.
  - Renaming the package and the marker is deferred to v1.0: one import change for consumers, done once.
- Engines are made only by `MeridianEngine.create(EngineConfig)`. Apps can't supply sources or storage (ADR-0004).
- Nothing is saved unless the app turns it on. `StorageOption.none()` stays the default.
- No exceptions cross the API for weather problems; problems are typed values. Exceptions only for programmer errors (invalid arguments) and `EngineClosedException`.
- Meridian never asks for location permission and never reads GPS. The app passes coordinates.

## 2. Engine surface after Solstice-ready

```kotlin
class WeatherContractEngine : AutoCloseable {
    suspend fun fetch(request: WeatherRequest): WeatherResult            // exists
    suspend fun searchPlaces(request: PlaceSearchRequest): PlaceSearchResult  // S2
    suspend fun alerts(request: AlertRequest): AlertResult               // S5
    suspend fun clearStoredData()                                         // S3
    override fun close()                                                  // exists
}
```

One engine per app process is the intended use, and every method is safe to call concurrently. `close()` cancels pending calls, and their callers get `EngineClosedException` (as built in M0.2). On Android and the JVM, the existing `fetchAsync` pattern is extended to the new methods for Java callers.

## 3. Forecast request: elevation (S2)

```kotlin
class WeatherRequest(
    val location: GeoCoordinates,
    val features: Set<WeatherFeature>,
    val cachePolicy: CachePolicy = CachePolicy.NETWORK_ONLY,
    val maxStaleAgeMillis: Long = 0,
    val timeoutMillis: Long? = null,
    val elevationMeters: Double? = null,   // new: finite, -500..9000
)
```

- When `elevationMeters` is set, Open-Meteo gets `elevation=` rounded to whole metres. When it is null, Open-Meteo uses its 90 m terrain model, as today.
- A `Place` from search carries its elevation, so "search, then forecast" passes it without extra work.
- The cache key gains the elevation, rounded to 10 m (null stays null). Two requests that differ only by elevation don't share a cached forecast.

## 4. Grid cell and credit in results (S2)

- `NativeResolution` gains `gridCell: GridCell?`, where `GridCell(latitude, longitude, elevationMeters)` holds the model grid point Open-Meteo answered for. Stored copies are rounded to 2 decimals, like every stored coordinate.
- `WeatherResult` and `PlaceSearchResult` gain `attributions: List<Attribution>`, with `Attribution(text, url, licence, licenceUrl, changes)`.
  - Apps show these next to the data instead of copying credit text by hand. This keeps every consumer within CC BY 4.0 even when sources change.
  - The CLI switches to them.

## 5. Place search (S2)

```kotlin
class PlaceSearchRequest(
    val query: String,                 // trimmed; 2..100 characters
    val languageTag: String? = null,   // BCP 47, e.g. "es-MX"; null = English
    val maxResults: Int = 5,           // 1..10
    val timeoutMillis: Long? = null,
)

sealed interface PlaceSearchResult {
    val attributions: List<Attribution>
    class Found(val places: List<Place>, ...)            // may be empty: nothing matched
    class Unavailable(val problems: List<WeatherProblem>, ...)
}

class Place(
    val name: String,
    val admin1: String?,          // state or region
    val country: String?,
    val countryCode: String?,     // ISO 3166-1 alpha-2
    val location: GeoCoordinates,
    val elevationMeters: Double?,
    val timeZone: TimeZoneId?,
    val population: Long?,
)
```

- **Source:** the Open-Meteo geocoding API (GeoNames data, CC BY 4.0, already approved in the M1 spec). It shares the Open-Meteo request budget. It follows the same request rules as the forecast source: timeouts, bounded retries, a 2 MB response cap, and no logging of the query or the answer.
- **Not stored:** search queries and answers are never stored, even with storage on.
- **Choosing a place stays with the app.** The engine returns candidates in the provider's order. The CLI's "clearly the biggest place" rule moves to the CLI's own code.
- **Naming the phone's location (reverse geocoding) is not provided.** Open-Meteo has no free reverse lookup. The app names the place itself, for example with Android's built-in `Geocoder`, or shows "My location". This is an owner question (section 9).

## 6. On-device saving (S3)

- **Module and entry points.** The persistent store lives in a new optional module `meridian-storage-sqlite`, so apps that never save anything don't carry SQLite. Public entry points:
  - Android: `SqliteStorage.persistent(context: android.content.Context): StorageOption`
  - JVM desktop: `SqliteStorage.persistent(appId: String): StorageOption`. `appId` is a reverse-domain name, for example `org.example.weather`. Meridian picks the folder: `%LOCALAPPDATA%\<appId>\Meridian` on Windows, `~/Library/Application Support/<appId>/Meridian` on macOS, and `$XDG_DATA_HOME/<appId>/meridian` on Linux (`$XDG_DATA_HOME` defaults to `~/.local/share`).
  - iOS (later): `SqliteStorage.persistent()` in the app's Application Support folder.
- **Hidden internals.** No file path, driver or SQLDelight type is public (ADR-0004). The module reaches the engine's internal store interface through one hook marked with a new `@InternalMeridianApi` opt-in at ERROR level. Apps must not use it, and it carries no compatibility promise.
- **Android backup.** On Android the database goes in the app's no-backup folder (`Context.noBackupFilesDir`), so saved weather isn't copied to cloud backups. This is an owner question (section 9).
- **What is stored:** feature records, keyed as today: coordinates rounded to 2 decimals, the feature, and the elevation from section 3. Also alert feeds (section 7).
- **Atomicity** follows O2 section 4: one complete record or nothing.
- **Schema:** schema version 1, with a migration test from the start. A newer schema than Meridian knows is reported as `STORAGE_READ_FAILED` and left alone (decision register).
- **Retention:** the response cache keeps a record until its expiry plus the request's stale age, and for 7 days at the most (decision register section 3). Old records are swept on open and after writes.
- **Offline use needs no new type.** The app asks with `CachePolicy.ALLOW_STALE` and a `maxStaleAgeMillis` of up to 7 days.
  - Online, it gets fresh data.
  - Offline, it gets the saved forecast as a `Partial` with `DataFreshness.STALE` and `STALE_CACHE_USED`, plus the network problem. The app shows "Last updated …" from `Retrieval.fetchedAtEpochMillis`.
  - Past the stale limit, it gets `Unavailable(CACHE_EXPIRED)`.
  - The sample app shows this.
- **Deletion:** `clearStoredData()` removes everything at once and immediately. Per-category clearing comes with the archive categories (not part of Solstice-ready).

## 7. Official alerts (S5; the source needs owner approval in S4)

```kotlin
class AlertRequest(
    val location: GeoCoordinates,
    val languageTag: String? = null,    // picks the CAP info block; null = the feed's first
    val cachePolicy: CachePolicy = CachePolicy.NETWORK_ONLY,
    val maxStaleAgeMillis: Long = 0,
    val timeoutMillis: Long? = null,
)

class AlertResult(
    val coverage: AlertCoverage,           // COVERED, NOT_COVERED, UNKNOWN
    val alerts: List<OfficialAlert>,       // already filtered to the place, merged and ordered
    val problems: List<WeatherProblem>,
    val freshness: DataFreshness,
    val fetchedAtEpochMillis: Long?,
    val attributions: List<Attribution>,
    val completedAtEpochMillis: Long,
)

class OfficialAlert(
    val id: AlertId,                       // sender + CAP identifier
    val senderName: String,                // issuing agency, always shown
    val event: String,
    val headline: String?,
    val description: String?,
    val instruction: String?,
    val web: String?,
    val languageTag: String?,
    val severity: AlertSeverity,           // EXTREME, SEVERE, MODERATE, MINOR, UNKNOWN
    val urgency: AlertUrgency,             // IMMEDIATE, EXPECTED, FUTURE, PAST, UNKNOWN
    val certainty: AlertCertainty,         // OBSERVED, LIKELY, POSSIBLE, UNLIKELY, UNKNOWN
    val categories: Set<AlertCategory>,    // CAP categories, plus OTHER
    val messageType: AlertMessageType,     // ALERT or UPDATE (cancels are applied, never returned)
    val sentAtEpochMillis: Long,
    val effectiveAtEpochMillis: Long,
    val onsetAtEpochMillis: Long?,
    val expiresAtEpochMillis: Long,
    val expiryEstimated: Boolean,          // true when the feed gave no expiry
    val areaDescription: String,
    val areaPrecision: AreaPrecision,      // POLYGON, CIRCLE, REGION_CODE_ONLY
    val routes: List<String>,              // e.g. "via WMO"
)
```

- **Empty means covered and clear.** An empty list means "no alerts here now" only when `coverage == COVERED`.
  - `NOT_COVERED`: the place is outside every alert region Meridian supports. In Solstice-ready that means outside Mexico.
  - `UNKNOWN`: the feed failed and nothing usable was saved. The app must not say "no alerts" in that case.
- **The location never leaves the device for alerts.** Meridian downloads the region's feed and does the "inside the area" test on the phone, so precise coordinates are never sent.
- CAP rules come from the M3 proposal: only `Actual` and `Public` messages; updates replace and cancels withdraw; no buffer at edges; ordered by severity, urgency, then onset.
- **Expired alerts are never shown,** including from saved data. Saved feeds follow the response-cache retention.
- Area geometry is not public in Solstice-ready, which needs no map. It can be added later without breaking anything.
- Meridian supplies facts only. Notifications, thresholds and wording stay in the app (PLAN.md, ADR-0002).

## 8. Tests the implementing tasks must add

- **S2:**
  - elevation in the URL and in the cache key;
  - the grid cell parsed from the response and rounded in storage;
  - the attributions list on every result;
  - place search with recorded fixtures for one hit, none, several, a 429 and malformed JSON;
  - a check that queries are never stored.
- **S3:**
  - atomic writes under cancellation;
  - the schema migration and the newer-schema refusal;
  - retention sweeping;
  - a stale offline read through `ALLOW_STALE`;
  - `clearStoredData` empties the store;
  - the Android no-backup location (instrumented test on the emulator);
  - the JVM folder chosen for each OS.
- **S5:**
  - the M3 proposal's CAP tests;
  - the three coverage states;
  - a check that no request carries the user's coordinates;
  - expired alerts hidden even from saved data.
- **All:**
  - the public surface is read from Kotlin and Java (and later Swift) contract samples;
  - changelog entries are present.

## 9. Owner questions (answered 2026-12-03: 1 yes, 2 yes, 3 seven days OK)

1. **Naming "my location":** Meridian gives weather for the phone's position but can't name the town (no free service for that). The app names it with the phone's own built-in place lookup, or just shows "My location". **Recommended: yes, the app does it.**
2. **Phone backups:** saved weather is kept out of the phone's cloud backup, because it shows roughly where the user has been. **Recommended: yes, keep it out.**
3. **How long saved weather lasts:** at most 7 days, then it is deleted (already decided in M0.2; shown here so you know offline mode stops after a week).
