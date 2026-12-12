# Opus cross-check of the 2026-12-04 task audit

**Reviewer:** Opus, 2026-12-06. **Commit reviewed:** `main` at `44aa6d0`.
**Scope:** the "[Opus] Independently cross-check the Opus task audit" entry in `continue.md`: merged PRs [#60](https://github.com/INFORMATION89/Meridian-Engine/pull/60) (task 33, decision record), [#72](https://github.com/INFORMATION89/Meridian-Engine/pull/72) (S2, `0b8382d`, `59c8861`) and [#73](https://github.com/INFORMATION89/Meridian-Engine/pull/73) (S3, `5397a8c`, `208449c`), plus the audit's claims about evidence and prerequisites.

## Verdict

S2 and the task 33 decision are sound. S3 is sound for one engine per process, its stated intended use, but `clearStoredData()` does not hold its documented promise when two engines share one database file. That is finding A1, fixed in the follow-up below. No owner decision is needed.

## Findings

| # | Severity | Finding | Action |
|---|---|---|---|
| A1 | Should fix (privacy) | `clearStoredData()` says requests already in flight cannot refill the store. The guard is an in-memory generation counter per engine (`WeatherContractEngine.storageGeneration`). A second engine, or a second process such as two CLI runs, on the same SQLite file has its own counter. Its pending write lands after the other engine's clear and restores a forecast the user asked to delete. The 2026-12-04 audit reproduced this on macOS arm64. | Move the clear generation into the database, as specified under "A1 fix design". Sonnet implements it. |
| A2 | Minor (documentation) | Retention is swept lazily. A record past its seven-day limit stays in the file until the next store operation by any engine. The audit reproduced this: the row was still present after seven days plus 1 ms, and the next fetch returned nothing and removed it. Reads never return expired data, so nothing expired is shown. | Document it in S1 §6 and the storage spec: Meridian runs no background job, and expired records are deleted at the next use of the store. No code change. |
| A3 | Minor (process) | The S2 and S3 commits carry no model trailer, although `continue.md` asks for one. Each PR's `## Model` section names Codex and the owner's exception, so provenance is recoverable. | None for merged work. Codex sessions should add a trailer. |
| A4 | None | `SqliteForecastStore.write` sweeps twice (once in `transact`, once after the replace). Harmless. | None. |

## Checks that passed

- **Owner exceptions and routing.** #72 and #73 name the owner's explicit exceptions to the Opus routing rule for S2's public API and S3's storage atomicity. #60 is a documentation-only decision record approved by the owner. These match the audit's statement.
- **S2 public API against the S1 design (§5).** `PlaceSearchRequest`, `PlaceSearchResult.Found`/`Unavailable`, `Place` and `Attribution` match field by field. Constructors of results are internal. Validation: query trimmed to 2..100 characters, BCP 47 tag, 1..10 results, positive timeout.
- **S2 behaviour.** Search shares the Open-Meteo client and budget, carries the GeoNames credit on both outcomes, stores nothing, and logs nothing. It goes through `withEngine`, so close and caller cancellation behave like `fetch` (M0.2 lifecycle). An engine with no searcher returns `Unavailable(SOURCE_UNAVAILABLE)` with the credit.
- **S3 atomicity.** Each operation opens its own connection and runs in one IMMEDIATE transaction (desktop `transaction_mode=IMMEDIATE`, `busy_timeout=5000`). Cancellation is checked before commit, and the test `cancellationBeforeCommitLeavesThePreviousRecordVisible` covers a failure at the last moment before commit. A corrupt record is discarded only if its bytes still match what was read.
- **S3 migrations.** Versions 0 and 1 are handled. A newer database is rejected and left untouched (`migratesVersionZeroAndLeavesANewerDatabaseInPlace`).
- **S3 retention.** The seven-day cap and the stale limit are applied at write time, and sweeping happens on every transaction (`openingSweepsPastRetentionAndTheSevenDayCapApplies`). `secure_delete` is on.
- **S3 Android.** `AndroidSqliteDriver(..., useNoBackupDirectory = true)`, and the instrumented test checks that the file is in `noBackupFilesDir`.
- **Task 33 record (#60).** The terms, limits and model-independence trade-off are stated, and the owner's approval is recorded.
- **Task 34b.** The linked main-branch run (47040689304, attempt 2) passed at `07c2876`. [PR #66](https://github.com/INFORMATION89/Meridian-Engine/pull/66) is now redundant: `continue.md` on `main` already records it.

## What the tests prove and what they don't

- Proven by existing tests: single-engine atomicity, cancellation before commit, migration from version 0, retention cap, corrupt-record handling, Android no-backup location (emulator), desktop folder choice.
- Proven only by the audit's manual reproduction: the cross-engine clear race (A1) and lazy retention (A2). A1's fix adds an automated test for it.
- Not covered: Android with two processes on one database. One engine per app process is the intended use (S1 §2).

## A1 fix design

The clear generation moves into the store, so every engine sharing it sees the same value.

1. **Schema version 2.** Migration `1.sqm` adds `store_state(id INTEGER PRIMARY KEY CHECK (id = 1), clear_generation INTEGER NOT NULL)`. No seed row: a missing row means generation 0. This keeps fresh Android databases (created from the `.sq` files) and migrated ones identical.
2. **Queries.** `clearGeneration`: `SELECT coalesce(max(clear_generation), 0) FROM store_state`. Bump: `INSERT OR REPLACE INTO store_state(id, clear_generation) SELECT 1, coalesce(max(clear_generation), 0) + 1 FROM store_state`.
3. **Backend (internal, `@InternalMeridianApi`, no compatibility promise).** Add `suspend fun clearGeneration(): Long`. `write` gains `expectedClearGeneration: Long` and writes nothing when the stored generation differs; the check and the write share one IMMEDIATE transaction. `clear()` deletes the records and bumps the generation in one transaction.
4. **Engine.** `WeatherStore` (internal) gains `suspend fun clearGeneration(): Long = 0` and passes the token through `write`. `fetchAllFeatures` reads the token once, when the store is present, next to the existing in-memory generation, which stays. If reading the token fails, the fetch still returns its data and reports `STORAGE_WRITE_FAILED` for each feature it would have saved. Cancellation is rethrown as today.
5. **No public type changes.** `clearStoredData()`'s KDoc says the promise covers every engine that shares the store.
6. **Tests.** Two engines on one database file: engine B is held before its write, engine A clears, B is released, and no row remains. Migration from a version 1 database keeps its records with generation 0. Existing tests keep passing unchanged.
