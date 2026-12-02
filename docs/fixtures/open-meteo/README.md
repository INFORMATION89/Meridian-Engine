# Recorded Open-Meteo fixtures (M1 task 26)

Responses recorded once on **2026-11-29** from the free Open-Meteo APIs. Weather data by [Open-Meteo.com](https://open-meteo.com/), licence [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/); the data is unchanged here. Place data in the geocoding files is based on [GeoNames](https://www.geonames.org) (licence to be confirmed by task 28 before place names ship). Coordinates in requests are rounded to 2 decimals. Raw files are in `recorded/`; `SHA256SUMS` lists their hashes; `generate_kotlin.py` turns them into the test source `RecordedFixtures.kt` (generated, never hand-edited).

Common forecast parameters (the adapter's own): `timezone=auto&timeformat=unixtime&wind_speed_unit=ms` plus the variable lists in `docs/specs/M1_FORECAST.md` section 4.

| File | Request (host `api.open-meteo.com/v1/forecast` unless noted) |
|---|---|
| `forecast_mexico_city` | 19.43, -99.13; current + hourly + daily; `forecast_days=10` |
| `forecast_mexico_city_gfs_global` | Same request with `models=ncep_gfs_global` (NOAA GFS Global), recorded 2026-12-02 at 17:24 UTC, HTTP 200 |
| `forecast_mexico_city_ifs_hres` | Same request with `models=ecmwf_ifs` (ECMWF IFS HRES 9 km), recorded 2026-12-02 at 17:24 UTC, HTTP 200 |
| `forecast_new_york` | 40.71, -74.01; same |
| `forecast_sydney` | -33.87, 151.21; same (southern summer, Australia/Sydney) |
| `forecast_tromso` | 69.65, 18.96; same. Zone returned: Europe/Oslo. **Polar night, not June** (see limits) |
| `forecast_berlin_dst_past35` | 52.52, 13.41; hourly + daily; `past_days=35&forecast_days=1`, so it covers the 25-hour local day of 25 October 2026 (end of summer time). The adapter never sends `past_days`; it was added only to record the change |
| `http_400_latitude` | latitude=999 (invalid), HTTP 400 |
| `http_429_limit` | body of a real HTTP 429 ("Daily API request limit exceeded"); the shared recording IP hit the limit. The `Retry-After` header was not captured, so tests add it |
| `geocoding_*` | `geocoding-api.open-meteo.com/v1/search?name=…&count=5&language=en&format=json` for "Mexico City" (one hit), "zzzzqqxx" (no `results` field), "Springfield" (five results) |

## Limits

- The forecast values are one moment's model output. They prove parsing and mapping, not accuracy.
- Tromsø in June cannot be recorded in November (the forecast API reaches 92 days back only). The recorded Tromsø response is polar night (`is_day` all 0). The June case needs a recording in or after March 2027; derived-from-recording variants are marked in the tests.
- The original M1 forecast responses contain no `null` values. The IFS recording returns `null` for daily UV on all ten days. The M1 tests for nulls, wrong units and unknown codes use modified recordings and identify those cases.

## Finding: daily timestamps use one fixed UTC offset

The Berlin recording (`past_days=35`) shows that Open-Meteo stamps every daily value
with the response's single `utc_offset_seconds`. The first day (25 Oct 2026, before the
clock change) is therefore 23:00Z, which is not local midnight in `Europe/Berlin`.
The parser now reads the date with that offset and takes the day's bounds from the zone
(so the day is 25 hours long). Without `utc_offset_seconds` it keeps the strict zone check.
