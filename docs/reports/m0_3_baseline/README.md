# M0.3 baseline evaluation

> **Code removed from `main` (Z2, 2026-12-06).** The evaluation tool (`tools/verification`) depended on the provenance model that the public API v1 removed. It reproduces at commit `4671353` with `./gradlew :tools:verification:baselineEvaluation -Pout=docs/reports/m0_3_baseline`. The committed report, manifest and `datasets/` stay as they are; the commands below are the ones that work at that commit.

Descriptive baseline on the DEVELOPMENT period only: `ecmwf_ifs` as issued versus diurnal persistence (temperature only). Held-out is sealed and was not downloaded. Every adaptive method is disabled. It is not a ranking and makes no accuracy claim (7 runs; ranking needs 30).

- **Command:** `./gradlew :tools:verification:baselineEvaluation -Pout=docs/reports/m0_3_baseline [-Pcommit=<hash>]`
- **Needs:** the local observation CSVs (`python3 datasets/m0_3_mexico_sample/fetch.py observations`, which checks them against the pinned hashes; never committed). Committed inputs are hash-checked by `CommittedBaselineReportTest`; with the CSVs present the same test reruns the command and requires identical files.
- **Outputs:** `report.md` (host-independent) and `manifest.json` (inputs and hashes, parameters, rule versions, toolchain, `code_commit` = the commit that holds the code).
- **Note:** the first forecast run has no persistence reference (no earlier day), so paired temperature rows use 6 runs, not 7 (stated in `report.md` Limits).
- **Reproduced independently** (task 22, 2026-11-29): see `REPRODUCTION.md`.
- Only aggregates are committed, no raw observation values.
