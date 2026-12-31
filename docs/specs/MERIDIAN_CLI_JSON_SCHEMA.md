# Meridian CLI JSON output, schemas `meridian-cli/2` and `meridian-cli/3`

Frozen with the recorded examples in `meridian-cli/src/test/resources/examples`. A change to
any key or meaning needs a new schema string and new examples. `meridian-cli/2` replaces
`meridian-cli/1` with the typed `io.meridian` API (Z2): rows no longer carry `weatherCode`, hourly
rows have no `humidity` but add `uvIndex`, current adds `cloudCover`, and `problems` is gone (one
call has one result, so a failure is an `error` object).

`meridian-cli/3` is used only by `meridian blend` (task 37). It has every key below and adds `blend`.
`meridian forecast` (any `--model`) keeps `meridian-cli/2`. The Open-Meteo models' output is unchanged.
`--model accuweather` adds `model`, and its `attribution` has no `changes`.

Keys, in order (compact JSON, one line):

- `schema`: `"meridian-cli/2"`, or `"meridian-cli/3"` for `meridian blend` (failures too).
- `fixtures`: `true`, only with `--fixtures` (built-in sample data).
- `model`: `"accuweather"`, only with `--model accuweather` (failures too). That model is metric only.
- `units`: `{system, temperature, speed, precipitation, humidity, probability, cloudCover, direction}`; `system` is `"metric"` or `"imperial"`, the rest are unit labels.
- `place`: `{name, latitude, longitude, timezone, country?, admin?}`.
- `fetchedAt`: local time of the fetch (ISO 8601 with offset).
- `current`, `hourly`, `daily`: only the requested views; `null` if that view is unavailable.
  - `current`: `time, condition, isDay, temperature, apparentTemperature, humidity, windSpeed, windDirection, windGusts, precipitation, cloudCover`.
  - `hourly[]`: `time, condition, isDay, temperature, apparentTemperature, precipitation, precipitationProbability, windSpeed, windDirection, windGusts, cloudCover, uvIndex`.
  - `daily[]`: `date, condition, temperatureMax, temperatureMin, precipitationSum, precipitationProbabilityMax, windSpeedMax, windGustsMax, uvIndexMax`.
- `blend`: only `meridian blend`, after `hourly`: `{models, weighting, spread}`.
  - `models`: `["gfs","ifs"]` (NOAA GFS, ECMWF IFS). `weighting`: `"equal"`.
  - `spread[]`: one entry per shown hour: `time, temperatureMin, temperatureMax, rainModelAgreement`. Min and max are the lowest and highest model temperature; `null` with fewer than two models at that hour.
  - `rainModelAgreement` is the percent of models with 0.1 mm or more rain in that hour. It is model agreement, not a probability or chance of rain. `hourly[].precipitationProbability` is `null` in a blend.
  - `meridian blend` shows `hourly` only.
- `attribution`: weather data credit (Open-Meteo, CC BY 4.0; AccuWeather under its terms of use).
- `locationAttribution`: only for named places (GeoNames, CC BY 4.0).

A failure (nothing to show) prints `{schema, error:{code}, attribution, locationAttribution?}` on stdout with `--json`
and a one-sentence message on stderr; `code` is the lowercase engine problem (`offline`, `timeout`, `rate_limited`, `source_error`, `bad_response`, `storage_error`, `key_rejected`).
A place that is not found or ambiguous prints `error:{code:"not_found"|"ambiguous", query, candidates:[{name, latitude, longitude}]}`.

Exit codes: 0 ok, 1 partial, 2 usage, 3 place not found or ambiguous, 4 no data, 5 rate limited, 10 internal.
