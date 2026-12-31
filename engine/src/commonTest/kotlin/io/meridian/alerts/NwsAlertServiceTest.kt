@file:OptIn(io.meridian.InternalMeridianApi::class)


package io.meridian.alerts

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.meridian.AlertCoverage
import io.meridian.Alerts
import io.meridian.Cache
import io.meridian.FixtureClock
import io.meridian.LatLon
import io.meridian.Outcome
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.Storage
import io.meridian.testEngine
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class NwsAlertServiceTest {
    private val clock = FixtureClock(1_800_000_000_000L)
    private val budget = NwsRequestBudget()
    private val losAngeles = LatLon(34.0501, -118.2401)
    private val tijuana = LatLon(32.5149, -117.0382)
    private val requests = mutableListOf<String>()
    private var maxAge = "max-age=5"
    private var nwsStatus = HttpStatusCode.OK
    private var nwsBody = """{"type":"FeatureCollection","features":[]}"""
    private var smnStatus = HttpStatusCode.OK
    private var hang = false
    private val client = HttpClient(MockEngine { request ->
        requests += request.url.toString()
        if (request.url.host == "api.weather.gov") {
            if (hang) awaitCancellation()
            assertEquals("application/geo+json", request.headers[HttpHeaders.Accept])
            respond(nwsBody, nwsStatus, headersOf(HttpHeaders.CacheControl, maxAge))
        } else {
            respond("""<feed xmlns="http://www.w3.org/2005/Atom"/>""", smnStatus)
        }
    }) { followRedirects = false }

    private fun service() = NwsAlertService(client, clock, budget, pause = {})

    @Test
    fun pointUsesTwoDecimalsWithoutTrailingZerosAndSharesCooldownAcrossReads() = runBlocking {
        client.use {
            val nws = service()
            List(4) { async { nws.read(LatLon(34.101, -118.199)) } }.awaitAll()
            assertEquals(1, requests.size)
            assertTrue("point=34.1,-118.2" in requests.single() || "point=34.1%2C-118.2" in requests.single())
            assertTrue("status=actual" in requests.single())
            clock.advanceBy(119_999)
            nws.read(LatLon(34.102, -118.201))
            assertEquals(1, requests.size)
            clock.advanceBy(1)
            nws.read(LatLon(34.102, -118.201))
            assertEquals(2, requests.size)
        }
    }

    @Test
    fun honoursLongerProviderFreshness() = runBlocking {
        client.use {
            maxAge = "public, max-age=300"
            val nws = service()
            nws.read(losAngeles)
            clock.advanceBy(299_999)
            nws.read(losAngeles)
            assertEquals(1, requests.size)
            clock.advanceBy(1)
            nws.read(losAngeles)
            assertEquals(2, requests.size)
        }
    }

    @Test
    fun aLongProviderFreshnessIsCappedAtFifteenMinutes() = runBlocking {
        client.use {
            maxAge = "public, max-age=86400"
            val nws = service()
            nws.read(losAngeles)
            clock.advanceBy(15 * 60_000L - 1)
            nws.read(losAngeles)
            assertEquals(1, requests.size)
            clock.advanceBy(1)
            nws.read(losAngeles)
            assertEquals(2, requests.size)
        }
    }

    @Test
    fun capCountsRetriesAndIsSharedAcrossServices() = runBlocking {
        client.use {
            nwsStatus = HttpStatusCode.ServiceUnavailable
            val first = service()
            val second = service()
            repeat(5) { index ->
                assertEquals(Problem.SOURCE_ERROR, assertFailsWith<SourceException> {
                    first.read(LatLon(34.0 + index / 10.0, -118.0))
                }.problem)
            }
            clock.advanceBy(299_999)
            assertEquals(Problem.RATE_LIMITED, assertFailsWith<SourceException> { second.read(losAngeles) }.problem)
            assertEquals(10, requests.size)
            clock.advanceBy(1)
            nwsStatus = HttpStatusCode.OK
            second.read(losAngeles)
            assertEquals(11, requests.size)
        }
    }

    @Test
    fun anUnansweredRequestWaitsOutTheIntervalAsATimeout() = runBlocking {
        client.use {
            val nws = service()
            hang = true
            assertEquals(null, withTimeoutOrNull(100) { nws.read(losAngeles) })
            hang = false
            assertEquals(Problem.TIMEOUT, assertFailsWith<SourceException> { nws.read(losAngeles) }.problem)
            assertEquals(1, requests.size)
            clock.advanceBy(120_000)
            assertEquals(0, nws.read(losAngeles).alerts.size)
        }
    }

    @Test
    fun reportsStatusAndSanitizesFailuresAndCooldown() = runBlocking {
        client.use {
            val nws = service()
            val invalidPoint = """{"type":"https://api.weather.gov/problems/InvalidParameter","detail":"34.05,-118.24"}"""
            nwsBody = invalidPoint
            nwsStatus = HttpStatusCode.BadRequest
            val failure = assertFailsWith<SourceException> { nws.read(losAngeles) }
            assertEquals(Problem.BAD_RESPONSE, failure.problem)
            assertFalse(failure.toString().contains("-118"))
            assertFailsWith<SourceException> { nws.read(losAngeles) }
            assertEquals(1, requests.size)
            assertEquals(Problem.SOURCE_ERROR, assertFailsWith<SourceException> { nws.read(tijuana) }.problem)
            clock.advanceBy(120_000)
            nwsStatus = HttpStatusCode.NotFound
            assertEquals(Problem.SOURCE_ERROR, assertFailsWith<SourceException> { nws.read(losAngeles) }.problem)
            clock.advanceBy(120_000)
            nwsStatus = HttpStatusCode.TooManyRequests
            assertEquals(Problem.RATE_LIMITED, assertFailsWith<SourceException> { nws.read(losAngeles) }.problem)
            clock.advanceBy(120_000)
            nwsBody = "<html>34.05,-118.24</html>"
            nwsStatus = HttpStatusCode.OK
            assertEquals(Problem.BAD_RESPONSE, assertFailsWith<SourceException> { nws.read(losAngeles) }.problem)
        }
    }

    @Test
    fun borderCreditsAndPartialSurviveAStaleSavedRead() = runBlocking {
        client.use {
            val sharedStore = Storage.InMemory.open(clock)
            fun engine() = testEngine(
                clock, store = sharedStore, alerts = OfficialAlertSources(SmnAlertService(client, clock, pause = {}), service()),
            )
            engine().use { meridian ->
                val both = assertIs<Outcome.Ok<Alerts>>(meridian.alerts(tijuana))
                assertEquals(AlertCoverage.COVERED, both.value.coverage)
                assertEquals(setOf(NWS_ATTRIBUTION, SMN_ATTRIBUTION), both.attributions.toSet())
                clock.advanceBy(120_000)
                nwsStatus = HttpStatusCode.BadRequest
                nwsBody = """{"type":"https://api.weather.gov/problems/InvalidParameter"}"""
                val partial = assertIs<Outcome.Ok<Alerts>>(meridian.alerts(tijuana))
                assertEquals(AlertCoverage.PARTIAL, partial.value.coverage)
                assertEquals(listOf(SMN_ATTRIBUTION), partial.attributions)
            }
            smnStatus = HttpStatusCode.ServiceUnavailable
            engine().use { meridian ->
                assertIs<Outcome.Failed>(meridian.alerts(tijuana))
                val saved = assertIs<Outcome.Ok<Alerts>>(meridian.alerts(tijuana, cache = Cache.AllowStale(1.hours)))
                assertTrue(saved.stale)
                assertEquals(AlertCoverage.PARTIAL, saved.value.coverage)
                assertEquals(listOf(SMN_ATTRIBUTION), saved.attributions)
                nwsStatus = HttpStatusCode.OK
                nwsBody = """{"type":"FeatureCollection","features":[]}"""
                clock.advanceBy(120_000)
                val otherPartial = assertIs<Outcome.Ok<Alerts>>(meridian.alerts(tijuana))
                assertEquals(AlertCoverage.PARTIAL, otherPartial.value.coverage)
                assertEquals(listOf(NWS_ATTRIBUTION), otherPartial.attributions)
            }
        }
    }

    @Test
    fun neverSendsMexicoCityOrTorontoToNws() = runBlocking {
        client.use {
            testEngine(clock, alerts = OfficialAlertSources(SmnAlertService(client, clock), service())).use { meridian ->
                assertIs<Outcome.Ok<Alerts>>(meridian.alerts(LatLon(19.43, -99.13)))
                val outside = assertIs<Outcome.Ok<Alerts>>(meridian.alerts(LatLon(43.65, -79.38)))
                assertEquals(AlertCoverage.NOT_COVERED, outside.value.coverage)
                assertTrue(outside.attributions.isEmpty())
                assertEquals(listOf(SMN_FEED_URL), requests)
            }
        }
    }
}
