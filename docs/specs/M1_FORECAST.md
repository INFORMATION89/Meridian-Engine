# Meridian M1: first forecast path (Open-Meteo)

**Status:** approved 2026-11-29 (task 24). M0.3 was owner-approved on 2026-11-29. Owner answers on product questions are in section 1, including the yes to the place-name lookup's terms (section 9).

**Facts re-checked:** 2026-11-29 against open-meteo.com/en/docs, /en/docs/geocoding-api, /en/terms, /en/licence and /en/pricing. Re-check the terms and limits again at task 30 (live smoke check) and before any release.

## 1. Owner decisions (2026-11-29)

| Question | Answer |
|---|---|
| What the CLI shows by default | Now, the next 24 hours, and 10 days |
| How a place is given | Coordinates, and also city names through the Open-Meteo place lookup (owner said yes to its terms, section 9) |
| Units | Metric by default, with an imperial option |
| Saving between runs | None in v0.1. Each run fetches fresh data. Task 29 is not needed |

## 2. Scope

- One source, Open-Meteo, with no blending. Blending starts at task 36.
- The engine returns current, hourly and daily data in the M0.2 sample model with full provenance. The CLI only formats what it gets back.
- Not in scope: alerts, observations, radar, learning, persistent storage, public model choice, and past days. The M1 engine and CLI use Best Match. Task 34 adds internal access to named models.

## 3. Source terms (checked 2026-11-29)

- **Use:** the free API is only for non-commercial use. It has no key and no uptime guarantee. Meridian is free, open source, and has no ads or subscriptions, so it fits.
- **Limitation for apps built on Meridian:** an app with ads or subscriptions needs its own Open-Meteo commercial plan (`customer-api.open-meteo.com` plus `apikey`). v0.1 has no setting for this. It is listed in the README limitations.
- **Free limits:** under 10,000 calls per day, 5,000 per hour, 600 per minute, and 300,000 per month. The limits are counted per IP address. A request costs more than one call when it asks for more than 10 variables or more than 2 weeks: weight = max(1, variables / 10) × max(1, days / 14).
- **Licence:** data is CC BY 4.0. Credit must sit next to the data, link the licence, and say what was changed. The server software is AGPLv3, but Meridian uses only the API and ships none of the server code. The terms say nothing about caching, so the short caches in section 7 are used.

## 4. Request

`GET https://api.open-meteo.com/v1/forecast` (no key)

| Parameter | Value | Why |
|---|---|---|
| `latitude`, `longitude` | rounded to 2 decimals (about 1.1 km), from the M0.2 cache key rule | Matches the cache key and sends less location detail than needed |
| `elevation` | sent only when the place lookup supplies it | Otherwise Open-Meteo's 90 m elevation model is used |
| `current`, `hourly`, `daily` | the lists below, only for the requested features | |
| `timezone` | `auto` | Open-Meteo picks the place's zone, and the response's `timezone` must be a valid IANA zone (checked) |
| `timeformat` | `unixtime` | `utc_offset_seconds` is fixed and ignores daylight saving, so local times come from the zone |
| `forecast_days` | 10 (configurable 1–16) | Owner default |
| `wind_speed_unit` | `ms` | The API default is km/h. Meridian works in m/s |
| `temperature_unit`, `precipitation_unit` | not sent (`celsius`, `mm`) | |
| `models` | unset for Best Match, or exactly one of `ncep_gfs_global` and `ecmwf_ifs` for the internal task 34 adapter | Keeps model outputs separate. The IFS horizon is capped at 15 days. |
| `cell_selection`, `past_days` | not sent | Land cell, no past days |

Variable lists are kept short so a full request (all three features, 10 days) costs at most 3 calls:

- **current (9):** `temperature_2m`, `apparent_temperature`, `relative_humidity_2m`, `weather_code`, `wind_speed_10m`, `wind_direction_10m`, `wind_gusts_10m`, `precipitation`, `is_day`
- **hourly (11):** `temperature_2m`, `apparent_temperature`, `relative_humidity_2m`, `precipitation`, `precipitation_probability`, `weather_code`, `wind_speed_10m`, `wind_direction_10m`, `wind_gusts_10m`, `cloud_cover`, `is_day`
- **daily (8):** `weather_code`, `temperature_2m_max`, `temperature_2m_min`, `precipitation_sum`, `precipitation_probability_max`, `wind_speed_10m_max`, `wind_gusts_10m_max`, `uv_index_max`

Sunrise and sunset are deferred, because the M0.2 model has no clean way to represent an event time. Adding them later doesn't break anything.

The weight is computed from the request before it is sent, using the formula in section 3, and it is recorded in provenance.

Named-model requests use the same field list, conversion and attribution as Best Match. Keep one model per HTTP request and pass the same Open-Meteo budget to any model adapters used together. Identify supplied deterministic fields by provider and requested model. The response does not report run initialization or native time step for each sample. Keep those fields unknown because Open-Meteo interpolates later leads. Keep returned precipitation probability as a provider-supplied field without a deterministic model identity. The recorded IFS response's daily UV is missing and stays missing. See the [approved model decision](../decisions/V0_1_SECOND_FORECAST_SOURCE.md) and [fixtures](../fixtures/open-meteo/README.md).

## 5. Response handling

Response fields: `latitude`, `longitude` and `elevation` of the grid cell; `utc_offset_seconds`, `timezone`, `timezone_abbreviation`; `current` {`time`, `interval`, values}; `hourly` and `daily` {`time`[], value arrays}; and `*_units`.

- Each value array must be the same length as its `time` array. If not, the feature is dropped and gets a `SOURCE_RESPONSE_INVALID` problem.
- `null` becomes `Missing(NOT_PROVIDED)` and is never zero.
- A non-finite value, a value out of range (for example humidity above 100 %), or an unknown weather code becomes `Missing(INVALID_AT_SOURCE)` with quality `INVALID`, and the feature gets one `SOURCE_RESPONSE_INVALID` problem.
- Every `*_units` entry is checked against the expected unit. A different unit makes that series `Missing(INVALID_AT_SOURCE)`. The adapter never guesses a conversion.
- An unparseable body or a missing `time` array drops that feature and gives `SOURCE_RESPONSE_INVALID`. No source text is copied into the problem.
- Daily `time` values must fall on local midnight in the returned zone. If one doesn't, it is invalid.

## 6. Mapping to the M0.2 model

### 6.1 Additions to the public contract

These are listed in `docs/specs/M0_2_PUBLIC_API_CHANGELOG.md` and stay behind `@ExperimentalWeatherContractSpike`. Task 25 adds them.

- `WeatherFeature.DAILY_FORECAST`
- New `Quantity` values: `RELATIVE_HUMIDITY`, `PRECIPITATION_PROBABILITY`, `WIND_SPEED`, `WIND_FROM_DIRECTION`, `WIND_GUST_SPEED`, `CLOUD_COVER`, `WEATHER_CODE`, `DAYLIGHT`, `UV_INDEX`
- New `WeatherUnit` values: `FRACTION`, `METRES_PER_SECOND`, `DEGREES`, `UV_INDEX`, `WMO_CODE`, `FLAG`
- New `TimeStatistic.PROBABILITY_WITHIN`: the chance that an event happens at some point within the interval
- A public `WmoWeatherCode` helper that maps a code to a Meridian condition (table 6.4). The engine stores the code. Text belongs to the consumer.

### 6.2 Time

| Kind | Open-Meteo meaning | Meridian `ValidTime` |
|---|---|---|
| Hourly instant | the moment `t` | `At(t)` |
| Hourly over the preceding hour (precipitation, gusts, probability) | the hour before `t` | `Interval(t − 1 h, t)` |
| Current instant | the moment `time` | `At(time)` |
| Current over a window (precipitation, gusts) | the `interval` seconds before `time` | `Interval(time − interval, time)` |
| Daily | the local day | `LocalDay(date)`, with UTC bounds from kotlinx-datetime in the returned zone (23 or 25 h on daylight-saving days). `FeatureData.timeZone` is set |

### 6.3 Fields

`VerticalReference`: 2 m above ground for temperature and humidity, 10 m for wind, and surface for the rest.

| Open-Meteo | Unit in | Quantity | Unit | Statistic | Time | Conversion |
|---|---|---|---|---|---|---|
| `temperature_2m` (current, hourly) | °C | AIR_TEMPERATURE | CELSIUS | INSTANTANEOUS | At | none |
| `apparent_temperature` (current, hourly) | °C | APPARENT_TEMPERATURE | CELSIUS | INSTANTANEOUS | At | none; method `open-meteo-apparent` v1, source-defined |
| `relative_humidity_2m` | % | RELATIVE_HUMIDITY | FRACTION | INSTANTANEOUS | At | ÷ 100; valid 0–1 |
| `cloud_cover` | % | CLOUD_COVER | FRACTION | INSTANTANEOUS | At | ÷ 100; valid 0–1 |
| `wind_speed_10m` | m/s | WIND_SPEED | METRES_PER_SECOND | INSTANTANEOUS | At | none; valid ≥ 0 |
| `wind_direction_10m` | ° | WIND_FROM_DIRECTION | DEGREES | INSTANTANEOUS | At | none; valid 0–360 |
| `weather_code` (current, hourly) | wmo code | WEATHER_CODE | WMO_CODE | INSTANTANEOUS | At | must be in table 6.4 |
| `is_day` | 0/1 | DAYLIGHT | FLAG | INSTANTANEOUS | At | must be 0 or 1 |
| `wind_gusts_10m` (hourly) | m/s | WIND_GUST_SPEED | METRES_PER_SECOND | MAXIMUM | Interval 1 h | none |
| `wind_gusts_10m` (current) | m/s | WIND_GUST_SPEED | METRES_PER_SECOND | MAXIMUM | Interval `interval` | none |
| `precipitation` (hourly) | mm | PRECIPITATION_AMOUNT | MILLIMETRES | ACCUMULATION | Interval 1 h | none; valid ≥ 0 |
| `precipitation` (current) | mm | PRECIPITATION_AMOUNT | MILLIMETRES | ACCUMULATION | Interval `interval` | none |
| `precipitation_probability` (hourly) | % | PRECIPITATION_PROBABILITY | FRACTION | PROBABILITY_WITHIN | Interval 1 h | ÷ 100; the event is more than 0.1 mm |
| `weather_code` (daily) | wmo code | WEATHER_CODE | WMO_CODE | MAXIMUM (most severe) | LocalDay | must be in table 6.4 |
| `temperature_2m_max` / `_min` | °C | AIR_TEMPERATURE | CELSIUS | MAXIMUM / MINIMUM | LocalDay | none |
| `precipitation_sum` | mm | PRECIPITATION_AMOUNT | MILLIMETRES | ACCUMULATION | LocalDay | none |
| `precipitation_probability_max` | % | PRECIPITATION_PROBABILITY | FRACTION | MAXIMUM | LocalDay | ÷ 100 (the highest hourly chance in the day) |
| `wind_speed_10m_max` | m/s | WIND_SPEED | METRES_PER_SECOND | MAXIMUM | LocalDay | none |
| `wind_gusts_10m_max` | m/s | WIND_GUST_SPEED | METRES_PER_SECOND | MAXIMUM | LocalDay | none |
| `uv_index_max` | index | UV_INDEX | UV_INDEX | MAXIMUM | LocalDay | none; valid ≥ 0 |

Provenance: `DataNature.FORECAST`, source `open-meteo` with model `best_match`, `Derivation.Native`, retrieval fetch time, expiry from section 7, and native resolution of 1 h with the grid cell's coordinates and elevation. The request weight is recorded internally and is not public.

### 6.4 WMO weather codes

| Code | Condition | Code | Condition |
|---|---|---|---|
| 0 | clear | 63, 65 | rain, moderate / heavy |
| 1 | mainly clear | 66, 67 | freezing rain, light / heavy |
| 2 | partly cloudy | 71, 73, 75 | snow, light / moderate / heavy |
| 3 | overcast | 77 | snow grains |
| 45 | fog | 80, 81, 82 | rain showers, light / moderate / violent |
| 48 | rime fog | 85, 86 | snow showers, light / heavy |
| 51, 53, 55 | drizzle, light / moderate / dense | 95 | thunderstorm |
| 56, 57 | freezing drizzle, light / dense | 96, 99 | thunderstorm with hail, light / heavy (some models only) |
| 61 | rain, light | 97 | heavy thunderstorm |

Any other code is invalid (section 5). The CLI shows day or night from `is_day` only where it chooses a symbol.

## 7. Calls, budget and cache

- **One HTTP call per engine request:** the adapter gathers all requested features into one call, so the source receives one request even though M0.2 calls `fetchFeature` once per feature. A failure gives the same problem for each requested feature.
- **Cache:** the M0.2 in-memory response cache with the `FeatureCacheKey` (2-decimal coordinates). Expiry is 15 minutes for current and 60 minutes for hourly and daily (models update every few hours). In the CLI the cache lives only as long as one process (`StorageOption.none()` or `inMemory()`), with nothing on disk.
- **Request budget (per engine, in memory, by weight):** 10 per minute, 100 per hour and 1,000 per day. That is a tenth of the free limits, because those are shared per IP. Before each call the adapter checks the request's weight. If the call would go over, no request is sent and the feature gets `RATE_LIMITED`. The numbers are configurable but can't be set above the free limits.
- **Retries, all inside the request timeout (default 15 s):**
  - HTTP 429 gives `RATE_LIMITED`. Wait for `Retry-After` if it is 5 s or less, otherwise 1 s and then 2 s, with at most 2 retries.
  - 5xx gives `SOURCE_UNAVAILABLE` after 1 retry (1 s).
  - 400 gives `SOURCE_FAILURE` with no retry; the `reason` text is not copied.
  - Other 4xx gives `SOURCE_FAILURE`.
  - Connect or read errors give `TRANSPORT_FAILURE` after 1 retry.
  - The deadline gives `TIMEOUT`.
  - Cancellation stays cancellation.
  - Each retry counts toward the budget.
- **HTTP client:** follows the continue.md HTTP client rule. User-Agent is `Meridian/<version> (+https://github.com/INFORMATION89/Meridian-Engine)`. Redirects only go to the same host. Coordinates, URLs with coordinates, and response bodies are never logged.

## 8. CLI (`meridian`, module `meridian-cli`, JVM)

```
meridian forecast <latitude> <longitude> [options]
meridian forecast "<place name>" [options]
meridian --version | --help
```

| Option | Meaning | Default |
|---|---|---|
| `--current`, `--hourly`, `--daily` | Show only these views; they can be combined | all three |
| `--hours <1–48>` | Hours in the hourly view | 24 |
| `--days <1–16>` | Days in the daily view (also sets `forecast_days`) | 10 |
| `--units metric\|imperial` | Display units | metric |
| `--json` | JSON instead of text | text |
| `--timeout <seconds>` | Request timeout (1–60) | 15 |

- **Coordinates:** decimal degrees, with latitude from −90 to 90 and longitude from −180 to 180. Negative numbers are accepted as positional arguments.
- **Units shown:**
  - metric: °C, km/h, mm, %
  - imperial: °F, mph, in, %
  - Converting from the engine's m/s happens only in the CLI.
- **Text output:** a header with the place, the grid cell, the local zone and the fetch time, then the current conditions, an hourly table in local time, and a daily table with local dates. Missing values show as `–`. Stale or partial data gets a one-line plain-language note. The credit is always the **last line**:
  `Weather data by Open-Meteo.com (https://open-meteo.com/), licensed CC BY 4.0 (https://creativecommons.org/licenses/by/4.0/). Units converted by Meridian.`
- **JSON output:** `{"schema":"meridian-cli/1", "place":{…}, "current":{…}, "hourly":[…], "daily":[…], "problems":[{"feature","code"}], "attribution":{"text","url","licence","licenceUrl","changes"}}`. Values are in the chosen units, with the unit names given. Times are ISO 8601 with offset, and daily dates are `YYYY-MM-DD`. `attribution` is always present. The exact schema is frozen with the fixtures in task 28.
- **Errors** are one plain sentence on stderr, with no stack trace. JSON mode also prints the JSON with `problems`.

| Exit | Meaning |
|---|---|
| 0 | Everything requested was shown |
| 1 | Partial: some views are missing or invalid (shown with notes) |
| 2 | Wrong usage (bad option or coordinates) |
| 3 | Place not found or ambiguous |
| 4 | No data: network, timeout or source unavailable |
| 5 | Rate limited (budget or HTTP 429) |
| 10 | Internal error |

A CLI run makes at most one place lookup and one forecast request.

## 9. Place names (owner approved the terms on 2026-11-29)

- **Service:** Open-Meteo Geocoding API, `GET https://geocoding-api.open-meteo.com/v1/search?name=…&count=5&language=en&format=json`.
  - Matching is by name prefix and ignores case and accents. `"City, Country"` or `"City, State"` narrows the search.
  - The same free non-commercial terms and limits as the forecast API apply.
- **Data:** results come from GeoNames. The credit line is "Location data based on GeoNames (https://www.geonames.org)". The GeoNames licence is CC BY 4.0 (confirmed 2026-11-29 from geonames.org/about.html and geonames.org/export/); the credit line above satisfies the attribution.
- **Behaviour:**
  - If there is no result, or the answer has no `results` field, exit 3 with "No place called … was found".
  - If there are several results, use the first one only when it is clearly the best (population and an exact name match). Otherwise list up to 5 with their country and admin area and exit 3.
  - When a name was used, the place's elevation is passed to the forecast and the GeoNames credit line is added.
  - **Known gap (v0.1 CLI, accepted by review 2026-11-29):** the public engine API has no elevation or forecast-days control, so the CLI passes no elevation, leaves the grid cell out of the header, and limits `--days` to 1-10. Task 31 decided (2026-12-03, `docs/reports/M1_REVIEW.md`): close it in Solstice-ready tasks S1 and S2, which add elevation to the public request and record the grid cell in provenance.
- **Privacy:** the place name goes to Open-Meteo, just as the coordinates do. Nothing is stored.

## 10. Fixtures (recorded 2026-11-29 by task 26)

The recordings, hashes and provenance are in `docs/fixtures/open-meteo/` (README, `SHA256SUMS`, `recorded/`). `generate_kotlin.py` turns them into the generated test file `RecordedFixtures.kt`; never edit that file by hand. Tromsø is recorded in polar night, since June is not recordable until 2027. Nulls, wrong unit, unknown code and short arrays are made by changing a recording, and the tests say so.

The fixtures are Mexico City, Berlin across a daylight-saving change, New York, Sydney in southern summer, Tromsø in June, a response with nulls, an HTTP 400, an HTTP 429 with `Retry-After`, a wrong unit, and an unknown weather code. Add a geocoding hit, an empty result, and an ambiguous result. Each fixture records its URL with coordinates rounded to 2 decimals, the fetch date, and the CC BY credit.

## 11. Tests (offline)

- Every row of 6.3, including unit checks, ranges and conversions, and every row of 6.4.
- Time: preceding-hour intervals; the current `interval`; hours aligned across Berlin's daylight-saving change; local days of 23 or 25 hours; daily dates in the zone.
- Nulls become `Missing(NOT_PROVIDED)`; bad values and codes become `INVALID_AT_SOURCE` plus a problem; mismatched array lengths drop the feature.
- One HTTP call per multi-feature request; the weight formula; the budget refuses before sending; retries and their limits; each HTTP and transport outcome gives its typed problem; cancellation passes through; no source text in problems.
- Cache expiry per feature; stale data marked stale.
- CLI: views, units, text output matching the recorded examples, the JSON schema, every exit code, and the credit on every output, including errors that show data.

## 12. Done when

A standalone consumer (no Solstice) and the packaged CLI get a normalized Open-Meteo forecast from fixtures through the public factory, with correct units, times, statistics, provenance, freshness and typed problems, on the CI matrix. Task 30's live check is only a sanity check. It proves neither accuracy nor availability.

## Consulted

Open-Meteo: Forecast API docs (parameters, response, variable tables, units, WMO codes, errors), Geocoding API docs, terms, licence and pricing pages (2026-11-29). CC BY 4.0 legal code summary. GeoNames about and export pages (licence, 2026-11-29).
