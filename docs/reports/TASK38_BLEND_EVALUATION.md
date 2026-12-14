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
- Differences `MAE(blend) - MAE(model)` with 95 % percentile bootstrap intervals, resampling whole run dates (2000 resamples, fixed seed).
- A difference is claimed only when the interval excludes zero; otherwise "no detectable difference".
