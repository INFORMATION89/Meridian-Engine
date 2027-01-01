# Recorded Open-Meteo air quality fixtures (M8 task AQ2)

Responses recorded once on **2027-01-01 at 01:30 UTC** (31 December in the Americas) from the free Open-Meteo Air Quality API, which serves Copernicus Atmosphere Monitoring Service (CAMS) data. Weather data by [Open-Meteo.com](https://open-meteo.com/), licence [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/); the data in `recorded/` is unchanged. The Copernicus credit wording is confirmed in task AQ3. Coordinates in requests are rounded to 2 decimals.

`generate.py` writes the changed copies in `changed/`, `SHA256SUMS`, and the test source `AirQualityFixtures.kt`. Run it from the repository root. Never hand-edit its output.

Request (host `air-quality-api.open-meteo.com/v1/air-quality`):
`latitude=…&longitude=…&current=V&hourly=V&timezone=auto&timeformat=unixtime&forecast_days=5`, where `V` is the 14 variables in `docs/specs/M8_AIR_QUALITY.md` section 3.

| File | Request |
|---|---|
| `recorded/air_mexico_city` | 19.43, -99.13; HTTP 200 (global model, pollen all null) |
| `recorded/air_los_angeles` | 34.05, -118.24; HTTP 200 (global model, pollen all null) |
| `recorded/air_berlin` | 52.52, 13.41; HTTP 200 (Europe model, pollen zero in winter) |
| `recorded/http_400_latitude` | latitude=999 (invalid), HTTP 400 |

HTTP 429 was not provoked again. Tests reuse `../recorded/http_429_limit.json`, a real Open-Meteo 429 body, and add the `Retry-After` header.

## Changed copies (not real data)

| File | Change to the recording |
|---|---|
| `changed/berlin_pollen_season` | Every non-null pollen value replaced with a made-up one, standing in for the season |
| `changed/mexico_city_nulls` | Three hours in the middle of the PM2.5 series set to null |
| `changed/mexico_city_short_array` | The last ozone value removed |
| `changed/mexico_city_wrong_unit` | Carbon monoxide unit changed to `mg/m³` |
| `changed/mexico_city_negative` | One PM10 value set to -1, current PM10 too |
| `changed/mexico_city_aqi_600` | One US AQI value and the current one set to 600, the same hour of European AQI too |

## Limits

The values are one moment's model output. They prove parsing and mapping, not accuracy. The recordings contain no half-hour time zone.
