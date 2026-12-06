@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.alerts

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.meridian.contractspike.AlertCoverage
import io.meridian.contractspike.AlertRequest
import io.meridian.contractspike.CachePolicy
import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.EngineConfig
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MeridianEngine
import io.meridian.contractspike.WeatherProblemCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SmnAlertServiceTest {
    private val base = "https://smn.conagua.gob.mx/tools/PHP/feedsmn/FILES/xml_cap/"
    private val start = CapParser.time("2026-12-01T12:00:00-06:00")!!
    private val clock = FixtureClock(start)
    private val mexicoCity = AlertRequest(GeoCoordinates(19.4326, -99.1332))

    private class Entry(val file: String, val updated: String, val href: String? = null)

    private fun feed(vararg entries: Entry): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"utf-8\"?><feed xmlns=\"http://www.w3.org/2005/Atom\"><title>t</title>")
        for (e in entries) {
            append("<entry><id>x</id><updated>${e.updated}</updated>")
            append("<link rel=\"alternate\" type=\"application/cap+xml\" href=\"${e.href ?: (base + e.file)}\" /></entry>")
        }
        append("</feed>")
    }

    private fun entry(n: Int, updated: String = "2026-12-01T11:00:00-06:00") = Entry("m$n.xml", updated)

    private class Server(val feedBody: () -> String, val files: Map<String, String>) {
        val requested = mutableListOf<String>()
        var failFeed = false
    }

    private fun client(server: Server) = HttpClient(MockEngine { request ->
        val url = request.url.toString()
        server.requested += url
        when {
            url == SmnAlertService.FEED_URL ->
                if (server.failFeed) respond("", HttpStatusCode.ServiceUnavailable) else respond(server.feedBody())
            url.startsWith(base) -> server.files[url.removePrefix(base)]?.let { respond(it) } ?: respond("", HttpStatusCode.NotFound)
            else -> error("Unexpected request")
        }
    }) { followRedirects = false }

    private fun engine(server: Server) = MeridianEngine.create(EngineConfig(), client(server), clock.asWeatherClock())

    @Test
    fun readsTheFeedOnceInTheWindowAndDownloadsEachMessageOnce() = runBlocking {
        val server = Server({ feed(entry(1), entry(2)) }, mapOf("m1.xml" to CapFixtures.message("a"), "m2.xml" to CapFixtures.message("b", severity = "Severe")))
        engine(server).use { e ->
            val first = e.getAlerts(mexicoCity)
            assertEquals(AlertCoverage.COVERED, first.coverage)
            assertEquals(listOf("b", "a"), first.alerts.map { it.id.identifier })
            assertEquals(3, server.requested.size)
            clock.advanceBy(14 * 60_000)
            e.getAlerts(mexicoCity)
            assertEquals(3, server.requested.size)
            clock.advanceBy(2 * 60_000)
            val later = e.getAlerts(mexicoCity)
            assertEquals(4, server.requested.size) // the feed again, no message twice
            assertEquals(2, later.alerts.size)
        }
    }

    @Test
    fun aLargeRealisticMessageIsAcceptedAndOneOverTheLimitIsReportedInvalid() = runBlocking {
        // Real SMN messages carry polygons with tens of thousands of points: the 2026-12-06 live
        // run saw 280 KB and 476 KB files (S5d). Points along the bottom edge keep the square.
        fun message(points: Int, id: String): String {
            val edge = (0 until points).joinToString(" ") {
                val units = 9_950_000 - 70_000L * it / points // longitude in 1e-5 degrees, west of Greenwich
                "19.00000,-${units / 100_000}.${(units % 100_000).toString().padStart(5, '0')}"
            }
            return CapFixtures.message(id, area = "<areaDesc>Zona grande</areaDesc><polygon>$edge 19.0,-98.8 19.8,-98.8 19.8,-99.5 19.00000,-99.50000</polygon>")
        }
        val big = message(30_000, "big")
        assertTrue(big.length in 500_000..1_900_000, "size ${big.length}")
        val huge = message(120_000, "huge")
        assertTrue(huge.length > SmnAlertService.MAX_MESSAGE_BYTES)
        val server = Server({ feed(entry(1), entry(2, "2026-12-01T10:00:00-06:00")) }, mapOf("m1.xml" to big, "m2.xml" to huge))
        engine(server).use { e ->
            val result = e.getAlerts(mexicoCity)
            assertEquals(AlertCoverage.COVERED, result.coverage)
            assertEquals(listOf("big"), result.alerts.map { it.id.identifier })
            assertEquals(listOf(WeatherProblemCode.SOURCE_RESPONSE_INVALID), result.problems.map { it.code })
        }
    }

    @Test
    fun noRequestCarriesTheUsersCoordinates() = runBlocking {
        val server = Server({ feed(entry(1)) }, mapOf("m1.xml" to CapFixtures.message("a")))
        engine(server).use { e ->
            e.getAlerts(AlertRequest(GeoCoordinates(19.4326, -99.1332), "es"))
            assertTrue(server.requested.none { "19.43" in it || "99.13" in it })
            assertTrue(server.requested.all { it == SmnAlertService.FEED_URL || it.startsWith(base) })
        }
    }

    @Test
    fun aPlaceOutsideMexicoIsNotCoveredAndNothingIsRequested() = runBlocking {
        val server = Server({ feed(entry(1)) }, emptyMap())
        engine(server).use { e ->
            val result = e.getAlerts(AlertRequest(GeoCoordinates(32.7157, -117.1611)))
            assertEquals(AlertCoverage.NOT_COVERED, result.coverage)
            assertTrue(result.alerts.isEmpty())
            assertTrue(server.requested.isEmpty())
            assertEquals("Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0", result.attributions.single().text)
        }
    }

    @Test
    fun atMostTwentyMessagesPerReadAndTheRestWaitForTheNextRead() = runBlocking {
        val entries = (1..25).map { entry(it, "2026-12-01T${(10 + it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}:00-06:00") }
        val server = Server({ feed(*entries.toTypedArray()) }, (1..25).associate { "m$it.xml" to CapFixtures.message("id$it") })
        engine(server).use { e ->
            val first = e.getAlerts(mexicoCity)
            assertEquals(1 + 20, server.requested.size)
            assertTrue(first.problems.any { it.code == WeatherProblemCode.RATE_LIMITED })
            assertEquals(AlertCoverage.COVERED, first.coverage)
            // The other five wait for the next read, not the next 15-minute feed poll.
            val second = e.getAlerts(mexicoCity)
            assertEquals(1 + 20 + 5, server.requested.size)
            assertEquals(1, server.requested.count { it == SmnAlertService.FEED_URL })
            assertTrue(second.problems.none { it.code == WeatherProblemCode.RATE_LIMITED })
            e.getAlerts(mexicoCity)
            assertEquals(1 + 20 + 5, server.requested.size)
        }
    }

    @Test
    fun oneDeadlineCoversTheWholeReadAndTheRestWaitForTheNextRead() = runBlocking {
        val entries = (1..10).map { entry(it, "2026-12-01T10:${(10 + it).toString().padStart(2, '0')}:00-06:00") }
        val server = Server({ feed(*entries.toTypedArray()) }, (1..10).associate { "m$it.xml" to CapFixtures.message("id$it") })
        val slow = HttpClient(MockEngine { request ->
            val url = request.url.toString()
            server.requested += url
            if (url != SmnAlertService.FEED_URL) delay(300) // the feed answers at once, so the first download always starts
            if (url == SmnAlertService.FEED_URL) respond(server.feedBody())
            else respond(server.files.getValue(url.removePrefix(base)))
        }) { followRedirects = false }
        MeridianEngine.create(EngineConfig(), slow, clock.asWeatherClock()).use { e ->
            val first = e.getAlerts(AlertRequest(mexicoCity.location, timeoutMillis = 1_000))
            assertTrue(first.problems.any { it.code == WeatherProblemCode.TIMEOUT })
            assertEquals(AlertCoverage.COVERED, first.coverage)
            val downloaded = server.requested.size - 1
            // 10 messages at 300 ms cannot all finish inside 1,000 ms, and the first always starts.
            assertTrue(downloaded in 1..9, "downloaded $downloaded")
            e.getAlerts(mexicoCity)
            assertEquals(1, server.requested.count { it == SmnAlertService.FEED_URL })
            assertEquals(10, server.requested.filter { it != SmnAlertService.FEED_URL }.toSet().size)
        }
    }

    @Test
    fun entriesOlderThanSevenDaysAndForeignHostsAreNeverFetched() = runBlocking {
        val server = Server(
            { feed(entry(1), entry(2, "2026-11-20T10:00:00-06:00"), Entry("x", "2026-12-01T11:00:00-06:00", "https://evil.example/a.xml")) },
            mapOf("m1.xml" to CapFixtures.message("a")),
        )
        engine(server).use { e ->
            e.getAlerts(mexicoCity)
            assertEquals(listOf(SmnAlertService.FEED_URL, base + "m1.xml"), server.requested)
        }
    }

    @Test
    fun anHtmlErrorPageInPlaceOfAMessageIsReportedAndNotRetried() = runBlocking {
        val server = Server({ feed(entry(1), entry(2)) }, mapOf("m1.xml" to CapFixtures.HTML_ERROR, "m2.xml" to CapFixtures.message("b")))
        engine(server).use { e ->
            val result = e.getAlerts(mexicoCity)
            assertEquals(listOf("b"), result.alerts.map { it.id.identifier })
            assertTrue(result.problems.any { it.code == WeatherProblemCode.SOURCE_RESPONSE_INVALID })
            clock.advanceBy(16 * 60_000)
            server.requested.clear()
            e.getAlerts(mexicoCity)
            assertEquals(listOf(SmnAlertService.FEED_URL), server.requested)
        }
    }

    @Test
    fun aFailedFeedWithNothingSavedIsUnknownNeverNoAlerts() = runBlocking {
        val server = Server({ feed() }, emptyMap()).also { it.failFeed = true }
        engine(server).use { e ->
            val result = e.getAlerts(mexicoCity)
            assertEquals(AlertCoverage.UNKNOWN, result.coverage)
            assertTrue(result.problems.isNotEmpty())
        }
    }

    @Test
    fun aSavedCopyWithinTheStaleLimitIsCoveredAndMarkedStale() = runBlocking {
        val server = Server({ feed(entry(1)) }, mapOf("m1.xml" to CapFixtures.message("a")))
        engine(server).use { e ->
            e.getAlerts(mexicoCity)
            clock.advanceBy(20 * 60_000)
            server.failFeed = true
            val refused = e.getAlerts(mexicoCity)
            assertEquals(AlertCoverage.UNKNOWN, refused.coverage)
            val stale = e.getAlerts(AlertRequest(GeoCoordinates(19.4326, -99.1332), cachePolicy = CachePolicy.ALLOW_STALE, maxStaleAgeMillis = 3_600_000))
            assertEquals(AlertCoverage.COVERED, stale.coverage)
            assertEquals(DataFreshness.STALE, stale.freshness)
            assertEquals(1, stale.alerts.size)
        }
    }

    @Test
    fun expiredAlertsAreHiddenEvenFromTheSavedCopy() = runBlocking {
        val server = Server({ feed(entry(1)) }, mapOf("m1.xml" to CapFixtures.message("a")))
        engine(server).use { e ->
            assertEquals(1, e.getAlerts(mexicoCity).alerts.size)
            clock.advanceBy(11 * 3_600_000L) // past the 22:00 expiry
            server.failFeed = true
            val stale = e.getAlerts(AlertRequest(GeoCoordinates(19.4326, -99.1332), cachePolicy = CachePolicy.ALLOW_STALE, maxStaleAgeMillis = 86_400_000))
            assertTrue(stale.alerts.isEmpty())
        }
    }
}
