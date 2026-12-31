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
  - Made from the blended hours in the forecast's time zone: max and min temperature, summed precipitation, max gust, max UV.
  - The daily peak wind is not blended: it is the largest of GFS Global's own hourly speeds, and `null` when GFS is missing or has under 24 of them (D-003). GFS was more accurate than the blend and the other candidates ([#132](https://github.com/INFORMATION89/Meridian-Engine/pull/132)).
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

## Implementation notes (task 36, Sonnet)

- **Model ids.** `models=ncep_gfs_global` (GFS Global) and `ecmwf_ifs` (IFS HRES 9 km). Both were accepted by Open-Meteo (HTTP 200) in the 2026-12-02 recordings (`docs/fixtures/open-meteo/README.md`). The docs pages list display names only, so the ids are not confirmed there. Best Match sends no `models`.
- **Response keys (confirmed live by Opus, 2026-12-07).** One request with `models=ncep_gfs_global,ecmwf_ifs` answered for Mexico City. Variables are `<variable>_<model id>` in both `hourly` and `hourly_units` (e.g. `temperature_2m_ncep_gfs_global`). The parser reads that suffix (units under the suffixed key, else the plain key). The two-model fixtures are hand-built, not recorded. Per-field coverage (which fields each model has in Mexico) moves to task 37's live CLI check.
- **Request.** `hourly` + `daily` only (no `current`: the blend takes its current from the blended hours). Call weight = the forecast weight times 2 models (the pricing page states no model multiplier, so this assumes one; it is cautious because the request has no current block).
- **Cache keys.** `forecast:<lat>:<lon>` (Best Match, unchanged), `forecast:<MODEL>:<lat>:<lon>` for GFS/IFS, `blend:<lat>:<lon>`.
- **Spread.** Population standard deviation. With fewer than two values at an hour every spread field is null.
- **Wind.** Mean of u and v (`u = -speed*sin(dir)`, `v = -speed*cos(dir)`); a model with speed but no direction is left out of the wind mean. Direction is rounded to 6 decimals.
- **WeatherCondition mapping.** Blended precipitation >= 0.1 mm/h: rain, or snow at <= 0 °C. By intensity: below 2.5 mm/h light (`RAIN_LIGHT`/`SNOW_LIGHT`), below 7.6 moderate, else heavy. Otherwise cloud >= 88 % `OVERCAST`, >= 50 % `PARTLY_CLOUDY`, else `CLEAR` (null when cloud is null). `MAINLY_CLEAR` is not used. A day's condition is the highest-ordinal condition of its blended hours (snow above rain above cloud), not a vote.
- **Daily.** Dates and sun times come from the first model that has them. A day with fewer than 24 blended hours has null values but keeps its date and sun times. A 23-hour local day (clock change) would therefore be null; Mexico has no clock change now.
- **Current.** Humidity is null (not requested hourly). The blended hour that contains the source clock's `now`; null if none does.
- **Failure.** A model counts when it has at least one hourly temperature. Fewer than two gives `BAD_RESPONSE`.
- **Fixtures.** `OpenMeteoFixtureBody.forNow(now, models = 2)` answers the blend request (model 2 is 2 °C warmer); `MeridianFixtures` ALL_AVAILABLE / AVAILABLE_THEN_FAILS / SOURCE_FAILS / SOURCE_WAITS apply to `blend` as to `forecast`.
- **Swift.** `MeridianSwift.forecast(..., model, ...)` and `MeridianSwift.blend(...)`; the package has `fetchForecast(model:)` (default `.bestMatch`) and `fetchBlend`. The Swift test could not run here (iOS CI covers it).
- **LOC.** `ci/loc_budget.txt` 3514 to 3664 (+150, all new non-test Kotlin, counted on a clean checkout with every file tracked).

## Implementation notes (task 37, Sonnet)

- `meridian blend` is hourly only. It rejects `--current`, `--daily` and `--model`. Output says the values are an equal-weight blend of NOAA GFS and ECMWF IFS, shows the min–max range, and labels the rain figure "model agreement", never a probability or chance.
- Schema: `meridian-cli/3` for `blend` only (success and failure); `meridian forecast`, with or without `--model`, stays `meridian-cli/2` and byte-identical by default. Text with `--model gfs|ifs` adds one line, `Model: … only.`
- JSON `blend` object: `models`, `weighting`, `spread[]` (`time, temperatureMin, temperatureMax, rainModelAgreement`). Temperature standard deviation and precipitation min/max are not in the CLI output.
- Live check: `ci/cli_live_smoke.py` logs outcome and non-null share of temperature, precipitation, wind and cloud per model (GFS, IFS, blend) over 48 hours. It fails only if the blend fails.
- Fixture fix: a request with one `models=` id now gets the plain keys and a `current` block, as Best Match does. The fixture previously gave it suffixed keys, so `forecast(model = GFS)` returned empty values offline. The real single-model key shape is assumed, not confirmed live.
- LOC: 3664 to 3764 (+100: CLI +90, `Blend.kt` constants +10).
- Live fix (Opus, 2026-12-07): the first live run failed with `bad_response` for IFS and the blend. Open-Meteo gives ECMWF IFS `uv_index` and `uv_index_max` the unit `"undefined"` with only nulls (single-model and multi-model alike). The parser now reads a column with unit `"undefined"` as missing. GFS single-model keys are plain, as assumed.
