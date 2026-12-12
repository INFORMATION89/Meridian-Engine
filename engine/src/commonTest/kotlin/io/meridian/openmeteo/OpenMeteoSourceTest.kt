package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.meridian.Cache
import io.meridian.FixtureClock
import io.meridian.Forecast
import io.meridian.ForecastModel
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.Outcome
import io.meridian.Place
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.Storage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

class OpenMeteoSourceTest {
    private val pauses = mutableListOf<Long>()
    private val requests = mutableListOf<HttpRequestData>()
    private val clock = FixtureClock(1_000)
    private val mexicoCity = LatLon(19.4326, -99.1332)
    private val ok = OpenMeteoFixtureBody.forNow(1_700_000_000_000)

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine { requests += it; handler(it) }) { followRedirects = false }

    private fun source(budget: OpenMeteoBudget = OpenMeteoBudget(), handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        OpenMeteoSource(client(handler), clock, budget, pause = { pauses += it })

    private fun problemOf(source: OpenMeteoSource): Problem =
        assertFailsWith<SourceException> { runBlocking { source.forecast(mexicoCity, ForecastModel.BEST_MATCH) } }.problem

    @Test
    fun oneRequestCarriesAllPartsRoundedCoordinatesAndTheUserAgent() = runBlocking {
        source { respond(ok) }.forecast(mexicoCity, ForecastModel.BEST_MATCH)
        val request = requests.single()
        val url = request.url.toString()
        assertTrue("latitude=19.43&" in url && "longitude=-99.13&" in url, url)
        assertTrue("timeformat=unixtime" in url && "wind_speed_unit=ms" in url && "forecast_days=10" in url)
        for (part in listOf("current", "hourly", "daily")) assertNotNullParameter(request, part)
        assertNull(request.url.parameters["models"])
        assertTrue(request.headers[HttpHeaders.UserAgent]!!.startsWith("Meridian/"))
    }

    private fun assertNotNullParameter(request: HttpRequestData, name: String) =
        assertTrue(!request.url.parameters[name].isNullOrBlank(), name)

    @Test
    fun clientErrorFailsWithoutRetry() {
        assertEquals(Problem.SOURCE_ERROR, problemOf(source { respond(RecordedFixtures.HTTP_400_LATITUDE, HttpStatusCode.BadRequest) }))
        assertEquals(1, requests.size)
    }

    @Test
    fun rateLimitHonoursShortRetryAfterThenSucceeds() = runBlocking {
        var calls = 0
        source { if (calls++ == 0) respond(RecordedFixtures.HTTP_429_LIMIT, HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "2")) else respond(ok) }
            .forecast(mexicoCity, ForecastModel.BEST_MATCH)
        assertEquals(listOf(2_000L), pauses)
    }

    @Test
    fun rateLimitGivesUpAfterTwoRetriesAndIgnoresALongRetryAfter() {
        assertEquals(Problem.RATE_LIMITED, problemOf(source { respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "60")) }))
        assertEquals(3, requests.size)
        assertEquals(listOf(1_000L, 2_000L), pauses)
    }

    @Test
    fun serverErrorAndTransportErrorRetryOnceThenFail() {
        assertEquals(Problem.SOURCE_ERROR, problemOf(source { respond("", HttpStatusCode.ServiceUnavailable) }))
        assertEquals(2, requests.size)
        requests.clear()
        assertEquals(Problem.OFFLINE, problemOf(source { throw RuntimeException("network down") }))
        assertEquals(2, requests.size)
    }

    @Test
    fun sameHostRedirectIsFollowedOtherHostIsRefused() = runBlocking {
        var calls = 0
        source { if (calls++ == 0) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://api.open-meteo.com/v1/forecast?x=1")) else respond(ok) }
            .forecast(mexicoCity, ForecastModel.BEST_MATCH)
        assertEquals(2, requests.size)
        assertEquals(Problem.SOURCE_ERROR, problemOf(source { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example/")) }))
    }

    @Test
    fun oversizedAndMalformedBodiesAreBadResponses() {
        val big = respondHeaders(HttpHeaders.ContentLength to (MAX_BODY_BYTES + 1).toString())
        assertEquals(Problem.BAD_RESPONSE, problemOf(source { respond(ok, HttpStatusCode.OK, big) }))
        assertEquals(Problem.BAD_RESPONSE, problemOf(source { respond("not json") }))
    }

    @Test
    fun anEmptyForecastSectionCannotReplaceTheLastValidForecast() = runBlocking {
        val forecast = Json.parseToJsonElement(ok).jsonObject
        val emptySection = Json.parseToJsonElement("""{"time":[]}""")
        for (section in listOf("hourly", "daily")) {
            var response = ok
            Meridian.create(Storage.InMemory, client { respond(response) }, clock).use { engine ->
                val valid = assertIs<Outcome.Ok<Forecast>>(engine.forecast(mexicoCity))
                clock.advanceBy(60_000)
                response = JsonObject(forecast + (section to emptySection)).toString()

                val failure = assertIs<Outcome.Failed>(engine.forecast(mexicoCity), section)
                assertEquals(Problem.BAD_RESPONSE, failure.problem)
                assertEquals(valid.attributions, failure.attributions)
                assertEquals(valid.copy(stale = true), engine.forecast(mexicoCity, Cache.AllowStale(1.hours)))
            }
        }
    }

    private fun respondHeaders(vararg pairs: Pair<String, String>) = headersOf(*pairs.map { it.first to listOf(it.second) }.toTypedArray())

    @Test
    fun forecastAndPlaceSearchShareOneBudgetAndAnExhaustedBudgetMakesNoCall() = runBlocking {
        val budget = OpenMeteoBudget(perMinute = 3.5)
        val c = client { if (it.url.host == GEOCODING_HOST) respond(RecordedFixtures.GEOCODING_EMPTY) else respond(ok) }
        val forecasts = OpenMeteoSource(c, clock, budget)
        val geocoder = OpenMeteoGeocoder(c, clock, budget)
        forecasts.forecast(mexicoCity, ForecastModel.BEST_MATCH)
        assertEquals(Problem.RATE_LIMITED, assertFailsWith<SourceException> { geocoder.search("Mexico City", null, 5) }.problem)
        assertEquals(1, requests.size)
    }

    // ---- place search, with the recorded geocoding responses ----

    private fun geocoder(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        OpenMeteoGeocoder(client(handler), clock, OpenMeteoBudget(), pause = { pauses += it })

    @Test
    fun recordedHitAndNoMatchesAreParsedAndOnlyTheQueryLanguageAndCountAreSent() = runBlocking {
        val geocoder = geocoder { respond(if (it.url.parameters["name"] == "Missing") RecordedFixtures.GEOCODING_EMPTY else RecordedFixtures.GEOCODING_HIT_MEXICO_CITY) }
        val place = geocoder.search("Mexico City", null, 5).single()
        assertEquals(Place("Mexico City", "Mexico City", "Mexico", "MX", LatLon(19.42847, -99.12766), "America/Mexico_City", 12_294_193), place)
        assertEquals(emptyList(), geocoder.search("Missing", null, 5))
        val sent = requests.first().url
        assertEquals(GEOCODING_HOST, sent.host)
        assertEquals(setOf("name", "count", "language", "format"), sent.parameters.names())
        assertEquals("en", sent.parameters["language"])
    }

    @Test
    fun resultsKeepProviderOrderWithTheRequestedLimitAndLanguage() = runBlocking {
        val places = geocoder { respond(RecordedFixtures.GEOCODING_AMBIGUOUS_SPRINGFIELD) }.search("Springfield", "es-MX", 2)
        assertEquals(2, places.size)
        assertEquals("es-mx", requests.single().url.parameters["language"])
        val all = geocoder { respond(RecordedFixtures.GEOCODING_AMBIGUOUS_SPRINGFIELD) }.search("Springfield", null, 10)
        assertEquals(all.take(2), places)
    }

    @Test
    fun invalidCoordinatesAreDroppedAndMalformedResponsesAreBadResponses() = runBlocking {
        val row = RecordedFixtures.GEOCODING_HIT_MEXICO_CITY.substringAfter('[').substringBeforeLast(']')
        val badLatitude = Regex("""("latitude"\s*:\s*)[-0-9.]+""").replace(row) { it.groupValues[1] + "91" }
        assertEquals(listOf("Mexico City"), geocoder { respond("""{"results":[$badLatitude,$row]}""") }.search("x", null, 5).map { it.name })
        for (body in listOf(RecordedFixtures.GEOCODING_HIT_MEXICO_CITY.dropLast(1), """{"error":true,"reason":"x"}""")) {
            assertEquals(Problem.BAD_RESPONSE, assertFailsWith<SourceException> { geocoder { respond(body) }.search("x", null, 5) }.problem)
        }
    }
}
