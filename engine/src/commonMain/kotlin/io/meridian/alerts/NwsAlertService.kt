package io.meridian.alerts

import io.ktor.client.HttpClient
import io.ktor.http.HttpHeaders
import io.meridian.LatLon
import io.meridian.OfficialAlert
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.SourceHttp
import io.meridian.Attribution
import io.meridian.openmeteo.fixed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

internal val NWS_ATTRIBUTION = Attribution(
    text = "Alerts: US National Weather Service, public domain",
    url = "https://www.weather.gov",
    licence = "Public domain",
    licenceUrl = "https://www.weather.gov/disclaimer",
)

private const val ENDPOINT = "https://api.weather.gov/alerts/active"
private const val MAX_BYTES = 2_000_000L
private const val DECIMALS = 2
private const val BAD_REQUEST = 400
private const val MAX_REQUESTS = 10
private const val MILLIS_PER_SECOND = 1_000
private val POINT_INTERVAL = 2.minutes.inWholeMilliseconds
private val BUDGET_WINDOW = 5.minutes.inWholeMilliseconds

// A new or lifted warning must show within this time, however long NWS says a reply stays fresh.
private val MAX_FRESH_SECONDS = 15.minutes.inWholeSeconds

/** Every outbound attempt, including a retry or redirect, consumes the shared sliding window. */
internal class NwsRequestBudget {
    private val lock = Mutex()
    private val requests = ArrayDeque<Long>()

    suspend fun charge(nowMillis: Long): Boolean = lock.withLock {
        while (requests.firstOrNull()?.let { nowMillis - it >= BUDGET_WINDOW } == true) requests.removeFirst()
        if (requests.size == MAX_REQUESTS) return false
        requests.addLast(nowMillis)
        true
    }
}

private val processBudget = NwsRequestBudget()

internal class NwsAlertService(
    private val client: HttpClient,
    private val clock: Clock,
    private val budget: NwsRequestBudget = processBudget,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    class Answer(val alerts: List<OfficialAlert>, val fetchedAtMillis: Long, val freshUntilMillis: Long)

    private class Cached(val until: Long, val at: Long, val page: NwsAlertPage?, val problem: Problem? = null) {
        fun answer(): Answer {
            if (problem != null) throw SourceException(problem)
            return Answer(checkNotNull(page).alerts, at, until)
        }
    }

    private val lock = Mutex()
    private val cache = mutableMapOf<String, Cached>()

    suspend fun read(location: LatLon): Answer = lock.withLock {
        val lat = pointDecimal(location.latitude)
        val lon = pointDecimal(location.longitude)
        val point = "$lat,$lon"
        val now = nowMillis()
        cache.entries.removeAll { it.value.until <= now }
        cache[point]?.let { return it.answer() }
        fetch(point, Point(lat.toDouble(), lon.toDouble())).answer()
    }

    private suspend fun fetch(point: String, rounded: Point): Cached {
        var startedAt: Long? = null
        val http = SourceHttp(client, pause) {
            val now = nowMillis()
            val allowed = budget.charge(now)
            if (allowed && startedAt == null) {
                startedAt = now
                // Keep a reservation even if this caller is cancelled after sending the request.
                cache[point] = Cached(now + POINT_INTERVAL, now, null, Problem.RATE_LIMITED)
            }
            allowed
        }
        try {
            val reply = http.getReply("$ENDPOINT?point=$point&status=actual", MAX_BYTES, "application/geo+json", readBadRequest = true)
            val page = withContext(Dispatchers.Default) { readPage(reply, rounded) }
            val fetchedAt = nowMillis()
            val until = fetchedAt + freshFor(reply, fetchedAt)
            return Cached(until, fetchedAt, page).also { cache[point] = it }
        } catch (failure: SourceException) {
            remember(point, startedAt, failure.problem)
            throw failure
        } catch (cancelled: CancellationException) {
            // The request went out but no answer came: the place still waits, and the reason is a timeout.
            remember(point, startedAt, Problem.TIMEOUT)
            throw cancelled
        }
    }

    /** Keeps a failed point for the rest of its interval, once its request went out. */
    private fun remember(point: String, startedAt: Long?, problem: Problem) {
        if (startedAt != null) cache[point] = Cached(startedAt + POINT_INTERVAL, startedAt, null, problem)
    }

    private fun readPage(reply: SourceHttp.Reply, rounded: Point): NwsAlertPage {
        val body = checkNotNull(reply.body)
        if (reply.status == BAD_REQUEST) {
            val type = try {
                val obj = Json.parseToJsonElement(body) as? JsonObject
                (obj?.get("type") as? JsonPrimitive)?.contentOrNull
            } catch (_: IllegalArgumentException) {
                null
            }
            // NWS rejects points outside its own footprint. That response cannot certify clear skies.
            val outside = type?.substringAfterLast('/') == "InvalidParameter" && !UsAlertRouting.isOnUsLand(rounded)
            throw SourceException(if (outside) Problem.SOURCE_ERROR else Problem.BAD_RESPONSE)
        }
        return try {
            NwsAlertParser.parse(body)
        } catch (_: NwsFormatException) {
            throw SourceException(Problem.BAD_RESPONSE)
        }
    }

    private fun freshFor(reply: SourceHttp.Reply, fetchedAt: Long): Long {
        val maxAge = reply.headers.getAll(HttpHeaders.CacheControl).orEmpty()
            .flatMap { it.split(',') }
            .firstNotNullOfOrNull {
                val (name, value) = it.trim().split('=', limit = 2).let { parts -> parts[0] to parts.getOrNull(1) }
                value?.trim()?.trim('"')?.toLongOrNull()?.takeIf { name.trim().equals("max-age", ignoreCase = true) }
            } ?: 0L
        val age = reply.headers[HttpHeaders.Age]?.toLongOrNull()?.coerceAtLeast(0) ?: 0L
        val limitSeconds = minOf(MAX_FRESH_SECONDS, (Long.MAX_VALUE - fetchedAt.coerceAtLeast(0)) / MILLIS_PER_SECOND)
        val remainingSeconds = (maxAge.coerceAtLeast(0) - age).coerceIn(0, limitSeconds)
        return maxOf(POINT_INTERVAL, remainingSeconds * MILLIS_PER_SECOND)
    }

    private fun nowMillis(): Long = clock.now().toEpochMilliseconds()

    private fun pointDecimal(value: Double): String = fixed(value, DECIMALS).trimEnd('0').trimEnd('.')
}
