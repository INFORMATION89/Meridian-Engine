@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.alerts

import io.meridian.contractspike.AlertCoverage
import io.meridian.contractspike.AlertRequest
import io.meridian.contractspike.AlertResult
import io.meridian.contractspike.AlertProvider
import io.meridian.contractspike.Attribution
import io.meridian.contractspike.CachePolicy
import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.WeatherClock
import io.meridian.contractspike.WeatherProblem
import io.meridian.contractspike.WeatherProblemCode
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock

internal val SMN_ATTRIBUTION = Attribution(
    text = "Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0",
    url = "https://smn.conagua.gob.mx",
    licence = "CC BY 4.0",
    licenceUrl = "https://creativecommons.org/licenses/by/4.0/",
    changes = "Alerts are filtered to the place and ordered; their text is not altered.",
)

/**
 * Reads SMN's national CAP feed (S4 spec). No location is ever sent: the feed is the same for
 * everyone and the area test runs here. Held in memory only; nothing is written to disk.
 */
internal class SmnAlertService(
    private val http: AlertHttp,
    private val clock: WeatherClock,
    private val feedUrl: String = FEED_URL,
) : AlertProvider {
    private class Cached(val message: CapMessage, val expiresMillis: Long)

    private val lock = Mutex()
    private var feedFetchedAt: Long? = null
    private val messages = linkedMapOf<String, Cached>()
    private val rejected = mutableSetOf<String>()
    private var pendingUrls = emptyList<String>()
    private var live = emptySet<String>()

    override suspend fun alerts(request: AlertRequest): AlertResult {
        val point = LatLon(request.location.latitude, request.location.longitude)
        if (!MexicoBoundary.contains(point)) {
            return AlertResult(
                AlertCoverage.NOT_COVERED, emptyList(), emptyList(), DataFreshness.FRESH, null,
                listOf(SMN_ATTRIBUTION), clock.nowEpochMillis(),
            )
        }
        return lock.withLock { read(request, point) }
    }

    private suspend fun read(request: AlertRequest, point: LatLon): AlertResult {
        val problems = linkedSetOf<WeatherProblemCode>()
        val last = feedFetchedAt
        val pollDue = last == null || clock.nowEpochMillis() - last >= POLL_INTERVAL_MILLIS
        // One deadline covers the whole read: the feed and every message download together.
        val deadline = minOf(request.timeoutMillis ?: DEFAULT_DEADLINE_MILLIS, DEFAULT_DEADLINE_MILLIS)
        var feedOk = !pollDue
        val finished = withTimeoutOrNull(deadline) {
            if (pollDue) feedOk = refreshFeed(deadline, problems)
            if (feedOk) downloadPending(deadline, problems)
        } != null
        if (!finished) problems += WeatherProblemCode.TIMEOUT
        val now = clock.nowEpochMillis()
        var freshness = DataFreshness.FRESH
        if (!feedOk) {
            val allowed = request.cachePolicy == CachePolicy.ALLOW_STALE && last != null &&
                now - last <= request.maxStaleAgeMillis
            if (!allowed) {
                return AlertResult(
                    AlertCoverage.UNKNOWN, emptyList(), problems.map(::WeatherProblem), DataFreshness.FRESH, null,
                    listOf(SMN_ATTRIBUTION), now,
                )
            }
            freshness = DataFreshness.STALE
            problems += WeatherProblemCode.STALE_CACHE_USED
        }
        messages.entries.removeAll { it.value.expiresMillis <= now }
        val assembled = AlertAssembler.assemble(messages.values.map { it.message }, point, request.languageTag, now)
        if (assembled.invalidCount > 0) problems += WeatherProblemCode.SOURCE_RESPONSE_INVALID
        return AlertResult(
            AlertCoverage.COVERED, assembled.alerts, problems.map(::WeatherProblem), freshness, feedFetchedAt,
            listOf(SMN_ATTRIBUTION), clock.nowEpochMillis(),
        )
    }

    /** Reads the feed and works out which messages to download. Returns false only when the feed failed. */
    private suspend fun refreshFeed(deadline: Long, problems: MutableSet<WeatherProblemCode>): Boolean {
        val feed = when (val r = http.get(feedUrl, MAX_FEED_BYTES, deadline)) {
            is AlertHttpResult.Problem -> {
                problems += r.code
                return false
            }
            is AlertHttpResult.Body -> r.text
        }
        val entries = try {
            parseFeed(feed)
        } catch (_: XmlFormatException) {
            problems += WeatherProblemCode.SOURCE_RESPONSE_INVALID
            return false
        }
        val now = clock.nowEpochMillis()
        feedFetchedAt = now
        val recent = entries.filter { it.updatedMillis != null && now - it.updatedMillis <= RECENT_MILLIS }
            .sortedByDescending { it.updatedMillis }
        live = recent.map { it.url }.toSet()
        messages.keys.retainAll(live)
        rejected.retainAll(live)
        pendingUrls = recent.map { it.url }.filter { it !in messages && it !in rejected }
        return true
    }

    /**
     * Downloads up to 20 waiting messages. Each is removed from the waiting list only once it has
     * finished, so a timeout leaves the rest (and the one in flight) waiting for the next read.
     */
    private suspend fun downloadPending(deadline: Long, problems: MutableSet<WeatherProblemCode>) {
        var attempts = 0
        while (pendingUrls.isNotEmpty()) {
            val url = pendingUrls.first()
            if (url !in live || url in messages || url in rejected) {
                pendingUrls = pendingUrls.drop(1)
                continue
            }
            if (attempts >= MAX_DOWNLOADS_PER_READ) {
                problems += WeatherProblemCode.RATE_LIMITED
                return
            }
            attempts++
            when (val r = http.get(url, MAX_MESSAGE_BYTES, deadline)) {
                is AlertHttpResult.Problem -> problems += r.code
                is AlertHttpResult.Body -> try {
                    val message = CapParser.parse(r.text)
                    val expires = message.infos.mapNotNull { it.expiresMillis }.maxOrNull()
                    if (expires == null) {
                        rejected += url
                        problems += WeatherProblemCode.SOURCE_RESPONSE_INVALID
                    } else {
                        messages[url] = Cached(message, expires)
                    }
                } catch (_: CapFormatException) {
                    rejected += url
                    problems += WeatherProblemCode.SOURCE_RESPONSE_INVALID
                }
            }
            pendingUrls = pendingUrls.drop(1)
        }
    }

    private class FeedEntry(val url: String, val updatedMillis: Long?)

    private fun parseFeed(xml: String): List<FeedEntry> {
        val root = MiniXml.parse(xml)
        if (root.name != "feed") throw XmlFormatException("Not an Atom feed.")
        val host = hostOf(feedUrl)
        return root.all("entry").mapNotNull { entry ->
            val href = entry.all("link").firstOrNull { it.attributes["type"] == "application/cap+xml" }
                ?.attributes?.get("href") ?: return@mapNotNull null
            // Only https addresses on the feed's own host are ever requested.
            if (!href.startsWith("https://") || hostOf(href) != host) return@mapNotNull null
            FeedEntry(href, entry.textOf("updated")?.let(CapParser::time))
        }
    }

    private fun hostOf(url: String): String = url.removePrefix("https://").substringBefore('/').substringBefore('?').lowercase()

    companion object {
        const val FEED_URL = "https://smn.conagua.gob.mx/tools/PHP/feedsmn/cap.php"
        const val POLL_INTERVAL_MILLIS = 15 * 60 * 1_000L
        const val RECENT_MILLIS = 7 * 24 * 60 * 60 * 1_000L
        const val MAX_DOWNLOADS_PER_READ = 20
        const val MAX_FEED_BYTES = 2_000_000L
        const val MAX_MESSAGE_BYTES = 2_000_000L
        const val DEFAULT_DEADLINE_MILLIS = 15_000L
    }
}
