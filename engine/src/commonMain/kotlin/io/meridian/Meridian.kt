@file:OptIn(InternalMeridianApi::class)

package io.meridian

import io.ktor.client.HttpClient
import io.meridian.accuweather.ACCUWEATHER_ATTRIBUTION
import io.meridian.accuweather.AccuWeatherSource
import io.meridian.alerts.AlertRoute
import io.meridian.alerts.NWS_ATTRIBUTION
import io.meridian.alerts.NwsAlertService
import io.meridian.alerts.OfficialAlertSources
import io.meridian.alerts.SMN_ATTRIBUTION
import io.meridian.alerts.SmnAlertService
import io.meridian.openmeteo.GEONAMES_ATTRIBUTION
import io.meridian.openmeteo.OPEN_METEO_ATTRIBUTION
import io.meridian.openmeteo.OpenMeteoAirQualitySource
import io.meridian.openmeteo.OpenMeteoBudget
import io.meridian.openmeteo.OpenMeteoGeocoder
import io.meridian.openmeteo.OpenMeteoSource
import io.meridian.openmeteo.createOpenMeteoHttpClient
import io.meridian.openmeteo.airCredits
import io.meridian.openmeteo.fixed
import io.meridian.openmeteo.fromCurrentHour
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.coroutines.ContinuationInterceptor
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** A coordinate pair in degrees. Construction fails for values outside the valid range. */
public data class LatLon(val latitude: Double, val longitude: Double) {
    init {
        require(latitude.isFinite() && latitude in -MAX_LATITUDE..MAX_LATITUDE) { "Latitude must be between -90 and 90 degrees." }
        require(longitude.isFinite() && longitude in -MAX_LONGITUDE..MAX_LONGITUDE) {
            "Longitude must be between -180 and 180 degrees."
        }
    }
}

private const val MAX_LATITUDE = 90.0
private const val MAX_LONGITUDE = 180.0
private const val MAX_QUERY_LENGTH = 100
private const val MAX_RESULTS = 10

public sealed interface Cache {
    /** Always ask the network. */
    public data object NetworkOnly : Cache

    /** Saved data if it is still fresh, else the network. */
    public data object PreferFresh : Cache

    /** The network first; when it fails, saved data up to [maxAge] old (marked stale). */
    public data class AllowStale(val maxAge: Duration) : Cache
}

public sealed interface Outcome<out T : Any> {
    /** [stale] is true when [value] is saved data that was returned because the network failed. */
    public data class Ok<out T : Any>(
        val value: T,
        val fetchedAt: Instant,
        val stale: Boolean,
        val attributions: List<Attribution>,
    ) : Outcome<T>

    public data class Failed(val problem: Problem, val attributions: List<Attribution>) : Outcome<Nothing>
}

public enum class Problem { OFFLINE, TIMEOUT, RATE_LIMITED, SOURCE_ERROR, BAD_RESPONSE, STORAGE_ERROR, KEY_REJECTED }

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

internal interface ForecastSource {
    suspend fun forecast(location: LatLon, model: ForecastModel): Forecast
    suspend fun blend(location: LatLon): Blend
}

internal fun interface AirQualitySource {
    suspend fun airQuality(location: LatLon): AirQuality
}

internal fun interface AlertSource {
    suspend fun alerts(location: LatLon, language: String?): AlertSnapshot

    suspend fun alertsWithTimeout(location: LatLon, language: String?, timeout: Duration): AlertSnapshot =
        withTimeoutOrNull(timeout) { alerts(location, language) } ?: throw SourceException(Problem.TIMEOUT)

    suspend fun routes(location: LatLon): Set<AlertRoute> = setOf(AlertRoute.SMN)
}

@Serializable
internal class AlertSnapshot(
    val coverage: AlertCoverage,
    val alerts: List<OfficialAlert>,
    // Legacy saved alerts have no route metadata and only SMN could have answered.
    val answered: Set<AlertRoute> = if (coverage == AlertCoverage.COVERED) setOf(AlertRoute.SMN) else emptySet(),
    val nwsFreshUntilMillis: Long? = null,
    val nwsFetchedAtMillis: Long? = null,
)

private fun Set<AlertRoute>.credits(): List<Attribution> = map { route ->
    when (route) {
        AlertRoute.SMN -> SMN_ATTRIBUTION
        AlertRoute.NWS -> NWS_ATTRIBUTION
    }
}

internal fun interface Geocoder {
    suspend fun search(query: String, language: String?, limit: Int): List<Place>
}

/** The only failure a source reports; anything else it throws is a bug and becomes SOURCE_ERROR. */
internal class SourceException(val problem: Problem) : Exception(problem.name)

@Serializable
private class Record<T : Any>(val fetchedAtMillis: Long, val value: T)

private const val STORAGE_FAILED = "Storage failed."
private val SOURCE_TIMEOUT = 15.seconds
private val FRESH_FOR = 15.minutes
private val AIR_FRESH_FOR = 1.hours

/** Saved data is kept at most this long, whatever the caller allows. */
private val RETENTION = 7.days
private val LANGUAGE = Regex("[A-Za-z]{2,8}(-[A-Za-z0-9]{1,8})*")
private val json = Json

/**
 * Weather, air quality, place search and official alerts. Creating an engine does no network or disk work.
 * Results never throw for source or storage failures; they are [Outcome.Failed].
 */
@Suppress("LongParameterList") // The sources are separate so each can be faked.
public class Meridian internal constructor(
    private val source: ForecastSource,
    private val alertSource: AlertSource,
    private val geocoder: Geocoder,
    private val store: MeridianStorageInternals.Backend?,
    private val clock: Clock,
    private val accuWeather: AccuWeatherSource? = null,
    private val airSource: AirQualitySource = AirQualitySource { error("no air quality source") },
) : AutoCloseable {
    public companion object {
        /** An engine with Open-Meteo forecasts and place search, SMN alerts for Mexico and NWS alerts for the US. */
        public fun create(storage: Storage = Storage.None): Meridian =
            create(storage, createOpenMeteoHttpClient(), Clock.System)

        /**
         * The same engine, plus [ForecastModel.ACCUWEATHER] with the user's own AccuWeather API key.
         * A blank [accuWeatherKey] leaves it off. The key is held in memory only. When the user
         * removes it, create a new engine and call [clearStoredData].
         */
        public fun create(storage: Storage, accuWeatherKey: String): Meridian =
            create(storage, createOpenMeteoHttpClient(), Clock.System, accuWeatherKey)

        internal fun create(storage: Storage, client: HttpClient, clock: Clock, accuWeatherKey: String? = null): Meridian {
            val budget = OpenMeteoBudget()
            return Meridian(
                OpenMeteoSource(client, clock, budget),
                OfficialAlertSources(SmnAlertService(client, clock), NwsAlertService(client, clock)),
                OpenMeteoGeocoder(client, clock, budget),
                storage.open(clock),
                clock,
                accuWeatherKey?.trim()?.takeIf { it.isNotEmpty() }?.let { AccuWeatherSource(client, it) },
                OpenMeteoAirQualitySource(client, clock, budget),
            ).also { it.release = client::close }
        }
    }

    /** The deadline of one source call; tests shorten it. */
    internal var timeout: Duration = SOURCE_TIMEOUT

    /** Frees what the engine owns (the HTTP client) when it closes. */
    internal var release: () -> Unit = {}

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
    public suspend fun forecast(location: LatLon, cache: Cache = Cache.NetworkOnly, model: ForecastModel = ForecastModel.BEST_MATCH):
        Outcome<Forecast> = running {
        val key = "forecast:" + (if (model == ForecastModel.BEST_MATCH) "" else "${model.name}:") + rounded(location)
        if (model != ForecastModel.ACCUWEATHER) {
            load(key, cache, Forecast.serializer(), listOf(OPEN_METEO_ATTRIBUTION)) { source.forecast(location, model) }
        } else if (accuWeather == null) {
            Outcome.Failed(Problem.KEY_REJECTED, listOf(ACCUWEATHER_ATTRIBUTION))
        } else {
            load(key, cache, Forecast.serializer(), listOf(ACCUWEATHER_ATTRIBUTION)) { accuWeather.forecast(location) }
        }
    }

    /** An equal-weight blend of NOAA GFS Global and ECMWF IFS HRES 9 km (one request) and their spread; never degrades to one model. */
    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun blend(location: LatLon, cache: Cache = Cache.NetworkOnly): Outcome<Blend> = running {
        load("blend:${rounded(location)}", cache, Blend.serializer(), listOf(OPEN_METEO_ATTRIBUTION)) { source.blend(location) }
    }

    /**
     * Modelled air quality from Open-Meteo (CAMS data): the current values and the coming hours.
     * The coordinates, rounded to two decimal places, are sent to `air-quality-api.open-meteo.com`.
     * Saved data is fresh for one hour. Show both attributions, also when the call failed.
     */
    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun airQuality(location: LatLon, cache: Cache = Cache.NetworkOnly): Outcome<AirQuality> = running {
        val outcome = load(
            "air:${rounded(location)}", cache, AirQuality.serializer(), emptyList(),
            isFresh = { age(it) < AIR_FRESH_FOR },
        ) { airSource.airQuality(location) }
        // The Copernicus credit names the year of the data. Saved data can be older than an hour,
        // so its past hours are dropped again.
        when (outcome) {
            is Outcome.Ok -> outcome.copy(value = outcome.value.fromCurrentHour(clock.now()), attributions = airCredits(outcome.fetchedAt))
            is Outcome.Failed -> outcome.copy(attributions = airCredits(clock.now()))
        }
    }

    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun searchPlaces(query: String, language: String? = null, limit: Int = 5): Outcome<List<Place>> {
        val text = query.trim()
        require(text.length in 2..MAX_QUERY_LENGTH) { "A place query must have 2 to 100 characters." }
        require(language == null || LANGUAGE.matches(language)) { "A language tag must be BCP 47." }
        require(limit in 1..MAX_RESULTS) { "Place search must ask for 1 to 10 results." }
        return running { attempt(listOf(GEONAMES_ATTRIBUTION)) { geocoder.search(text, language, limit) } }
    }

    /**
     * Official alerts for a place. For US coverage, including the US–Mexico border, NWS receives
     * the coordinates rounded to two decimal places. Near a warning's edge the rounded point can
     * be on the other side by up to about 0.75 km. Mexico's SMN feed uses local filtering.
     * Outside both regions this returns [AlertCoverage.NOT_COVERED] without a request.
     * If only one of two eligible sources answers, coverage is [AlertCoverage.PARTIAL].
     */
    @Throws(EngineClosedException::class, CancellationException::class)
    public suspend fun alerts(location: LatLon, language: String? = null, cache: Cache = Cache.NetworkOnly): Outcome<Alerts> {
        require(language == null || LANGUAGE.matches(language)) { "A language tag must be BCP 47." }
        return running { loadAlerts(location, language, cache) }
    }

    private suspend fun loadAlerts(location: LatLon, language: String?, cache: Cache): Outcome<Alerts> {
        val routes = alertSource.routes(location)
        if (routes.isEmpty()) return Outcome.Ok(Alerts(AlertCoverage.NOT_COVERED, emptyList()), clock.now(), false, emptyList())
        val baseKey = "alerts:${rounded(location)}:${language?.lowercase().orEmpty()}"
        val key = if (AlertRoute.NWS in routes) "$baseKey:${routes.joinToString("+")}" else baseKey
        val outcome = load(
            key, cache, AlertSnapshot.serializer(), routes.credits(),
            isFresh = { record -> alertsAreFresh(record, routes) },
            fetchedAt = { it.nwsFetchedAtMillis?.let(Instant::fromEpochMilliseconds) },
            deadline = null,
        ) { alertSource.alertsWithTimeout(location, language, timeout) }
        return when (outcome) {
            is Outcome.Failed -> outcome
            is Outcome.Ok -> {
                val snapshot = outcome.value
                val now = clock.now().toEpochMilliseconds()
                val active = snapshot.alerts.filter { it.effectiveAtEpochMillis <= now && it.expiresAtEpochMillis > now }
                Outcome.Ok(Alerts(snapshot.coverage, active), outcome.fetchedAt, outcome.stale, snapshot.answered.credits())
            }
        }
    }

    private fun alertsAreFresh(record: Record<AlertSnapshot>, routes: Set<AlertRoute>): Boolean {
        if (AlertRoute.NWS !in routes) return age(record) < FRESH_FOR
        if (AlertRoute.SMN in routes && age(record) >= FRESH_FOR) return false
        val freshUntil = record.value.nwsFreshUntilMillis ?: return false
        return record.value.coverage == AlertCoverage.COVERED && freshUntil > clock.now().toEpochMilliseconds()
    }

    /**
     * Deletes saved data. Calls already in flight cannot refill the store afterwards, including
     * calls of other engines that share it: the store counts clears and drops older writes.
     */
    @Throws(EngineClosedException::class, CancellationException::class, IllegalStateException::class)
    public suspend fun clearStoredData(): Unit = running {
        storage { store?.clear() }.onFailure { throw IllegalStateException("Stored weather could not be cleared.") }
    }

    private suspend fun <T> running(operation: suspend () -> T): T {
        if (closed.isCompleted) throw EngineClosedException()
        // A child of the engine's job so close can cancel it, on the caller's dispatcher.
        val dispatcher = currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default
        val work = scope.async(dispatcher) { operation() }
        return try {
            work.await()
        } catch (cancelled: CancellationException) {
            throw interrupted(work, cancelled)
        }
    }

    /** What a caller sees when its work was cancelled: its own cancellation, or the engine closing under it. */
    private suspend fun interrupted(work: Deferred<*>, cancelled: CancellationException): Throwable {
        if (!currentCoroutineContext().isActive) {
            work.cancel()
            return cancelled
        }
        return if (closed.isCompleted) EngineClosedException() else cancelled
    }

    private fun rounded(location: LatLon) = "${fixed(location.latitude, 2)}:${fixed(location.longitude, 2)}"

    /** Runs a source call under the engine's deadline; a source never throws out of here. */
    private suspend fun <T : Any> attempt(
        credits: List<Attribution>, deadline: Duration? = timeout, fetch: suspend () -> T,
    ): Outcome<T> {
        val problem = try {
            val value = if (deadline == null) fetch() else withTimeout(deadline) { fetch() }
            return Outcome.Ok(value, clock.now(), false, credits)
        } catch (failure: SourceException) {
            failure.problem
        } catch (_: TimeoutCancellationException) {
            // A source's own timeout is a problem; cancelling the caller is still a cancellation.
            currentCoroutineContext().ensureActive()
            Problem.TIMEOUT
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            Problem.SOURCE_ERROR
        } catch (_: Exception) {
            Problem.SOURCE_ERROR
        }
        return Outcome.Failed(problem, credits)
    }

    // Optional freshness, timestamp and deadline preserve provider-specific alert semantics.
    @Suppress("LongParameterList")
    private suspend fun <T : Any> load(
        key: String,
        cache: Cache,
        codec: KSerializer<T>,
        credits: List<Attribution>,
        isFresh: (Record<T>) -> Boolean = { age(it) < FRESH_FOR },
        fetchedAt: (T) -> Instant? = { null },
        deadline: Duration? = timeout,
        fetch: suspend () -> T,
    ): Outcome<T> {
        val recordCodec = Record.serializer(codec)
        val generation = clearGeneration()
        val read = readSaved(cache, key, recordCodec)
        val saved = read?.getOrNull()
        val fresh = saved?.takeIf { cache == Cache.PreferFresh && isFresh(it) }
        if (fresh != null) return fresh.asOutcome(false, credits)
        return when (val outcome = attempt(credits, deadline, fetch)) {
            is Outcome.Ok -> outcome.copy(fetchedAt = fetchedAt(outcome.value) ?: outcome.fetchedAt)
                .also { save(key, recordCodec, it, generation) }
            is Outcome.Failed -> fallback(outcome, cache, saved, read?.isFailure == true, credits)
        }
    }

    /** The store's clear count, or null when there is no store or it could not say (nothing is saved then). */
    private suspend fun clearGeneration(): Long? = store?.let { backend -> storage { backend.clearGeneration() }.getOrNull() }

    private suspend fun <T : Any> readSaved(cache: Cache, key: String, codec: KSerializer<Record<T>>): Result<Record<T>?>? =
        store?.takeIf { cache != Cache.NetworkOnly }?.let { backend -> storage { readRecord(backend, key, codec) } }

    /** The network failed: saved data within the caller's limit, else the network's problem (or the storage's, if it was the fallback). */
    private fun <T : Any> fallback(failed: Outcome<T>, cache: Cache, saved: Record<T>?, storageFailed: Boolean, credits: List<Attribution>): Outcome<T> {
        val usable = (cache as? Cache.AllowStale)?.let { allow -> saved?.takeIf { age(it) <= allow.maxAge } }
        return when {
            usable != null -> usable.asOutcome(true, credits)
            storageFailed -> Outcome.Failed(Problem.STORAGE_ERROR, credits)
            else -> failed
        }
    }

    private fun age(record: Record<*>): Duration = clock.now() - Instant.fromEpochMilliseconds(record.fetchedAtMillis)

    private fun <T : Any> Record<T>.asOutcome(stale: Boolean, credits: List<Attribution>): Outcome<T> =
        Outcome.Ok(value, Instant.fromEpochMilliseconds(fetchedAtMillis), stale, credits)

    private suspend fun <T : Any> readRecord(backend: MeridianStorageInternals.Backend, key: String, codec: KSerializer<Record<T>>): Record<T>? {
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
    private suspend fun <T : Any> save(key: String, codec: KSerializer<Record<T>>, fetched: Outcome.Ok<T>, generation: Long?) {
        val backend = store ?: return
        if (generation == null) return
        // A cancelled call never writes, even if the source already returned.
        currentCoroutineContext().ensureActive()
        val millis = fetched.fetchedAt.toEpochMilliseconds()
        val payload = json.encodeToString(codec, Record(millis, fetched.value)).encodeToByteArray()
        storage { backend.write(key, payload, (fetched.fetchedAt + RETENTION).toEpochMilliseconds(), generation) }
    }

    /** A storage failure is a result, but cancelling the caller still cancels. */
    private suspend fun <R> storage(block: suspend () -> R): Result<R> = try {
        Result.success(block())
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        Result.failure(IllegalStateException(STORAGE_FAILED))
    } catch (_: Exception) {
        Result.failure(IllegalStateException(STORAGE_FAILED))
    }
}
