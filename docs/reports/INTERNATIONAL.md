# International point verification

Model: OpenAI GPT-6 (Codex). Research snapshot 2026-12-17.

## Acquisition decision

Independent non-commercial offline research. Keep raw files and derived station records
outside Git. Credit providers, retain URLs, access dates and SHA-256. Public stations only.
Probe before expanding, no accounts or fees. June–September 2026, matching Task 38.
Budget under 100 MB of inputs and 1,000 station-runs. Cool down on rate limits.

- [NOAA USCRN hourly02](https://www.ncei.noaa.gov/pub/data/uscrn/products/hourly02/README.txt),
  [US federal observations](https://library.noaa.gov/blogs/news-research-highlights/question-of-the-quarter-noaacopyright), public agency data. Annual fixed-site
  records, end UTC, screened P_CALC mm and T_CALC °C, omit missing sentinels.
- [KNMI hourly](https://www.daggegevens.knmi.nl/klimatologie/uurgegevens),
  [reuse policy](https://www.knmi.nl/copyright). Credit KNMI. End UTC, RH tenths
  of mm (-1 trace), T tenths °C, FF tenths m/s, DD degrees. Reject gaps and
  ambiguous identity. Check returned metadata against station list.
- [Open-Meteo Single Runs](https://open-meteo.com/en/docs/single-runs-api),
  GFS and ECMWF IFS archived cycles, [terms](https://open-meteo.com/en/terms),
  CC BY 4.0. Derived scores and Meridian replay are modifications. Use named runs
  only. Changing historical files require fresh hashes.

## Frozen design before comparative scoring

Stratified purposive sample from commissioned USCRN sites and Dutch coastal and
inland stations. Require 90% numeric hourly precipitation coverage excluding traces
and 90% temperature coverage over 2,928 hours, plus 90% speed coverage for wind.
This limits missing hours to a tenth of the window without selecting on forecast skill.
Check IDs, coordinates, height, duplicates, exact end times and units. No replacement
for failed sites. Scoring uses UTC 00 cycles every fourth day and leads 13–108 h
(four non-overlapping 24-hour bands after a 12-hour availability buffer).
Keep September cycles separate for confirmation. No tuning.
Report paired errors, thresholds, complete local days, experimental scalar winds
and mean of peaks. Exclude incomplete pairs. Test missingness, date boundaries,
known metrics and an offline engine replay. Never substitute for missing PoP.

## What the benchmark says

**Keep the current production behavior.** This replay finds a rain detection advantage over
GFS but no clear overall win over IFS. On Dutch winds, averaging each model's daily peak
deserves independent replication. Neither country establishes skill in Mexico.

Meridian at `5e70b9d`, 30 initializations (June 1 through September 25), 19 stations.
The [machine-readable baseline](../../datasets/international/baseline.csv) includes station,
region, lead and time slices. Errors below are mean absolute errors (MAE), lower is better.

| Quantity | Pairs | GFS | IFS | Meridian |
|---|---:|---:|---:|---:|
| Temperature °C |54,616|1.895|1.548|1.532|
| Local daily minimum °C |1,674|1.624|1.580|1.510|
| Local daily maximum °C |1,674|2.039|1.490|1.485|
| Hourly precipitation mm |53,396|0.1595|0.1649|0.1588|
| Observed wet hours mm |2,799|1.909|1.819|1.801|
| Dutch wind m/s |17,280|1.384|1.306|1.278|
| Dutch wind direction ° |16,767|30.03|25.53|25.55|
| Dutch daily peak m/s |540|1.543|1.776|1.714|

Temperature MAE difference against GFS has a 95% interval of −0.403 to −0.326 °C,
against IFS −0.038 to +0.005. Equal station weighting changes pooled temperature
and precipitation MAE by under 0.001 in their respective units. Day/night uses
the first model's solar flag. Daytime precipitation MAE favours GFS (0.157 vs
blend 0.166), nighttime IFS (0.141 vs 0.149). These are exploratory slices.

| Lead h | Blend temperature MAE °C | Blend wind MAE m/s | Blend rain MAE mm | Rain CSI GFS / IFS / blend |
|---|---:|---:|---:|---|
|13–36|1.350|1.048|0.134|0.173 / 0.190 / 0.209|
|37–60|1.493|1.194|0.147|0.157 / 0.189 / 0.186|
|61–84|1.569|1.409|0.150|0.113 / 0.146 / 0.149|
|85–108|1.717|1.460|0.204|0.131 / 0.156 / 0.167|

Lead bands sample different weather. For example, the always-dry MAE changes
from 0.090 to 0.136 mm between first and last. Do not attribute the whole increase to lead.

### Precipitation

Wet means at least 0.2 mm over the preceding hour (mean 0.2 mm/h). Exact UTC
endpoints, no tolerance, interpolation by this evaluator or daily redistribution.
Liquid-equivalent precipitation can include phases besides rain.
Out of 54,720 candidate hours, 115 lack US amounts and 1,209 are Dutch traces.
Reinstating traces (<0.05 mm) solely as below-threshold events adds 320 blend
false alarms and lowers its critical success index (CSI) from 0.175 to 0.168.

| Method | Hits | Misses | False alarms | Correct dry | Detection | False alarm ratio | CSI ↑ | Frequency bias | RMSE mm | Bias mm |
|---|---:|---:|---:|---:|---:|---:|---:|---:|---:|---:|
|GFS|835|1964|3091|47506|0.298|0.787|0.142|1.403|1.217|−0.023|
|IFS|1173|1626|4164|46433|0.419|0.780|0.168|1.907|1.105|−0.009|
|Blend|1194|1605|4006|46591|0.427|0.770|0.175|1.858|1.097|−0.016|
|Always dry|0|2799|0|50597|0|undefined|0|0|1.068|−0.103|

CSI = hits divided by hits + misses + false alarms. The blend's CSI difference
is +0.034 [0.021, 0.047] vs GFS and +0.007 [−0.003, 0.016] vs IFS.
Its amount MAE differences are −0.0007 [−0.0048, 0.0034] and −0.0061
[−0.0103, −0.0024] mm respectively. September alone (12,386 pairs) gives
MAEs 0.1701 / 0.1812 / 0.1716. Both September amount intervals cross zero.
Always dry wins pooled MAE (0.103 mm) while missing every event. The blend
forecasts wet too often yet misses much of the amount during actual storms.

- Observed 0.2–<2.5, 2.5–<7.6 and ≥7.6 mm hours number 2,321 / 317 / 161.
  Blend MAE is 0.652 / 3.673 / 14.665 mm respectively. This conditioning
  selects extremes and excludes false alarms. IFS does better in the middle band.
- US CSI is 0.123 / 0.158 / 0.158 and Dutch CSI 0.181 / 0.190 / 0.214.
  Blend CSI ranges from 0.092 at the two dry sites to 0.335 in the Pacific group.
  Convective timing, gauge representativeness and wet frequency can all matter.
- Among 1,890 complete 24-hour lead windows, wet-hour count MAE was
  1.31 / 1.52 / 1.47 h. Where observed and all forecast series started dry
  and became wet (191), first wet-hour MAE was 4.55 / 4.28 / 4.27 h.
  For 174 with a subsequent dry hour in every series, first consecutive wet
  spell length MAE was 2.11 / 2.52 / 2.66 h. This exploratory check may pair
  different storms. It excludes misses and censored spells. No subhour precision.
- **Zero usable probabilities** across both named models and Meridian.
  The requested columns were unavailable. Deterministic model agreement
  (engine threshold 0.1 mm) cannot support a 40% probability decision.
  No Brier, skill or reliability scores. For a genuine probability product, match
  its own event, preserve empty bins, and fit the reference on earlier seasons.

### What suppresses wind peaks?

KNMI FF is the mean speed during the preceding ten minutes. Compare with
hourly grid snapshots, using only simultaneous hours with both model vectors.
Daily peaks are maxima of 24 samples, never gusts. Direction error is the
shortest arc, excluding calm and variable directions. USCRN hourly02 has no
comparable wind series. Wind conclusions here cover only six Dutch stations.

| Peak method | Overall MAE | Bias | Development MAE | September MAE |
|---|---:|---:|---:|---:|
|GFS|1.543|−0.730|1.442|1.776|
|IFS|1.776|−1.596|1.773|1.773|
|Engine vector mean, then maximum|1.714|−1.450|1.654|1.862|
|Mean speed each hour, then maximum|1.669|−1.377|1.606|1.827|
|Mean of the two maxima|1.538|−1.163|1.466|1.711|

All in m/s. As in [Mexico's review](https://github.com/INFORMATION89/Meridian-Engine/pull/105),
daily peak MAE exceeds GFS (+0.171 [0.071, 0.264]), here on four of six stations.
The September-only difference is uncertain [−0.170, 0.337]. The two coastal sites
have a larger disadvantage (+0.283) than the four inland sites (+0.115).
Exposure cannot be isolated from geography. De Kooy's response coordinate is
17 km away, others within 7 km.

On identical days, the 0.720 m/s mean peak shortfall vs GFS decomposes into
0.433 from including the lower IFS maxima, 0.214 from noncoincident peaks
and 0.073 from vector cancellation. These are differences of mean forecasts,
not additive MAE effects. For the 904 hours with directions over 90° apart,
scalar MAE is 1.159 vs vector 1.577. Overall hourly scalar MAE is 1.244 vs
1.278, with a September difference of −0.035 [−0.065, −0.017].
Averaging peaks improves on the vector peak in September (−0.152
[−0.198, −0.094]) but can imply a daily maximum inconsistent with the
published hourly series. Its overall advantage over GFS is only 0.005.
Replicate both alternatives on independent stations and seasons before design review.

## Data and interpretation

- **US**, [station list](https://www.ncei.noaa.gov/access/crn/station-listing).
  Pacific marine/western sites Corvallis, Quinault, Bodega. Dry to Mediterranean
  Tucson and Fallbrook. Plains Stillwater, Jamestown and Lincoln. Humid Port
  Aransas, Brunswick and Sebring. Uplands Asheville and Boulder (about 2,996 m).
  These are station localities, not city forecasts. Match WBAN, require constant
  file coordinates within 0.01° per axis of the two-decimal inventory, convert
  feet to metres. NOAA hourly02 README notes D–F explain upstream sensor QC,
  missing values and end-of-hour temperature. No separate trace flag assumed.
- **Netherlands**, bron: KNMI. KNMI was not involved in this derived work and
  does not necessarily endorse it. De Kooy, Vlissingen, Schiphol, De Bilt,
  Twenthe and Maastricht. Excluded Valkenburg (no rows) and Groningen Eelde
  (2,633 numeric amounts, 295 traces, just below 90%). KNMI HH=24 ends at
  next UTC midnight. Discard extra dates. The export lacks per-value QC flags.
  Screen blanks, codes and metadata. The 1.5 m thermometer differs from model 2 m.
  Neither network proves the absence of undocumented instrument moves.
- One short northern warm-season window, broad geographic labels rather than
  formal climate classes. No Mexican station substitution. [NOAA GHCNh](https://registry.opendata.aws/noaa-ghcnh/)
  remains an option where site and period are resolvable. Daily archives cannot
  answer the hourly question. [DWD CDC](https://opendata.dwd.de/climate_environment/CDC/Terms_of_use.pdf)
  is a promising CC BY follow-up requiring separate element/time and station joins.
  [Frost](https://frost.met.no/dataclarifications.html) needs careful offsets,
  [UK MIDAS](https://www.metoffice.gov.uk/research/climate/maps-and-data/data)
  and [Canada](https://climate.weather.gc.ca/) need export and current coverage
  checks. Only KNMI and USCRN underwent international file qualification here.
- Inputs from [Open-Meteo](https://open-meteo.com/), GFS Global and ECMWF IFS.
  [IFS 50r1](https://www.ecmwf.int/en/about/media-centre/news/2026/ifs-cycle-50r1-aifsv2-live)
  launched May 12. [GFS v17](https://www.weather.gov/media/notification/pdf_2026/pns26-29_Updated_Science_for_GFSv17_aaa.pdf)
  was scheduled later. Avoid pooling earlier cycles. Individual responses lack
  exact model build and publication history. This measures archived run output,
  including provider interpolation, not actual user delivery at initialization.
  No stitched historical forecasts, reanalysis or Best Match. Check batch index,
  returned elevation and response distance ≤28 km (one nominal 0.25° spacing).
  Coordinates need not represent both native grids. The parser receives only
  added local date labels for daily aggregation. Verify each complete blend day
  against engine hours. Reject 23/25-hour days.
- The 22 development cycles and seven September cycles share no validity hours.
  The August 28 cycle crosses the split and contributes only to pooled analyses.
  The last valid sample is September 29 at 12 UTC. No fitted parameters.
  Paired 95% percentile intervals resample whole cycles across all stations in
  circular two-cycle blocks (eight days to retain synoptic dependence), 2,000
  draws, seed 38. Sparse holdout blocks, spatial clustering and many unadjusted
  comparisons make intervals exploratory. They do not measure transfer to new sites.

## Method references and reproduction

Consulted December 17, 2026. [WMO](https://etrp.wmo.int/pluginfile.php/99382/mod_resource/content/1/verification%20scores-match%20up.pdf)
and [NWS](https://www.weather.gov/ppg/forecast_terms) motivate explicit event
definitions. [MET 12.1.2](https://metplus.readthedocs.io/projects/met/en/v12.1.2/Users_Guide/appendixC.html)
defines contingency measures. [scores 2.7](https://scores.readthedocs.io/en/stable/tutorials/Block_Bootstrapping.html)
informs paired resampling. [xskillscore](https://xskillscore.readthedocs.io/en/latest/api/xskillscore.reliability.html)
requires probabilities for calibration. Use [MET Norway](https://verification.met.no/)
station slices and [DWD/COSMO](https://www.dwd.de/EN/ourservices/cosmo_technical_reports/pdf_einzelbaende/2022_46.pdf?__blob=publicationFile&v=2)
seasonal checks as design references. [ECMWF](https://www.ecmwf.int/sites/default/files/elibrary/2003/11401-recommendations-verification-local-weather-forecasts.pdf)
and [Met Office](https://www.metoffice.gov.uk/about-us/who-we-are/accuracy)
inform local error reporting. [NOAA wind definitions](https://www.ndbc.noaa.gov/faq/wndav.shtml)
distinguish vector and scalar means. [WeatherBench 2](https://weatherbench2.readthedocs.io/en/latest/official-evaluation.html)
offers fixed benchmarks but global ERA5 grid scores answer a different question.
Likewise [Canadian seasonal maps](https://weather.gc.ca/saisons/info_pc_e.html?wbdisable=false)
and [Australian rainfall products](https://www.bom.gov.au/watl/about/about-forecast-rainfall.shtml)
do not supply equivalent hourly gauge targets. No external scoring package required.

Use Python 3.11+ with IANA zones, curl and the project build environment (JDK 21,
Android SDK, Gradle 9.7.0). Allow 150 MB outside Git plus normal build caches.
Only acquisition requires provider access. The first Gradle build may need to
resolve dependencies. Keep the same external directory for subsequent runs.

```sh
set -e
p=datasets/international
export MERIDIAN_REPLAY=$(mktemp -d)
d=$MERIDIAN_REPLAY
python3 -B -m unittest discover -s "$p"
python3 -B "$p/acquire.py" observations "$d"
python3 -B "$p/observations.py" "$d"
# Inspect coverage.json and stations.json before requesting the 30 batches.
python3 -B "$p/acquire.py" forecasts "$d"
python3 -B "$p/replay.py" "$d"
./gradlew --offline :engine:desktopTest --tests io.meridian.InternationalReplayTest --rerun
python3 -B "$p/evaluate.py" "$d"
python3 -B "$p/regression.py" "$d/results.json" --against "$p/baseline.csv"
```

The two acquisition commands cache 45 files. Respect provider limits, stop on errors
and wait before resuming. Preserve sources.json (URLs, retrieval times, raw SHA-256)
alongside the cache. The benchmark pins normalized inputs including observations,
station metadata and design, excluding variable server generation time. New file
revisions can change the sample. Different fingerprints require both engines to
be replayed on one snapshot. No raw data in Git.

The CSV method columns contain MAE. CSI and bias refer to Meridian. Case hashes
identify paired station/cycle/lead sets. Direction uses absolute angular distance
from zero, so its bias column is also mean angular error. Use regression.py without
`--against` to generate a separate candidate CSV. Comparison prints new minus old
blend metrics, flags changed samples instead of ranking them and returns [] for
no changes at seven decimals. It is an opt-in diagnostic. Reassess uncertainty on
paired cases before claiming a change. No automatic release threshold.
