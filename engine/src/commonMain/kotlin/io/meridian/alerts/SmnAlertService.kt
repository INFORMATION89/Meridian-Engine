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
        var now = clock.nowEpochMillis()
        val last = feedFetchedAt
        var freshness = DataFreshness.FRESH
        var usable = true
        if (last == null || now - last >= POLL_INTERVAL_MILLIS) {
            val deadline = minOf(request.timeoutMillis ?: DEFAULT_DEADLINE_MILLIS, DEFAULT_DEADLINE_MILLIS)
            val refreshed = refresh(deadline, problems)
            now = clock.nowEpochMillis()
            if (!refreshed && last != null && now - last < POLL_INTERVAL_MILLIS) {
                // The window is still open: the copy we hold is current enough.
            } else if (!refreshed) {
                val allowed = request.cachePolicy == CachePolicy.ALLOW_STALE && last != null &&
                    now - last <= request.maxStaleAgeMillis
                if (allowed) {
                    freshness = DataFreshness.STALE
                    problems += WeatherProblemCode.STALE_CACHE_USED
                } else {
                    usable = false
                }
            }
        }
        if (!usable) {
            return AlertResult(
                AlertCoverage.UNKNOWN, emptyList(), problems.map(::WeatherProblem), DataFreshness.FRESH, null,
                listOf(SMN_ATTRIBUTION), clock.nowEpochMillis(),
            )
        }
        messages.entries.removeAll { it.value.expiresMillis <= now }
        val assembled = AlertAssembler.assemble(messages.values.map { it.message }, point, request.languageTag, now)
        if (assembled.invalidCount > 0) problems += WeatherProblemCode.SOURCE_RESPONSE_INVALID
        return AlertResult(
            AlertCoverage.COVERED, assembled.alerts, problems.map(::WeatherProblem), freshness, feedFetchedAt,
            listOf(SMN_ATTRIBUTION), clock.nowEpochMillis(),
        )
    }

    /** Reads the feed and downloads new messages. Returns false only when the feed itself failed. */
    private suspend fun refresh(deadline: Long, problems: MutableSet<WeatherProblemCode>): Boolean {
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
        val live = recent.map { it.url }.toSet()
        messages.keys.retainAll(live)
        rejected.retainAll(live)
        val wanted = recent.map { it.url }.filter { it !in messages && it !in rejected }
        val batch = wanted.take(MAX_DOWNLOADS_PER_READ)
        pendingUrls = wanted.drop(MAX_DOWNLOADS_PER_READ)
        if (pendingUrls.isNotEmpty()) problems += WeatherProblemCode.RATE_LIMITED
        for (url in batch) {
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
        }
        return true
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
        const val MAX_MESSAGE_BYTES = 256_000L
        const val DEFAULT_DEADLINE_MILLIS = 15_000L
    }
}
