# continue.md archive: tasks 20-28 (done 2026-11-29)

Moved from continue.md on 2026-12-03 to keep it under its line limit. Read only for old evidence.

### 20. Implement and test the leakage rules — done 2026-11-29
- **Result:** `AsIssuedBoundary.kt`, `ChronologicalSplits.kt`, `FairComparison.kt` (package `io.meridian.verification`, all `internal`); frozen `datasets/m0_3_mexico_sample/splits.json`; 20 tests in `LeakageAndSplitsTest` (commonTest) plus test 17 in `CommittedSplitsTest` (desktopTest).
- **Frozen hash:** splits.json SHA-256: `77874de6cca8b5cb804f76a3fa5e0cb34832fec9316e6ed8a0398d653491f00d`. Changing `splits.json` breaks `CommittedSplitsTest` on purpose; the held-out period (27 July to 2 August 2025) stays undownloaded and opens only in `FINAL_EVALUATION` mode with this hash.
- **Choices:** a persistence reference is applied to temperature only, so the intersection is per quantity (a method is judged on the quantities it applies to); a wrong manifest hash is refused with the same `HELD_OUT_SEALED` code.

### 21. Run one baseline evaluation — done 2026-11-29
- **Result:** `docs/reports/m0_3_baseline/` (`report.md`, `manifest.json`, `README.md`); command `./gradlew :engine:baselineEvaluation -Pout=docs/reports/m0_3_baseline`; code `BaselineMetrics.kt`, `BaselineEvaluation.kt`, `BaselineReport.kt`, desktop `BaselineEvaluationMain.kt`. Tests: `BaselineEvaluationTest` (commonTest), `CommittedBaselineReportTest` (desktopTest; reruns only where the local observations exist). Development period only, adaptive methods off, 7 runs so every row is INDICATIVE at best (no ranking). Opus task 22 reproduces it.
- **Needs:** tasks 18 and 20.
- **Do:** run one offline baseline evaluation with the metrics the spec defines (sections 6 and 7). Report the sample counts, exclusions, coverage, uncertainty and stratified results, plus what is not measured. Produce the report with one documented command and record the artefact manifest, parameters and versions. Keep every adaptive method disabled.
- **Done when:** the report is reproducible from the documented inputs, code and parameters (a rerun gives identical output), and it states its limits plainly.

### 22. [Opus] Reproduce the baseline independently — done 2026-11-29
- **Result:** a fresh-container rerun from the pinned inputs was byte-identical. Review fixed three differences (no metric changed): the fair-comparison table counted precipitation in the forecast totals; Limits now states that 1 of 7 runs has no persistence reference; new `fetch.py observations` retrieves the local NCEI files without rewriting committed files. Details: `docs/reports/m0_3_baseline/REPRODUCTION.md`.
- **Not done:** a second, separately written metric computation from the raw observations (blocked by session permissions).

### 23. Owner: approve M0.3 — done 2026-11-29
- **Result:** the owner said yes to M0.3 from the plain-language summary.

### 24. [Opus] Refresh and approve the M1 spec — done 2026-11-29
- **Result:** `docs/specs/M1_FORECAST.md` approved, facts re-checked 2026-11-29. Short variable lists (9 current, 11 hourly, 8 daily; at most 3 call weights per request), `timezone=auto`, `wind_speed_unit=ms`, 2-decimal coordinates, one HTTP call per engine request, cache 15 min current / 60 min hourly and daily, in-memory budget 10/min, 100/h, 1,000/day by weight, bounded retries, contract additions (`DAILY_FORECAST`, nine quantities, six units, `PROBABILITY_WITHIN`, `WmoWeatherCode`), CLI commands, flags, text/JSON, exit codes and credit line.
- **Owner answers:** default view now + 24 h + 10 days; coordinates and city names; metric with an imperial option; no saving in v0.1 (task 29 not needed).
- **Place names:** the owner said yes to the Open-Meteo place lookup (GeoNames data, extra credit line; spec section 9). GeoNames data is CC BY 4.0 (confirmed 2026-11-29); the credit line ships with every named-place output.
- **Needs:** M0.3 approved (task 23).
- **Do:** update `docs/specs/M1_FORECAST.md`: re-check Open-Meteo's forecast endpoint, variables, units, weather codes, errors and terms; map every field onto the M0.2 sample model; fix the request budget and cache rules; and define the CLI (commands, flags, text and JSON output, exit codes, where the credit appears). Bring the owner only product questions (for example what the CLI shows by default), in plain language.
- **Done when:** the spec is marked approved and the owner has answered any product questions.

### 25. Open-Meteo adapter — done 2026-11-29 (PR #53)
- **Needs:** task 24.
- **Do:** build the internal Open-Meteo `WeatherSource`: a real Ktor client per platform following the HTTP client rule, mapping into the M0.2 feature, series and sample shape (units, weather codes, nulls become `Missing`, interval precipitation), typed errors (HTTP, 429 with bounded backoff, timeouts, invalid responses), the request budget, and provenance with the credit. Add kotlinx-datetime as an internal dependency for daily bounds in the place's time zone (already approved for M1), with its version and licence recorded.
- **Done when:** the adapter passes the task 26 tests on every target.

### 26. Recorded fixtures and offline tests — done 2026-11-29 (PR #54)
- **Needs:** task 25 (can be built alongside it).
- **Do:** record the fixtures in the M1 spec once (Mexico City, Berlin across a daylight-saving change, New York, Sydney, Tromsø in June, a response with nulls, an HTTP 400), with their provenance, and write the spec's tests: every unit conversion and weather-code row, hours aligned across daylight saving, daily dates in the place's zone, nulls kept as missing, unexpected units become problems, errors and timeouts become problems, stale cache marked stale, the budget guard stops at its limit.
- **Done when:** all tests pass offline on the full CI matrix.

### 27. Public engine factory — done 2026-11-29 (PR #55)
- **Needs:** task 25.
- **Do:** add the real way to create an engine (for example `MeridianEngine.create(config)`), with the configured sources and a `StorageOption`, replacing demo-only creation for real use. Keep the experimental marker and record the change in the API changelog.
- **Done when:** JVM, Android and Swift consumers get an Open-Meteo forecast from fixtures through the public factory.

### 28. The CLI — done 2026-11-29 (PR #56)
- **Known gaps:** `--days` accepts 1-10 (the public API has no forecast_days control; accepted by Opus). No elevation is passed and the grid cell is left out of the header for named places; task 31 decides. The real geocoder has never run live. The JSON schema `meridian-cli/1` is frozen with the examples in `meridian-cli/src/test/resources/examples`.
- **Needs:** tasks 24 and 27.
- **Do:** add a `meridian-cli` JVM module following M1 spec section 8: `meridian forecast` for a latitude and longitude and a place name (spec section 9), with current, hourly and daily views, metric and imperial units, text and JSON output, the source credit on every output, clear plain-language errors, and documented exit codes. Package it for Windows, macOS and Linux with the existing jpackage setup.
- **Done when:** CI builds and runs the packaged CLI on all three desktop systems against fixtures, and the output matches recorded examples.

