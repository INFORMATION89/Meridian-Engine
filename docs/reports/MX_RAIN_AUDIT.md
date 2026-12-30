# Can we score precipitation in Mexico?

Model: OpenAI GPT-6 (Codex), 2026-12-17

## Scope and admission rule

Offline feasibility under [M0.3 §§4–8](../specs/M0_3_VERIFICATION_FOUNDATION.md).
Probe NOAA NCEI [GHCNh](https://registry.opendata.aws/noaa-ghcnh/) station observations
(CC0-1.0 via NODD, unrestricted retention and derivatives, credit NOAA).
One anonymous HTTPS GET per station-year, cap 12 MB each, temporary files outside Git.
Check the two disputed high stations, the reported consistent exception and an airport control.
Use June through September 2026 UTC only. Daily updates can revise files, so hash each snapshot.
Inventory source, station identifiers, coordinates, pressure consistency, missing amounts,
periods and flags before any pairing. A populated field or stable label alone cannot
establish physical identity or a complete hourly series. Report exclusions even if none qualify.

## Observation result

**No defensible matched rain score yet.** Four purposively chosen files test
[#104's finding](https://github.com/INFORMATION89/Meridian-Engine/blob/ace27815163064716ce166b6469b2287ea865992/docs/reports/TASK38_BLEND_EVALUATION.md).
They cannot establish a nationwide failure rate. Each file had one coordinate/elevation
tuple and no duplicate timestamps. The [NOAA format guide](https://www.ncei.noaa.gov/oa/global-historical-climatology-network/hourly/doc/ghcnh_DOCUMENTATION.pdf)
(v1.1.0, March 2026) describes millimetres of liquid equivalent, including melted snow.
These are raw field counts before admission. Blank measurement and quality codes
on every populated amount leave QC unconfirmed. All amounts were on the hour,
source 412, FM94_1, with a matching WMO suffix. All explicit shorter and longer
precipitation fields were empty.

| Station (m) | Rows | Blank | Zero | Positive | Station hPa range | Largest absolute change in 1 h (pairs) |
|---|---:|---:|---:|---:|---|---|
| MXM00076680 Central (2303) |2390|731|1506|153|746.1–1017.0|266.8 (476)|
| MXM00076675 Toluca (2720) |1937|561|1230|146|746.2–1016.3|265.8 (411)|
| MXM00076593 Progreso (2) |2436|0|2364|72|1008.5–1019.7|3.8 (2115)|
| MXI0000MMMX airport (2229.9) |4198|4198|0|0|absent|unavailable|

The anomalies overlap the rain records themselves. **28 and 24 positive reports**
at Central and Toluca respectively coincide with station pressure ≥990 hPa
(the descriptive check in #104). Near sea level this is ordinary. At these
elevations, the ranges and one-hour jumps undermine physical consistency.
Mixing sites is plausible, but a pressure encoding or mapping error could also
produce anomalies. Do not infer which rain rows are safe by filtering pressure.

Progreso has 83.2% nominal coverage (671/720, 641/744, 545/744, 579/720 hours
from June onward). There are 492 absent timestamps despite zero blank rows.
The guide calls the field nominally hourly and discusses running METAR totals.
It does not establish source 412's exact start/reset convention in these files.
An on-hour timestamp alone cannot resolve that. Progreso is also outside #104's
14 forecast points. Substituting Mérida airport would confound location with skill.

## Alternatives screened

| Candidate | Practical decision for this window |
|---|---|
| [NOAA daily gauges](https://www.ncei.noaa.gov/pub/data/ghcn/daily/readme.txt) | Long station histories, variable Mexican coverage. Native PRCP in tenths of mm, −9999 missing, T trace. Inspect source, QC, station moves, observation cutoff and multi-day flags. Low-cost public files. Check Mexican station history, applicable reuse terms and 2026 completeness before a separate daily study. A date alone cannot anchor 24 hourly sums. |
| [ISD](https://www.ncei.noaa.gov/operating-system-upgrade-outage) | Legacy global station archive with period-specific precipitation reports. Superseded by GHCNh. No verified independent continuation for this window. Reprocessing overlapping feeds would not resolve identity. |
| [CONAGUA SIH](https://www.datos.gob.mx/dataset/estaciones_sistema_informacion_hidrologica) and [SMN automatic stations](https://smn.conagua.gob.mx/tools/GUI/EMAS_v2.php?logo=0) | Preferred independent ground cross-check. National conventional and automatic inventory (CC BY 4.0), public map with recent views including 90 days. Inventory terms alone do not establish rights to every operator's observations. Verify historical export, site changes, cadence, mm increments vs counter resets, clock, trace, gaps, QC and retention before collection. A rolling view misses early months. |
| [NASA IMERG](https://gpm.nasa.gov/data/imerg) | Multi-year half-hour satellite estimates covering Mexico. Final incorporates gauge adjustment. Integrate valid mm/h over actual intervals, preserve missing and quality fields. No station trace equivalent. Gridding, version changes, processing delay and possible Earthdata login add burden. Consider only a separate spatial sensitivity study after access and citation review. |

No new archive admitted. No paid requests, user locations or accounts required.
Reanalysis and retrospective model fields would not provide independent gauge evidence.

## Next experiment, conditional on admission

1. Resolve Progreso WMO 76593 (21.3 N, 89.65 W) against site history and original
   BUFR metadata. Confirm the exact preceding-hour period, trace encoding, QC and
   reporting during outages. Cross-check a wet day and adjacent dry day against
   independent gauge records with documented terms. If unresolved, pursue SIH.
2. Before scoring, freeze station epochs, grid coordinates/elevations and differences,
   data hashes, source revisions, exclusions and a separate chronological holdout.
   Use [Single Runs](https://open-meteo.com/en/docs/single-runs-api) 00 UTC GFS and IFS,
   the engine blend and an always-dry amount reference on identical station/windows.
   Use Task 38's evaluator once available on main. Record initialization, actual
   publication, retrieval and valid end separately. Require both runs available
   before interval start for operational claims. Otherwise label archive replay only.
   No latest-run stitching. Keep the verification window fixed and censor leads
   outside it. Report paired counts and common-run sensitivity by lead.
3. Match exact UTC (end − 1 h, end] totals. Reject incomplete contributors,
   duplicates, unresolved flags, traces and gaps, reporting each count. Never sum
   intermediate cumulative reports. Use actual local midnight boundaries only for
   complete daily intervals. No 15-minute inference. Tabulate leads 1–24, 25–48,
   49–72 and successive 24-hour bands through day 10 where available. Test onset
   error only for fully observed spells with a declared dry start, reporting misses.
4. For hourly amount ≥0.2 mm (mean rate ≥0.2 mm/h over that hour), tabulate
   hits H, misses M, false alarms F and correct negatives. Report POD H/(H+M),
   FAR F/(H+F), CSI H/(H+M+F), frequency bias (H+F)/(H+M).
   Show MAE, RMSE and signed forecast-minus-observed bias overall and on observed
   wet hours, split at Blend.kt's 2.5 and 7.6 mm intensity boundaries. Its rain
   threshold is 0.1 mm. Use [MET definitions](https://metplus.readthedocs.io/projects/met/en/v12.1.2/Users_Guide/appendixC.html).
   Undefined ratios and empty groups stay unavailable.
5. Blend probability is null. Keep deterministic agreement separate. For genuine
   [provider probabilities](https://open-meteo.com/en/docs/ecmwf-api), verify the
   exact event (ECMWF documents >0.1 mm) and period per product. A 40% decision
   cutoff is separate from the amount test. Use mean squared probability error,
   skill 1 − Brier/reference Brier against earlier station-season frequencies
   frozen before test, and [reliability bins](https://xskillscore.readthedocs.io/en/latest/api/xskillscore.reliability.html)
   of width 0.2 including 1 in the final bin. Plot observed frequency against mean
   predicted probability with counts. No skill if reference error is zero.
6. Predeclare paired calendar-block intervals, keeping stations together and
   missing dates in place. Test sensitivity to block length and season. Sparse
   storms, coastal grid mismatch and correlated leads limit inference.

This follows [WMO event matching](https://etrp.wmo.int/pluginfile.php/99382/mod_resource/content/1/verification%20scores-match%20up.pdf),
[NWS point and period definitions](https://www.weather.gov/ppg/forecast_terms),
[ECMWF local verification](https://www.ecmwf.int/sites/default/files/elibrary/2003/11401-recommendations-verification-local-weather-forecasts.pdf)
and [Met Office forecast accuracy guidance](https://www.metoffice.gov.uk/about-us/who-we-are/accuracy).
Area warnings and another service's tolerance scores would answer different questions.

## Independent Task 38 review

The [pinned results](https://github.com/INFORMATION89/Meridian-Engine/blob/ace27815163064716ce166b6469b2287ea865992/docs/reports/TASK38_BLEND_RESULTS.md)
support lower hourly temperature MAE on 118,512 paired cases over leads 1–72 h
(1.361 °C blend, 1.614 GFS, 1.486 IFS). Seven-day paired 95% intervals for the
differences are [−0.274, −0.232] and [−0.142, −0.113] °C. One- and 14-day
sensitivity agrees. The seven-day choice followed scoring. Sorted available dates
bridge missing June 11. Overlapping runs, many comparisons, whole-degree METARs,
airport selection and one rainy season limit generalization. Two stations favour
IFS and daily maximum temperature gains against GFS are inconclusive on days 7–10.
Early leads also require a delivery-latency check.

**Offline bias decomposition.** On the same observed maximum, subtracting biases
cancels the observation. Let G, I and B be the reported GFS, IFS and blend biases.
The blend's shortfall relative to GFS equals (G−I)/2 from including the lower IFS
peaks plus (G+I)/2−B from the difference between averaging peaks and taking the
blend peak. Calculated from rounded daily rows, in m/s.

| Day | IFS contribution | Remaining peak reduction | MAE penalty vs GFS |
|---|---:|---:|---:|
|1|0.561|0.613|0.409|
|4|0.822|0.549|0.584|
|8|0.823|0.520|0.767|
|10|0.830|0.544|0.743|

With complete vectors, peak vector-mean speed ≤ peak hourly scalar-mean speed
≤ mean of individual peaks. Direction cancellation explains the first gap,
different peak times the second. On 110,865 hourly cases the scalar mean bias
would be (0.173−0.458)/2 = −0.1425 versus −0.351 for the blend. That 0.209 m/s
difference supports attenuation. It cannot be subtracted from the daily result.
The daily residual is approximately 0.50–0.63 m/s across ten leads. Even recovering the
entire residual on day 8 could reduce MAE by at most 0.520 m/s under those
assumptions (absolute error changes by at most the speed change), short of
0.767. Check missing directions first because Blend.kt can drop a contributor.

Keep production unchanged. Compare those three peak operations on complete
two-direction hours, stratifying by angular and peak-time separation.
Repeat with 24 matched hours versus #104's ≥20 observed hours and 24 forecasts.
Missing observed hours can suppress the observed peak. Nearest METARs within
30 minutes sample sustained wind with different time support from grid snapshots.
Neither measures the day's peak gust. Audit averaging duration and unique matches.
[NOAA's scalar/vector distinction](https://www.ndbc.noaa.gov/faq/wndav.shtml)
explains the mechanism but does not choose the best forecast estimator.

## Reproduce

Python 3.11+ standard library. From the repository root, use a fresh external directory.
The offline tests use synthetic rows only. Preserve the original files for exact replay.

```sh
python3 -B -m unittest discover -s datasets/mx_rain
(
set -e
data=$(mktemp -d)
for id in MXM00076680 MXM00076675 MXM00076593 MXI0000MMMX; do
  file="GHCNh_${id}_2026.psv"
  curl -fsS --max-filesize 12000000 --max-time 25 -o "$data/$file" \
    "https://noaa-ghcnh-pds.s3.amazonaws.com/hourly/access/by-year/2026/psv/$file" || exit 1
done
python3 datasets/mx_rain/audit.py 2026-06-01 2026-10-01 "$data"/*.psv
)
```

NOAA GHCNh via NODD, accessed 2026-12-17, SHA-256 in loop order.
Require all four hashes for an exact repeat. Label changed files as a new snapshot.

```text
84b70309c24eb27b7354611b2ecfb8cb3807915c462f460edea9435672905091
8238bd07d8290dab34e71114047814d9f0ec8cbbf20161069adf62504a3f1036
d2d27d8573b41334c0b26d0b6884fba9a0c7959a87c8f524747f82108d1b627d
3df4b8456d73a49d7ee0ab3bffa52cb4edd99a3538494d14db982322efccd302
```

Optional wind arithmetic on the linked results saved as results.md
(no raw forecast downloads or dependency on the other branch).

```sh
awk -F'|' '/^### daily maximum wind/{daily=1;next} /^### /{daily=0}
  daily && /^\| day /{print $2,($8-$9)/2,($8+$9)/2-$10,$11+0}' results.md
```
