@file:OptIn(ExperimentalWeatherContractSpike::class)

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
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.WeatherRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OpenMeteoSourceTest {
    private val pauses = mutableListOf<Long>()
    private val requests = mutableListOf<HttpRequestData>()
    private val request = WeatherRequest(GeoCoordinates(19.4326, -99.1332), setOf(WeatherFeature.CURRENT_CONDITIONS))

    private fun source(
        config: OpenMeteoConfig = OpenMeteoConfig(pause = { pauses += it }),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): OpenMeteoSource {
        val engine = MockEngine { r ->
            requests += r
            handler(r)
        }
        return OpenMeteoSource(HttpClient(engine) { followRedirects = false }, FixtureClock(1_000).asWeatherClock(), config)
    }

    private fun MockRequestHandleScope.json(body: String = SyntheticResponses.current()) =
        respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))

    private fun problemOf(outcome: FeatureOutcome): WeatherProblemCode = when (outcome) {
        is FeatureOutcome.Unavailable -> outcome.problems.single().code
        is FeatureOutcome.Failed -> outcome.problems.single().code
        else -> error("Expected a problem outcome.")
    }

    @Test
    fun successSendsRoundedCoordinatesAndOneUserAgent() = runBlocking {
        val s = source { json() }
        assertIs<FeatureOutcome.Available>(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
        val url = requests.single().url.toString()
        assertTrue(url.contains("latitude=19.43") && url.contains("longitude=-99.13"), url)
        assertTrue(url.contains("timeformat=unixtime") && url.contains("wind_speed_unit=ms"))
        assertTrue(!url.contains("forecast_days"))
        assertTrue(requests.single().headers[HttpHeaders.UserAgent]!!.startsWith("Meridian/"))
        s.close()
    }

    @Test
    fun featuresOfOneRequestShareOneHttpCall() = runBlocking {
        val both = WeatherRequest(request.location, setOf(WeatherFeature.CURRENT_CONDITIONS, WeatherFeature.HOURLY_FORECAST))
        val s = source { json() }
        val outcomes = listOf(WeatherFeature.CURRENT_CONDITIONS, WeatherFeature.HOURLY_FORECAST)
            .map { feature -> async { s.fetchFeature(both, feature) } }.awaitAll()
        assertEquals(1, requests.size)
        assertIs<FeatureOutcome.Available>(outcomes[0])
        assertIs<FeatureOutcome.Failed>(outcomes[1]) // synthetic body has no hourly section
        s.close()
    }

    @Test
    fun clientErrorFailsWithoutRetry() = runBlocking {
        val s = source { respond("", HttpStatusCode.BadRequest) }
        assertEquals(WeatherProblemCode.SOURCE_FAILURE, problemOf(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
        assertEquals(1, requests.size)
        s.close()
    }

    @Test
    fun rateLimitHonoursShortRetryAfterThenSucceeds() = runBlocking {
        var calls = 0
        val s = source {
            if (calls++ == 0) respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "3")) else json()
        }
        assertIs<FeatureOutcome.Available>(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
        assertEquals(listOf(3_000L), pauses)
        s.close()
    }

    @Test
    fun rateLimitGivesUpAfterTwoRetriesAsUnavailable() = runBlocking {
        val s = source { respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "60")) }
        val outcome = s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)
        assertIs<FeatureOutcome.Unavailable>(outcome)
        assertEquals(WeatherProblemCode.RATE_LIMITED, problemOf(outcome))
        assertEquals(3, requests.size)
        assertEquals(listOf(1_000L, 2_000L), pauses) // Retry-After above 5 s is ignored
        s.close()
    }

    @Test
    fun serverErrorRetriesOnceThenIsUnavailable() = runBlocking {
        val s = source { respond("", HttpStatusCode.ServiceUnavailable) }
        assertEquals(WeatherProblemCode.SOURCE_UNAVAILABLE, problemOf(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
        assertEquals(2, requests.size)
        s.close()
    }

    @Test
    fun transportErrorRetriesOnceThenFails() = runBlocking {
        val s = source { throw RuntimeException("network down") }
        assertEquals(WeatherProblemCode.TRANSPORT_FAILURE, problemOf(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
        assertEquals(2, requests.size)
        s.close()
    }

    @Test
    fun malformedBodyIsInvalidResponse() = runBlocking {
        val s = source { json("not json") }
        assertEquals(WeatherProblemCode.SOURCE_RESPONSE_INVALID, problemOf(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
        s.close()
    }

    @Test
    fun sameHostRedirectIsFollowedOtherHostIsRefused() = runBlocking {
        var calls = 0
        val ok = source {
            if (calls++ == 0) respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://api.open-meteo.com/v1/forecast?x=1")) else json()
        }
        assertIs<FeatureOutcome.Available>(ok.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
        ok.close()

        val bad = source { respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://evil.example/")) }
        assertEquals(WeatherProblemCode.SOURCE_FAILURE, problemOf(bad.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
        bad.close()
    }

    @Test
    fun budgetExhaustionIsRateLimitedWithoutAnotherCall() = runBlocking {
        val s = source(OpenMeteoConfig(budgetPerMinute = 1.0, budgetPerHour = 100.0, budgetPerDay = 1_000.0, pause = { })) { json() }
        assertIs<FeatureOutcome.Available>(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
        assertEquals(WeatherProblemCode.RATE_LIMITED, problemOf(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
        assertEquals(1, requests.size)
        s.close()
    }
}
