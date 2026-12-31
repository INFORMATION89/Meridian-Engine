package io.meridian.alerts

import io.ktor.client.HttpClient
import io.meridian.AlertCoverage
import io.meridian.AlertSource
import io.meridian.Alerts
import io.meridian.AlertSnapshot
import io.meridian.Attribution
import io.meridian.LatLon
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.SourceHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Clock

internal val SMN_ATTRIBUTION = Attribution(
    text = "Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0",
    url = "https://smn.conagua.gob.mx",
    licence = "CC BY 4.0",
    licenceUrl = "https://creativecommons.org/licenses/by/4.0/",
)

internal const val SMN_FEED_URL = "https://smn.conagua.gob.mx/tools/PHP/feedsmn/cap.php"
private const val POLL_INTERVAL_MILLIS = 15 * 60 * 1_000L
private const val RECENT_MILLIS = 7 * 24 * 60 * 60 * 1_000L
private const val MAX_DOWNLOADS_PER_READ = 20
private const val MAX_DOWNLOAD_FAILURES = 3
private const val MAX_BYTES = 2_000_000L
private const val ACCEPT = "application/atom+xml, application/cap+xml, application/xml"

/**
 * Reads SMN's national CAP feed (S4 spec). No location is ever sent: the feed is the same for
 * everyone and the area test runs here. Held in memory only; saved copies are the engine's.
 * An incomplete read (a download failed, or more than 20 new messages) fails instead of
 * returning a list that looks complete; the next read continues where this one stopped.
 */
internal class SmnAlertService(
    client: HttpClient,
    private val clock: Clock,
    pause: suspend (Long) -> Unit = { delay(it) },
    private val feedUrl: String = SMN_FEED_URL,
) : AlertSource {
    private class Cached(val message: CapMessage, val expiresMillis: Long)

    private val http = SourceHttp(client, pause)
    private val lock = Mutex()
    private var feedFetchedAt: Long? = null
    private val messages = linkedMapOf<String, Cached>()
    private val rejected = mutableSetOf<String>()
    private val failures = mutableMapOf<String, Int>()
    private var pendingUrls = emptyList<String>()

    override suspend fun alerts(location: LatLon, language: String?): AlertSnapshot {
        val point = Point(location.latitude, location.longitude)
        if (!withContext(Dispatchers.Default) { MexicoBoundary.contains(point) }) {
            return AlertSnapshot(AlertCoverage.NOT_COVERED, emptyList())
        }
        val result = coveredAlerts(point, language)
        return AlertSnapshot(result.coverage, result.alerts)
    }

    suspend fun coveredAlerts(point: Point, language: String?): Alerts = lock.withLock { read(point, language) }

    private suspend fun read(point: Point, language: String?): Alerts {
        val last = feedFetchedAt
        if (last == null || now() - last >= POLL_INTERVAL_MILLIS) refreshFeed()
        downloadPending()
        messages.entries.removeAll { it.value.expiresMillis <= now() }
        val held = messages.values.map { it.message }
        val at = now()
        val assembled = withContext(Dispatchers.Default) { AlertAssembler.assemble(held, point, language, at) }
        return Alerts(AlertCoverage.COVERED, assembled.alerts)
    }

    private fun now(): Long = clock.now().toEpochMilliseconds()

    /** Reads the feed and works out which messages to download. */
    private suspend fun refreshFeed() {
        val entries = try {
            val body = http.get(feedUrl, MAX_BYTES, ACCEPT)
            withContext(Dispatchers.Default) { parseFeed(body) }
        } catch (_: XmlFormatException) {
            throw SourceException(Problem.BAD_RESPONSE)
        }
        val fetchedAt = now()
        feedFetchedAt = fetchedAt
        val recent = entries.filter { it.updatedMillis != null && fetchedAt - it.updatedMillis <= RECENT_MILLIS }
            .sortedByDescending { it.updatedMillis }
        val live = recent.map { it.url }.toSet()
        messages.keys.retainAll(live)
        rejected.retainAll(live)
        failures.keys.retainAll(live)
        pendingUrls = live.filter { it !in messages && it !in rejected }
    }

    /**
     * Downloads up to 20 waiting messages. A message leaves the waiting list only once it has
     * finished, so a failure or timeout leaves it (and the rest) waiting for the next read.
     */
    private suspend fun downloadPending() {
        var attempts = 0
        while (pendingUrls.isNotEmpty()) {
            if (attempts++ >= MAX_DOWNLOADS_PER_READ) throw SourceException(Problem.RATE_LIMITED)
            download(pendingUrls.first())
            pendingUrls = pendingUrls.drop(1)
        }
    }

    private suspend fun download(url: String) {
        try {
            val body = http.get(url, MAX_BYTES, ACCEPT)
            accept(url, withContext(Dispatchers.Default) { CapParser.parse(body) })
        } catch (_: CapFormatException) {
            rejected += url
        } catch (failure: SourceException) {
            // An unusable message is skipped for good; a failed download is retried a few times.
            val unusable = failure.problem == Problem.BAD_RESPONSE
            val count = (failures[url] ?: 0) + 1
            failures[url] = count
            if (unusable || count >= MAX_DOWNLOAD_FAILURES) rejected += url
            if (!unusable) throw failure
        }
    }

    /** A message without an expiry is unusable, never given an estimate. */
    private fun accept(url: String, message: CapMessage) {
        val expires = message.infos.mapNotNull { it.expiresMillis }.maxOrNull()
        if (expires == null) rejected += url else messages[url] = Cached(message, expires)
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
}
