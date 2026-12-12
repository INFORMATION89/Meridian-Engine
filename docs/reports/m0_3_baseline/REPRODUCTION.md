# Baseline reproduction (task 22, 2026-11-29)

> The tool was removed from `main` in Z2; check out commit `4671353` to rerun it (`./gradlew :tools:verification:baselineEvaluation`).

Reproduced task 21's report in a fresh cloud container from its documented inputs, code and parameters only.

## Steps

1. Retrieved only the three NCEI observation files (the step is now `python3 datasets/m0_3_mexico_sample/fetch.py observations`). All three SHA-256 hashes matched the pinned manifest; `verify --require-observations` gave `OK`. No committed file changed.
2. `./gradlew :engine:baselineEvaluation -Pout=<scratch> -Pcommit=adc7eb2` (Gradle 9.7.0 wrapper, Linux x86_64).
3. `cmp` against the committed files: `report.md` and `manifest.json` were **byte-identical**.

## Review against the documented rules

Checked the report's arithmetic (every stratum sums to its total, coverage rows add up) and the evaluator against `docs/design/M0_3_SPLITS_AND_LEAKAGE.md` and the task 18 design. Differences found, all fixed in this task:

| # | Difference | Fix |
|---|---|---|
| 1 | The "Fair comparison (temperature)" table counted precipitation in the forecast's totals (1540 matched = 1372 temperature + 168 precipitation; 1323 kept). | The table now counts only the quantity the reference applies to: 1372 matched, 1155 kept, 217 removed. |
| 2 | Known gap from task 21: `report.md` Limits did not say that one run has no persistence reference. | Limits now states "The forecast-versus-persistence rows use 6 of 7 forecast runs" (the wording from PR #50, which landed in parallel). |
| 3 | The documented retrieval step (`fetch.py build`) rewrites the dataset manifest and the committed forecasts, so following it could change committed inputs. | New `fetch.py observations` retrieves only the local files and checks their pinned hashes; docs point to it. Offline test added. |

No metric value changed: every MAE, RMSE, bias, interval, count and sufficiency label is the same as in task 21's report. The regenerated report was rerun twice and gave identical bytes.

## Not done

- A second, separately written computation of the metrics from the raw observations was not run: reading the raw NCEI rows outside the evaluator was blocked by this session's permission checks. The independence here is a fresh environment plus a rule-by-rule review, not a second implementation.
- `DesktopStorageProbeTest` fails in this container with "Connection refused" on the untouched base commit too; it is unrelated to this task.
