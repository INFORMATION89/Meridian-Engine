@file:OptIn(io.meridian.InternalMeridianApi::class)

package io.meridian.alerts

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.meridian.AlertCoverage
import io.meridian.Alerts
import io.meridian.Cache
import io.meridian.FixtureClock
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.SpyStore
import io.meridian.testEngine
import io.meridian.Outcome
import io.meridian.Problem
import io.meridian.Storage
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

class SmnAlertServiceTest {
    private val base = "https://smn.conagua.gob.mx/tools/PHP/feedsmn/FILES/xml_cap/"
    private val start = CapParser.time("2026-12-01T12:00:00-06:00")!!
    private val clock = FixtureClock(start)
    private val mexicoCity = LatLon(19.4326, -99.1332)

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

    private class Server(val feedBody: () -> String, val files: Map<String, String>, val delayMillis: Long = 0) {
        val requested = mutableListOf<String>()
        var failFeed = false
    }

    private fun alerts(server: Server, storage: Storage = Storage.None, store: SpyStore? = null): Meridian {
        val client = HttpClient(MockEngine { request ->
            val url = request.url.toString()
            server.requested += url
            when {
                url == SMN_FEED_URL ->
                    if (server.failFeed) respond("", HttpStatusCode.ServiceUnavailable) else respond(server.feedBody())
                url.startsWith(base) -> {
                    delay(server.delayMillis)
                    server.files[url.removePrefix(base)]?.let { respond(it) } ?: respond("", HttpStatusCode.NotFound)
                }
                else -> error("Unexpected request")
            }
        }) { followRedirects = false }
        return testEngine(clock, storage, alerts = SmnAlertService(client, clock, pause = {}), store = store ?: storage.open(clock))
    }

    private fun Outcome<Alerts>.ok() = assertIs<Outcome.Ok<Alerts>>(this)

    @Test
    fun readsTheFeedOnceInTheWindowAndDownloadsEachMessageOnce() = runBlocking {
        val server = Server({ feed(entry(1), entry(2)) }, mapOf("m1.xml" to CapFixtures.message("a"), "m2.xml" to CapFixtures.message("b", severity = "Severe")))
        alerts(server).use { e ->
            val first = e.alerts(mexicoCity).ok()
            assertEquals(AlertCoverage.COVERED, first.value.coverage)
            assertEquals(listOf("b", "a"), first.value.alerts.map { it.id.identifier })
            assertEquals("Avisos: Servicio Meteorológico Nacional (SMN), CC BY 4.0", first.attributions.single().text)
            assertEquals(3, server.requested.size)
            clock.advanceBy(14 * 60_000)
            e.alerts(mexicoCity)
            assertEquals(3, server.requested.size)
            clock.advanceBy(2 * 60_000)
            assertEquals(2, e.alerts(mexicoCity).ok().value.alerts.size)
            assertEquals(4, server.requested.size) // the feed again, no message twice
        }
    }

    @Test
    fun aLargeRealisticMessageIsAcceptedAndOneOverTheLimitIsSkippedAsInvalid() = runBlocking {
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
        assertTrue(huge.length > 2_000_000)
        val server = Server({ feed(entry(1), entry(2, "2026-12-01T10:00:00-06:00")) }, mapOf("m1.xml" to big, "m2.xml" to huge))
        alerts(server).use { e ->
            assertEquals(listOf("big"), e.alerts(mexicoCity).ok().value.alerts.map { it.id.identifier })
        }
    }

    @Test
    fun noRequestCarriesTheUsersCoordinatesAndOnlySmnIsAsked() = runBlocking {
        val server = Server({ feed(entry(1)) }, mapOf("m1.xml" to CapFixtures.message("a")))
        alerts(server).use { e ->
            e.alerts(mexicoCity, "es")
            assertTrue(server.requested.none { "19.43" in it || "99.13" in it })
            assertTrue(server.requested.all { it == SMN_FEED_URL || it.startsWith(base) })
        }
    }

    @Test
    fun aPlaceOutsideMexicoIsNotCoveredAndNothingIsRequested() = runBlocking {
        val server = Server({ feed(entry(1)) }, emptyMap())
        alerts(server).use { e ->
            val result = e.alerts(LatLon(32.7157, -117.1611)).ok()
            assertEquals(AlertCoverage.NOT_COVERED, result.value.coverage)
            assertTrue(result.value.alerts.isEmpty())
            assertTrue(server.requested.isEmpty())
        }
    }

    @Test
    fun atMostTwentyMessagesPerReadAndTheRestWaitForTheNextRead() = runBlocking {
        val entries = (1..25).map { entry(it, "2026-12-01T${(10 + it / 60).toString().padStart(2, '0')}:${(it % 60).toString().padStart(2, '0')}:00-06:00") }
        val server = Server({ feed(*entries.toTypedArray()) }, (1..25).associate { "m$it.xml" to CapFixtures.message("id$it") })
        alerts(server).use { e ->
            // An incomplete read fails rather than looking complete.
            assertEquals(Problem.RATE_LIMITED, assertIs<Outcome.Failed>(e.alerts(mexicoCity)).problem)
            assertEquals(1 + 20, server.requested.size)
            // The other five wait for the next read, not the next 15-minute feed poll.
            assertEquals(25, e.alerts(mexicoCity).ok().value.alerts.size)
            assertEquals(1 + 20 + 5, server.requested.size)
            assertEquals(1, server.requested.count { it == SMN_FEED_URL })
        }
    }

    @Test
    fun aCancelledReadLeavesTheRemainingMessagesWaitingForTheNextRead() = runBlocking {
        val entries = (1..10).map { entry(it, "2026-12-01T10:${(10 + it).toString().padStart(2, '0')}:00-06:00") }
        val server = Server({ feed(*entries.toTypedArray()) }, (1..10).associate { "m$it.xml" to CapFixtures.message("id$it") }, delayMillis = 300)
        alerts(server).use { e ->
            assertNull(withTimeoutOrNull(1_000) { e.alerts(mexicoCity) })
            val downloaded = server.requested.size - 1
            // 10 messages at 300 ms cannot all finish inside 1,000 ms, and the first always starts.
            assertTrue(downloaded in 1..9, "downloaded $downloaded")
            assertEquals(10, e.alerts(mexicoCity).ok().value.alerts.size)
            assertEquals(1, server.requested.count { it == SMN_FEED_URL })
            assertEquals(10, server.requested.filter { it != SMN_FEED_URL }.toSet().size)
        }
    }

    @Test
    fun entriesOlderThanSevenDaysAndForeignHostsAreNeverFetched() = runBlocking {
        val server = Server(
            { feed(entry(1), entry(2, "2026-11-20T10:00:00-06:00"), Entry("x", "2026-12-01T11:00:00-06:00", "https://evil.example/a.xml")) },
            mapOf("m1.xml" to CapFixtures.message("a")),
        )
        alerts(server).use { e ->
            e.alerts(mexicoCity)
            assertEquals(listOf(SMN_FEED_URL, base + "m1.xml"), server.requested)
        }
    }

    @Test
    fun anHtmlErrorPageInPlaceOfAMessageIsSkippedAndNotRetried() = runBlocking {
        val server = Server({ feed(entry(1), entry(2)) }, mapOf("m1.xml" to CapFixtures.HTML_ERROR, "m2.xml" to CapFixtures.message("b")))
        alerts(server).use { e ->
            assertEquals(listOf("b"), e.alerts(mexicoCity).ok().value.alerts.map { it.id.identifier })
            clock.advanceBy(16 * 60_000)
            server.requested.clear()
            e.alerts(mexicoCity)
            assertEquals(listOf(SMN_FEED_URL), server.requested)
        }
    }

    @Test
    fun aFailedFeedIsAFailureNeverNoAlertsAndASavedCopyServesWithinTheStaleLimit() = runBlocking {
        val server = Server({ feed(entry(1)) }, mapOf("m1.xml" to CapFixtures.message("a")))
        alerts(server, Storage.InMemory).use { e ->
            assertEquals(1, e.alerts(mexicoCity).ok().value.alerts.size)
            clock.advanceBy(20 * 60_000)
            server.failFeed = true
            assertEquals(Problem.SOURCE_ERROR, assertIs<Outcome.Failed>(e.alerts(mexicoCity)).problem)
            val saved = e.alerts(mexicoCity, cache = Cache.AllowStale(1.hours)).ok()
            assertTrue(saved.stale)
            assertEquals(1, saved.value.alerts.size)
            assertEquals(start, saved.fetchedAt.toEpochMilliseconds())
        }
    }

    @Test
    fun savedAlertsCarryNoForecasterNamesAndAreKeyedByRoundedPlaceAndLanguage() = runBlocking {
        val server = Server({ feed(entry(1)) }, mapOf("m1.xml" to CapFixtures.message("a")))
        val store = SpyStore(clock)
        alerts(server, store = store).use { it.alerts(mexicoCity, "es-MX") }
        val (key, payload) = store.writes.single().let { it.key to it.payload }
        assertEquals("alerts:19.43:-99.13:es-mx", key)
        assertTrue("Aviso de lluvias" in payload && "Nombre Inventado" !in payload && "Persona Inventada" !in payload && "forecaster" !in payload)
    }

    @Test
    fun expiredAlertsAreHiddenEvenFromTheSavedCopy() = runBlocking {
        val server = Server({ feed(entry(1)) }, mapOf("m1.xml" to CapFixtures.message("a")))
        alerts(server, Storage.InMemory).use { e ->
            assertEquals(1, e.alerts(mexicoCity).ok().value.alerts.size)
            clock.advanceBy(11 * 3_600_000L) // past the 22:00 expiry
            server.failFeed = true
            val saved = e.alerts(mexicoCity, cache = Cache.AllowStale(24.hours)).ok()
            assertTrue(saved.stale && saved.value.alerts.isEmpty())
        }
    }
}
