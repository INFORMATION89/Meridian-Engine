package io.meridian.contractspike

import io.meridian.openmeteo.GEONAMES_ATTRIBUTION
import io.meridian.openmeteo.OPEN_METEO_ATTRIBUTION
import kotlin.coroutines.ContinuationInterceptor
import kotlin.math.round
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull

/**
 * M0.2 design spike only. These types are not an approved or versioned public API.
 */
@ExperimentalWeatherContractSpike
public enum class WeatherFeature {
    CURRENT_CONDITIONS,
    HOURLY_FORECAST,
    DAILY_FORECAST,
}

@ExperimentalWeatherContractSpike
public enum class DataFreshness {
    FRESH,
    STALE,
}

@ExperimentalWeatherContractSpike
public enum class CachePolicy {
    NETWORK_ONLY,
    PREFER_FRESH,
    ALLOW_STALE,
}

@ExperimentalWeatherContractSpike
public enum class WeatherProblemCode {
    SOURCE_UNAVAILABLE,
    SOURCE_FAILURE,
    TRANSPORT_FAILURE,
    RATE_LIMITED,
    STORAGE_READ_FAILED,
    STORAGE_WRITE_FAILED,
    STALE_CACHE_USED,
    CACHE_EXPIRED,
    TIMEOUT,
    SOURCE_RESPONSE_INVALID,
    INTERNAL_ERROR,
}

@ExperimentalWeatherContractSpike
public class GeoCoordinates(
    public val latitude: Double,
    public val longitude: Double,
) : ValueObject() {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0) {
            "Latitude must be finite and between -90 and 90 degrees."
        }
        require(longitude.isFinite() && longitude in -180.0..180.0) {
            "Longitude must be finite and between -180 and 180 degrees."
        }
    }

    override val parts: List<Any?> get() = listOf(latitude, longitude)
}

@ExperimentalWeatherContractSpike
public class WeatherRequest(
    public val location: GeoCoordinates,
    public val features: Set<WeatherFeature>,
    public val cachePolicy: CachePolicy = CachePolicy.NETWORK_ONLY,
    public val maxStaleAgeMillis: Long = 0,
    /**
     * Optional deadline in milliseconds for each source call of this request. It can only
     * shorten the engine's default of 15 s, never extend it; null uses the default.
     */
    public val timeoutMillis: Long? = null,
    public val elevationMeters: Double? = null,
) : ValueObject() {
    init {
        require(features.isNotEmpty()) { "At least one weather feature must be requested." }
        require(maxStaleAgeMillis >= 0) { "Maximum stale age cannot be negative." }
        require(cachePolicy == CachePolicy.ALLOW_STALE || maxStaleAgeMillis == 0L) {
            "A stale-age limit is only valid with ALLOW_STALE."
        }
        require(timeoutMillis == null || timeoutMillis > 0) { "A request timeout must be positive." }
        require(elevationMeters == null || elevationMeters in supportedElevationMeters) {
            "Elevation must be finite and between -500 and 9000 metres."
        }
    }

    override val parts: List<Any?> get() = listOf(location, features, cachePolicy, maxStaleAgeMillis, timeoutMillis, elevationMeters)

    /** Test and implementation helper; not part of the consumer API. */
    internal fun copy(
        location: GeoCoordinates = this.location,
        features: Set<WeatherFeature> = this.features,
        cachePolicy: CachePolicy = this.cachePolicy,
        maxStaleAgeMillis: Long = this.maxStaleAgeMillis,
        timeoutMillis: Long? = this.timeoutMillis,
        elevationMeters: Double? = this.elevationMeters,
    ): WeatherRequest = WeatherRequest(location, features, cachePolicy, maxStaleAgeMillis, timeoutMillis, elevationMeters)
}

@ExperimentalWeatherContractSpike
public class WeatherProblem internal constructor(
    public val code: WeatherProblemCode,
    public val detail: String? = null,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(code, detail)
}

@ExperimentalWeatherContractSpike
public sealed interface FeatureOutcome {
    public class Available internal constructor(public val data: FeatureData) : ValueObject(), FeatureOutcome {
        override val parts: List<Any?> get() = listOf(data)
    }

    public class Partial internal constructor(
        public val data: FeatureData,
        public val problems: List<WeatherProblem>,
    ) : ValueObject(), FeatureOutcome {
        override val parts: List<Any?> get() = listOf(data, problems)
    }

    public class Unavailable internal constructor(public val problems: List<WeatherProblem>) : ValueObject(), FeatureOutcome {
        internal constructor(problem: WeatherProblem) : this(listOf(problem))

        init {
            require(problems.isNotEmpty()) { "An unavailable outcome must report at least one problem." }
        }

        /** The primary problem; further problems, such as storage failures, follow it. */
        public val problem: WeatherProblem get() = problems.first()

        override val parts: List<Any?> get() = listOf(problems)
    }

    public class Failed internal constructor(public val problems: List<WeatherProblem>) : ValueObject(), FeatureOutcome {
        internal constructor(problem: WeatherProblem) : this(listOf(problem))

        init {
            require(problems.isNotEmpty()) { "A failed outcome must report at least one problem." }
        }

        /** The primary problem; further problems, such as storage failures, follow it. */
        public val problem: WeatherProblem get() = problems.first()

        override val parts: List<Any?> get() = listOf(problems)
    }
}

@ExperimentalWeatherContractSpike
public class WeatherResult internal constructor(
    public val outcomes: Map<WeatherFeature, FeatureOutcome>,
    public val completedAtEpochMillis: Long,
    public val attributions: List<Attribution>,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(outcomes, completedAtEpochMillis, attributions)
}

@ExperimentalWeatherContractSpike
internal data class FeatureCacheKey(
    val latitude: Double,
    val longitude: Double,
    val feature: WeatherFeature,
    val elevationMeters: Int? = null,
) {
    companion object {
        /**
         * Cache coordinates are rounded to 2 decimal places (about 1.1 km of latitude). This is
         * a privacy and data-minimisation decision: the cache must never hold a position more
         * precise than needed (PLAN.md section 7), and no weather model in scope resolves finer
         * than about 1 km. The grid is fixed, so two points that straddle a rounding boundary
         * can still get different entries even when they are close. Per-source precision is
         * M1 adapter work; it may be coarser, never finer than the source's native resolution.
         */
        private const val CACHE_COORDINATE_DECIMALS = 2
        private const val CACHE_COORDINATE_SCALE = 100.0 // 10^CACHE_COORDINATE_DECIMALS

        /**
         * Builds the cache identity from normalised coordinates: `-0.0` becomes `0.0`, and
         * coordinates are rounded to [CACHE_COORDINATE_DECIMALS] decimal places.
         */
        fun of(location: GeoCoordinates, feature: WeatherFeature, elevationMeters: Double? = null): FeatureCacheKey =
            FeatureCacheKey(
                normalise(location.latitude),
                normalise(location.longitude),
                feature,
                elevationMeters?.let { round(it / 10).toInt() * 10 },
            )

        internal fun normalise(value: Double): Double {
            val rounded = round(value * CACHE_COORDINATE_SCALE) / CACHE_COORDINATE_SCALE
            return if (rounded == 0.0) 0.0 else rounded
        }
    }
}

/**
 * Opaque storage choice. Its constructor is internal, so consumers can select an option
 * but can never implement one (ADR-0004). The default is no persistence.
 */
@ExperimentalWeatherContractSpike
public class StorageOption internal constructor(
    internal val kind: Kind,
    private val persistentFactory: ((WeatherClock) -> WeatherStore)? = null,
) {
    internal enum class Kind { NONE, IN_MEMORY, PERSISTENT }

    internal fun createStore(clock: WeatherClock): WeatherStore? = when (kind) {
        Kind.NONE -> null
        Kind.IN_MEMORY -> InMemoryWeatherStore()
        Kind.PERSISTENT -> requireNotNull(persistentFactory)(clock)
    }

    public companion object {
        /** No persistence. Cache policies other than NETWORK_ONLY then behave like NETWORK_ONLY. */
        public fun none(): StorageOption = StorageOption(Kind.NONE)

        /** Ephemeral cache that lives as long as the engine. */
        public fun inMemory(): StorageOption = StorageOption(Kind.IN_MEMORY)
    }
}

@ExperimentalWeatherContractSpike
internal interface WeatherClock {
    fun nowEpochMillis(): Long
}

/**
 * Internal on purpose: weather sources come only from Meridian modules, and no public
 * provider SPI is approved (owner decision, O2 design 6c). Consumers use [MeridianFixtures].
 */
@ExperimentalWeatherContractSpike
internal interface WeatherSource {
    suspend fun fetchFeature(
        request: WeatherRequest,
        feature: WeatherFeature,
    ): FeatureOutcome

    /** Releases resources the source owns, such as an HTTP client. Called once by engine close. */
    fun close() {}
}

/** Expected failure classes a source adapter raises; anything else is an internal error. */
internal class TransportException(message: String? = null) : Exception(message)

internal class SourceResponseInvalidException(message: String? = null) : Exception(message)

/** Thrown to callers whose request was interrupted by, or started after, engine close. */
@ExperimentalWeatherContractSpike
public class EngineClosedException : Exception("The weather engine is closed.")

/**
 * A storage port for the spike. A null store means no persistence at all.
 * The first implementation is intentionally in-memory and test-oriented.
 */
@ExperimentalWeatherContractSpike
internal interface WeatherStore {
    suspend fun read(key: FeatureCacheKey): FeatureData?
    suspend fun write(key: FeatureCacheKey, data: FeatureData)
    suspend fun write(key: FeatureCacheKey, data: FeatureData, maxStaleAgeMillis: Long) = write(key, data)

    /**
     * A token that changes whenever [clear] runs, for every engine sharing this store. A write
     * made with an older token must be dropped by the store itself. Stores that only one engine
     * can reach keep the default and rely on the engine's own generation.
     */
    suspend fun clearGeneration(): Long = 0

    /** Writes only if the store has not been cleared since [expectedClearGeneration] was read. */
    suspend fun write(
        key: FeatureCacheKey,
        data: FeatureData,
        maxStaleAgeMillis: Long,
        expectedClearGeneration: Long,
    ) = write(key, data, maxStaleAgeMillis)

    suspend fun clear()
}

@ExperimentalWeatherContractSpike
internal class InMemoryWeatherStore(
    /** Test seam: runs before the record is committed, so a test can gate or cancel a write. */
    private val beforeCommit: suspend () -> Unit = {},
) : WeatherStore {
    private val mutex = Mutex()
    private val entries = mutableMapOf<FeatureCacheKey, FeatureData>()

    override suspend fun read(key: FeatureCacheKey): FeatureData? =
        mutex.withLock { entries[key] }

    /** The record is complete before this call; the only mutation is one assignment under the lock. */
    override suspend fun write(key: FeatureCacheKey, data: FeatureData) {
        beforeCommit()
        mutex.withLock { entries[key] = data }
    }

    override suspend fun clear() {
        mutex.withLock { entries.clear() }
    }
}

private const val DEFAULT_SOURCE_TIMEOUT_MILLIS = 15_000L
private const val MAX_CONCURRENT_SOURCE_CALLS = 8

/**
 * Experimental request orchestrator. It has no provider, network, database,
 * background scheduler, or consumer-application dependency.
 */
@ExperimentalWeatherContractSpike
public class WeatherContractEngine private constructor(
    private val source: WeatherSource,
    private val clock: WeatherClock,
    private val store: WeatherStore?,
    private val placeSearcher: PlaceSearcher?,
    private val alertProvider: AlertProvider?,
    @Suppress("UNUSED_PARAMETER") internalStorageMarker: Unit,
) : AutoCloseable {
    // Engines are created by Meridian (fixtures today, a factory later), never by consumers.
    internal constructor(
        source: WeatherSource,
        clock: WeatherClock,
    ) : this(source, clock, null, null, null, Unit)

    internal constructor(
        source: WeatherSource,
        clock: WeatherClock,
        storage: StorageOption,
        placeSearcher: PlaceSearcher? = null,
        alertProvider: AlertProvider? = null,
    ) : this(
        source,
        clock,
        storage.createStore(clock),
        placeSearcher,
        alertProvider,
        Unit,
    )

    internal constructor(
        source: WeatherSource,
        clock: WeatherClock,
        store: WeatherStore,
        placeSearcher: PlaceSearcher? = null,
        alertProvider: AlertProvider? = null,
    ) : this(source, clock, store, placeSearcher, alertProvider, Unit)

    private val engineJob = SupervisorJob()
    private val engineScope = CoroutineScope(engineJob)
    private val closeSignal = CompletableDeferred<Unit>()
    private val sourcePermits = Semaphore(MAX_CONCURRENT_SOURCE_CALLS)
    private val storageMutation = Mutex()
    private val storageGeneration = MutableStateFlow(0L)

    /**
     * Idempotent and never waits for I/O. In-flight requests are cancelled, not drained;
     * their callers receive [EngineClosedException]. Writes interrupted by close leave the
     * previous record in place (the store commits one complete record or nothing).
     */
    override fun close() {
        if (closeSignal.complete(Unit)) {
            engineJob.cancel()
            source.close()
        }
    }

    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun fetch(request: WeatherRequest): WeatherResult = withEngine { fetchAllFeatures(request) }

    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun searchPlaces(request: PlaceSearchRequest): PlaceSearchResult = withEngine {
        placeSearcher?.search(request) ?: PlaceSearchResult.Unavailable(
            listOf(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE)),
            listOf(GEONAMES_ATTRIBUTION),
            clock.nowEpochMillis(),
        )
    }

    /**
     * Official alerts for a place. The place's coordinates never leave the device: the alert feed
     * is national and the area test runs here. Outside supported regions the result is
     * [AlertCoverage.NOT_COVERED] and nothing is requested.
     */
    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun getAlerts(request: AlertRequest): AlertResult = withEngine {
        alertProvider?.alerts(request) ?: AlertResult(
            AlertCoverage.UNKNOWN, emptyList(), listOf(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE)),
            DataFreshness.FRESH, null, emptyList(), clock.nowEpochMillis(),
        )
    }

    /**
     * Clear saved forecasts. Requests already in flight cannot refill this store after deletion,
     * including requests of other engines (or processes) that share the same persistent store:
     * the clear generation lives in the store, and a write made under an older one is dropped.
     */
    @Throws(EngineClosedException::class, CancellationException::class, IllegalStateException::class)
    public suspend fun clearStoredData(): Unit = withEngine {
        storageMutation.withLock {
            try {
                store?.clear()
                storageGeneration.value += 1
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error("Stored weather could not be cleared.")
            }
        }
    }

    private suspend fun <T> withEngine(operation: suspend () -> T): T {
        if (closeSignal.isCompleted) throw EngineClosedException()
        // The work is a child of the engine's job so close can cancel it. It runs on the
        // caller's dispatcher, so callers keep their threading model.
        val dispatcher = currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default
        val work = engineScope.async(dispatcher) { operation() }
        try {
            return work.await()
        } catch (cancelled: CancellationException) {
            if (currentCoroutineContext().isActive) {
                // The caller was not cancelled, so its work was: the engine closed under it.
                // A CancellationException here would stop the caller's parent silently.
                if (closeSignal.isCompleted) throw EngineClosedException()
            } else {
                work.cancel()
            }
            throw cancelled
        }
    }

    /** Features run concurrently; outcomes are returned in a deterministic order. */
    private suspend fun fetchAllFeatures(request: WeatherRequest): WeatherResult {
        val generation = storageGeneration.value
        // Read before any source call. Null means the store could not tell us, so nothing is saved.
        val storeGeneration: Long? = if (store == null) null else try {
            store.clearGeneration()
        } catch (cancelled: CancellationException) {
            if (!currentCoroutineContext().isActive) throw cancelled
            null
        } catch (_: Exception) {
            null
        }
        val outcomes = linkedMapOf<WeatherFeature, FeatureOutcome>()
        coroutineScope {
            val pending = request.features.sortedBy { it.name }
                .map { feature -> feature to async { fetchFeature(request, feature, generation, storeGeneration) } }
            for ((feature, outcome) in pending) {
                outcomes[feature] = outcome.await()
            }
        }
        return WeatherResult(outcomes, clock.nowEpochMillis(), listOf(OPEN_METEO_ATTRIBUTION))
    }

    private suspend fun fetchFeature(
        request: WeatherRequest,
        feature: WeatherFeature,
        generation: Long,
        storeGeneration: Long?,
    ): FeatureOutcome {
        val key = FeatureCacheKey.of(request.location, feature, request.elevationMeters)
        var cached: FeatureData? = null
        // Every storage problem during this request is reported, whatever the source outcome.
        val storageProblems = mutableListOf<WeatherProblem>()

        if (request.cachePolicy != CachePolicy.NETWORK_ONLY && store != null) {
            try {
                val cacheEntry = store.read(key)
                if (cacheEntry != null && cacheEntry.feature != feature) {
                    // A store must not satisfy one feature with another feature's record.
                    storageProblems += WeatherProblem(WeatherProblemCode.STORAGE_READ_FAILED)
                } else {
                    cached = cacheEntry
                }
            } catch (cancelled: CancellationException) {
                // Only cancelling this request is a cancellation. A CancellationException the
                // store throws on its own is a storage failure.
                if (!currentCoroutineContext().isActive) throw cancelled
                storageProblems += WeatherProblem(WeatherProblemCode.STORAGE_READ_FAILED)
            } catch (failure: Exception) {
                storageProblems += WeatherProblem(WeatherProblemCode.STORAGE_READ_FAILED)
            }
            // Freshness compares wall-clock times, so a clock that moves backwards still
            // counts a record as fresh while now < expiresAt. A record is stale from expiry on.
            val now = clock.nowEpochMillis()
            val fresh = cached?.takeIf { entry ->
                val expiry = entry.earliestExpiryEpochMillis
                expiry != null && now < expiry
            }
            if (fresh != null) {
                return FeatureOutcome.Available(fresh.withFreshness(DataFreshness.FRESH))
            }
        }

        val deadlineMillis = minOf(request.timeoutMillis ?: DEFAULT_SOURCE_TIMEOUT_MILLIS, DEFAULT_SOURCE_TIMEOUT_MILLIS)
        val sourceOutcome = try {
            // Monotonic coroutine deadline. withTimeoutOrNull returns null on timeout and does
            // not leak a TimeoutCancellationException into the general cancellation path.
            val raw = sourcePermits.withPermit {
                withTimeoutOrNull(deadlineMillis) { source.fetchFeature(request, feature) }
            }
            if (raw == null) {
                FeatureOutcome.Failed(WeatherProblem(WeatherProblemCode.TIMEOUT))
            } else {
                validateSourceOutcome(feature, raw)
            }
        } catch (cancelled: CancellationException) {
            // Only cancelling this request is a cancellation. A source that times out on its own
            // (TimeoutCancellationException) fails that feature with TIMEOUT; any other
            // CancellationException from a source is a bug in the source.
            if (!currentCoroutineContext().isActive) throw cancelled
            if (cancelled is TimeoutCancellationException) {
                FeatureOutcome.Failed(WeatherProblem(WeatherProblemCode.TIMEOUT))
            } else {
                FeatureOutcome.Failed(WeatherProblem(WeatherProblemCode.INTERNAL_ERROR))
            }
        } catch (failure: TransportException) {
            FeatureOutcome.Failed(WeatherProblem(WeatherProblemCode.TRANSPORT_FAILURE))
        } catch (failure: SourceResponseInvalidException) {
            FeatureOutcome.Failed(WeatherProblem(WeatherProblemCode.SOURCE_RESPONSE_INVALID))
        } catch (failure: Exception) {
            // An unexpected exception is a bug, not network trouble. No message is copied.
            FeatureOutcome.Failed(WeatherProblem(WeatherProblemCode.INTERNAL_ERROR))
        }

        // Only complete outcomes are cached. Caching partial data would cause a
        // later fresh-cache read to be misreported as fully Available and lose diagnostics.
        if (sourceOutcome is FeatureOutcome.Available && store != null) {
            // A cancelled fetch never writes, even if the source already returned.
            currentCoroutineContext().ensureActive()
            try {
                val rounded = sourceOutcome.data.withRoundedGridCells()
                storageMutation.withLock {
                    if (generation == storageGeneration.value) {
                        if (storeGeneration == null) {
                            storageProblems += WeatherProblem(WeatherProblemCode.STORAGE_WRITE_FAILED)
                        } else {
                            store.write(key, rounded, request.maxStaleAgeMillis, storeGeneration)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
                storageProblems += WeatherProblem(WeatherProblemCode.STORAGE_WRITE_FAILED)
            } catch (failure: Exception) {
                storageProblems += WeatherProblem(WeatherProblemCode.STORAGE_WRITE_FAILED)
            }
        }

        var outcome: FeatureOutcome = sourceOutcome
        if (request.cachePolicy == CachePolicy.ALLOW_STALE && cached != null &&
            sourceOutcome !is FeatureOutcome.Available &&
            sourceOutcome !is FeatureOutcome.Partial
        ) {
            // The stale limit is measured from expiry: how far past its useful life the
            // consumer accepts the data. Expired data is never returned as a value.
            val expiry = cached.earliestExpiryEpochMillis
            val sourceProblems = problemsOf(sourceOutcome)
            val withinStaleLimit = expiry != null &&
                clock.nowEpochMillis() - expiry < request.maxStaleAgeMillis
            outcome = if (withinStaleLimit) {
                FeatureOutcome.Partial(
                    cached.withFreshness(DataFreshness.STALE),
                    sourceProblems + WeatherProblem(WeatherProblemCode.STALE_CACHE_USED),
                )
            } else {
                FeatureOutcome.Unavailable(
                    listOf(WeatherProblem(WeatherProblemCode.CACHE_EXPIRED)) + sourceProblems,
                )
            }
        }
        return withProblems(outcome, storageProblems)
    }

    private fun problemsOf(outcome: FeatureOutcome): List<WeatherProblem> =
        when (outcome) {
            is FeatureOutcome.Available -> emptyList()
            is FeatureOutcome.Partial -> outcome.problems
            is FeatureOutcome.Unavailable -> outcome.problems
            is FeatureOutcome.Failed -> outcome.problems
        }

    private fun withProblems(
        outcome: FeatureOutcome,
        extra: List<WeatherProblem>,
    ): FeatureOutcome =
        if (extra.isEmpty()) {
            outcome
        } else {
            when (outcome) {
                is FeatureOutcome.Available -> FeatureOutcome.Partial(outcome.data, extra)
                is FeatureOutcome.Partial -> FeatureOutcome.Partial(outcome.data, outcome.problems + extra)
                is FeatureOutcome.Unavailable -> FeatureOutcome.Unavailable(outcome.problems + extra)
                is FeatureOutcome.Failed -> FeatureOutcome.Failed(outcome.problems + extra)
            }
        }

    private fun validateSourceOutcome(
        requestedFeature: WeatherFeature,
        outcome: FeatureOutcome,
    ): FeatureOutcome {
        val returnedData = when (outcome) {
            is FeatureOutcome.Available -> outcome.data
            is FeatureOutcome.Partial -> outcome.data
            is FeatureOutcome.Unavailable,
            is FeatureOutcome.Failed -> null
        }
        return if (returnedData != null && returnedData.feature != requestedFeature) {
            FeatureOutcome.Failed(
                WeatherProblem(
                    WeatherProblemCode.SOURCE_FAILURE,
                    "Source returned data for a different feature.",
                ),
            )
        } else {
            sanitizeSourceOutcome(outcome)
        }
    }

    /**
     * Source adapters are an untrusted boundary. Do not forward free-form problem
     * details because provider messages can contain coordinates, request URLs, or
     * credentials. Public details must be authored and allowlisted by the engine.
     */
    private fun sanitizeSourceOutcome(outcome: FeatureOutcome): FeatureOutcome =
        when (outcome) {
            is FeatureOutcome.Available -> outcome
            is FeatureOutcome.Partial -> FeatureOutcome.Partial(
                outcome.data,
                outcome.problems.map { WeatherProblem(it.code) },
            )
            is FeatureOutcome.Unavailable -> FeatureOutcome.Unavailable(
                outcome.problems.map { WeatherProblem(it.code) },
            )
            is FeatureOutcome.Failed -> FeatureOutcome.Failed(
                outcome.problems.map { WeatherProblem(it.code) },
            )
        }
}

/**
 * A deterministic fixture used only by the standalone Kotlin, Android and Swift
 * consumers in this design spike. It is not a weather provider.
 */
@ExperimentalWeatherContractSpike
public object WeatherContractDemo {
    private class FixedClock(private val now: Long) : WeatherClock {
        override fun nowEpochMillis(): Long = now
    }

    private class FixtureSource : WeatherSource {
        override suspend fun fetchFeature(
            request: WeatherRequest,
            feature: WeatherFeature,
        ): FeatureOutcome = when (feature) {
            WeatherFeature.CURRENT_CONDITIONS -> FeatureOutcome.Available(
                FixtureData.currentConditions(
                    providerId = "fixture-local",
                    productVersion = "m0.2-spike",
                    validAt = 950,
                    fetchedAt = 1_000,
                    expiresAt = 2_000,
                    air = 18.0,
                    apparent = 21.0,
                ),
            )
            WeatherFeature.HOURLY_FORECAST,
            WeatherFeature.DAILY_FORECAST,
            -> FeatureOutcome.Unavailable(
                WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE, "No fixture for this feature."),
            )
        }
    }

    /** Creates an independent fixture engine without exposing storage injection. */
    public fun createEngine(): WeatherContractEngine =
        WeatherContractEngine(FixtureSource(), FixedClock(1_500))

    /** Internal seam for same-module tests of optional storage behaviour. */
    internal fun createEngine(store: WeatherStore): WeatherContractEngine =
        WeatherContractEngine(FixtureSource(), FixedClock(1_500), store)

    public fun sampleRequest(
        cachePolicy: CachePolicy = CachePolicy.NETWORK_ONLY,
        maxStaleAgeMillis: Long = 0,
    ): WeatherRequest = WeatherRequest(
        location = GeoCoordinates(19.4326, -99.1332),
        features = setOf(WeatherFeature.CURRENT_CONDITIONS, WeatherFeature.HOURLY_FORECAST),
        cachePolicy = cachePolicy,
        maxStaleAgeMillis = maxStaleAgeMillis,
    )

    /**
     * Offline behaviour through the public API: one fetch while online fills the in-memory
     * cache, then the source fails and the consumer receives the cached data as STALE with
     * its original times. Run by the JVM, Android and Swift consumers.
     */
    @Throws(IllegalStateException::class, CancellationException::class)
    public suspend fun verifyOfflineCache(): String {
        val clock = FixtureClock(1_000)
        return MeridianFixtures.engine(
            FixtureScenario.AVAILABLE_THEN_FAILS,
            clock,
            StorageOption.inMemory(),
        ).use { engine -> verifyOffline(engine, clock) }
    }

    private suspend fun verifyOffline(engine: WeatherContractEngine, clock: FixtureClock): String {
        val request = WeatherRequest(
            location = GeoCoordinates(19.4326, -99.1332),
            features = setOf(WeatherFeature.CURRENT_CONDITIONS),
            cachePolicy = CachePolicy.ALLOW_STALE,
            maxStaleAgeMillis = 60_000,
        )
        val online = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
        check(online is FeatureOutcome.Available)
        check(online.data.freshness == DataFreshness.FRESH)

        clock.advanceBy(1_500)
        val offline = engine.fetch(request).outcomes.getValue(WeatherFeature.CURRENT_CONDITIONS)
        check(offline is FeatureOutcome.Partial)
        check(offline.data.freshness == DataFreshness.STALE)
        val onlineSample = online.data.series.first().samples.first()
        val offlineSample = offline.data.series.first().samples.first()
        check(offlineSample.provenance.retrieval?.fetchedAtEpochMillis == onlineSample.provenance.retrieval?.fetchedAtEpochMillis)
        check(offlineSample.validTime == onlineSample.validTime)
        val codes = offline.problems.map { it.code.name }
        check(codes == listOf("SOURCE_UNAVAILABLE", "STALE_CACHE_USED"))
        return "online=available;offline=stale;fetchedAt=${offlineSample.provenance.retrieval?.fetchedAtEpochMillis};" +
            "problems=${codes.joinToString(",")}"
    }

    public suspend fun verifySampleRequest(): String {
        val result = createEngine().use { engine -> engine.fetch(sampleRequest()) }
        val current = result.outcomes[WeatherFeature.CURRENT_CONDITIONS]
        val hourly = result.outcomes[WeatherFeature.HOURLY_FORECAST]
        check(current is FeatureOutcome.Available)
        check(hourly is FeatureOutcome.Unavailable)
        val air = current.data.series.single { it.quantity == Quantity.AIR_TEMPERATURE }.samples.single()
        val apparent = current.data.series.single { it.quantity == Quantity.APPARENT_TEMPERATURE }.samples.single()
        check((air.value as SampleValue.Present).value == 18.0)
        check((apparent.value as SampleValue.Present).value == 21.0)
        check(air.validTime == ValidTime.At(950))
        check(air.provenance.issuedAtEpochMillis == null)
        check(air.forecastLeadMillis == null)
        return "current=available;hourly=unavailable;air=18.0C;apparent=21.0C"
    }
}
