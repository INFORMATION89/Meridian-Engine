# Blend v0.1 design (task 35, Opus, 2026-12-06)

Replaces the multi-source catalog of the old task 35 (PR #62) and the per-sample provenance in `docs/specs/M2_PROVENANCE.md`, neither of which survives the v1 API. Binding on names and shapes; bodies are the implementer's. `docs/specs/M5_BLEND.md` stays as background; where it disagrees, this file wins for v0.1.

## Why this shape

- Meridian has one provider (Open-Meteo). The owner-approved models (`docs/decisions/V0_1_SECOND_FORECAST_SOURCE.md`) are two models of that provider, answered in **one** HTTP request. A source catalog, per-source limits, fallback order and request planning have nothing to choose between yet. They are deferred, not rejected. The owner's 2026-12-02 decision (apps order the sources they enable; Best Match by default) applies when a second provider exists.
- Provenance is per result, not per sample: a `Blend` names its models once.

## Public API additions

```kotlin
public enum class ForecastModel { BEST_MATCH, GFS_GLOBAL, ECMWF_IFS }

// Meridian
public suspend fun forecast(location: LatLon, cache: Cache = Cache.NetworkOnly,
                            model: ForecastModel = ForecastModel.BEST_MATCH): Outcome<Forecast>
public suspend fun blend(location: LatLon, cache: Cache = Cache.NetworkOnly): Outcome<Blend>

public data class Blend(val forecast: Forecast, val spread: List<HourSpread>, val models: List<ForecastModel>)
public data class HourSpread(val time: Instant,
    val temperatureMinC: Double?, val temperatureMaxC: Double?, val temperatureStdDevC: Double?,
    val precipitationMinMm: Double?, val precipitationMaxMm: Double?,
    val rainAgreementPercent: Double?)   // share of models with >= 0.1 mm; never called a probability
```

`MeridianSwift` gets the matching `blend` call; `forecast` takes the model. The existing default call is unchanged (Best Match).

## Rules

- **Request:** one Open-Meteo request with both models (`models=` the GFS Global and ECMWF IFS HRES 9 km ids from the Open-Meteo docs; confirm both ids in the live check). It uses the shared budget at its real call weight.
- **Per hour, per field:**
  - The mean of the models that have a value. With one, that value. With none, `null`.
  - Wind is the mean of the u and v components, converted back to speed and direction. Gusts are a plain mean.
- **Not blended:**
  - `precipitationProbabilityPercent` is `null`: deterministic models have none, and agreement is not a probability.
  - `uvIndex` and `isDay` come from the first model that has them.
- **Condition:**
  - Derived from blended values, never voted.
  - Precipitation ≥ 0.1 mm/h gives rain, or snow at ≤ 0 °C.
  - Otherwise cloud ≥ 88 % is overcast, ≥ 50 % partly cloudy, and below that clear.
  - The implementer maps these to the existing `WeatherCondition` entries and lists the mapping in the PR.
- **Daily:**
  - Made from the blended hours in the forecast's time zone: max and min temperature, summed precipitation, max wind and gust, max UV.
  - Sunrise and sunset are copied from the first model.
  - A day with fewer than 24 blended hours has its fields `null`.
- **Current:** the blended hour that contains `fetchedAt`.
- **Failure:**
  - With fewer than two models carrying hourly temperature, the result is `Outcome.Failed(BAD_RESPONSE)`.
  - A blend never silently degrades to one model.
- **Cache:** key `blend:<rounded>`. Same store, retention and clear rules as `forecast`.
- **Attribution:** Open-Meteo, as for `forecast`. The CLI and docs say the values are an equal-weight blend of the two named models.

## Tests (desktop, fixture JSON)

- A hand-worked blend for three hours.
- Wind at 350° and 10° blends to 0°, not 180°.
- One model missing from hour 120: the blend keeps going on the other model, and the spread fields are `null` there.
- Two of two models with ≥ 0.1 mm give 100 % agreement.
- Identical models give zero spread.
- A day short of 24 hours gives `null` daily fields.
- One model absent gives `Failed(BAD_RESPONSE)`.
- The cache round trip.

## Tasks

- **36:** engine and Swift facade. `ForecastModel`, `blend`, fixtures, the tests above, and one live smoke check that both model ids answer for Mexico City.
- **37:** CLI. `meridian blend <place>` shows the blended hours plus the min–max range and agreement. `--json` adds a `blend` object in schema `meridian-cli/3`. `meridian forecast` gains `--model gfs|ifs|best` and stays Best Match by default.
- **38:** the fair comparison, unchanged in intent. The M0.3 harness was deleted in Z2 and reproduces at `4671353`. Port only what the comparison needs into a non-shipped `tools/` module. The archive gap in the model decision still applies.
