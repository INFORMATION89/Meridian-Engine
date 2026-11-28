package io.meridian.contractspike

import kotlin.math.round
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * M0.2 design spike only. These types are deliberately isolated from the stable
 * probe package and are not an approved or versioned public API.
 */
@ExperimentalWeatherContractSpike
enum class WeatherFeature {
    CURRENT_CONDITIONS,
    HOURLY_FORECAST,
}

@ExperimentalWeatherContractSpike
enum class WeatherVariable {
    AIR_TEMPERATURE,
    APPARENT_TEMPERATURE,
}

@ExperimentalWeatherContractSpike
enum class WeatherUnit {
    CELSIUS,
}

@ExperimentalWeatherContractSpike
enum class DataFreshness {
    FRESH,
    STALE,
}

@ExperimentalWeatherContractSpike
enum class CachePolicy {
    NETWORK_ONLY,
    PREFER_FRESH,
    ALLOW_STALE,
}

@ExperimentalWeatherContractSpike
enum class WeatherProblemCode {
    SOURCE_UNAVAILABLE,
    SOURCE_FAILURE,
    TRANSPORT_FAILURE,
    RATE_LIMITED,
    STORAGE_READ_FAILED,
    STORAGE_WRITE_FAILED,
    STALE_CACHE_USED,
    CACHE_EXPIRED,
}

@ExperimentalWeatherContractSpike
data class GeoCoordinates(
    val latitude: Double,
    val longitude: Double,
) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0) {
            "Latitude must be finite and between -90 and 90 degrees."
        }
        require(longitude.isFinite() && longitude in -180.0..180.0) {
            "Longitude must be finite and between -180 and 180 degrees."
        }
    }
}

@ExperimentalWeatherContractSpike
data class WeatherRequest(
    val location: GeoCoordinates,
    val features: Set<WeatherFeature>,
    val cachePolicy: CachePolicy = CachePolicy.NETWORK_ONLY,
    val maxStaleAgeMillis: Long = 0,
) {
    init {
        require(features.isNotEmpty()) { "At least one weather feature must be requested." }
        require(maxStaleAgeMillis >= 0) { "Maximum stale age cannot be negative." }
        require(cachePolicy == CachePolicy.ALLOW_STALE || maxStaleAgeMillis == 0L) {
            "A stale-age limit is only valid with ALLOW_STALE."
        }
    }
}

@ExperimentalWeatherContractSpike
data class WeatherValue(
    val variable: WeatherVariable,
    val value: Double,
    val unit: WeatherUnit,
) {
    init {
        require(value.isFinite()) { "Weather values must be finite." }
    }
}

@ExperimentalWeatherContractSpike
data class SourceProvenance(
    val sourceId: String,
    val sourceVersion: String?,
)

@ExperimentalWeatherContractSpike
data class WeatherProblem(
    val code: WeatherProblemCode,
    val detail: String? = null,
)

@ExperimentalWeatherContractSpike
data class WeatherFeatureData(
    val feature: WeatherFeature,
    val values: List<WeatherValue>,
    val provenance: SourceProvenance,
    val issuedAtEpochMillis: Long?,
    val observedAtEpochMillis: Long?,
    val fetchedAtEpochMillis: Long,
    val validAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val freshness: DataFreshness = DataFreshness.FRESH,
) {
    /**
     * Forecast lead is the interval from issuance to the valid instant.
     * Observations have no forecast lead and retain their measurement instant separately.
     */
    val forecastLeadMillis: Long?
        get() = issuedAtEpochMillis?.let { validAtEpochMillis - it }

    init {
        require(values.isNotEmpty()) { "Feature data must contain at least one value." }
        require(issuedAtEpochMillis == null || issuedAtEpochMillis <= fetchedAtEpochMillis) {
            "Forecast issue time cannot be later than fetch time."
        }
        require(observedAtEpochMillis == null || observedAtEpochMillis <= fetchedAtEpochMillis) {
            "Observation time cannot be later than fetch time."
        }
        require(issuedAtEpochMillis == null || validAtEpochMillis >= issuedAtEpochMillis) {
            "Forecast valid time cannot be earlier than issue time."
        }
        require(expiresAtEpochMillis > fetchedAtEpochMillis) {
            "Cache expiry must be later than fetch time."
        }
    }
}

@ExperimentalWeatherContractSpike
sealed interface FeatureOutcome {
    data class Available(val data: WeatherFeatureData) : FeatureOutcome
    data class Partial(
        val data: WeatherFeatureData,
        val problems: List<WeatherProblem>,
    ) : FeatureOutcome
    data class Unavailable(val problems: List<WeatherProblem>) : FeatureOutcome {
        constructor(problem: WeatherProblem) : this(listOf(problem))

        init {
            require(problems.isNotEmpty()) { "An unavailable outcome must report at least one problem." }
        }

        /** The primary problem; further problems, such as storage failures, follow it. */
        val problem: WeatherProblem get() = problems.first()
    }

    data class Failed(val problems: List<WeatherProblem>) : FeatureOutcome {
        constructor(problem: WeatherProblem) : this(listOf(problem))

        init {
            require(problems.isNotEmpty()) { "A failed outcome must report at least one problem." }
        }

        /** The primary problem; further problems, such as storage failures, follow it. */
        val problem: WeatherProblem get() = problems.first()
    }
}

@ExperimentalWeatherContractSpike
data class WeatherResult(
    val outcomes: Map<WeatherFeature, FeatureOutcome>,
    val completedAtEpochMillis: Long,
)

@ExperimentalWeatherContractSpike
internal data class FeatureCacheKey(
    val latitude: Double,
    val longitude: Double,
    val feature: WeatherFeature,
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
        fun of(location: GeoCoordinates, feature: WeatherFeature): FeatureCacheKey =
            FeatureCacheKey(
                normalise(location.latitude),
                normalise(location.longitude),
                feature,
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
class StorageOption internal constructor(internal val kind: Kind) {
    internal enum class Kind { NONE, IN_MEMORY }

    companion object {
        /** No persistence. Cache policies other than NETWORK_ONLY then behave like NETWORK_ONLY. */
        fun none(): StorageOption = StorageOption(Kind.NONE)

        /** Ephemeral cache that lives as long as the engine. */
        fun inMemory(): StorageOption = StorageOption(Kind.IN_MEMORY)
    }
}

@ExperimentalWeatherContractSpike
interface WeatherClock {
    fun nowEpochMillis(): Long
}

@ExperimentalWeatherContractSpike
interface WeatherSource {
    suspend fun fetchFeature(
        request: WeatherRequest,
        feature: WeatherFeature,
    ): FeatureOutcome
}

/**
 * A storage port for the spike. A null store means no persistence at all.
 * The first implementation is intentionally in-memory and test-oriented.
 */
@ExperimentalWeatherContractSpike
internal interface WeatherStore {
    suspend fun read(key: FeatureCacheKey): WeatherFeatureData?
    suspend fun write(key: FeatureCacheKey, data: WeatherFeatureData)
    suspend fun clear()
}

@ExperimentalWeatherContractSpike
internal class InMemoryWeatherStore : WeatherStore {
    private val mutex = Mutex()
    private val entries = mutableMapOf<FeatureCacheKey, WeatherFeatureData>()

    override suspend fun read(key: FeatureCacheKey): WeatherFeatureData? =
        mutex.withLock { entries[key] }

    override suspend fun write(key: FeatureCacheKey, data: WeatherFeatureData) {
        mutex.withLock { entries[key] = data }
    }

    override suspend fun clear() {
        mutex.withLock { entries.clear() }
    }
}

/**
 * Experimental request orchestrator. It has no provider, network, database,
 * background scheduler, or consumer-application dependency.
 */
@ExperimentalWeatherContractSpike
class WeatherContractEngine private constructor(
    private val source: WeatherSource,
    private val clock: WeatherClock,
    private val store: WeatherStore?,
    @Suppress("UNUSED_PARAMETER") internalStorageMarker: Unit,
) {
    /** Public spike constructor: no persistent storage is exposed to consumers. */
    constructor(
        source: WeatherSource,
        clock: WeatherClock,
    ) : this(source, clock, null, Unit)

    /** Public constructor with an explicit, opaque storage choice. */
    constructor(
        source: WeatherSource,
        clock: WeatherClock,
        storage: StorageOption,
    ) : this(
        source,
        clock,
        if (storage.kind == StorageOption.Kind.IN_MEMORY) InMemoryWeatherStore() else null,
        Unit,
    )

    /** Internal test/implementation constructor; not part of the consumer API. */
    internal constructor(
        source: WeatherSource,
        clock: WeatherClock,
        store: WeatherStore,
    ) : this(source, clock, store, Unit)
    suspend fun fetch(request: WeatherRequest): WeatherResult {
        val outcomes = linkedMapOf<WeatherFeature, FeatureOutcome>()
        for (feature in request.features.sortedBy { it.name }) {
            outcomes[feature] = fetchFeature(request, feature)
        }
        return WeatherResult(outcomes, clock.nowEpochMillis())
    }

    private suspend fun fetchFeature(
        request: WeatherRequest,
        feature: WeatherFeature,
    ): FeatureOutcome {
        val key = FeatureCacheKey.of(request.location, feature)
        var cached: WeatherFeatureData? = null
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
                throw cancelled
            } catch (failure: Exception) {
                storageProblems += WeatherProblem(WeatherProblemCode.STORAGE_READ_FAILED)
            }
            // Freshness compares wall-clock times, so a clock that moves backwards still
            // counts a record as fresh while now < expiresAt. A record is stale from expiry on.
            val now = clock.nowEpochMillis()
            val fresh = cached?.takeIf { now < it.expiresAtEpochMillis }
            if (fresh != null) {
                return FeatureOutcome.Available(fresh.copy(freshness = DataFreshness.FRESH))
            }
        }

        val sourceOutcome = try {
            validateSourceOutcome(feature, source.fetchFeature(request, feature))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            FeatureOutcome.Failed(
                WeatherProblem(WeatherProblemCode.TRANSPORT_FAILURE),
            )
        }

        // Only complete outcomes are cached. Caching partial data would cause a
        // later fresh-cache read to be misreported as fully Available and lose diagnostics.
        if (sourceOutcome is FeatureOutcome.Available && store != null) {
            try {
                store.write(key, sourceOutcome.data)
            } catch (cancelled: CancellationException) {
                throw cancelled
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
            val pastExpiry = clock.nowEpochMillis() - cached.expiresAtEpochMillis
            val sourceProblems = problemsOf(sourceOutcome)
            outcome = if (pastExpiry < request.maxStaleAgeMillis) {
                FeatureOutcome.Partial(
                    cached.copy(freshness = DataFreshness.STALE),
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
                is FeatureOutcome.Partial -> outcome.copy(problems = outcome.problems + extra)
                is FeatureOutcome.Unavailable -> outcome.copy(problems = outcome.problems + extra)
                is FeatureOutcome.Failed -> outcome.copy(problems = outcome.problems + extra)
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
            is FeatureOutcome.Partial -> outcome.copy(
                problems = outcome.problems.map { it.copy(detail = null) },
            )
            is FeatureOutcome.Unavailable -> outcome.copy(
                problems = outcome.problems.map { it.copy(detail = null) },
            )
            is FeatureOutcome.Failed -> outcome.copy(
                problems = outcome.problems.map { it.copy(detail = null) },
            )
        }
}

/**
 * A deterministic fixture used only by the standalone Kotlin, Android and Swift
 * consumers in this design spike. It is not a weather provider.
 */
@ExperimentalWeatherContractSpike
object WeatherContractDemo {
    private class FixedClock(private val now: Long) : WeatherClock {
        override fun nowEpochMillis(): Long = now
    }

    private class FixtureSource : WeatherSource {
        override suspend fun fetchFeature(
            request: WeatherRequest,
            feature: WeatherFeature,
        ): FeatureOutcome = when (feature) {
            WeatherFeature.CURRENT_CONDITIONS -> FeatureOutcome.Available(
                WeatherFeatureData(
                    feature = feature,
                    values = listOf(
                        WeatherValue(WeatherVariable.AIR_TEMPERATURE, 18.0, WeatherUnit.CELSIUS),
                        WeatherValue(WeatherVariable.APPARENT_TEMPERATURE, 21.0, WeatherUnit.CELSIUS),
                    ),
                    provenance = SourceProvenance("fixture-local", "m0.2-spike"),
                    issuedAtEpochMillis = null,
                    observedAtEpochMillis = 950,
                    fetchedAtEpochMillis = 1_000,
                    validAtEpochMillis = 950,
                    expiresAtEpochMillis = 2_000,
                ),
            )
            WeatherFeature.HOURLY_FORECAST -> FeatureOutcome.Unavailable(
                WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE, "No fixture for this feature."),
            )
        }
    }

    /** Creates an independent fixture engine without exposing storage injection. */
    fun createEngine(): WeatherContractEngine =
        WeatherContractEngine(FixtureSource(), FixedClock(1_500))

    /** Internal seam for same-module tests of optional storage behaviour. */
    internal fun createEngine(store: WeatherStore): WeatherContractEngine =
        WeatherContractEngine(FixtureSource(), FixedClock(1_500), store)

    fun sampleRequest(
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
    suspend fun verifyOfflineCache(): String {
        val clock = FixtureClock(1_000)
        val engine = MeridianFixtures.engine(
            FixtureScenario.AVAILABLE_THEN_FAILS,
            clock,
            StorageOption.inMemory(),
        )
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
        check(offline.data.fetchedAtEpochMillis == online.data.fetchedAtEpochMillis)
        check(offline.data.observedAtEpochMillis == online.data.observedAtEpochMillis)
        val codes = offline.problems.map { it.code.name }
        check(codes == listOf("SOURCE_UNAVAILABLE", "STALE_CACHE_USED"))
        return "online=available;offline=stale;fetchedAt=${offline.data.fetchedAtEpochMillis};" +
            "problems=${codes.joinToString(",")}"
    }

    suspend fun verifySampleRequest(): String {
        val result = createEngine().fetch(sampleRequest())
        val current = result.outcomes[WeatherFeature.CURRENT_CONDITIONS]
        val hourly = result.outcomes[WeatherFeature.HOURLY_FORECAST]
        check(current is FeatureOutcome.Available)
        check(hourly is FeatureOutcome.Unavailable)
        check(current.data.values.any { it.variable == WeatherVariable.AIR_TEMPERATURE && it.value == 18.0 })
        check(current.data.values.any { it.variable == WeatherVariable.APPARENT_TEMPERATURE && it.value == 21.0 })
        check(current.data.observedAtEpochMillis == 950L)
        check(current.data.issuedAtEpochMillis == null)
        check(current.data.forecastLeadMillis == null)
        return "current=available;hourly=unavailable;air=18.0C;apparent=21.0C"
    }
}
