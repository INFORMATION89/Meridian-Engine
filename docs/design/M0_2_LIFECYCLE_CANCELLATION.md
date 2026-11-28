# M0.2 design: engine lifecycle, cancellation and contract gaps (O2)

**Status:** approved design for M0.2, 2026-11-28 (decisions in section 8). The public API is still pre-1.0 and becomes final only at M0.2 approval.  
**Date:** 2026-11-28  
**Inputs:** `docs/specs/M0_2_PUBLIC_API_STORAGE.md` sections 3–5 and 7–8 and ADR-0004 (PR #20 branch at `ffae2e6`); `PLAN.md` section 16; ADR-0003; the PR #20 prototype `WeatherContractSpike.kt` and its tests; PR #21 (CI #232) and draft PR #24 (CI #251 attempt 3) evidence; review items R1–R4 (recorded in section 6e).  
**Implemented by:** `continue.md` tasks 4 (freshness and offline), 5 (lifecycle, concurrency and errors), 6 (Java and Android cancellation) and 7 (Swift cancellation), following section 8. The sample-level result shape is in the companion O1 design (`docs/design/M0_2_SAMPLE_PROVENANCE.md`).

Each section gives a recommendation, the alternatives and the consequences.

## 1. Lifecycle

**Recommendation**

- The engine is created by a factory, `MeridianEngine.create(config)`, from an immutable `EngineConfig`. Creating it does no network or disk I/O.
- The engine implements `AutoCloseable`, with a non-suspending `close()`.
- `close()` is idempotent. A second or later call does nothing and does not throw.
- **In-flight requests are cancelled on close, not drained.** Each `fetch` runs its work as a child of an engine-owned `SupervisorJob`. `close()` cancels that job, then releases the resources the engine owns (its HTTP client and any storage driver).
- A caller whose `fetch` was interrupted by `close()` gets a typed `EngineClosedException`, **not** a `CancellationException`. The caller itself was not cancelled. Throwing `CancellationException` into a coroutine that is still active makes structured concurrency treat it as a normal cancellation, so its parent would silently stop instead of seeing an error.
- Calling `fetch` after close throws `EngineClosedException` at once, before any I/O.
- `close()` never waits for I/O. Writes that are interrupted roll back (section 4), so cancelling never corrupts storage.

**Alternatives**

| Alternative | Why not |
|---|---|
| Drain: `close()` waits for in-flight work | Needs a suspending or blocking `close()`. Blocking hurts Swift and Java callers, and a hung source makes `close()` hang |
| Drain with a timeout | Mixes both behaviours; the result depends on timing and is hard to test deterministically |
| Throw `CancellationException` to interrupted callers | Hides the close from the caller's parent, as explained above |
| No close; let the garbage collector clean up | HTTP clients and SQLite drivers hold real resources; spec section 3 and the proposal require host-owned close |

**Consequences:** `EngineClosedException` is a request-level error. It must be declared with `@Throws` on `fetch` for the ObjC export, because Kotlin's interop guide says suspend functions without `@Throws` propagate only `CancellationException`. Task 5 tests close idempotence, use after close, close during a slow fetch, and that a closed engine's owned client is released.

## 2. Concurrency

**Recommendation**

- One engine serves many concurrent `fetch` calls. Its configuration is immutable, and each request's state is local to that call. The prototype's concurrent-isolation test stays.
- **The features in one request run concurrently** (resolves R3). `fetch` uses `coroutineScope { features.map { async { fetchFeature(it) } } }`, and each feature's errors are turned into that feature's outcome inside its own `async`. One slow feature then delays only its own outcome, up to its deadline (section 5). Outcomes are returned in a deterministic order (the request's feature order), not in completion order.
- **No in-flight deduplication in M0.2.** Two identical concurrent requests may both reach the source. Deduplication ("single-flight") has to keep a shared fetch alive when the first caller cancels but a second is still waiting, and it needs reference counting and its own cancellation tests. It belongs with request efficiency and rate limits (`PLAN.md` section 9, milestone M2), where it will be specified with the real cache identity.
- An internal bound limits the concurrent source calls per engine, with a fixed default in M0.2 and no public setting. It protects providers' rate limits and gives a later M2 setting a place to live.

**Alternatives:** sequential features (today's behaviour) are simpler, but one slow feature blocks the whole batch. Deduplication now would make cancellation semantics harder to prove in M0.2 for a benefit that only appears with real providers.

**Consequences:** the order of source calls is no longer deterministic. Tests must not rely on call order. They assert outcomes and use fakes that gate on explicit signals (`CompletableDeferred`) rather than on delays.

## 3. Cancellation by caller type

The Kotlin `suspend fun fetch(request): WeatherResult` stays the canonical API. Every other surface is a thin facade over it.

| Caller | Surface | How cancellation reaches the engine |
|---|---|---|
| Kotlin (JVM, Android, iOS-side Kotlin) | `suspend fun fetch` | Structured concurrency. `CancellationException` is rethrown unchanged on every path, as the prototype already tests |
| Java on the JVM desktop | `fun fetchAsync(request): CompletableFuture<WeatherResult>` in the JVM source set, built with `future {}` from kotlinx-coroutines-core | Cancelling the future cancels the coroutine (kotlinx.coroutines `future` documentation) |
| Java on Android | Same `CompletableFuture` facade; minSdk 26 already supports it | Same |
| Swift | A Swift `async throws` function in a Meridian Swift facade | See 3.1 |

### 3.1 Swift facade

Evidence:

- **Direct bridge (PR #21, CI #232):** calling the generated completion-handler method as Swift `async` worked, but Swift `Task` cancellation did **not** reach Kotlin; the bounded test timed out. Kotlin's interop guide calls the Swift async form of the bridge experimental.
- **KMP-NativeCoroutines 1.0.7 (PR #24, CI #251 attempt 3, 5/5 jobs):** Swift `Task` cancellation reached a Kotlin suspend function in 0.076 s. Costs: a Kotlin compiler plugin that must match the exact Kotlin version, 11 new verification-metadata components, lock entries in all three consumer projects, a SwiftPM dependency (`1.0.7-spm-async`), and CycloneDX reporting no licence metadata for the plugin coordinates. The upstream MIT licence had to be checked by hand.
- **SKIE:** its published compatibility range did not cover Kotlin 2.4.21.

Options:

| Option | Cancellation | Cost | Status |
|---|---|---|---|
| A. Direct generated bridge | Not propagated | None | Fails the requirement |
| B. KMP-NativeCoroutines | Propagated | New production dependency and compiler plugin; every Kotlin upgrade waits for a matching plugin release | Proven in CI (PR #24) |
| **C. Meridian-owned cancellable handle (recommended to prove next)** | Propagated by design | About 30 lines of Kotlin in `iosMain` and about 30 lines of Swift shipped with the facade. No dependency | **Not yet proven**; task 7 must prove it with PR #24's test |
| D. SKIE | Propagated | Plugin; not compatible with the baseline | Blocked |

Option C works like this:

- Kotlin (`iosMain`): `fun fetch(request, onResult: (WeatherResult) -> Unit, onError: (MeridianError) -> Unit): Cancellable`. The function launches the canonical `suspend fetch` in the engine's scope and returns a handle whose `cancel()` cancels that coroutine's `Job`. The Kotlin side guarantees exactly one callback: a result, a typed error, or a cancellation error.
- Swift: `func fetch(_ request:) async throws -> WeatherResult` uses `withTaskCancellationHandler`, with `withCheckedThrowingContinuation` inside it. The operation starts the Kotlin call and stores the handle; `onCancel` calls `handle.cancel()`. The handle must be stored thread-safely, because Swift runs the cancellation handler concurrently with the operation. If the task is cancelled before the handle is stored, the operation must check `Task.isCancelled` after storing it and cancel at once.

**Why C over B:** the public async surface is a single method, `fetch`, because the API is batch-first with no streaming. Owning about 60 lines is cheaper than taking on a compiler plugin pinned to the Kotlin version for the life of the project. B stays the fallback if C fails its test, or if the async surface later grows past a few methods.

**Consequences:** `continue.md` task 7 implements C and runs PR #24's Swift cancellation test against it. If C fails twice, B is the fallback, and adding it goes to the owner as a new dependency. C adds no dependency. PR #24 is closed and kept as evidence.

## 4. Write atomicity

**Rule:** a record is either fully committed or not visible at all. A reader sees the previous complete record or the new complete record, never a mixture. Cancellation, a thrown error or process death during a write leaves the previous state.

| Store | How the rule holds |
|---|---|
| Internal in-memory store | The record is built completely before the store is touched. The write is one map assignment under the mutex. Cancellation can only happen while waiting for the lock, before anything is written |
| Future SQLDelight store | One SQLite transaction per record (header row plus sample rows). The transaction body has no suspension points. Call `ensureActive()` immediately before `BEGIN`. Never commit if the coroutine was cancelled between building and writing the record. SQLite rolls back an interrupted transaction itself |

Further rules:

- A cancelled fetch never writes. If the caller is cancelled after the source returns but before the write, the write is skipped.
- A write that finished just before cancellation stays. It is complete and valid, and the caller still receives `CancellationException`.
- A record that fails an integrity or schema-version check on read is treated as a cache miss. The read reports `STORAGE_READ_FAILED`, and the record is deleted. It is never returned in part.
- No "complete" flag column is needed. The transaction boundary is the completeness marker. A flag would add a second source of truth.

**Consequences:** task 5 tests that cancellation during a slow store write leaves the earlier record readable, and that a reader running concurrently with a write sees either the old or the new record. Both tests use the in-memory store with gated fakes. The SQLDelight version waits for the approved schema.

## 5. Timeouts and typed error mapping

**Timeouts**

- Each source call gets a deadline from internal configuration, with a fixed default in M0.2. A request may carry an optional `timeoutMillis` deadline for each source call; it can only shorten the default, never extend it, so the effective deadline of a source call is whichever is shorter (as built: per source call, capped at the 15 s default; there is no budget for the whole batch).
- Deadlines use a monotonic time source (coroutine `withTimeoutOrNull`), never the wall clock (R4).
- A timeout becomes the feature outcome `Failed(TIMEOUT)`. It must never escape as cancellation. `withTimeout` throws `TimeoutCancellationException`, which kotlinx.coroutines defines as a subclass of `CancellationException`. The engine's existing `catch (CancellationException) { throw }` would therefore rethrow a timeout and cancel the whole request. Use `withTimeoutOrNull`, or catch `TimeoutCancellationException` before the general cancellation catch. A test must show that a source timeout leaves the other features unaffected. As built, a `CancellationException` from a source or store is rethrown only when the request itself was cancelled; otherwise a `TimeoutCancellationException` from the source becomes `Failed(TIMEOUT)`, any other source `CancellationException` becomes `Failed(INTERNAL_ERROR)`, and a store one becomes `STORAGE_READ_FAILED` or `STORAGE_WRITE_FAILED`.

**Problem codes** (feature-level unless marked; the prototype codes are kept and the new ones are marked "new")

| Code | When |
|---|---|
| `INVALID_REQUEST` (request-level; new) | Invalid top-level input, thrown before I/O. Today this is `IllegalArgumentException` at request construction, which is acceptable for Kotlin. The ObjC export needs a typed `@Throws` error, so it becomes `MeridianException(INVALID_REQUEST)` |
| `ENGINE_CLOSED` (request-level; new) | Section 1 |
| `UNSUPPORTED_FEATURE` (new) | The engine does not support the feature at all |
| `NO_ELIGIBLE_SOURCE` (new) | Supported, but no configured source covers this place or feature |
| `SOURCE_UNAVAILABLE` | The source has no data for the request |
| `TRANSPORT_FAILURE` | Network or connection failure, from an internal `TransportException` raised by the adapter |
| `TIMEOUT` (new) | Deadline reached |
| `RATE_LIMITED` | HTTP 429, or the provider's documented rate-limit response |
| `SOURCE_RESPONSE_INVALID` (new) | The response could not be parsed or failed validation |
| `SOURCE_FAILURE` | Any other error the source reported (for example HTTP 5xx) |
| `STORAGE_READ_FAILED`, `STORAGE_WRITE_FAILED` | Internal store errors (section 4) |
| `STALE_CACHE_USED` | Stale data returned under the request's policy (section 6a) |
| `CACHE_EXPIRED` (new) | Cached data exists but is outside the request's stale policy (section 6a) |
| `INTERNAL_ERROR` (new) | Any unexpected exception, that is, a bug |

**Programming errors:** today every unexpected exception from a source becomes `TRANSPORT_FAILURE`, which hides bugs as network trouble. Adapters must raise typed internal exceptions for the expected failure classes above. Anything else becomes `Failed(INTERNAL_ERROR)` for that feature, with no exception message (the redaction rule stays). One feature's bug then does not destroy the rest of the batch, and it is not disguised. `Error` subclasses (`OutOfMemoryError` and similar) are not caught, as today.

## 6. Open contract questions in the PR #20 prototype

### 6a. Freshness: fresh, stale-but-usable, expired, unavailable

**Recommendation:** freshness on data has two values, and the other two states are outcomes:

| Spec state | How it appears |
|---|---|
| Fresh | Data with `DataFreshness.FRESH`, usually in `Available` |
| Stale but usable | Data with `DataFreshness.STALE`, in `Partial` with the source's problem plus `STALE_CACHE_USED` |
| Expired | `Unavailable(CACHE_EXPIRED)`. **No data is returned.** The consumer learns that cached data existed but was outside its policy |
| Unavailable | `Unavailable(SOURCE_UNAVAILABLE)` or `Failed(<reason>)`, with nothing cached |

Expired data is never returned as a value, so it can never be shown as current. A consumer that wants "last known, three days old" sets a large `maxStaleAge`. The data then comes back as `STALE`, with its original times.

**Derived and blended data:** freshness is computed per retrieval (O1 section 3.5). A derived or blended record takes the freshness of its *least fresh* input: if any input is stale, the derived value is stale. If any input is expired, that input is not used, and the derivation runs without it or the value is missing. Expired data never enters a result indirectly.

**Alternative:** a third enum value, `EXPIRED`, returned with data. Rejected: it hands expired values to consumers and depends on each consumer to check the flag, which is exactly what the spec forbids.

### 6b. Enabling the cache without a public storage SPI

**Recommendation:** `EngineConfig` takes an opaque storage option whose constructor is internal, so consumers can choose an option but can never implement one:

```kotlin
class StorageOption internal constructor(internal val kind: Kind) {
    companion object {
        fun none(): StorageOption              // default: no persistence
        fun inMemory(): StorageOption          // ephemeral, process lifetime
    }
}
// Later, in an optional storage module (after its schema is approved):
// fun StorageOption.Companion.persistent(...): StorageOption
```

This keeps ADR-0004 (no consumer-implemented adapter, no SQLDelight types, no file paths), and it lets `PREFER_FRESH` and `ALLOW_STALE` work through the public API with `inMemory()`. That proves offline behaviour through the public API, as spec section 7 requires. The persistent option's location is not decided here. Android needs a `Context`, and desktop needs a directory, which ADR-0004 does not allow consumers to pass as a path. That option belongs to the SQLDelight design.

**Rejected:** a public `WeatherStore` interface (breaks ADR-0004); a `cacheEnabled: Boolean` (cannot grow to a persistent option without a breaking change).

**Consequence:** a cache policy other than `NETWORK_ONLY` with `StorageOption.none()` is valid. It acts like `NETWORK_ONLY`, and the docs say so. It is not an error, because consumers choose the policy per request while the storage is per engine.

### 6c. `WeatherSource` as a public plug-in point

**Recommendation:** make `WeatherSource` and `WeatherClock` `internal`. Sources come only from Meridian modules. That matches the approved provider-admission process (`PLAN.md` section 9), and no one has approved a public provider SPI.

For consumer tests, ship fixture factories in the spike's demo object (later a `meridian-testing` artifact):

```kotlin
object MeridianFixtures {
    fun engine(scenario: FixtureScenario, clock: FixtureClock, storage: StorageOption): MeridianEngine
}
enum class FixtureScenario { ALL_AVAILABLE, ONE_UNAVAILABLE, SOURCE_FAILS, SOURCE_TIMES_OUT, SOURCE_WAITS_UNTIL_CANCELLED }
class FixtureClock(startEpochMillis: Long) { fun advanceBy(millis: Long) }
```

That covers every behaviour the Swift, Android and JVM consumers must show (spec section 7) without a public provider interface.

**Rejected:** a public `WeatherSource` (an unapproved SPI with a compatibility burden, and providers outside the admission rules); a `@RequiresOptIn` public source (opt-in markers do not exist in ObjC export, so Swift consumers would see it as plain public).

### 6d. What the stale-age limit is measured from

**Recommendation:** measure from **expiry**. A record is fresh while `now < expiresAt`, and stale-but-usable while `expiresAt <= now < expiresAt + maxStaleAge`. Past that, it is expired.

Why: expiry already encodes the source's cadence and issue time. The engine must compute it from those, not from fetch time; that is a requirement on M1 adapters, and the research note points out that "a recently fetched old forecast is still old forecast data". Measuring from expiry means `maxStaleAge` means the same thing for a 10-minute nowcast and a 6-hour model run: how long past its useful life the consumer will accept the data. Measuring from fetch time mixes the age of the download with the age of the data.

**Clock rule (R4):** freshness compares wall-clock UTC times, because the data times are wall-clock instants. A monotonic clock cannot be compared with them. If the clock moves backwards, `now < expiresAt` still holds and the record counts as fresh. That is never worse than the source's own expiry. It replaces the prototype's `staleAge >= 0` check, which silently refused stale data on clock skew.

### 6e. Review items R1–R2

- **R1 (lost diagnostics):** every storage problem that occurs during a request is reported in that feature's outcome, whatever the source outcome. A `Failed` or `Unavailable` outcome carries a list of problems, not a single one, so that a source failure and `STORAGE_READ_FAILED` can both appear. This changes the prototype's `Failed(problem)` to `Failed(problems)`; Task 4 makes the change.
- **R2 (cache key):** cache identity is computed internally from normalised coordinates: `-0.0` becomes `0.0`, and coordinates are rounded to a per-source precision no finer than the source's native resolution. The rounding precision is also a privacy limit: the cache never stores coordinates more precise than needed (`PLAN.md` section 7). The exact precision per source is M1 adapter work; M0.2 fixes the rule and tests the normalisation.

## 7. Test cases for `continue.md` tasks 4–7

One test per behaviour. "Keep" means an existing PR #20 test already covers it and must not be duplicated. All tests use fakes gated by `CompletableDeferred` and a `FixtureClock`, never real delays.

### Task 4: freshness and offline

| # | Behaviour | Status |
|---|---|---|
| F1 | Fresh cache (`now < expiresAt`) is returned as `FRESH` without calling the source | Keep (`freshCachedFeatureDoesNotCallSource`) |
| F2 | Stale within policy: source fails, data returned as `STALE` in `Partial` with `STALE_CACHE_USED` and its original fetch, issue and valid times | Adapt (`staleDataIsExplicitAndOnlyUsedWhenAllowed`) to measure from expiry |
| F3 | Expired (beyond `expiresAt + maxStaleAge`): `Unavailable(CACHE_EXPIRED)` with no data | New (replaces `staleCacheOlderThanTheExplicitLimitIsNotReturned`) |
| F4 | Unavailable: nothing cached and the source unavailable gives `Unavailable(SOURCE_UNAVAILABLE)` | New |
| F5 | Boundary: at exactly `now == expiresAt` the record is stale, not fresh | New |
| F6 | Clock behind `fetchedAt` but before `expiresAt`: record counts as fresh (R4) | New |
| F7 | Expired cache with the source available: the source is called and the cache is replaced | Keep (`expiredCacheIsRefreshedInsteadOfReturnedAsStale`) |
| F8 | Offline through the public API: `MeridianFixtures` with `StorageOption.inMemory()`; one fetch while online, then the source fails; the second fetch returns the stale cached data | New, run in all three consumers |
| F9 | `PREFER_FRESH` with `StorageOption.none()` behaves like `NETWORK_ONLY` | New |
| F10 | R1: cache read fails and the source fails; both problems are reported | New |
| F11 | R2: `-0.0` and `0.0` latitude share one cache entry | New |

### Tasks 5–7: lifecycle, concurrency and cancellation (L15–L16 are task 6, L17 is task 7)

| # | Behaviour | Status |
|---|---|---|
| L1 | `close()` twice does not throw | New |
| L2 | `fetch` after close throws `EngineClosedException` before any source call | New |
| L3 | `close()` during a gated slow fetch: the fetch ends with `EngineClosedException`, not `CancellationException`, and the caller's coroutine stays active | New |
| L4 | Close releases the engine-owned client (a fake client records `close`) | New |
| L5 | Features run concurrently: feature B completes while feature A's source is still gated | New |
| L6 | Source timeout gives `Failed(TIMEOUT)` for that feature only; other features succeed, and the request is not cancelled | New |
| L7 | Caller cancellation during a source call propagates as `CancellationException` | Keep (`cancellationIsNotConvertedIntoFeatureFailure`) |
| L8 | Cancellation during a cache read or write propagates unchanged | Keep (the two existing cache-cancellation tests) |
| L9 | Cancellation during a gated store write leaves the previous record readable and complete | New |
| L10 | A reader running concurrently with a write sees the old or the new record, never a mixture | New |
| L11 | A cancelled fetch performs no store write after the source returns | New |
| L12 | An unexpected exception from a source gives `Failed(INTERNAL_ERROR)`, not `TRANSPORT_FAILURE`, with no message | New (adapts `untrustedExceptionMessagesAreNotExposedInWeatherProblems`) |
| L13 | A typed transport exception gives `TRANSPORT_FAILURE`, and a parse exception gives `SOURCE_RESPONSE_INVALID` | New |
| L14 | Concurrent requests on one engine stay isolated | Keep |
| L15 | JVM: cancelling the `CompletableFuture` from `fetchAsync` cancels the source call | New (desktop consumer) |
| L16 | Android: the same as L15 through the Android consumer | New (instrumentation) |
| L17 | Swift: cancelling a `Task` running the facade's `fetch` cancels the Kotlin source call within a bound, using PR #24's test design against option C | New (Swift consumer) |

## 8. Decisions (2026-11-28)

**Owner (product) decisions,** asked in plain language:

- **Weather sources come only from Meridian.** App makers choose among the sources Meridian ships; they cannot plug in their own in v1. Each source is checked for licence, terms and quality before it is added. This can be reopened later if a real app needs it. *Effect:* `WeatherSource` and `WeatherClock` are internal (item 6).
- **Nothing is saved on the device unless the app turns it on.** The default is `StorageOption.none()`, and an app opts in to `inMemory()` (and later persistent storage). *Effect:* there is no offline cache or local history unless the app enables it, and nothing is stored silently.

**Technical decisions,** made by Claude at the owner's request:

1. **Close semantics: approved.** Closing cancels in-flight work, and interrupted callers get `EngineClosedException`. Draining would make `close()` hang on a stuck source.
2. **Swift facade: try the Meridian-owned cancellable handle (option C) first.** KMP-NativeCoroutines (option B, proven in PR #24) is the fallback if option C fails `continue.md` task 7 twice. Adding that library would then be a new dependency, which goes to the owner with plain pros and cons.
3. **No in-flight deduplication in M0.2;** deferred to M2 with rate limits.
4. **Freshness model: approved.** Data is `FRESH` or `STALE`. "Expired" and "unavailable" are outcomes, and expired data is never returned.
5. **`StorageOption` (`none`, `inMemory`): approved,** with `none` as the default (owner decision above).
6. **`WeatherSource` and `WeatherClock` become internal,** with fixture factories for consumer tests (owner decision above).
7. **The stale limit is measured from expiry: approved.**
8. **New problem codes and `Failed(problems)` as a list: approved.** This is a pre-1.0 public API change, and the changelog in task 9 records it.

## 9. Sources consulted

- Meridian: `docs/specs/M0_2_PUBLIC_API_STORAGE.md`, `docs/recommendations/M0_2_PUBLIC_API_STORAGE_PROPOSAL.md` and `docs/decisions/ADR-0004-internal-storage-spi-v1.md` (PR #20 branch at `ffae2e6`); `PLAN.md` sections 7, 9 and 16; ADR-0003; `WeatherContractSpike.kt` and `WeatherContractSpikeTest.kt` (PR #20); PR #21 and PR #24 descriptions and their recorded CI evidence; `docs/research/WEATHER_DATA_MODEL.md` section 8 (research context).
- Read on 2026-11-28: Kotlin/Native interoperability with Swift/Objective-C (https://kotlinlang.org/docs/native-objc-interop.html), on suspend export, `@Throws` and enums; kotlinx.coroutines `future` (https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.future/future.html); kotlinx.coroutines `withTimeout` (https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines/with-timeout.html). The fetched `withTimeout` page did not state that `TimeoutCancellationException` subclasses `CancellationException`. That fact is from the library's public API, and test L6 must confirm it.
- Not read: Apple's `withTaskCancellationHandler` page returned no body text in this environment. The Swift facade description relies on general knowledge of Swift concurrency's public API and is **unproven until test L17 passes**.
- No third-party implementation code was consulted.
