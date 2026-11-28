# M0.2 proposal: public API and internal storage architecture

**Status:** Proposed for owner review; storage visibility for v1 is owner-approved by ADR-0004. The public weather API and detailed persistence contract are not yet approved. The O1 and O2 designs ([sample-level provenance](../design/M0_2_SAMPLE_PROVENANCE.md), [lifecycle and cancellation](../design/M0_2_LIFECYCLE_CANCELLATION.md)) are approved technical decisions and are implemented as a contract spike in PR #20; where this proposal says "recommend", the spike now shows the behaviour.  
**Milestone:** M0.2 — Public API and storage contract.  
**Authority:** PLAN.md, RULES.md, ADR-0002, and ADR-0003.

## 1. Recommendation

Adopt a **batch-first, suspend-based request/response API** with structured per-feature outcomes. Keep Ktor and SQLDelight behind implementation boundaries. Make persistence optional and support a no-persistence engine instance. Keep the public contract meteorological: facts, forecasts, observations, official alerts, derived indicators, evidence, provenance, freshness, quality, and uncertainty. Consuming applications own lifestyle recommendations, user profiles, notification policies, and presentation.

This is a design recommendation, not permission to implement production providers, a production forecast pipeline, or a final database schema.

## 2. Public API

### Lifecycle

Recommend one engine instance per consuming-application scope:
- Construct with immutable configuration and explicitly supplied capabilities.
- Reuse its HTTP client, orchestration, and optional storage handles across requests.
- Expose one clear close operation owned by the host: the engine is `AutoCloseable`, `close()` is idempotent and never waits for I/O, in-flight requests are cancelled (their callers get `EngineClosedException`), and use after close fails before any I/O.
- Do not schedule refreshes, run a permanent background service, or retain location history.
- Allow construction without persistent storage, credentials, remote services, or AI.

Keep Ktor HttpClient, SQLDelight-generated types, database drivers, Android Context, and platform-specific objects out of the public API. Platform factories and implementation modules choose actual drivers.

### Request/response

Recommend one primary asynchronous operation:

`suspend fun fetch(request: WeatherRequest): WeatherResult`

The immutable request should contain only:
- Coordinate-based location supplied by the host; optional altitude only when a feature needs it.
- Explicit requested feature groups.
- Bounded forecast horizon and temporal detail where supported.
- Explicit cache/freshness policy and resource limits only where host control is genuinely needed.

Do not include saved-place IDs, user profiles, clothing preferences, UI state, notification settings, or consumer-specific advice.

The result should include request identity, resolved location context, an outcome for every requested feature, typed meteorological data, units, issue/observation/fetch/valid times, freshness, quality, uncertainty, source provenance, and structured source diagnostics.

### Partial results and failures

One provider or feature failing must not erase successful unrelated features. Represent outcomes per requested feature as available, partial, unavailable, or failed, with machine-readable reasons.

Distinguish invalid request, unsupported feature, no eligible source, provider/transport/parse/rate-limit failure, storage failure, cancellation, and stale cached data. Cancellation must propagate and must not be converted into an ordinary provider failure. Storage failure must not silently claim data was persisted. Never use nulls or numeric sentinels for missing values; zero is valid.

## 3. Meteorological semantics

Preserve SI-normalized quantities, explicit units, UTC instants, and distinct issue, observation/measurement, fetch, valid, and lead times. Keep observed, forecast, blended, corrected, estimated, detected, predicted, and official-alert information distinguishable. Preserve native source resolution; resampling must be explicit.

Keep actual air temperature separate from apparent/feels-like temperature, including method/source where available. Every meaningful result should retain source, freshness, quality, transformations, uncertainty, and contributor information. Do not claim calibrated probability without historical reliability verification.

Meridian may expose neutral meteorological indicators (for example, a likely precipitation window or elevated heat-stress conditions). It must not produce clothing, umbrella, sunscreen, activity, packing, personal-routine, or other lifestyle advice; those remain consumer-owned under ADR-0002.

### Time series and sample-level provenance

The earlier spike grouped several values under one valid time and one provenance record, which is not enough for an hourly or daily forecast series or Meridian's Level 2 objective. The spike now uses the shape below (O1 design, task 8).

The recommended logical model is:

- A **feature outcome** groups the result for a requested capability (for example, current conditions, hourly forecast, daily forecast, or official alerts).
- A **series** identifies a variable and its spatial/temporal interpretation and contains explicitly time-indexed samples. It may be irregular; the timestamp is never inferred from the sample's array index.
- A **sample** carries its own valid instant or interval, normalized value and unit, data nature, quality state, freshness, and uncertainty representation.
- A **provenance trace** resolves for each sample/value. It records the source/operator and product/model version, relevant issue/run and fetch times, and any transformations. A blended/corrected value also retains its contributing source/model inputs and the algorithm/configuration version; contribution weights are recorded when the method uses them.
- **Observation metadata** preserves measurement time and station/platform identity independently of issue and fetch time. **Forecast metadata** preserves the exact issued run independently of each sample's valid instant.
- **Interval data** preserves the exact accumulation/validity interval. Instantaneous temperature, interval precipitation, wind gust maxima, and daily extrema must not be collapsed into an indistinguishable timestamp/value pair.
- **Quality and uncertainty** attach at the narrowest level at which they can differ. Model spread, ensemble distribution, provider probability, calibrated probability, and qualitative confidence remain distinct concepts.

Names above describe semantic responsibilities, not final public type names. Keep any shared series/run metadata compact, but make every sample's time and provenance unambiguous. Do not copy one provider/source label to a blended series when the samples have different contributors.

**As built:** feature, then series (one quantity and statistic), then sample (own valid time: instant, interval or calendar day with resolved UTC bounds; present or missing value with a reason; quality state; shared provenance with native, transformed or combined derivation). Deterministic tests cover a multi-sample forecast, an accumulation interval, a 25-hour daylight-saving day, an observation, a blend-shaped sample with per-sample contributors, missing values, and cache round-trips of all of them; one sample is read through the public API from Kotlin, Java and Swift. Uncertainty is deferred. Result types are plain classes with internal constructors and no public `data class`.

## 4. Swift and coroutine interoperability

M0.1 proved that a native Swift consumer can import and call the generated Apple framework, but it did **not** prove Swift `Task` cancellation through Kotlin's generated completion-handler bridge. PR #21's direct bridge cancellation test failed. PR #24 then tested KMP-NativeCoroutines 1.0.7 with the exact Kotlin 2.4.21 toolchain and the async-only Swift Package product. The final [CI #251, attempt 3](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/45916840825) passed all five jobs. Native Swift XCTest passed 12/12, including `testNativeCoroutinesPropagatesSwiftTaskCancellation`; the cancelled Swift `Task` reached Kotlin's suspending cancellation probe and completed with `CancellationError` in 0.076 seconds.

**Recommendation (as built):** keep the Kotlin `suspend` API canonical and use a small Meridian-owned facade, with no new dependency. `MeridianSwift.fetch` (in `iosMain`) starts the canonical `fetch` in a Kotlin scope and returns a handle; exactly one of three callbacks (result, error, cancelled) is called. The Swift function `fetchWeather(engine:request:)` wraps it with `withTaskCancellationHandler`, storing the handle thread-safely and cancelling it at once if the task was cancelled before the handle existed. Test L17 shows a cancelled Swift `Task` reaching the Kotlin source call (CI [run 46182928247](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46182928247)). Every suspend function Swift calls that can throw a typed exception declares `@Throws`, so a failure reaches Swift as an error and does not terminate the process (the cause of an earlier Apple CI crash). KMP-NativeCoroutines 1.0.7 (above) remains a fallback and is not adopted; adopting it would be a new dependency and an owner decision.

The KMP-NativeCoroutines proof establishes Swift `Task` cancellation into a Kotlin suspend coroutine for that exact combination; the Meridian-owned facade establishes it for this project without the library. It does not by itself prove every Kotlin/Swift cancellation direction, every Xcode/Kotlin version, physical-device behaviour, or cancellation through every future provider/storage adapter. Keep those as explicit compatibility tests for the final facade.

Keep Flow/streaming out of the first public API unless a concrete consumer requirement proves a batch result insufficient; streaming adds lifecycle, ordering, backpressure, cancellation, and cross-language complexity. The current Apple framework uses Kotlin's Objective-C export path. Kotlin Swift Export remains a separate path and must not be adopted until its stability and target compatibility are acceptable.

## 5. Internal storage architecture — v1 owner decision

**Decision:** The Storage SPI remains internal to Meridian for v1. Consumers use Meridian's public weather API and cannot implement or inject their own storage adapter. See [ADR-0004](../decisions/ADR-0004-internal-storage-spi-v1.md).

This does not make persistence mandatory. The public API remains independent of storage and supports a no-persistence engine. Meridian owns all storage adapters and their lifecycle.

- **No storage configured:** requests still execute; no persistent cache/history is implied.
- **Internal in-memory store:** deterministic tests and explicitly ephemeral use only.
- **Optional official SQLDelight/SQLite module:** the initial persistent implementation, depending on Meridian's internal storage contract. It is not required by the core and is not yet a production schema.
- **No host-supplied store in v1:** no public adapter interface, driver injection, file-path injection, or database-specific extension contract.

Recommended dependency direction:

```text
consumer application
       |
public Meridian weather API
       |
   engine core  <------ provider adapters
       |
internal storage ports
       ^
optional official SQLDelight module
       |
  SQLite drivers
```

The M0.1 probe groups proof dependencies in one Gradle module. That validates target compatibility, not the final module boundary. M0.2 should define internal contracts first and split implementation modules only where this improves dependency direction and packaging.

### Separate data categories

1. **Response cache:** short-lived data with source/configuration identity, fetch time, expiry, freshness, schema version, and integrity metadata.
2. **Issued forecast archive:** immutable forecast snapshots keyed by provider/model, issue time, per-sample valid time/interval, location/grid, variable, and source version.
3. **Observation history:** measurement/fetch times, station/source identity, variable/unit, quality flags, and only the spatial precision needed for matching.
4. **Verification/learning records:** forecast-observation pairs and regional statistics with bounded configurable retention; the current plan's initial recent window is 30 days.
5. **Long-term historical/climatological datasets:** separately licensed and versioned, not subject to the short learning-window limit.
6. **Derived summaries:** reproducible statistics with input dataset and calculation-version provenance.

Specify atomic writes, idempotency/deduplication, concurrent refresh, corruption recovery, schema migrations, retention, deletion, and export/restore. Cache expiry is separate from archive retention. A cancelled/failed write must never leave a record marked complete. The host owns saved places, preferences, credential storage, and refresh scheduling.

### Future public extension gate

A public storage SPI may be reconsidered only when an independent consumer demonstrates a concrete need that the official implementation cannot reasonably satisfy. Any proposal must include API/versioning guarantees, conformance tests, concurrency and transaction semantics, failure/cancellation behaviour, data deletion/retention requirements, and a privacy/security review. This is a future option, not a v1 commitment.

## 6. Networking boundary

Ktor is an implementation detail behind the transport boundary. Recommend one appropriately scoped client per engine instance, reused across requests, with deterministic test injection. Do not expose Ktor types in public API.

Map untrusted exceptions to typed problem codes; never copy raw `Throwable.message`, request URLs, query parameters, response snippets, or coordinate-bearing strings into public diagnostics. Such messages can contain credentials or private location data. Optional problem detail must be explicitly sanitized and allowlisted before it crosses the public boundary. Apply this rule both to thrown exceptions and to `WeatherProblem` values returned by source adapters; a typed `Failed`, `Unavailable`, or `Partial` result is not automatically safe just because the adapter constructed it. Prefer no free-form detail by default, with only reviewed static/allowlisted diagnostics crossing the public API.

M0.2 must specify client creation/disposal, connect/request/socket timeout budgets, cancellation, TLS, redirects, proxy/user-agent policy, typed transport/status/parse/rate-limit failures, request concurrency, provider minimum intervals, and redaction of credentials/sensitive location data. The host owns secure credential storage. Never embed developer keys in distributed artifacts.

## 7. Versioning and compatibility

Recommend a pre-1.0 public API until semantics have survived independent consumer use. Version public artifacts explicitly, document breaking changes, and keep persistent-record schema versions separate from public API version. Migrate stored data explicitly; never silently reinterpret historical records. Do not promise ABI stability beyond tested artifacts and declared compatibility cells. Keep the standalone consumer in CI independently of Solstice.

## 8. Required proof

An isolated experimental implementation now exists under `io.meridian.contractspike`. All prototype types are guarded by a Kotlin `@RequiresOptIn` marker, and its names/semantics are explicitly not the stable public API. The fixture distinguishes an observation's measurement time from forecast issue time; forecast lead is derived from issue to valid time. The first standalone consumers exercise this proof from desktop JVM, Android instrumentation, and Swift without a Solstice checkout or dependency.

This implementation remains a bounded contract spike: fake source only, optional in-memory store only, no production persistence, providers, algorithms, telemetry, or UI. CI results are tracked in PR #20's description and PLAN.md.

Use fake sources, a fake clock, deterministic fixtures, and in-memory storage. Demonstrate:
- construction without persistent storage;
- a multi-feature request with one success and one unavailable/failed outcome;
- explicit freshness and provenance;
- cancellation through transport/orchestration, including the Swift `Task` to Kotlin suspend bridge;
- offline cached data retaining original issue/observation/fetch/valid timestamps;
- explicit stale-age limits and refusal to return older-than-allowed cache entries;
- source refresh when a cache entry has expired;
- storage-disabled and storage-enabled paths;
- cache read/write failures that preserve usable weather data while reporting storage problems;
- cancellation during cache read/write remaining cancellation rather than becoming a storage error;
- the same contract concepts from Kotlin/Android, Swift/iOS, and desktop JVM;
- no Solstice checkout or dependency.

The current proof covers the no-storage/in-memory paths, deterministic cache and cancellation cases, source/cache identity checks, and source-problem-detail redaction with fake sources. The current code head (`b32f5abbf67cfd62d6a7ed410caa3448d303e5cf`) passed all five jobs in [CI #266](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/45958135944); full evidence is recorded in [PLAN.md](../../PLAN.md) and PR #20. Since then PR #20 added multi-sample series, sample-level provenance, accumulation intervals and the engine lifecycle (head `fd3714b`, [CI run 46184658210](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/46184658210), all five jobs). It does **not** yet prove a SQLDelight production schema, host-supplied storage SPI, transaction/atomicity guarantees under a real persistent store, record migrations, archive export/restore, or final public API versioning. Those remain design and acceptance work within M0.2. No live weather provider is required or permitted for this contract proof.

## 9. Owner decisions still required

The technology baseline is already approved by ADR-0003. Remaining decisions:
1. Minimal public request/result shape and batch-first approach.
2. Public error and per-feature partial-result semantics.
3. Internal storage visibility for v1 (decided: no host-supplied SPI; see ADR-0004).
4. Cache/history boundaries and retention defaults.
5. Swift facade/cancellation contract after the prototype.
6. Pre-1.0 API stability and persistent-schema versioning policy.

Present these with a working standalone sample and evidence, not as abstract technology questions.

### Suggested initial defaults (for owner review)

The following defaults make the proposal testable and give the owner a concrete decision surface. They are recommendations only; they do not authorize implementation of a stable public API or production storage schema.

| Area | Recommended initial default | Why / trade-off |
|---|---|---|
| Engine lifecycle | One immutable engine instance per host-application scope; construction performs no network I/O; the host closes it explicitly. | Reuses clients and resources without introducing a Meridian-owned scheduler or daemon. |
| Concurrency | An engine instance may serve concurrent requests; shared configuration is immutable and request state is isolated. Bound internal work and expose no executor or coroutine-scope types publicly. | Avoids forcing consumer threading choices into the API while keeping resource use controllable. |
| Request validation | Validate coordinates, feature selection, horizon, and limits before starting I/O. Invalid top-level input is a typed request error; unsupported or unavailable individual features remain feature outcomes. | Separates caller mistakes from independent source/feature failures. |
| Partial results | Return one explicit outcome for every requested feature: available, partial, unavailable, or failed. Include structured reasons and provenance where known. Never encode missing values as zero or an ambiguous null. | A source failure for one feature must not erase valid results for another. |
| Cancellation | Propagate coroutine cancellation unchanged. Cancellation is not a weather-provider failure and must not produce a successful/persisted result for work that did not finish. | Keeps Kotlin and Swift task cancellation predictable. |
| Freshness | Prefer fresh cache/network results. Use stale-but-usable data only when the request explicitly allows it and supplies a maximum age. Never relabel stale data as current; preserve original issue, observation, and fetch times. | Makes offline fallback useful without hiding age or uncertainty. |
| Persistence | No persistent store is required or silently created. Support a no-persistence engine and deterministic in-memory test store. SQLDelight/SQLite is an explicit optional module. | Makes privacy, storage footprint, and migration ownership visible to the host. |
| Host-supplied storage | Not supported in v1. Keep the SPI internal; reconsider only through a separate owner-approved ADR backed by a concrete consumer requirement. | Avoids a premature compatibility promise and keeps transaction, concurrency, retention, and migration guarantees under Meridian's control. |
| Retention | Do not apply one global retention period. Cache expiry follows provider cadence/HTTP metadata and terms; the agreed initial local learning/verification window is a configurable, bounded 30 days; forecast archives and licensed climatological datasets have separate explicit policies. | Prevents the learning window from deleting scientific archives or long-term datasets. |
| Swift integration | Keep the Kotlin suspend API canonical; expose a narrow Swift async facade owned by Meridian (`MeridianSwift.fetch` plus `fetchWeather`). KMP-NativeCoroutines stays a fallback. | The direct bridge failed Task cancellation; the Meridian-owned facade passes it with no new dependency. |
| Versioning | Use pre-1.0 semantic versions while public semantics are still being validated. Version persisted-record schemas independently from library/API versions and require explicit migrations. | Allows controlled contract evolution without silently reinterpreting stored historical data. |

#### Proposed outcome and failure boundary

For the first contract proof, treat invalid top-level request/configuration and use-after-close as request-level typed errors; treat source, transport, parse, rate-limit, and optional-storage failures as feature/source diagnostics wherever unrelated requested features can still complete. Cancellation remains cancellation. A request with mixed feature outcomes is a valid result, not a top-level exception.

The proof should also establish that closing an engine releases its owned clients, that repeated close is harmless, and that concurrent requests cannot share mutable result state. Exact public type names and whether the request-level error surface is represented by a sealed result or typed exception remain subject to owner approval.

#### Decision emphasis

The highest-impact storage visibility decision is now settled: keep the abstraction internal for v1, preserve no-persistence operation, and provide an optional official SQLDelight path when its implementation is approved. A public SPI is not promised and requires a separate owner decision if a concrete independent consumer later needs it.

## 10. Out of scope

No live provider adapters, production forecast algorithms, source blending, adaptive weights, official-alert ingestion, radar/nowcasting, local learning, telemetry, hosted services, accounts, remote sync, MCP/LLM runtime, UI, or Solstice changes.

## Sources consulted

- Kotlin 2.4.0 release notes, including Swift Export status: https://kotlinlang.org/docs/whatsnew24.html
- Kotlin/Native Swift and Objective-C interoperability, including suspend-function mapping and Swift wrapper annotations: https://kotlinlang.org/docs/native-objc-interop.html
- Kotlin Multiplatform FAQ on calling coroutines from Swift and the current KMP-NativeCoroutines/SKIE options: https://kotlinlang.org/docs/multiplatform/faq.html
- KMP-NativeCoroutines v1.0.7 source tag and its MIT `LICENSE.txt`: https://github.com/rickclephas/KMP-NativeCoroutines/tree/v1.0.7
- KMP-NativeCoroutines v1.0.7 async-only Swift Package tag: https://github.com/rickclephas/KMP-NativeCoroutines/tree/v1.0.7-spm-async
- Meridian's platform/consumer/cancellation evidence: PR [#24](https://github.com/INFORMATION89/Meridian-Engine/pull/24) and [CI #251 attempt 3](https://github.com/INFORMATION89/Meridian-Engine/actions/runs/45916840825).
