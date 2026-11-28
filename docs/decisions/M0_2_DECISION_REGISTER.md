# M0.2 decision register

**Status:** settled, 2026-11-28 (`continue.md` task 10).  
**Covers:** the six decisions in `docs/specs/M0_2_PUBLIC_API_STORAGE.md` section 9.  
**How it was decided:** the owner does not code. The owner made the product decisions (marked **Owner**), each asked in plain language with pros and cons. Claude made the technical decisions (marked **Technical**) and records the reasons here.  
**Built in:** PR #20 (code, tests and changelog `docs/specs/M0_2_PUBLIC_API_CHANGELOG.md`), following the approved designs `docs/design/M0_2_SAMPLE_PROVENANCE.md` (O1) and `docs/design/M0_2_LIFECYCLE_CANCELLATION.md` (O2).

## 1. Request/result API: batch-first — Technical

- **Decision:** one suspend call, `fetch(request): WeatherResult`. A request names a place and a set of features, and the result has one outcome per feature. A feature's data is a list of series, and each series is a list of samples, each with its own valid time and shared provenance (O1). No streaming or `Flow` API in v1.
- **Why:** a weather app asks for "current conditions plus hourly forecast for this place" in one go. One call keeps lifecycle, cancellation and Swift/Java bridging simple, and it is the only async method the Swift and Java facades need.
- **Alternatives:** a streaming API (rejected for v1: ordering, back-pressure and cross-language cancellation add risk with no current consumer need); one call per feature (rejected: more round trips and inconsistent results across features).
- **Consequence:** adding streaming later is an additive change, if a real consumer needs it.

## 2. Storage boundary — Owner (default) and Technical (shape)

- **Owner decision:** nothing is saved on the device unless the app turns it on. The default is `StorageOption.none()`.
- **Technical decision:** the storage interface is internal (ADR-0004 on PR #20). Apps choose an option (`none()`, `inMemory()`, and later a persistent option from the optional SQLDelight module); they cannot implement their own storage, and no SQLDelight or SQLite type is public.
- **Owner decision:** weather sources come only from Meridian in v1, so `WeatherSource` is internal too.
- **Consequence:** the persistent SQLDelight store, including its location on each platform, is designed when it is first needed (M1 or later). It must follow the atomicity rules in O2 section 4.

## 3. Cache and history categories and retention defaults — Owner (history length) and Technical (the rest)

Each kind of data has its own default. There is no single global value. The defaults apply only when the app has turned saving on, and the app can change each one.

| Category | Default | Decided by | Reason |
|---|---|---|---|
| Response cache (short-term offline copy) | Kept until the record's expiry plus the request's allowed stale age; removed after **7 days** at the most | Technical | Expired data is never returned (O2 6a), so keeping it longer only costs space. 7 days covers a long offline gap. |
| Issued-forecast archive | **30 days** | Owner | Needed to compare what each source forecast against what happened. |
| Observation history | **30 days** | Owner | Same window as the forecasts it is compared with. |
| Local learning and verification records | **30 days**, rolling | Owner (matches the plan) | Enough to compare sources within a season; small and privacy-friendly. |
| Derived summaries (scores, statistics) | Kept while their inputs are within retention | Technical | They can be recomputed from their inputs, and they record their method version. |
| Long-term historical or climate datasets | **Not stored** unless the app enables a specific licensed dataset | Technical | Licence terms differ per dataset and are checked with the owner before any use. |

- **Deletion:** the app can clear each category separately, or everything at once. Clearing is immediate and complete.
- **Location precision:** stored coordinates are rounded to about 1.1 km (2 decimal places), so history never holds a precise location.
- **Consequence:** these values become the persistent store's defaults when it is built. Nothing is written to disk in M0.2.

## 4. Error and partial-result model — Technical

- **Decision:** a request with mixed results is a normal result, not an exception. Each feature is `Available`, `Partial` (data plus problems), `Unavailable` (problems, no data) or `Failed` (problems). Problems are typed codes with no free-form text from sources: `SOURCE_UNAVAILABLE`, `SOURCE_FAILURE`, `TRANSPORT_FAILURE`, `TIMEOUT`, `RATE_LIMITED`, `SOURCE_RESPONSE_INVALID`, `STORAGE_READ_FAILED`, `STORAGE_WRITE_FAILED`, `STALE_CACHE_USED`, `CACHE_EXPIRED`, `INTERNAL_ERROR`.
- Only three things are request-level errors. Invalid input is rejected when the request is built. Use after close and close during a request throw `EngineClosedException`. Cancellation stays cancellation.
- **Why:** one failing source must never hide another feature's good data. Typed codes with no source text keep coordinates, URLs and keys out of error messages (spec section 6).
- **Not built yet:** `UNSUPPORTED_FEATURE`, `NO_ELIGIBLE_SOURCE` and `INVALID_REQUEST` codes. Nothing can produce them until real sources exist; M1 adds them.

## 5. Cancellation and Swift shape — Technical

- **Decision:** the Kotlin `suspend` function is the source of truth. Java and Android get `fetchAsync`, which returns a `CompletableFuture`; cancelling it cancels the work. Swift gets a Meridian-owned `async throws` facade built on a cancellable handle (O2 option C). Swift `Task` cancellation reaches the Kotlin source call (test L17), and a closed engine gives a catchable Swift error, not a crash.
- **Why:** option C is proven on CI with **no new dependency**. KMP-NativeCoroutines (PR #24, also proven) would have added a compiler plugin pinned to each Kotlin version.
- **Consequence:** KMP-NativeCoroutines stays an unadopted fallback. Adopting it would need the owner's OK as a new dependency.

## 6. Versioning — Technical

- **Public API:** versions stay below 1.0 (`0.x`) until the contract has survived real use, starting with the CLI and Open-Meteo. Breaking changes are allowed in a `0.x` minor release, but each one is listed in the changelog (`docs/specs/M0_2_PUBLIC_API_CHANGELOG.md` and its successors). The whole contract stays behind the `@ExperimentalWeatherContractSpike` opt-in until 1.0.
- **Compatibility tools:** results are plain classes with internal constructors, and open sets (`Quantity`, `VerticalReference`) are id-based, so most additions are not breaking (O1 section 8).
- **Stored data:** the persistent record schema has its own version number, separate from the API version. Every schema change needs an explicit migration. If Meridian finds a schema newer than it understands, it reports a storage problem and leaves the data alone; it never deletes or reinterprets history it cannot read.
- **Consequence:** 1.0 needs its own decision, made with the owner once the first release has been used.
