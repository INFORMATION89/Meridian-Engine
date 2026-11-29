# Baseline evaluation (development period)

Descriptive baseline, produced by one command. It is **not** a ranking and it makes **no** claim that any method
is better, more accurate or calibrated: the sample has 7 forecast runs, which is below the 30 needed to rank.

## Scope

- Dataset version: 0.1.0; period `2025-07-14T00:00:00Z` to `2025-07-21T00:00:00Z` (half-open, UTC, on forecast issue time).
- Evaluated: development period only. Held-out period: sealed, not downloaded, final evaluations opened: 0.
- Methods: `ecmwf_ifs` as issued, and diurnal persistence (temperature only), compared on the cases both have.
- Adaptive methods: none. Nothing is fitted, weighted, tuned or learned; every adaptive method is disabled.
- Error sign: forecast minus observation (positive bias means too warm, or too wet).
- Rule versions: split `split-v1`, matching `match-v1`, qc `isd-qc-v2`, persistence `diurnal-persistence-v1`, metrics `metrics-v1`, method `baseline-ifs-vs-diurnal-persistence-v1`.
- Splits file SHA-256: `77874de6cca8b5cb804f76a3fa5e0cb34832fec9316e6ed8a0398d653491f00d`.

## Sample counts

Cases selected for the development period: 3029. Split exclusions: none.

| Quantity group | Cases | Matched | Coverage | Unmatched by reason |
|---|---:|---:|---:|---|
| air_temperature | 1512 | 1372 | 90.7% | NO_ELIGIBLE_OBSERVATION 140 |
| precipitation_amount (1 h windows) | 1512 | 163 | 10.8% | FORECAST_VALUE_MISSING 21; NO_ELIGIBLE_OBSERVATION 1328 |
| precipitation_amount (6 h windows) | 5 | 5 | 100.0% | none |

Coverage by station:

| Quantity group | Station | Cases | Matched | Coverage |
|---|---|---:|---:|---:|
| air_temperature | 766133-99999 | 504 | 496 | 98.4% |
| air_temperature | 766793-99999 | 504 | 498 | 98.8% |
| air_temperature | 766913-99999 | 504 | 378 | 75.0% |
| precipitation_amount (1 h windows) | 766133-99999 | 504 | 85 | 16.9% |
| precipitation_amount (1 h windows) | 766793-99999 | 504 | 74 | 14.7% |
| precipitation_amount (1 h windows) | 766913-99999 | 504 | 4 | 0.8% |
| precipitation_amount (6 h windows) | 766913-99999 | 5 | 5 | 100.0% |

Fair comparison (temperature): a case is kept only if every method matched it.

| Method | Matched | Kept | Removed |
|---|---:|---:|---:|
| ecmwf_ifs | 1372 | 1155 | 217 |
| diurnal_persistence | 1155 | 1155 | 0 |

## Results by stratum

Intervals are 95% cluster-bootstrap percentile intervals (forecast run = cluster, 2000 resamples, seed 20250714).
Sufficiency: INSUFFICIENT under 6 runs (no interval), INDICATIVE 6-29 runs (description only, no ranking), SUFFICIENT 30 or more.
Units: temperature in degrees Celsius, precipitation in millimetres per window.

### air_temperature

| Dimension | Stratum | Method | n | Runs | Sufficiency | MAE [interval] | RMSE [interval] | Bias [interval] |
|---|---|---|---:|---:|---|---|---|---|
| all | all | ecmwf_ifs | 1155 | 6 | INDICATIVE | 1.47 [1.44, 1.50] | 1.85 [1.80, 1.92] | -1.03 [-1.12, -0.93] |
| all | all | diurnal_persistence | 1155 | 6 | INDICATIVE | 1.46 [1.30, 1.62] | 2.10 [1.85, 2.32] | 0.11 [-0.20, 0.43] |
| lead time | 00-24 h | ecmwf_ifs | 383 | 6 | INDICATIVE | 1.34 [1.28, 1.41] | 1.66 [1.53, 1.79] | -0.89 [-1.04, -0.68] |
| lead time | 00-24 h | diurnal_persistence | 383 | 6 | INDICATIVE | 1.44 [1.28, 1.57] | 2.08 [1.81, 2.33] | 0.18 [-0.11, 0.49] |
| lead time | 24-48 h | ecmwf_ifs | 386 | 6 | INDICATIVE | 1.42 [1.34, 1.51] | 1.78 [1.66, 1.88] | -1.02 [-1.20, -0.83] |
| lead time | 24-48 h | diurnal_persistence | 386 | 6 | INDICATIVE | 1.37 [1.19, 1.58] | 1.97 [1.76, 2.16] | 0.17 [-0.10, 0.48] |
| lead time | 48-72 h | ecmwf_ifs | 386 | 6 | INDICATIVE | 1.65 [1.55, 1.76] | 2.10 [1.95, 2.25] | -1.17 [-1.44, -0.88] |
| lead time | 48-72 h | diurnal_persistence | 386 | 6 | INDICATIVE | 1.58 [1.34, 1.78] | 2.25 [1.87, 2.56] | -0.01 [-0.74, 0.58] |
| station | 766133-99999 | ecmwf_ifs | 419 | 6 | INDICATIVE | 1.48 [1.36, 1.60] | 1.93 [1.73, 2.10] | -0.98 [-1.22, -0.67] |
| station | 766133-99999 | diurnal_persistence | 419 | 6 | INDICATIVE | 1.64 [1.31, 2.03] | 2.29 [1.79, 2.79] | 0.24 [-0.65, 0.91] |
| station | 766793-99999 | ecmwf_ifs | 422 | 6 | INDICATIVE | 1.32 [1.16, 1.48] | 1.66 [1.47, 1.85] | -1.06 [-1.22, -0.90] |
| station | 766793-99999 | diurnal_persistence | 422 | 6 | INDICATIVE | 1.29 [1.03, 1.55] | 1.91 [1.45, 2.39] | 0.13 [-0.32, 0.58] |
| station | 766913-99999 | ecmwf_ifs | 314 | 6 | INDICATIVE | 1.66 [1.57, 1.77] | 2.00 [1.90, 2.09] | -1.06 [-1.26, -0.80] |
| station | 766913-99999 | diurnal_persistence | 314 | 6 | INDICATIVE | 1.46 [1.12, 1.78] | 2.09 [1.63, 2.43] | -0.06 [-0.72, 0.53] |
| valid hour (UTC) | 00-06 h | ecmwf_ifs | 306 | 6 | INDICATIVE | 1.43 [1.26, 1.61] | 1.77 [1.54, 1.97] | -0.95 [-1.19, -0.72] |
| valid hour (UTC) | 00-06 h | diurnal_persistence | 306 | 6 | INDICATIVE | 1.35 [1.14, 1.58] | 1.86 [1.55, 2.15] | 0.21 [-0.14, 0.60] |
| valid hour (UTC) | 06-12 h | ecmwf_ifs | 211 | 6 | INDICATIVE | 1.21 [1.01, 1.40] | 1.45 [1.24, 1.64] | -0.95 [-1.21, -0.68] |
| valid hour (UTC) | 06-12 h | diurnal_persistence | 211 | 6 | INDICATIVE | 1.05 [0.91, 1.20] | 1.34 [1.19, 1.45] | 0.52 [0.21, 0.83] |
| valid hour (UTC) | 12-18 h | ecmwf_ifs | 324 | 6 | INDICATIVE | 1.31 [1.22, 1.40] | 1.64 [1.50, 1.79] | -0.69 [-0.97, -0.43] |
| valid hour (UTC) | 12-18 h | diurnal_persistence | 324 | 6 | INDICATIVE | 1.39 [1.12, 1.65] | 1.95 [1.63, 2.26] | 0.26 [-0.43, 0.78] |
| valid hour (UTC) | 18-24 h | ecmwf_ifs | 314 | 6 | INDICATIVE | 1.85 [1.77, 1.92] | 2.33 [2.22, 2.42] | -1.51 [-1.66, -1.30] |
| valid hour (UTC) | 18-24 h | diurnal_persistence | 314 | 6 | INDICATIVE | 1.93 [1.57, 2.35] | 2.79 [2.24, 3.28] | -0.40 [-1.22, 0.43] |

### precipitation_amount (1 h windows)

| Dimension | Stratum | Method | n | Runs | Sufficiency | MAE [interval] | RMSE [interval] | Bias [interval] |
|---|---|---|---:|---:|---|---|---|---|
| all | all | ecmwf_ifs | 163 | 7 | INDICATIVE | 1.47 [1.15, 1.74] | 2.86 [2.20, 3.33] | -0.55 [-1.04, -0.23] |
| lead time | 00-24 h | ecmwf_ifs | 60 | 7 | INDICATIVE | 1.55 [1.13, 2.13] | 2.95 [1.80, 4.10] | -0.70 [-1.70, 0.07] |
| lead time | 24-48 h | ecmwf_ifs | 55 | 7 | INDICATIVE | 1.56 [1.02, 2.22] | 2.92 [1.51, 4.27] | -0.37 [-1.37, 0.44] |
| lead time | 48-72 h | ecmwf_ifs | 48 | 7 | INDICATIVE | 1.26 [0.79, 2.10] | 2.67 [1.48, 4.35] | -0.58 [-1.62, 0.02] |
| station | 766133-99999 | ecmwf_ifs | 85 | 7 | INDICATIVE | 1.68 [1.40, 1.92] | 2.85 [2.26, 3.18] | -0.50 [-1.22, -0.14] |
| station | 766793-99999 | ecmwf_ifs | 74 | 7 | INDICATIVE | 1.29 [0.72, 1.92] | 2.94 [1.10, 3.99] | -0.62 [-1.25, -0.08] |
| station | 766913-99999 | ecmwf_ifs | 4 | 2 | INSUFFICIENT | 0.40 | 0.50 | -0.40 |
| valid hour (UTC) | 00-06 h | ecmwf_ifs | 90 | 7 | INDICATIVE | 1.83 [1.22, 2.31] | 3.65 [2.66, 4.33] | -1.05 [-1.62, -0.55] |
| valid hour (UTC) | 06-12 h | ecmwf_ifs | 27 | 5 | INSUFFICIENT | 1.00 | 1.43 | 0.05 |
| valid hour (UTC) | 12-18 h | ecmwf_ifs | 23 | 7 | INDICATIVE | 0.91 [0.69, 1.07] | 1.23 [0.96, 1.38] | -0.02 [-0.59, 0.29] |
| valid hour (UTC) | 18-24 h | ecmwf_ifs | 23 | 6 | INDICATIVE | 1.16 [0.93, 1.46] | 1.38 [1.14, 1.64] | 0.15 [-0.49, 0.72] |

### precipitation_amount (6 h windows)

| Dimension | Stratum | Method | n | Runs | Sufficiency | MAE [interval] | RMSE [interval] | Bias [interval] |
|---|---|---|---:|---:|---|---|---|---|
| all | all | ecmwf_ifs | 5 | 5 | INSUFFICIENT | 4.60 | 5.39 | 1.64 |
| lead time | 00-24 h | ecmwf_ifs | 2 | 2 | INSUFFICIENT | 5.85 | 6.05 | 1.55 |
| lead time | 24-48 h | ecmwf_ifs | 2 | 2 | INSUFFICIENT | 5.50 | 6.00 | 2.40 |
| lead time | 48-72 h | ecmwf_ifs | 1 | 1 | INSUFFICIENT | 0.30 | 0.30 | 0.30 |
| station | 766913-99999 | ecmwf_ifs | 5 | 5 | INSUFFICIENT | 4.60 | 5.39 | 1.64 |
| valid hour (UTC) | 06-12 h | ecmwf_ifs | 5 | 5 | INSUFFICIENT | 4.60 | 5.39 | 1.64 |

## Forecast versus diurnal persistence (temperature, same cases)

Difference = forecast MAE minus persistence MAE (negative: the forecast's mean absolute error is smaller). Skill = 1 minus forecast MAE over persistence MAE.
These are descriptions of one 7-run sample. No row is a ranking, and none supports a claim of improvement.

| Dimension | Stratum | n | Runs | Sufficiency | Forecast MAE | Persistence MAE | Difference [interval] | Skill [interval] |
|---|---|---:|---:|---|---:|---:|---|---|
| all | all | 1155 | 6 | INDICATIVE | 1.47 | 1.46 | 0.01 [-0.14, 0.17] | -0.01 [-0.13, 0.09] |
| lead time | 00-24 h | 383 | 6 | INDICATIVE | 1.34 | 1.44 | -0.11 [-0.21, 0.05] | 0.07 [-0.04, 0.14] |
| lead time | 24-48 h | 386 | 6 | INDICATIVE | 1.42 | 1.37 | 0.05 [-0.11, 0.21] | -0.04 [-0.18, 0.07] |
| lead time | 48-72 h | 386 | 6 | INDICATIVE | 1.65 | 1.58 | 0.07 [-0.19, 0.38] | -0.05 [-0.27, 0.11] |
| station | 766133-99999 | 419 | 6 | INDICATIVE | 1.48 | 1.64 | -0.16 [-0.52, 0.23] | 0.10 [-0.17, 0.27] |
| station | 766793-99999 | 422 | 6 | INDICATIVE | 1.32 | 1.29 | 0.03 [-0.37, 0.40] | -0.02 [-0.38, 0.24] |
| station | 766913-99999 | 314 | 6 | INDICATIVE | 1.66 | 1.46 | 0.20 [-0.12, 0.53] | -0.13 [-0.46, 0.07] |
| valid hour (UTC) | 00-06 h | 306 | 6 | INDICATIVE | 1.43 | 1.35 | 0.08 [-0.18, 0.34] | -0.06 [-0.29, 0.12] |
| valid hour (UTC) | 06-12 h | 211 | 6 | INDICATIVE | 1.21 | 1.05 | 0.16 [-0.07, 0.42] | -0.15 [-0.43, 0.06] |
| valid hour (UTC) | 12-18 h | 324 | 6 | INDICATIVE | 1.31 | 1.39 | -0.08 [-0.38, 0.25] | 0.05 [-0.22, 0.23] |
| valid hour (UTC) | 18-24 h | 314 | 6 | INDICATIVE | 1.85 | 1.93 | -0.08 [-0.47, 0.25] | 0.04 [-0.16, 0.20] |

## Limits

- 7 forecast runs, 3 stations, one 7-day window: intervals are wide and only indicative, and the sample cannot rank methods.
- The forecast-versus-persistence rows use 6 of 7 forecast runs: a run with no persistence reference (the first run has no earlier day) is left out of the comparison.
- Forecast hours of one run are strongly dependent; the bootstrap resamples whole runs for that reason, which also means few effective samples.
- A passing computation here is not evidence of meteorological accuracy; it shows only that the verification path runs and is reproducible.
- Observations are not redistributed: only aggregates are committed. Retrieve them with `fetch.py observations`; their hashes are in the manifest.

## Not measured

- Held-out generalisation: the held-out period is sealed and was not downloaded or opened (final evaluations opened: 0).
- Probabilistic quality, calibration and reliability: the product is a single deterministic run.
- Categorical events (rain / no rain, thresholds): no threshold was chosen, so none is scored.
- Region, climate and elevation classes: three stations in one country are too few to separate them.
- Season and month: one 7-day July window (rainy season) is covered.
- Weather regimes and severe events: none were identified or scored.
- Other products, models and sources: one product (ecmwf_ifs) via one provider is scored.
- Precipitation against a reference method: no reference exists in M0.3, so precipitation rows describe the forecast only.
- Station-to-grid representativeness beyond the matcher's distance and elevation checks.

## Reproduce

`./gradlew :engine:baselineEvaluation -Pout=docs/reports/m0_3_baseline`

Inputs, parameters, versions and hashes are in `manifest.json` beside this report. A rerun on the same inputs gives identical files.
