# Daily maximum wind proposal

**Status:** Proposed. Owner approval is required before implementation or archive replay.

**Model:** OpenAI GPT‑6 (Codex). The exact assigned identifier is unavailable.

[PR #104](https://github.com/INFORMATION89/Meridian-Engine/pull/104) found that the blend’s daily maximum wind at 14 Mexican airports had higher mean absolute error (MAE) than GFS on all ten lead days, by 0.407–0.767 m/s. The blend’s bias was −2.393 to −3.090 m/s, versus −1.219 to −1.748 m/s for GFS and −2.341 to −3.393 m/s for IFS. The blend underpredicted the peak more than both models on days 1–3 and more than GFS on all days. On days 4–10 it was between the two models in both bias and MAE. Hourly wind over leads 1–72 h had lower MAE for the blend in this sample.

## Why the peak drops

The engine takes the day’s maximum of hourly **vector** means. The magnitude of a vector mean is at most the mean of the individual speeds, and falls as the directions separate. Two winds of 10 m/s at right angles yield 7.07 m/s as a vector mean. This is appropriate for a resultant wind, but it can suppress the speed estimated for a daily maximum. The day’s maximum of hourly scalar means can also be below the mean of the models’ separate daily maxima when they peak at different hours: if the two model speeds are 10 and 4 m/s at two opposite peak times, the hourly mean peaks at 7 m/s while both models peak at 10 m/s. IFS’s low peak bias contributes even without either aggregation effect. PR #104 did not measure the size of the direction or peak-timing losses. [Engine aggregation](https://github.com/INFORMATION89/Meridian-Engine/blob/2d1a25251e38dab4bf3f666c78af4caaaccd75b4/engine/src/commonMain/kotlin/io/meridian/Blend.kt) · [Evaluation pairing](https://github.com/INFORMATION89/Meridian-Engine/blob/2d1a25251e38dab4bf3f666c78af4caaaccd75b4/tools/verification/src/main/kotlin/io/meridian/verification/Pairing.kt)

## Proposed change and test

- For the blended daily maximum sustained 10 m wind, take the largest hourly scalar mean from the two models over the same local day. Use only matched timestamps where both speeds are valid. Require paired values at every expected local-hour instant for the daily candidate, with 23- and 25-hour days handled explicitly. Return a missing peak when that coverage fails. Keep the hourly wind vector, gust, source selection and weights as they are. Document that the daily peak and hourly wind magnitudes are computed differently. This changes a public field’s semantics and needs owner approval.
- On the frozen PR #104 cases, reproduce the original results first. On identical paired cases, compare the current vector peak, scalar peak, mean of separate model peaks as a timing diagnostic, and each individual model. Report the successive paired differences in m/s separately from errors against the gauge. This isolates the direction penalty, the timing penalty and the residual model bias without fitting coefficients. Record any cases lost to the stricter completeness rule.
- Score paired MAE and signed bias per lead day and station. Use the report’s seven-run-date block intervals and repeat with the predeclared 1- and 14-date blocks. Check the ≥20 observed-hour rule against complete observed days as a sensitivity analysis because the observed maximum can miss an unsampled peak. Unit cases cover aligned, perpendicular and opposed vectors, offset peak times, a missing hour, local-midnight boundaries and 23/25-hour days.
- Treat the 2026 airport sample as diagnostic. Before adoption, pre-register a separate chronological holdout and require improvement over the current blend plus no positive paired MAE difference against GFS at any lead-day point estimate. Report intervals and station regressions. If this fails, retain the current blend and consider a separate proposal to use GFS for this field only. No weights or thresholds are selected from the holdout.

## Decision and amendment (before the holdout was downloaded)

**Model:** Claude Sonnet 5.6 (`claude-sonnet-5-6`).

The owner approved the Opus review's amendment on 2026-12-30 (D-002 in `docs/DECISIONS.md`: "go with your wind fix"). It replaces "Proposed change" above where they differ.

- **Candidate 1:** speed is the mean of the models' speeds, hourly and daily; direction comes from the mean wind vector; the daily maximum is the largest blended hour. The engine's existing coverage rules are unchanged, so no paired-hours rule was added.
- **Candidate 2:** the mean of each model's daily maximum.
- **Candidate 3:** keep the old blend, or use GFS alone for this field.
- **Holdout:** the same 14 airports and screens, 00 UTC runs from 2026-10-01 to 2026-12-20, observations to the end of 2026-12-20 (later lead days of the last runs are dropped, as in task 38). No weight or threshold is fitted on it.
- **Gate, on point estimates:** daily maximum MAE no higher than GFS on any of lead days 1 to 10, hourly speed MAE no higher than GFS on any of lead days 1 to 3, and pooled daily maximum MAE lower than the old blend's.

## Result: not shipped

**Model:** Claude Sonnet 5.6 (`claude-sonnet-5-6`). 2026-12-30.

Both candidates fail the gate, so the engine is unchanged and still blends wind as vectors. Full tables, with intervals, stations and sensitivity checks: [holdout](../reports/WIND_SPEED_HOLDOUT.md) and [June to September](../reports/WIND_SPEED_DIAGNOSTIC.md).

Daily maximum wind MAE, lead days 1 to 10, m/s (holdout, 9,915 station-days, runs 2026-10-01 to 2026-12-20):

| GFS alone | Current blend | Candidate 1, speed mean | Candidate 2, mean of daily peaks |
|---|---|---|---|
| 2.013 | 2.520 | 2.337 | 2.159 |

- Candidate 1 beats the current blend (difference -0.183, 95 % interval -0.195 to -0.168) but is worse than GFS on every lead day (+0.324 pooled, +0.293 to +0.348).
- Candidate 2 is also worse than GFS on every lead day (+0.146 pooled).
- Candidate 1's hourly speed, lead days 1 to 3, is better than both the current blend (-0.029) and GFS (-0.067). The pre-registered order ships it only if the daily gate also passes.
- Every method reads daily peaks too low. GFS is the least low (bias -1.54, against -2.17 for candidate 1), and IFS is lower than GFS, so averaging the two cannot close the gap on this sample.

June to September, already seen, agrees: GFS 2.376, current 2.966, candidate 1 2.730, candidate 2 2.521.

Candidate 3 (keep the current blend, or use GFS alone for daily maximum wind) is left to the owner: nothing changes until the owner decides. These results cover 14 Mexican airports and these months only.

Reproduce: `python3 datasets/task38_blend/fetch.py observations --holdout`, then `forecasts --holdout`, then `./gradlew :tools:verification:windEvaluation -Pholdout`. Inputs are pinned in [datasets/wind_holdout](../../datasets/wind_holdout/).
