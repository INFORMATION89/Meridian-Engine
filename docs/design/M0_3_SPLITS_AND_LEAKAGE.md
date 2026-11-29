# M0.3 design: as-issued boundary, chronological splits and fair comparison

**Status:** design for `continue.md` task 19, 2026-11-29. Implemented by task 20.  
**Covers:** spec `docs/specs/M0_3_VERIFICATION_FOUNDATION.md` sections 5.1, 5.2 and 5.3.  
**Builds on:** task 17 (`ForecastSnapshot.kt`, `ForecastSnapshotArchive.kt`) and task 18 (`ObservationQc.kt`, `ForecastObservationMatcher.kt`).  
All types below are `internal` to `io.meridian.verification`. No public type changes. All times are UTC epoch milliseconds, and every period is half-open, `[start, end)`.

## 1. The as-issued boundary (spec 5.1)

### 1.1 Information time

Each item that could feed a forecast or a correction method has one **information time**: the earliest moment the item could have been known.

| Item | Information time | Role |
|---|---|---|
| Issued forecast snapshot, version 1 | `key.issuedAtEpochMillis` | input |
| Observation, instant (`ValidTime.At`) | its valid time | input or verification |
| Observation, accumulation (`ValidTime.Interval`) | the **end** of its window | input or verification |
| Snapshot version 2 or later (a revision) | unknown | **never an input** |
| Retrospective product (reanalysis, Open-Meteo Historical Forecast API, any stitched series) | none | **never an input** |

- `retrievedAtEpochMillis` is **not** the information time. The sample's runs were fetched in 2026 but are as-issued, because the Single Runs API returns the run exactly as issued (dataset admission note). The retrieval time is kept for the audit trail only.
- No reporting latency is modelled: an observation counts as known at its own time. This is optimistic and the baseline report must say so.

### 1.2 The rule

An item may be an input to the evaluation of a forecast issued at `T` only if:

1. its role allows inputs (not a revision, not retrospective), and
2. its information time is **strictly before** `T`.

Strict `<` is deliberate. An accumulation window `[T-1h, T)` ends exactly at `T` and is rejected. It is the conservative choice and costs at most one value.

Observations used to **score** a forecast are not inputs and are not limited by this rule. They are kept in a separate list, so that one value can never be both an input and the truth it is scored against for the same case.

### 1.3 Shape for task 20

- `InformationItem(id, kind, informationTimeEpochMillis?)` with `kind` ∈ `ISSUED_FORECAST`, `FORECAST_REVISION`, `OBSERVATION`, `RETROSPECTIVE`. Build them from snapshots and `ObservationRecord`s with two small adapters, so callers cannot set the time by hand.
- `AsOfBoundary.inputsFor(issuedAtEpochMillis, items): InputSet`. `InputSet` holds the `accepted` items and a `rejected` list. Each rejected entry has one reason: `AFTER_ISSUE_TIME`, `AT_ISSUE_TIME`, `REVISION_NOT_AS_ISSUED` or `RETROSPECTIVE_PRODUCT`.
- `AsOfBoundary.check(issuedAtEpochMillis, usedItems)` throws `LeakageDetected` (with the item ids and reasons) if any item used to build a case breaks the rule. Every method in the harness, including the reference forecasts in section 3, builds its inputs through `inputsFor` and is then passed through `check`. A leak is a hard error, never a warning.

## 2. Chronological splits (spec 5.2)

### 2.1 Rules

- A **case** is one `MatchDecision`. It belongs to the period that contains its forecast's **issue time**, never its valid time.
- Periods never overlap. Between two consecutive periods there is an **embargo**: no issue time may fall inside it. The embargo must be at least

  `max lead + longest accumulation window + largest matching tolerance`

  so that no observation that scores (or trains on) a case in an earlier period has an information time at or after the first issue time of the next period. For the sample this is 72 h + 6 h (ISD 6-hour totals) + 30 min = 78.5 h. Task 20 computes it from the manifest and rejects a manifest whose gap is shorter.
- A period can be `DEVELOPMENT` (baseline construction, inspection, and any tuning or method selection) or `HELD_OUT` (final evaluation only). Any later inner split of `DEVELOPMENT` into training and validation follows the same embargo rule.
- Stations, products and model versions: each period lists them. A case whose station or product is not listed in its period is excluded with a reason, not added silently.

### 2.2 Split manifest

A JSON file, versioned and hashed like the dataset manifest. For M0.3 (`datasets/m0_3_mexico_sample/splits.json`):

| Period | Issue times `[start, end)` | Contents |
|---|---|---|
| `DEVELOPMENT` | 2025-07-14T00Z to 2025-07-21T00Z | the 7 committed runs (14–20 July), stations 766793, 766133 and 766913, air temperature and hourly precipitation, leads 0–72 h |
| embargo | 2025-07-21T00Z to 2025-07-27T00Z | no runs used (the last development run, 20 July 00Z, needs 78.5 h, so the next issue time must be at least 2025-07-23T06:30Z; the gap is rounded up to a whole week) |
| `HELD_OUT` | 2025-07-27T00Z to 2025-08-03T00Z | the 00Z runs of 27 July to 2 August, same stations, variables and leads. **Not downloaded.** |

Why the held-out period is data nobody has fetched: the QC rules and matching tolerances were chosen after looking at the development data, and the sample is too small (7 runs) to split into three useful parts. Data that has never been fetched or looked at is the only held-out set that is honest here. It is still inside the rainy season and inside the ISD and IFS coverage. ISD end dates for Mexican stations are "August 2025", so the fetch may find gaps; it is reported, never back-filled from another period.

### 2.3 Sealing the held-out period

- `splits.json` is frozen once task 20 merges: its SHA-256 is written in `continue.md` and in the baseline report.
- The harness loads `HELD_OUT` cases only in an explicit `FINAL_EVALUATION` mode, which needs the frozen manifest hash. In any other mode a held-out case is refused with `HELD_OUT_SEALED`.
- Each final evaluation is recorded in an access log in the report: date, method version, manifest hash. A second final evaluation after a method change must be disclosed, and a new independent claim needs a new held-out period (spec 5.2).
- Task 21 (the baseline) runs on `DEVELOPMENT` only. The first planned use of `HELD_OUT` is the blend comparison (task 38). Downloading it before then needs an Opus decision recorded in `continue.md`.

## 3. Fair comparison (spec 5.3)

### 3.1 Common cases

- A case key is `(stationId, quantity, issuedAt, windowStart, windowEnd)`.
- A metric for any method is computed only on the **intersection** of keys that every compared method has as `MATCHED`, under the same QC version, matching rules, missing-data policy and lead-time slices.
- The report lists, per method, how many cases it had and how many the intersection removed, with reasons. Scores on different case sets are never put side by side without that table.

### 3.2 References for the baseline

- **Air temperature: diurnal persistence.** For a valid time `V` and issue time `T`, the reference value is the latest usable (`VALID`, or `FLAGGED` if the rules include flagged) observation at `V − k·24h` (± the 30 min matching tolerance), for the smallest whole `k ≥ 1` that puts its information time strictly before `T`. If none is found, the case has no reference value, so it leaves the intersection for every method. Its inputs go through `AsOfBoundary`.
- **Precipitation:** no reference in M0.3. A persistence of hourly rain amounts is not a meaningful skill reference at this sample size. The report gives absolute scores only and states this limit.
- The unmodified input forecast is the only candidate in M0.3, because no correction or blend exists yet. Later candidates are compared with it, with the best single source (blends), and with the previous Meridian baseline.

## 4. Test list for task 20

Deterministic and offline, in `commonTest` unless noted. One test per line.

**As-issued boundary**
1. An observation one millisecond before `T` is accepted.
2. An observation exactly at `T` is rejected with `AT_ISSUE_TIME`.
3. An observation after `T` is rejected with `AFTER_ISSUE_TIME`.
4. An accumulation window ending exactly at `T` is rejected; one ending one hour earlier is accepted.
5. A snapshot issued before `T` is accepted; the same run's version 2 is rejected with `REVISION_NOT_AS_ISSUED`.
6. A retrospective item is rejected with `RETROSPECTIVE_PRODUCT`, whatever its time.
7. `retrievedAtEpochMillis` after `T` does not reject an as-issued snapshot issued before `T`.
8. **Deliberate leak:** a fake method that reads the verifying observation as an input makes `check` throw `LeakageDetected`, naming the item.
9. The result does not depend on input order (shuffle the items with a fixed seed).

**Splits**
10. A case is assigned by issue time: a development run whose valid times run into the embargo stays in `DEVELOPMENT`.
11. A manifest whose embargo is shorter than lead + window + tolerance is rejected (the boundary exactly at the minimum is accepted).
12. Overlapping periods are rejected.
13. An issue time inside the embargo is excluded with a reason, not dropped silently.
14. Outside `FINAL_EVALUATION` mode, a held-out case is refused with `HELD_OUT_SEALED`.
15. `FINAL_EVALUATION` with the wrong manifest hash is refused.
16. A case with a station not listed for its period is excluded with a reason.
17. `desktopTest`: the committed `splits.json` parses, its hash matches the value recorded in `continue.md`, and every committed run falls in `DEVELOPMENT`.

**Fair comparison**
18. The intersection drops a case that only one method matched, and the removal table counts it.
19. Diurnal persistence for a lead of 30 h uses `V − 48h`, not `V − 24h`, when `V − 24h` is after `T`.
20. Diurnal persistence never accepts an observation at or after `T` (checked through `AsOfBoundary`).
21. A rerun of assignment plus intersection gives identical output, including the rule versions.

## 5. Not decided here

- Metrics, uncertainty and stratification for the report: task 21, following spec sections 6 and 7.
- Whether the second source (task 33) has historical as-issued data for the held-out weeks. If it doesn't, task 38 needs a new held-out period collected live. Task 33 must check this.
