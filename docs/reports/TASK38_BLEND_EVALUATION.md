# Task 38: the blend compared with its two models

## Method (fixed before any forecast was scored)

### Data
- **Forecasts:** Open-Meteo Single Runs API, `models=gfs_global,ecmwf_ifs`, one call per station and 00 UTC run, 1 June to 30 September 2026 (122 runs), station elevation passed, `timezone=auto`, wind in m/s, 11 forecast days, hourly values only. `gfs_global` returned values identical to the engine's `ncep_gfs_global` in a probe call.
- **Blend:** the engine's own `parseModels` and `blendOf` (`engine/.../Blend.kt`), called from `tools/verification`. Nothing is reimplemented.
- **Observations:** NOAA GHCNh 2026 station files of airports, rows from source 413 (METAR) only. SYNOP rows (source 412, which includes every `MXM` and `MXU` station) are excluded entirely, for all variables.
- **Best Match** is not compared: the Single Runs API has no Best Match run.

### Station rule
A station is used when at least **80 %** of the 2928 hours from 1 June to 30 September have a valid METAR temperature. Candidates were all 95 Mexican files in the GHCNh 2026 folder on 2026-12-14. **14 airports** pass: MMGL, MMLO, MMMD, MMMM, MMMX, MMMY, MMMZ, MMPR, MMQT, MMSM, MMSP, MMTO, MMTP, MMZC.

Excluding the non-METAR rows of airport files is a rule added after inspecting the observations and before any forecast was downloaded (see "Precipitation"). It was approved by the Opus 5.5 coordinator on 2026-12-14.

### Physical screen
Added at the coordinator's request before any forecast was scored. The thresholds are proposals, not measured limits, and the results list what each removed.
- **Altimeter:** a METAR report whose altimeter differs by more than 15 hPa from the station's window median is removed. Reports without an altimeter value are kept.
- **Temperature step:** when two consecutive reports, at most 90 minutes apart, differ by more than 8 °C, both are removed.
- A removed report loses all its variables. The 80 % station rule is applied again after the screen; a station below it is dropped.

### Precipitation
**Not evaluated.** GHCNh takes Mexican precipitation amounts only from source 412 (SYNOP/BUFR), and in 2026 those rows are not a consistent station series. Station ids and report types match the file, but the physical content does not. In `MXM00076680` (Tacubaya, 2303 m, so about 765 to 780 hPa) only 189 of 1157 pressure reports from June to September are near that value and 398 are at least 990 hPa; on 15 July the pressure reads 1004.6, 814.5, 978.0 and 1010.8 hPa. `MXM00076675` (Toluca, 2720 m) reads 771, 772, 977, 835 and 751 hPa in consecutive hours. Across the SYNOP files, up to 98 % of pressure reports are more than 10 hPa from the station's median. Only `MXM00076593` is both consistent and above 80 %, which is not a sample. No other precipitation source was substituted, and the rules were not relaxed.

#### Data finding: GHCNh Mexican SYNOP rows (2026)
`GHCNh_MXM00076680_2026.psv`, 15 July, every row labelled `WMO-76680` / `FM94_1`; the station is at 2303 m in Mexico City:

| UTC | temperature °C | station pressure hPa | precipitation mm |
|---|---|---|---|
| 01:00 | 32.8 | 1004.6 | |
| 07:00 | 17.8 | 814.5 | 0.0 |
| 10:00 | 15.8 | 813.9 | 0.0 |
| 11:00 | 21.9 | 906.5 | 0.0 |
| 14:00 | 28.2 | 978.0 | 0.0 |
| 16:00 | 31.7 | 1010.8 | 21.4 |

Pressure and temperature of this kind cannot come from one site, so neither the precipitation nor the temperature in these rows can be used. Airport files carry the same kind of rows under other WMO ids beside their METARs. Reporting this to NCEI is the owner's decision; nobody was contacted.

### Matching
- Observed values are those of the METAR report nearest the hour, within 30 minutes (ties take the earlier one). A value with a quality code other than blank, 0, 1, 4, 5 or 9 is missing.
- A sample is used only when the observation, GFS, IFS and the blend all have a value, so the three are scored on identical samples.
- **Hourly:** lead hours 1 to 72 after the 00 UTC run; day *d* is lead hours 24(*d*-1)+1 to 24*d*. Variables: 2 m temperature and 10 m wind speed.
- **Daily:** local calendar days, day 1 being the run date, days 1 to 10. Daily maximum and minimum temperature and maximum wind from 24 forecast hours (the engine's own daily values for the blend). The observed day needs at least 20 hours with a value.

### Statistics
- Error = forecast - observation. Mean absolute error (MAE) and bias.
- Differences `MAE(blend) - MAE(model)` with 95 % percentile intervals from a moving-block bootstrap over run dates: overlapping blocks of 7 consecutive dates in the sample, 2000 resamples, fixed seed. The results file also gives 1, 7 and 14 days for the two headline hourly rows.
- **Changed after scoring:** the first run resampled single run dates (blocks of 1). Runs share valid times and weather persists, so methodology review asked for 7-day blocks. Samples, errors and means are unchanged.
- A difference is claimed only when the interval excludes zero; otherwise "no detectable difference".

## Results

Full tables: [TASK38_BLEND_RESULTS.md](TASK38_BLEND_RESULTS.md) (generated). 14 airports, 121 of 122 runs, 229,377 hourly and 48,971 daily samples. All numbers below are for this sample only.

| Quantity (MAE; °C or m/s) | GFS | IFS | Blend | blend against GFS | blend against IFS |
|---|---|---|---|---|---|
| Temperature, hourly days 1–3 | 1.614 | 1.486 | 1.361 | lower, −0.254 [−0.274, −0.232] | lower, −0.126 [−0.142, −0.113] |
| Wind speed, hourly days 1–3 | 1.534 | 1.521 | 1.483 | lower, −0.052 [−0.063, −0.040] | lower, −0.038 [−0.049, −0.026] |
| Daily maximum temperature, days 1–10 | | | | lower on days 1–6; no detectable difference on days 7–10 | lower, all days |
| Daily minimum temperature, days 1–10 | | | | lower, all days | lower, all days |
| **Daily maximum wind, days 1–10** | | | | **higher, all days (+0.41 to +0.77 m/s): the blend is worse** | **higher on days 1–3 (+0.08 to +0.09): worse**; lower on days 4–10 |

- **Wind is the weak point.** All three underforecast the daily maximum wind, and the blend's bias there is −2.4 to −3.1 m/s. The blend also averages wind as vectors, so models that disagree on direction lower its speed. This evaluation does not separate that effect from the models' own low bias.
- **Block length:** the two hourly rows exclude zero with blocks of 1, 7 and 14 days.
- **Finding for the blend design:** the daily maximum wind result calls the blend's wind aggregation into question. The blend's daily maximum comes from vector-averaged hourly winds, which lower the speed when the models disagree on direction. Any change (for example averaging speeds as scalars) needs its own Opus design and owner approval; this evaluation did not test one.
- **Stations differ.** On hourly temperature the blend is worse than IFS at MMMD and MMPR. On hourly wind it is worse than GFS at MMLO, MMMX, MMPR, MMSM and MMTO, and worse than IFS at MMMY, MMSP, MMTO and MMZC. With this many comparisons some differences appear by chance.
- **Conclusion.** In this season at these airports the equal-weight blend had lower temperature errors than either model alone, a small gain on hourly wind speed, and worse daily maximum wind than GFS. This is not evidence that the blend is better in general. Engine behaviour, weights and defaults are unchanged.

## What was excluded
- **Run of 11 June:** Open-Meteo has no GFS values for it (and only 73 hours of IFS), at all 14 stations. The engine would not blend it.
- **Physical screen:** 36 reports removed by altimeter (31 of them at MMMY) and 143 by temperature step. All 14 stations still pass the 80 % rule.
- **Missing observations:** counted per quantity at the end of the results file.

## Limitations
- One rainy season, one country, 14 airports. Nothing about other seasons, places, or precipitation.
- **MMZC wind is nearly absent** (380 of about 8,700 hourly samples): most of its reports write wind as `E34010KT`, which GHCNh does not decode. The few decoded values may not be typical. The station stays because the rule is about temperature.
- METAR temperatures are whole degrees. An airport point is compared with a model grid cell (elevation passed to the API).
- The observed daily maximum wind is the largest of the hourly reports, matched to hourly forecasts; peaks between them are in neither.
- Intervals allow for correlation within 7 consecutive run dates, not beyond, and not between stations on different dates. There is no correction for multiple comparisons.
- The screen thresholds are proposals, not measured limits.

## Reproduce
From a clean checkout, with JDK 21, an Android SDK (Gradle configures the whole project) and about 150 MB outside the repository:

```bash
python3 datasets/task38_blend/fetch.py observations
python3 datasets/task38_blend/fetch.py forecasts
./gradlew :tools:verification:blendEvaluation
```

- `forecasts` makes 1,708 calls, at most one per second (about 35 minutes), and caches them. `--data DIR` on the script and `-Pdata=DIR` on Gradle choose another folder.
- `datasets/task38_blend/manifest.json` and `forecasts.sha256` pin the inputs (accessed 2026-12-14). The evaluation stops if a forecast differs. NOAA rewrites the year files daily, so a later observation download warns and its numbers can differ slightly.
- `python3 datasets/task38_blend/fetch.py select` reapplies the first station filter to all 95 candidate files (about 400 MB).
- Checked on 2026-12-14 from a clean clone: the 14 downloaded files matched the manifest and the results file was byte-identical (forecasts read from the cache).

## Sources
Open-Meteo [Single Runs API](https://open-meteo.com/en/docs/single-runs-api), CC BY 4.0, "Weather data by Open-Meteo.com". NOAA NCEI [GHCNh](https://www.ncei.noaa.gov/products/global-historical-climatology-network-hourly) and its [README v1.1.0](https://www.ncei.noaa.gov/oa/global-historical-climatology-network/hourly/doc/ghcnh_DOCUMENTATION.pdf), from the public `noaa-ghcnh-pds` bucket. Observation and forecast files are not committed.
