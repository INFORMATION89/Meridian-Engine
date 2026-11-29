# M0.3 Task 18 — Observation QC and forecast matching design

**Status:** Proposed implementation design for Task 18  
**Milestone:** M0.3 — Forecast and observation verification foundation  
**Scope:** Deterministic, offline observation normalization, quality decisions, and forecast-to-observation matching for the existing Mexico sample  
**Specification authority:** docs/specs/M0_3_VERIFICATION_FOUNDATION.md, sections 3, 4, 7, 8 and 10  
**Rule versions:** observation-qc/1.0.0, forecast-observation-matching/1.0.0

## 1. Objective and boundaries

Implement a reproducible verification dataset from the already admitted M0.3 sample. Each source observation must remain traceable to its original record. Every observation candidate and every forecast/observation candidate pair must produce a machine-readable decision. Accepted samples must be reproducible from the same inputs and rule versions.

This task does not add a general NOAA downloader, a live provider adapter, a new dependency, a production persistence contract, a forecast algorithm, calibration, blending, or adaptive learning. It does not alter Meridian's public weather API. Keep the implementation in the existing verification/evaluation boundary and make the record contracts engine-neutral.

The source observations currently remain local and uncommitted because the manifest records no explicit redistribution statement. Tests and CI must therefore use synthetic fixtures only. Never copy the local NOAA CSV files into Git, test resources, logs, snapshots, or a PR.

## 2. Processing pipeline

Use four explicit stages:

1. **Parse:** read source-native rows without losing the original row, field values, source flags, source station identifier, or source timestamp.
2. **Normalize:** convert supported values to canonical units and UTC instants/intervals. Preserve source-native values and codes alongside normalized values.
3. **Quality control:** evaluate each variable measurement independently. A station report may contain a valid temperature and an unavailable or rejected precipitation measurement.
4. **Match:** evaluate eligible normalized measurements against each forecast point/variable. Emit a decision for every considered candidate, including unmatched reasons.

Do not mutate raw input. Do not make a rejected measurement disappear. A failed parse still produces a rejection record whenever the source row can be identified; malformed rows that cannot be identified must increment a parser-level rejection count with a stable reason.

## 3. Record contracts

Names below describe the required information, not a mandate to expose public Kotlin types. Prefer internal immutable data classes/value objects in the existing module.

### 3.1 Source observation

Required fields:

- source operator and product (NOAA NCEI, Global Surface Hourly / ISD);
- dataset version/manifest identity and station identifier;
- source observation timestamp as supplied, parsed UTC timestamp when valid, and source report identity where available;
- source-native variable token, raw encoded value, source unit/code, and original quality/control flags;
- fetch/availability time when available from the dataset manifest; do not fabricate a per-row availability timestamp;
- source row ordinal or stable source-record key;
- digest of the source file/fixture and parser version.

Raw source text must be retained exactly enough to diagnose normalization. Do not normalize away leading signs, sentinel codes, trace markers, or flag characters before recording them.

### 3.2 Normalized measurement

A normalized measurement is variable-specific and includes:

- station/source-record identity;
- variable identifier and canonical unit (temperature: °C; precipitation: mm);
- numeric value only when the source semantics support a numeric value;
- observation instant or explicit half-open interval [start, end) in UTC;
- native source interval and original source code;
- source quality flags, QC status, and QC reason codes;
- station coordinates/elevation and their metadata version;
- QC rule version.

Missing, trace, estimated, suspect, invalid, and numeric zero are distinct states. Do not represent a trace amount as 0.0 unless a separately defined metric explicitly requires a trace convention; the primary verification sample must preserve it as trace and exclude it from numeric-error metrics until a trace policy is separately approved.

### 3.3 QC decision

Every measurement receives exactly one top-level status:

- **ACCEPTED:** eligible for matching, subject to variable-specific matching rules;
- **FLAGGED:** parseable, but has a concern that should remain visible; excluded from the primary baseline sample unless a rule explicitly says the flag is informational;
- **REJECTED:** unusable for matching because its value/identity/time/semantics are invalid or a source quality code marks it unusable.

Each decision includes a stable reason code, rule version, and optional structured evidence (for example, raw flag, parsed value, previous value, or station metadata version). Multiple reasons may be attached in deterministic sorted order. A single measurement must not be both accepted and rejected.

### 3.4 Match decision

For each forecast point/variable/valid-time candidate group, emit one outcome:

- **MATCHED:** exactly one observation measurement selected;
- **UNMATCHED:** no eligible observation exists;
- **AMBIGUOUS:** multiple candidates remain and the configured deterministic resolution cannot select one without discarding meaningful information.

Include forecast snapshot key/version, station and grid identities, variable, lead time, forecast valid instant or interval, observation record identity, temporal offset, station-grid distance, elevation difference, matching rule version, and reason code. Preserve both station and grid coordinates; never collapse them into a single location.

## 4. Source parsing and normalization

### 4.1 General parsing rules

- Parse timestamps strictly as UTC using the source format. Reject impossible calendar values and malformed offsets; do not guess a timezone.
- Parse numeric fields with locale-independent decimal rules. Reject NaN and infinities.
- Validate units and field structure before conversion. A conversion must be explicit, deterministic, and tested.
- Distinguish absent field, source missing sentinel, invalid encoding, and valid numeric zero.
- Preserve unknown source flags. Unknown flags must not be silently treated as good quality.
- Use stable source row identity: dataset/file digest + station ID + source timestamp + row ordinal (or a documented source-native identifier if unique). Do not use mutable list position after sorting.
- Sort emitted records and reason codes by stable keys so reruns produce byte-for-byte equivalent serialized output.

### 4.2 Temperature

Treat ISD temperature as an instantaneous observation at its report timestamp. Decode the temperature value and its associated source quality/control flags according to the official ISD format documentation. Preserve the encoded field and all decoded flag components.

A temperature measurement with a source missing sentinel, malformed encoding, unusable source quality flag, or invalid timestamp is rejected. A valid numeric temperature is not rejected merely because it is rare or extreme. Physical-range checks are guardrails for obvious encoding/data corruption only; the range and rationale must be explicit in code and tests. A value outside a conservative plausibility envelope is FLAGGED first, not automatically rejected, unless the source encoding itself is invalid. Do not use neighbouring forecast values to decide whether an observation is valid.

Do not apply a universal step-change filter in Task 18. Abrupt real weather changes must remain observable. Persistence and discontinuity diagnostics may emit a non-excluding flag only when they are deterministic and have dedicated synthetic tests.

### 4.3 Precipitation (AA1–AA4)

ISD precipitation is interval data. Decode each AA field into its native duration, depth, condition code, and quality code using the official NOAA format document. Preserve each AA field independently; do not assume AA1 is always the only usable field and do not combine overlapping fields.

Apply these semantics:

- Missing duration/depth or malformed field: reject that precipitation candidate with a specific reason.
- Condition code for impossible/inaccurate measurement: reject.
- Trace condition: preserve as TRACE, not numeric zero.
- Condition 9 (condition field not reported) with a depth other than 9999 and a passing quality code: keep the amount, state FLAGGED, reason `PRECIPITATION_CONDITION_UNREPORTED` (`isd-qc-v2`). In the July 2025 Mexican files all 9 such reports are depth 0000 with quality 1; dropping them would leave only wet hours and bias precipitation scores. Condition 9 with depth 9999 stays MISSING.
- Begin-accumulation marker: do not emit a complete numeric interval; retain a flagged/incomplete record.
- End-accumulation marker: associate only with the corresponding documented accumulation interval if its start can be established unambiguously; otherwise leave unmatched.
- Begin-deleted-period marker (5): reject the affected accumulation.
- End-deleted-period marker (6): reject the affected accumulation.
- Begin-missing-period marker (7) or end-missing-period marker (8): mark the affected accumulation incomplete and exclude it from numeric matching.
- Estimated-value marker (E): preserve as estimated and flag; exclude from the primary numeric sample.
- Incomplete-value markers (I/J): preserve as incomplete and flag; exclude from the primary numeric sample.
- Quality code: interpret only through the NOAA code table. Codes 0/1/4/5/9 are gross-limit/all-QC passed states (with 9 meaning gross limits passed if present); codes 2/6 are suspect; 3/7 are erroneous. Codes A, I, M, P, R and U describe accepted-suspect, inserted, manual, replaced, or edited values and must retain that provenance. For this first baseline, 0/1/4/5/9 may be eligible; 2/6 are FLAGGED; 3/7 are REJECTED; A is FLAGGED; I/P/R/U are FLAGGED as modified/inserted; M is FLAGGED as manually changed. Unknown codes are FLAGGED. Preserve the original code and reason.

The parser must not infer an interval from adjacent report timestamps when the source duration code is present. It must not redistribute a multi-hour total into hourly values. A precipitation observation can match only a forecast accumulation with exactly compatible start/end bounds and compatible units. If the source interval is longer than one hour, it is not an hourly match. Do not sum adjacent forecast hours or observations to manufacture compatibility in this task.

Open-Meteo documents precipitation as the sum over the preceding hour, while temperature_2m is instantaneous. Therefore a forecast value timestamped at t represents precipitation over [t - 1h, t); the matching layer must compare that exact interval with the decoded ISD interval, not compare timestamps alone.

If a NOAA accumulation cannot be assigned an unambiguous interval, preserve it and return UNMATCHED with PRECIPITATION_INTERVAL_UNRESOLVED. Never interpret absent AA data as zero precipitation.

## 5. Quality-control rule catalogue

Reason codes are stable machine-readable identifiers. Do not encode prose as the only reason. The initial catalogue:

| Code | Status | Meaning |
|---|---|---|
| SOURCE_MISSING_VALUE | REJECTED | Source field contains its documented missing sentinel |
| SOURCE_QUALITY_UNACCEPTABLE | REJECTED | Source quality code explicitly marks the measurement unusable |
| SOURCE_QUALITY_UNKNOWN | FLAGGED | Source quality code is not recognized by this parser version |
| MALFORMED_VALUE | REJECTED | Value cannot be decoded using the documented source encoding |
| INVALID_TIMESTAMP | REJECTED | Timestamp cannot be parsed as a valid UTC instant |
| INVALID_UNIT | REJECTED | Unit is absent or unsupported for the source field |
| NON_FINITE_VALUE | REJECTED | Parsed numeric value is NaN or infinite |
| PHYSICAL_PLAUSIBILITY_WARNING | FLAGGED | Value is outside the conservative configured plausibility envelope |
| DUPLICATE_IDENTICAL | FLAGGED | Duplicate source record has identical normalized content |
| DUPLICATE_CONFLICT | REJECTED | Same source identity/time has conflicting content; neither candidate is silently preferred |
| STATION_ID_MISMATCH | REJECTED | Row station identity conflicts with the admitted station metadata |
| STATION_METADATA_CHANGED | FLAGGED | Station metadata version differs across the sample window |
| PRECIPITATION_TRACE | FLAGGED | Source reports trace precipitation; retained as non-numeric trace |
| PRECIPITATION_INTERVAL_INCOMPLETE | FLAGGED | Source indicates an accumulation interval that is not yet complete |
| PRECIPITATION_INTERVAL_INVALID | REJECTED | Duration/interval encoding is invalid |
| PRECIPITATION_CONDITION_UNUSABLE | REJECTED | Condition code marks measurement impossible/inaccurate or deleted |
| PRECIPITATION_ESTIMATED | FLAGGED | Source marks the amount as estimated |
| PRECIPITATION_INCOMPLETE | FLAGGED | Source marks the accumulation as incomplete or reports missing-period markers |
| PRECIPITATION_QUALITY_UNKNOWN | FLAGGED | Precipitation quality code is not recognized |
| PRECIPITATION_INTERVAL_UNRESOLVED | FLAGGED | A complete interval cannot be established unambiguously |

Additional rules may be introduced only with a version increment, tests, and a documented rationale. Do not create a generic INVALID reason when a more specific reason is known.

### 5.1 Duplicates and conflicts

Group duplicate candidates by source station, variable, observation instant/interval, and source report identity when available. Exact duplicate normalized content is represented once in the accepted measurement set, while every duplicate input row receives a decision linked to the canonical record. Conflicting values for the same identity/time are not resolved by first row, last row, or file order: reject all conflicting candidates from the primary sample and emit DUPLICATE_CONFLICT. A later source revision belongs to a new dataset/file digest, not a silent overwrite.

### 5.2 Station metadata

Use the station metadata captured in the admitted dataset manifest for this sample. Preserve the station metadata version with every measurement. A coordinate/elevation change is a representativeness flag and must not be silently applied retroactively. If station identity cannot be established, reject the measurement. Do not infer urban/rural classification, sensor type, exposure, or calibration history when the dataset does not provide it.

## 6. Matching rules

### 6.1 Temperature matching

- Forecast variable: temperature_2m, instantaneous °C at its forecast valid timestamp.
- Observation variable: ISD air temperature, normalized to °C at the observation report timestamp.
- Temporal matching: nearest observation within a configurable temperature_max_time_offset; use an initial sample setting of 30 minutes. The bound is inclusive. A candidate exactly at the boundary is eligible; one millisecond outside is not.
- If two candidates are equally near, do not choose based on row order. Prefer a candidate with accepted source quality only if the other candidate is ineligible; otherwise emit AMBIGUOUS with MULTIPLE_EQUIDISTANT_OBSERVATIONS.
- Spatial matching: station-to-grid point. Compute great-circle distance using a documented deterministic geodesic implementation and preserve the raw coordinates. The sample configuration uses max_station_grid_distance_m = 10000 and max_abs_elevation_difference_m = 250; these are sample admission bounds only, not universal Meridian defaults.
- Candidates outside either sample bound are UNMATCHED with STATION_GRID_DISTANCE_EXCEEDED or ELEVATION_DIFFERENCE_EXCEEDED. The boundary is inclusive.
- Do not adjust temperature for elevation or urban effects. Record distance and elevation difference as representativeness metadata.

### 6.2 Precipitation matching

- Forecast variable: precipitation, mm accumulated over the preceding hour, represented as [validTime - 1h, validTime).
- Observation variable: ISD liquid precipitation with a fully decoded, complete one-hour interval.
- Matching: exact interval equality only in version 1.0.0. No timestamp-only matching, nearest-hour matching, interpolation, accumulation splitting, or summing.
- A trace, missing, incomplete, multi-hour, or unresolved observation is not eligible for numeric matching. Emit the relevant reason and retain it in QC output.
- If more than one eligible precipitation observation covers the same interval for the same station, use duplicate/conflict handling; never pick an arbitrary one.
- Apply the same explicit sample station-grid distance/elevation bounds as the temperature sample, but keep them as separately named precipitation configuration fields so later variables can define different representativeness policy.

### 6.3 Spatial and temporal configuration

Every threshold is named, unit-bearing, included in the run manifest, and versioned. Configuration values must not be hidden constants. The initial values above apply only to this three-station sample. A future region, station network, variable, or model grid must justify its own thresholds before evaluation.

If a station is close horizontally but has materially different elevation, it is not automatically representative. Conversely, distance/elevation are reported as continuous metadata even for accepted matches so later reports can stratify results. A match means eligible verification association, not that a point observation is truth for the entire grid cell.

## 7. Determinism, versioning, and output manifest

Every run records:

- source dataset ID/version, manifest digest, file digest, source product and station;
- parser implementation version;
- observation-qc/1.0.0 and forecast-observation-matching/1.0.0;
- all named thresholds and units;
- forecast snapshot/archive version;
- counts by QC status and reason code;
- counts by match outcome and reason code;
- stable IDs for accepted observations and matched pairs.

Given identical source bytes, station metadata, forecast snapshots, configuration, code version, and rule versions, output ordering, IDs, decisions, and serialized values must be identical. No current clock, locale, random number, network request, or map iteration order may affect the result.

Rule changes that alter acceptance, exclusion, interval interpretation, or match selection require a version increment. A documentation-only clarification that does not change output semantics does not.

## 8. Required synthetic test matrix

All tests must run offline and use synthetic records. Do not add real NOAA rows to fixtures.

| Area | Case | Expected result |
|---|---|---|
| Parsing | Valid UTC timestamp and valid temperature | Accepted normalized °C |
| Parsing | Invalid calendar timestamp / malformed timestamp | Rejected: INVALID_TIMESTAMP |
| Parsing | Missing sentinel vs numeric zero | Missing rejected; zero remains numeric zero |
| Parsing | NaN/infinity / malformed numeric | Rejected with specific reason |
| Flags | Accepted source quality code | Eligible; original code retained |
| Flags | Unacceptable source quality code | Rejected |
| Flags | Unknown source quality code | Flagged and excluded from primary sample |
| Temperature | Very high but syntactically valid extreme | Flagged, not automatically rejected |
| Temperature | Plausible sharp change | Retained; no generic step-change rejection |
| Duplicates | Identical duplicate row | One canonical measurement; duplicate decision retained |
| Duplicates | Conflicting duplicate values | All conflicting candidates excluded; deterministic reason |
| Station | Station ID mismatch | Rejected |
| Station | Metadata coordinate/elevation version changes | Flagged; metadata version preserved |
| Precipitation | Valid one-hour AA interval, numeric depth | Accepted interval in mm |
| Precipitation | Zero depth with valid quality | Numeric zero accepted |
| Precipitation | Trace condition | Trace state; not numeric zero |
| Precipitation | Missing depth/duration | Rejected |
| Precipitation | Impossible/inaccurate or deleted condition | Rejected |
| Precipitation | Begin/end accumulation sequence | Correct interval only when unambiguous |
| Precipitation | Multi-hour total | Not matched to hourly forecast |
| Precipitation | Unknown quality/condition code | Flagged or rejected per source semantics; never silently accepted |
| Matching | Temperature observation exactly at 30-minute boundary | Eligible |
| Matching | Temperature observation 1 ms outside boundary | Unmatched |
| Matching | Two equally near valid observations | Ambiguous |
| Matching | Station distance exactly at bound | Eligible |
| Matching | Station distance 1 m outside bound | Unmatched |
| Matching | Elevation difference exactly at bound | Eligible |
| Matching | Elevation difference 1 m outside bound | Unmatched |
| Matching | Precipitation exact interval equality | Matched |
| Matching | Precipitation interval shifted by 1 second | Unmatched |
| Matching | Missing precipitation report | Unmatched, never zero-filled |
| Reproducibility | Run identical fixture twice | Byte-identical decisions and stable IDs |
| Versioning | Change a threshold/rule version | Manifest records the new configuration/version |

Also test every reason code at least once and assert that each accepted, flagged, rejected, matched, ambiguous, and unmatched decision contains a rule version and stable identity.

## 9. Acceptance criteria and handoff

Task 18 is complete when:

1. Source-native observation values and flags are preserved in normalized output.
2. Every parseable candidate has a machine-readable QC decision; every considered forecast/observation candidate has a match outcome/reason.
3. Temperature and precipitation are matched according to their different temporal semantics.
4. Missing precipitation is never converted to zero; trace and incomplete accumulations remain distinct.
5. Duplicate conflicts and station metadata changes are deterministic and auditable.
6. Spatial metadata and sample-only thresholds are explicit in output.
7. All relevant boundary/rejection tests in section 8 pass offline.
8. Two identical runs produce identical output.
9. The output records both rule versions and every threshold.
10. No real NOAA observation data is committed or sent to an external service.

**Known limitation:** the current sample has only three stations and seven daily forecast runs. It can validate the pipeline and matching implementation; it cannot establish general station representativeness, national coverage, or improved forecast skill. Veracruz has fewer observation reports. Precipitation matching may yield a small or empty eligible sample after strict interval and quality checks; report that honestly rather than relaxing rules to increase counts.

## 10. Sources consulted

- Meridian, docs/specs/M0_3_VERIFICATION_FOUNDATION.md, especially sections 3, 4, 7, 8 and 10.
- Meridian, datasets/m0_3_mexico_sample/manifest.json and the synthetic observation fixture.
- NOAA NCEI, Integrated Surface Database Format Documentation (temperature and precipitation quality/condition codes): https://www.ncei.noaa.gov/pub/data/noaa/isd-format-document.pdf
- NOAA NCEI, Integrated Surface Database: https://www.ncei.noaa.gov/products/land-based-station/integrated-surface-database
- Open-Meteo, Forecast API documentation (hourly variable definitions, including instantaneous temperature and preceding-hour precipitation): https://open-meteo.com/en/docs
- Open-Meteo, Single Runs API (archived individual forecast runs): https://open-meteo.com/en/docs/single-runs-api

---

Made by Chatgpt
