@file:OptIn(InternalMeridianApi::class)

package io.meridian

import io.ktor.client.HttpClient
import io.meridian.alerts.SMN_ATTRIBUTION
import io.meridian.alerts.SmnAlertService
import io.meridian.openmeteo.GEONAMES_ATTRIBUTION
import io.meridian.openmeteo.OPEN_METEO_ATTRIBUTION
import io.meridian.openmeteo.OpenMeteoBudget
import io.meridian.openmeteo.OpenMeteoGeocoder
import io.meridian.openmeteo.OpenMeteoSource
import io.meridian.openmeteo.createOpenMeteoHttpClient
import io.meridian.openmeteo.fixed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A coordinate pair in degrees. Construction fails for values outside the valid range. */
public data class LatLon(val latitude: Double, val longitude: Double) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0) { "Latitude must be between -90 and 90 degrees." }
        require(longitude.isFinite() && longitude in -180.0..180.0) { "Longitude must be between -180 and 180 degrees." }
    }
}

public sealed interface Cache {
    /** Always ask the network. */
    public data object NetworkOnly : Cache

    /** Saved data if it is still fresh, else the network. */
    public data object PreferFresh : Cache

    /** The network first; when it fails, saved data up to [maxAge] old (marked stale). */
    public data class AllowStale(val maxAge: Duration) : Cache
}

public sealed interface Outcome<out T> {
    /** [stale] is true when [value] is saved data that was returned because the network failed. */
    public data class Ok<T>(
        val value: T,
        val fetchedAt: Instant,
        val stale: Boolean,
        val attributions: List<Attribution>,
    ) : Outcome<T>

    public data class Failed(val problem: Problem, val attributions: List<Attribution>) : Outcome<Nothing>
}

public enum class Problem { OFFLINE, TIMEOUT, RATE_LIMITED, SOURCE_ERROR, BAD_RESPONSE, STORAGE_ERROR }

/** The credit a data source's licence requires wherever its data is shown. */
public data class Attribution(val text: String, val url: String, val licence: String, val licenceUrl: String)

/**
 * Opaque storage choice. Its constructor is internal, so consumers can select an option but
 * never implement one. The default is no persistence.
 */
public class Storage internal constructor(internal val open: (Clock) -> MeridianStorageInternals.Backend?) {
    public companion object {
        /** No persistence: cache policies other than [Cache.NetworkOnly] then behave like it. */
        public val None: Storage = Storage { null }

        /** Ephemeral saved data that lives as long as the engine. */
        public val InMemory: Storage = Storage { InMemoryStore(it) }
    }
}

public class EngineClosedException : IllegalStateException("The Meridian engine is closed.")

internal fun interface ForecastSource {
    suspend fun forecast(location: LatLon): Forecast
}

internal fun interface AlertSource {
    suspend fun alerts(location: LatLon, language: String?): Alerts
}

internal fun interface Geocoder {
    suspend fun search(query: String, language: String?, limit: Int): List<Place>
}

/** The only failure a source reports; anything else it throws is a bug and becomes SOURCE_ERROR. */
internal class SourceException(val problem: Problem) : Exception(problem.name)

@Serializable
private class Record<T>(val fetchedAtMillis: Long, val value: T)

private val SOURCE_TIMEOUT = 15.seconds
private val FRESH_FOR = 15.minutes

/** Saved data is kept at most this long, whatever the caller allows. */
private val RETENTION = 7.days
private val LANGUAGE = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*")
private val json = Json

/**
 * Weather, place search and official alerts. Creating an engine does no network or disk work.
 * Results never throw for source or storage failures; they are [Outcome.Failed].
 */
public class Meridian internal constructor(
    private val source: ForecastSource,
    private val alertSource: AlertSource,
    private val geocoder: Geocoder,
    private val store: MeridianStorageInternals.Backend?,
    private val clock: Clock,
    private val release: () -> Unit = {},
    private val timeout: Duration = SOURCE_TIMEOUT,
) : AutoCloseable {
    public companion object {
        /** An engine with Open-Meteo forecasts and place search and SMN alerts for Mexico. */
        public fun create(storage: Storage = Storage.None): Meridian =
            create(storage, createOpenMeteoHttpClient(), Clock.System)

        internal fun create(storage: Storage, client: HttpClient, clock: Clock): Meridian {
            val budget = OpenMeteoBudget()
            return Meridian(
                OpenMeteoSource(client, clock, budget),
                SmnAlertService(client, clock),
                OpenMeteoGeocoder(client, clock, budget),
                storage.open(clock),
                clock,
                client::close,
            )
        }
    }

    private val job = SupervisorJob()
    private val scope = CoroutineScope(job)
    private val closed = CompletableDeferred<Unit>()

    /** Idempotent and never waits for I/O. In-flight calls are cancelled and throw [EngineClosedException]. */
    override fun close() {
        if (closed.complete(Unit)) {
            job.cancel()
            release()
        }
    }

    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun forecast(location: LatLon, cache: Cache = Cache.NetworkOnly): Outcome<Forecast> =
        running {
            load("forecast:${rounded(location)}", cache, Forecast.serializer(), listOf(OPEN_METEO_ATTRIBUTION)) {
                source.forecast(location)
            }
        }

    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun searchPlaces(query: String, language: String? = null, limit: Int = 5): Outcome<List<Place>> {
        val text = query.trim()
        require(text.length in 2..100) { "A place query must have 2 to 100 characters." }
        require(language == null || LANGUAGE.matches(language)) { "A language tag must be BCP 47." }
        require(limit in 1..10) { "Place search must ask for 1 to 10 results." }
        return running { attempt(listOf(GEONAMES_ATTRIBUTION)) { geocoder.search(text, language, limit) } }
    }

    /**
     * Official alerts for a place. The coordinates never leave the device: the alert feed is
     * national and the area test runs here. Outside supported regions the result is
     * [AlertCoverage.NOT_COVERED] and nothing is requested.
     */
    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun alerts(location: LatLon, language: String? = null, cache: Cache = Cache.NetworkOnly): Outcome<Alerts> {
        require(language == null || LANGUAGE.matches(language)) { "A language tag must be BCP 47." }
        return running {
            val key = "alerts:${rounded(location)}:${language?.lowercase().orEmpty()}"
            when (val outcome = load(key, cache, Alerts.serializer(), listOf(SMN_ATTRIBUTION)) { alertSource.alerts(location, language) }) {
                // A saved copy can outlive its alerts: hide what has expired since it was saved.
                is Outcome.Ok -> outcome.copy(value = outcome.value.copy(alerts = outcome.value.alerts.filter { it.expiresAtEpochMillis > clock.now().toEpochMilliseconds() }))
                is Outcome.Failed -> outcome
            }
        }
    }

    /**
     * Deletes saved data. Calls already in flight cannot refill the store afterwards, including
     * calls of other engines that share it: the store counts clears and drops older writes.
     */
    @Throws(EngineClosedException::class, CancellationException::class, IllegalStateException::class)
    public suspend fun clearStoredData(): Unit = running {
        storage { store?.clear() }.onFailure { throw IllegalStateException("Stored weather could not be cleared.", it) }
    }

    private suspend fun <T> running(operation: suspend () -> T): T {
        if (closed.isCompleted) throw EngineClosedException()
        // A child of the engine's job so close can cancel it, on the caller's dispatcher.
        val dispatcher = currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default
        val work = scope.async(dispatcher) { operation() }
        try {
            return work.await()
        } catch (cancelled: CancellationException) {
            if (currentCoroutineContext().isActive) {
                // Only the work was cancelled: the engine closed under it.
                if (closed.isCompleted) throw EngineClosedException()
            } else {
                work.cancel()
            }
            throw cancelled
        }
    }

    private fun rounded(location: LatLon) = "${fixed(location.latitude, 2)}:${fixed(location.longitude, 2)}"

    /** Runs a source call under the engine's deadline; a source never throws out of here. */
    private suspend fun <T> attempt(credits: List<Attribution>, fetch: suspend () -> T): Outcome<T> {
        val problem = try {
            val value = withTimeout(timeout) { fetch() }
            return Outcome.Ok(value, clock.now(), false, credits)
        } catch (failure: SourceException) {
            failure.problem
        } catch (cancelled: CancellationException) {
            // Only cancelling the caller is a cancellation; a source's own timeout or bug is a problem.
            currentCoroutineContext().ensureActive()
            if (cancelled is TimeoutCancellationException) Problem.TIMEOUT else Problem.SOURCE_ERROR
        } catch (_: Exception) {
            Problem.SOURCE_ERROR
        }
        return Outcome.Failed(problem, credits)
    }

    private suspend fun <T> load(
        key: String,
        cache: Cache,
        codec: KSerializer<T>,
        credits: List<Attribution>,
        fetch: suspend () -> T,
    ): Outcome<T> {
        val recordCodec = Record.serializer(codec)
        val generation = store?.let { storage { it.clearGeneration() }.getOrNull() }
        val read = if (store != null && cache != Cache.NetworkOnly) storage { readRecord(store, key, recordCodec) } else null
        val saved = read?.getOrNull()
        if (cache == Cache.PreferFresh && saved != null && age(saved) < FRESH_FOR) return saved.asOutcome(false, credits)
        val outcome = attempt(credits, fetch)
        if (outcome is Outcome.Ok) {
            if (store != null && generation != null) save(store, key, recordCodec, outcome, generation)
            return outcome
        }
        val usable = (cache as? Cache.AllowStale)?.let { allow -> saved?.takeIf { age(it) <= allow.maxAge } }
        return when {
            usable != null -> usable.asOutcome(true, credits)
            read?.isFailure == true -> Outcome.Failed(Problem.STORAGE_ERROR, credits)
            else -> outcome
        }
    }

    private fun age(record: Record<*>): Duration = clock.now() - Instant.fromEpochMilliseconds(record.fetchedAtMillis)

    private fun <T> Record<T>.asOutcome(stale: Boolean, credits: List<Attribution>): Outcome<T> =
        Outcome.Ok(value, Instant.fromEpochMilliseconds(fetchedAtMillis), stale, credits)

    private suspend fun <T> readRecord(backend: MeridianStorageInternals.Backend, key: String, codec: KSerializer<Record<T>>): Record<T>? {
        val bytes = backend.read(key) ?: return null
        return try {
            json.decodeFromString(codec, bytes.decodeToString())
        } catch (broken: IllegalArgumentException) {
            // Delete only the record we inspected. Another engine might have replaced it.
            backend.discard(key, bytes)
            throw IllegalStateException("Stored data failed its integrity check.", broken)
        }
    }

    /** Saving is best effort: a failed write never hides data that was fetched. */
    private suspend fun <T> save(
        backend: MeridianStorageInternals.Backend,
        key: String,
        codec: KSerializer<Record<T>>,
        fetched: Outcome.Ok<T>,
        generation: Long,
    ) {
        // A cancelled call never writes, even if the source already returned.
        currentCoroutineContext().ensureActive()
        val millis = fetched.fetchedAt.toEpochMilliseconds()
        val payload = json.encodeToString(codec, Record(millis, fetched.value)).encodeToByteArray()
        storage { backend.write(key, payload, (fetched.fetchedAt + RETENTION).toEpochMilliseconds(), generation) }
    }

    /** A storage failure is a result, but cancelling the caller still cancels. */
    private suspend fun <R> storage(block: suspend () -> R): Result<R> = try {
        Result.success(block())
    } catch (cancelled: CancellationException) {
        currentCoroutineContext().ensureActive()
        Result.failure(cancelled)
    } catch (failure: Exception) {
        Result.failure(failure)
    }
}
