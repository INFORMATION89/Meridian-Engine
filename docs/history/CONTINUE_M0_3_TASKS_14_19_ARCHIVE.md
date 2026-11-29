# M0.3 tasks 14-19 (archived from continue.md)

Full text of the done tasks. Do not read unless you need old evidence.

### 14. Owner: approve the M0.3 plan — done 2026-11-28
- **Result:** the owner approved the plan and chose Mexico as the first region. The spec status line says so.

### 15. [Opus] Choose the datasets — done 2026-11-28
- **Result:** `docs/decisions/M0_3_DATASET_ADMISSION.md`. Forecasts: Open-Meteo Single Runs (ECMWF IFS, from 2024-03-14; CC BY 4.0, credit "Weather data by Open-Meteo.com"; a small extract may be committed). Observations: NOAA ISD Mexican stations (current records end August 2025). By owner decision these are **never committed**: they are downloaded by a documented step and pinned by an integrity manifest, and CI tests use synthetic observation fixtures.

### 16. Build the sample dataset — done 2026-11-28 ([PR #40](https://github.com/INFORMATION89/Meridian-Engine/pull/40), merged)
- **Result:** `datasets/m0_3_mexico_sample/` (README, `manifest.json`, `fetch.py`, offline tests). Issued forecasts: seven 00Z ECMWF IFS HRES single runs (14 to 20 July 2025), three points (Mexico City, Guadalajara, Veracruz), committed with the Open-Meteo credit. Observations: NCEI ISD data service files for the same stations, never committed, pinned by hash in the manifest (`fetch.py build` re-creates them; `verify` checks them offline). Synthetic observation fixture for tests. A CI job verifies the manifest offline.
- **Notes for later tasks:** the legacy path `www.ncei.noaa.gov/data/global-hourly/access/` now redirects to an AWS bucket that the environment does not allow; the NCEI data service API (`/access/services/data/v1`) on the allowed host is used instead. `single-runs-api.open-meteo.com` had to be added to the environment allowlist (done, with approval). ISD precipitation (`AA1`) appears only on some reports.
- **Needs:** task 15 and the owner's yes to the dataset's licence.
- **Do:** build a versioned sample of issued forecasts and observations for Mexico, with provenance and an integrity manifest (file hashes, dataset and schema versions, source and licence, retrieval date, row counts). Keep large or restricted files outside Git; commit only a fixture the licence allows.
- **Done when:** the manifest verifies offline, the licence and provenance are recorded, and a test fails if any file is changed.

### 17. Store issued forecast snapshots — done 2026-11-29 (merged; CI run 46204369971)
- **Built:** `engine/src/commonMain/kotlin/io/meridian/verification/` (`ForecastSnapshot.kt`, `ForecastSnapshotArchive.kt`): internal record contracts and an append-only in-memory archive on the M0.2 sample shape. Tests: `commonTest/.../ForecastSnapshotArchiveTest.kt` (all targets) and `desktopTest/.../CommittedSampleSnapshotTest.kt` (ingests the 21 committed Open-Meteo snapshots).
- **Darwin transport test (CI limitation fixed):** the old transport check used a refused port (`127.0.0.1:8766`), whose refusal NSURLSession sometimes delivered about 5 s late, after the probe's 5 s timeout (runs 46181727364 and 46203234843, 1 red in 5 Apple runs after the 5b settings). Replaced by a deterministic endpoint: `ci/fixture_server.py` `/drop` accepts the request and closes the connection without a response, and the Darwin test points at `127.0.0.1:8765/drop` with the same assertion and timeout (the Opus session's design). The refused-port case is dropped from the Darwin test; the Android and desktop consumers still use it and have passed.
- **Facts used:** Open-Meteo says hourly values are "an instantaneous value for the indicated hour" and that "some variables like precipitation are calculated from the preceding hour as an average or sum" (https://open-meteo.com/en/docs), so hour T precipitation is the interval [T-1h, T); the first step of a run has no value and is `Missing(NOT_PROVIDED)`.
- **Needs:** task 16 and the M0.2 result shape (done).
- **Do:** define the engine-neutral verification record contracts (spec section 9 step 1) and store issued forecast snapshots that keep their original issue, valid and lead times, using the M0.2 feature, series and sample shape. A stored snapshot is never silently replaced or revised, and a reanalysis or later forecast cannot stand in for it. Re-ingesting the same run is idempotent.
- **Done when:** deterministic offline tests show the times survive a round trip, a second ingest of the same run changes nothing, and an attempt to replace a snapshot fails or creates a new versioned record.

### 18. Observation quality control and matching — done 2026-11-29 (PRs #43, #44; follow-up: condition 9 kept as FLAGGED, `isd-qc-v2`)
- **Needs:** tasks 16 and 17.
- **Do:** implement the observation records and quality controls (spec section 4.1) and the forecast–observation matching rules (section 4.2). Both are deterministic and versioned. Every accepted, rejected and unmatched case carries a machine-readable reason.
- **Done when:** boundary and rejection-reason tests cover each rule, a rerun gives identical results, and the rule versions appear in the output.

### 19. [Opus] Design the chronological splits and leakage rules — done 2026-11-29
- **Result:** `docs/design/M0_3_SPLITS_AND_LEAKAGE.md`: as-issued boundary, a split manifest with a sealed held-out period that has not been downloaded (runs 27 July to 2 August 2025), common-case comparison, and the 21 tests task 20 implements.
- **Needs:** tasks 17 and 18.
- **Do:** design the "as of issue time" information boundary (spec section 5.1), the chronological splits with an untouched held-out period (5.2) and the fair-comparison rules (5.3). Write the test cases task 20 must implement.
- **Done when:** the design note is merged, with a test list for task 20.
