# Meridian M8: air quality (Open-Meteo, CAMS)

**Status:** approved by the owner on 2026-12-31 ("Approve it", D-010). The owner chose the source earlier (D-006).

**Facts checked:** 2026-12-31 against open-meteo.com/en/docs/air-quality-api and open-meteo.com/en/licence. Copernicus's own acknowledgement page (confluence.ecmwf.int) refused the fetch, and the Copernicus licence link on Open-Meteo's licence page returned 404. Section 8 says what AQ3 must confirm before release.

## 1. What an app gets

One call returns air quality for a place: the current values and the next 5 days by the hour.

| Value | Field | Unit | Where |
|---|---|---|---|
| US AQI | `usAqi` | US AQI, 0 to 500 | everywhere |
| European AQI | `europeanAqi` | European AQI, 0 and up | everywhere |
| Fine particles | `pm25` | µg/m³ | everywhere |
| Coarse particles | `pm10` | µg/m³ | everywhere |
| Ozone | `ozone` | µg/m³ | everywhere |
| Nitrogen dioxide | `nitrogenDioxide` | µg/m³ | everywhere |
| Sulphur dioxide | `sulphurDioxide` | µg/m³ | everywhere |
| Carbon monoxide | `carbonMonoxide` | µg/m³ | everywhere |
| Pollen: alder, birch, grass, mugwort, olive, ragweed | `pollen` | grains/m³ | Europe only, in pollen season |

Left out, with the reason:

- **UV index.** `forecast()` already returns it (`Hour.uvIndex`, `Day.uvIndexMax`). A second UV from another model would give an app two numbers for one thing.
- **Sub-indices** (`us_aqi_pm2_5` and the rest). Open-Meteo's page does not list them under current values, and the headline AQI is already the largest of them. They can be added later without breaking anything.
- **Dust, aerosol optical depth, ammonia, methane, CO₂.** Not asked for. Ammonia is Europe only.
- **AQI categories** ("Good", "Moderate"). Display text belongs to the app, as with `WeatherCondition`. The bands are in section 5 so an app can map them.
- **Blending.** There is one source, so there is nothing to blend.

## 2. Public API (added by AQ3)

```kotlin
public suspend fun Meridian.airQuality(location: LatLon, cache: Cache = Cache.NetworkOnly): Outcome<AirQuality>

@Serializable
public data class AirQuality(
    val timeZone: String,
    val current: AirNow?,
    val hourly: List<AirHour>,
    /** True when some returned pollen value is above 0. False outside Europe and out of season. */
    val hasPollen: Boolean,
)

@Serializable
public data class AirNow(
    val time: Instant,
    val usAqi: Double?, val europeanAqi: Double?,
    val pm25: Double?, val pm10: Double?, val ozone: Double?,
    val nitrogenDioxide: Double?, val sulphurDioxide: Double?, val carbonMonoxide: Double?,
    val pollen: Pollen?,
)

@Serializable
public data class AirHour(
    val time: Instant,
    val usAqi: Double?, val europeanAqi: Double?,
    val pm25: Double?, val pm10: Double?, val ozone: Double?,
    val nitrogenDioxide: Double?, val sulphurDioxide: Double?, val carbonMonoxide: Double?,
    val pollen: Pollen?,
)

/** Grains per cubic metre. Null for a value the source did not give. */
@Serializable
public data class Pollen(
    val alder: Double?, val birch: Double?, val grass: Double?,
    val mugwort: Double?, val olive: Double?, val ragweed: Double?,
)
```

- Units sit in the KDoc, not the names, because every pollutant is µg/m³ and every pollen is grains/m³. `Forecast` puts units in names because its fields mix units.
- A missing value is null, never zero, as in `Forecast`.
- `pollen` is null when all six are null for that time. `hasPollen` lets an app hide the pollen section instead of showing six blanks.
- Outcome, problems, freshness flags and credits work as in `forecast()`. No new `Problem` value is needed.
- Swift: the facade gets the same call and types (AQ3), following the pattern of `forecast()`.
- ABI dumps in `engine/api/` change. The changelog entry goes in `CHANGELOG.md`.

## 3. Request

`GET https://air-quality-api.open-meteo.com/v1/air-quality` (no key)

| Parameter | Value | Why |
|---|---|---|
| `latitude`, `longitude` | rounded to 2 decimals | Same rule and cache key as `forecast()` |
| `current` | the 14 variables below | |
| `hourly` | the same 14 | |
| `timezone` | `auto` | Same as `forecast()`; the zone must be a valid IANA name |
| `timeformat` | `unixtime` | Same as `forecast()` |
| `forecast_days` | 5 | The global model's length. Europe's model gives 4, so a European place has nulls on day 5 for pollen |
| `domains` | not sent (`auto`) | Open-Meteo uses its 11 km Europe model where it covers the place and its 45 km global model elsewhere |
| `past_days`, `cell_selection` | not sent | |

Variables (14): `us_aqi`, `european_aqi`, `pm2_5`, `pm10`, `ozone`, `nitrogen_dioxide`, `sulphur_dioxide`, `carbon_monoxide`, `alder_pollen`, `birch_pollen`, `grass_pollen`, `mugwort_pollen`, `olive_pollen`, `ragweed_pollen`.

Pollen is always asked for. Meridian doesn't guess whether a place is in Europe; the response decides.

Hourly data starts at 00:00 today in the place's zone. The engine keeps hours from the start of the current hour onward, so the list matches `forecast()`.

## 4. Response handling

The same rules as `forecast()` (M1 section 5):

- Each value array must be as long as `time`. If not, the call fails with `BAD_RESPONSE`.
- `null` stays null.
- A negative value, a non-finite value, or a US AQI above 500 is invalid and becomes null. European AQI has no upper limit (above 100 is "extremely poor").
- Each `*_units` entry is checked. The expected strings come from the recorded fixtures (AQ2), because the docs page shows labels, not the exact strings. A different unit makes that series null. The engine never converts.
- A missing `time` array or an unreadable body gives `BAD_RESPONSE`. No source text goes into a problem.

Found while recording the fixtures (AQ2):

- The unit strings are `USAQI`, `EAQI`, `μg/m³` (the first letter is the Greek mu, U+03BC) and `grains/m³`.
- Out of season, Europe's model returns pollen as `0.0`, not as null. Zeros are real readings and are kept, but `hasPollen` is true only when some pollen value is above 0, so it is false for Berlin in December.

## 5. AQI bands (for apps, from Open-Meteo's page)

- US AQI: 0–50 good, 51–100 moderate, 101–150 unhealthy for sensitive groups, 151–200 unhealthy, 201–300 very unhealthy, 301–500 hazardous.
- European AQI: 0–20 good, 20–40 fair, 40–60 moderate, 60–80 poor, 80–100 very poor, above 100 extremely poor.

Open-Meteo computes each headline index as the largest of its pollutant sub-indices. The docs don't give the averaging windows. Meridian passes the numbers through and states that they come from a model, not a monitor.

## 6. Calls, budget and cache

- **One HTTP call** per `airQuality()` request.
- **Budget:** the shared Open-Meteo budget (`OpenMeteoBudget`), because the free limits count per IP address across Open-Meteo's APIs. Weight by the M1 formula: 28 variables over 5 days is max(1, 28/10) × 1 = 2.8.
- **Freshness:** 1 hour (M2 section "Source selection"). With `Cache.PreferFresh`, a saved result younger than 1 hour is returned without a call. Open-Meteo updates the global model every 12 hours and Europe's every 24.
- **Cache key:** `air:<lat>:<lon>` with 2-decimal coordinates. Retention and `clearStoredData()` as for every other key.
- **Retries, timeout, errors, User-Agent, redirects:** the same `SourceHttp` rules as `forecast()`.

## 7. Privacy

The rounded coordinates go to one more host, `air-quality-api.open-meteo.com`. AQ3 adds it to README "What leaves the device", `wiki/Where-the-data-comes-from.md` and the `inspect.py` host list. Nothing is sent unless the app calls `airQuality()`.

## 8. Credit

Open-Meteo asks for credit to CAMS and to Open-Meteo. Every `airQuality()` outcome, including a failure, carries two attributions:

1. `Weather data by Open-Meteo.com`, https://open-meteo.com/, CC BY 4.0 (the existing `OPEN_METEO_ATTRIBUTION`).
2. A new Copernicus attribution. Proposed text: `Contains modified Copernicus Atmosphere Monitoring Service information <year>`, linked to https://atmosphere.copernicus.eu/.

**AQ3 must confirm before release:** the exact Copernicus sentence, licence name and licence URL, from Copernicus's own licence or acknowledgement page. The proposed text is the usual Copernicus form, but it wasn't read from a Copernicus page on 2026-12-31. If the required sentence differs, use it word for word. "Modified" is there because Meridian drops hours and invalid values.

Also in AQ3: `THIRD-PARTY-NOTICES.md`, both `CREDITS.md` files, the iOS `README.txt`, and `inspect.py`'s required credit lines.

## 9. Fixtures (AQ2)

Record into `docs/fixtures/open-meteo/air-quality/`, with URL (2-decimal coordinates), fetch date, credit and SHA-256, the same way as the forecast fixtures:

- Mexico City and Los Angeles (global model, no pollen).
- Berlin (Europe model). December's pollen is all zero, so a copy with pollen values filled in stands in for the season, and its test says so.
- Changed copies: nulls in the middle of a series, a short array, a wrong unit, a negative value, US AQI 600.
- HTTP 400, and HTTP 429 with `Retry-After`.

## 10. Tests (offline)

- Every field from each recorded place, with its unit check.
- Nulls stay null; invalid values become null; a short array or missing `time` gives `BAD_RESPONSE`.
- `pollen` is null when all six are null; `hasPollen` is false for Mexico City and Los Angeles and true for the filled Berlin copy.
- Hours before the current hour are dropped; times follow the returned zone.
- One HTTP call; weight 2.8 taken from the shared budget; the budget refuses before sending.
- Freshness: `PreferFresh` skips the call under 1 hour and calls at 1 hour; `AllowStale` falls back; `clearStoredData()` removes `air:` keys.
- 400, 429, 5xx, timeout, cancellation and engine close give the same outcomes as `forecast()`.
- Both attributions on every outcome, including failures.
- AQ3: ABI dump check, Swift facade test, Android sample on API 29 and 36.

## 11. Done when

- AQ2: the fixture tests pass on desktop.
- AQ3: a standalone consumer gets `AirQuality` with its two credits through the public API, on the full CI matrix.
- AQ4: one live run per platform returns air quality for Mexico City and Los Angeles.

A live run proves the call works. It says nothing about how accurate CAMS is at a given place.

## Consulted

Open-Meteo air quality API docs (parameters, variables, domains, AQI bands, attribution note) and licence page, 2026-12-31. The Copernicus acknowledgement page and licence PDF could not be read that day (403 and 404).
