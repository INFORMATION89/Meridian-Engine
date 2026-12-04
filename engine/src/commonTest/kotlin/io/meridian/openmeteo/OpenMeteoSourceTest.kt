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
import io.meridian.contractspike.MissingReason
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.WeatherContractEngine
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.WeatherRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenMeteoSourceTest {
    private val pauses = mutableListOf<Long>()
    private val requests = mutableListOf<HttpRequestData>()
    private val request = WeatherRequest(GeoCoordinates(19.4326, -99.1332), setOf(WeatherFeature.CURRENT_CONDITIONS))

    private fun source(
        config: OpenMeteoConfig = OpenMeteoConfig(pause = { pauses += it }),
        budget: OpenMeteoBudget = OpenMeteoBudget(config.budgetPerMinute, config.budgetPerHour, config.budgetPerDay),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ): OpenMeteoSource {
        val engine = MockEngine { r ->
            requests += r
            handler(r)
        }
        return OpenMeteoSource(HttpClient(engine) { followRedirects = false }, FixtureClock(1_000).asWeatherClock(), config, budget = budget)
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
        assertNull(requests.single().url.parameters["models"])
        assertTrue(requests.single().headers[HttpHeaders.UserAgent]!!.startsWith("Meridian/"))
        s.close()
    }

    @Test
    fun namedModelsReturnSeparateForecastsFromRecordedMexicoCityResponses() = runBlocking {
        val recordings = mapOf(
            OpenMeteoModel.GFS_GLOBAL to RecordedFixtures.MEXICO_CITY_GFS_GLOBAL,
            OpenMeteoModel.IFS_HRES to RecordedFixtures.MEXICO_CITY_IFS_HRES,
        )
        val hourlyTemperatures = mutableListOf<Double>()
        val budget = OpenMeteoBudget()
        for ((model, recording) in recordings) {
            val named = source(OpenMeteoConfig(model = model), budget) { json(recording) }
            val engine = WeatherContractEngine(named, FixtureClock(1_000).asWeatherClock())
            try {
                val outcomes = WeatherFeature.entries.associateWith { feature ->
                    val forecast = WeatherRequest(request.location, setOf(feature))
                    engine.fetch(forecast).outcomes.getValue(feature)
                }
                val current = assertIs<FeatureOutcome.Available>(outcomes[WeatherFeature.CURRENT_CONDITIONS]).data
                assertEquals(9, current.series.size)
                val hourly = assertIs<FeatureOutcome.Available>(outcomes[WeatherFeature.HOURLY_FORECAST]).data
                assertEquals("America/Mexico_City", hourly.timeZone?.id)
                val temperature = hourly.series.single { it.quantity == Quantity.AIR_TEMPERATURE }.samples
                val precipitation = hourly.series.single { it.quantity == Quantity.PRECIPITATION_AMOUNT }.samples
                assertEquals(240, temperature.size)
                assertEquals(240, precipitation.size)
                val expected = (MiniJson.parse(recording) as Map<*, *>)["hourly"] as Map<*, *>
                assertEquals((expected["temperature_2m"] as List<*>).first(), assertIs<SampleValue.Present>(temperature.first().value).value)
                assertEquals((expected["precipitation"] as List<*>).first(), assertIs<SampleValue.Present>(precipitation.first().value).value)
                hourlyTemperatures += assertIs<SampleValue.Present>(temperature.first().value).value
                val rainTime = assertIs<ValidTime.Interval>(precipitation.first().validTime)
                assertEquals(3_600_000L, rainTime.endEpochMillis - rainTime.startEpochMillis)
                assertEquals(assertIs<ValidTime.At>(temperature.first().validTime).epochMillis, rainTime.endEpochMillis)
                for (sample in temperature + precipitation) {
                    assertEquals("open-meteo", sample.provenance.source?.providerId)
                    assertEquals(model.productId, sample.provenance.source?.productId)
                    assertNull(sample.provenance.nativeResolution?.timeStepMillis)
                    assertTrue(sample.provenance.nativeResolution?.gridCell != null)
                    assertNull(sample.provenance.issuedAtEpochMillis)
                }
                val probability = hourly.series.single { it.quantity == Quantity.PRECIPITATION_PROBABILITY }.samples.first()
                assertIs<SampleValue.Present>(probability.value)
                assertEquals("open-meteo", probability.provenance.source?.providerId)
                assertNull(probability.provenance.source?.productId)
                val daily = assertIs<FeatureOutcome.Available>(outcomes[WeatherFeature.DAILY_FORECAST]).data
                val uv = daily.series.single { it.quantity == Quantity.UV_INDEX }.samples
                assertEquals(10, uv.size)
                assertIs<ValidTime.LocalDay>(uv.first().validTime)
                if (model == OpenMeteoModel.IFS_HRES) {
                    assertTrue(uv.all { (it.value as? SampleValue.Missing)?.reason == MissingReason.NOT_PROVIDED })
                } else {
                    assertIs<SampleValue.Present>(uv.first().value)
                }
            } finally {
                engine.close()
            }
        }
        assertEquals(
            listOf("ncep_gfs_global", "ecmwf_ifs").flatMap { model -> List(3) { model } },
            requests.map { it.url.parameters["models"] },
        )
        assertTrue(requests.filter { it.url.parameters["current"] == null }.all { it.url.parameters["forecast_days"] == "10" })
        assertEquals(2, hourlyTemperatures.distinct().size)
    }

    @Test
    fun namedModelsDrawFromTheSameBudget() = runBlocking {
        val budget = OpenMeteoBudget(perMinute = 1.0)
        val gfs = source(OpenMeteoConfig(model = OpenMeteoModel.GFS_GLOBAL), budget) { json() }
        val ifs = source(OpenMeteoConfig(model = OpenMeteoModel.IFS_HRES), budget) { json() }
        try {
            assertIs<FeatureOutcome.Available>(gfs.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
            assertEquals(WeatherProblemCode.RATE_LIMITED, problemOf(ifs.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
            assertEquals("ncep_gfs_global", requests.single().url.parameters["models"])
        } finally {
            gfs.close()
            ifs.close()
        }
    }

    @Test
    fun aRedirectCannotDropAnExplicitModel() = runBlocking {
        val named = source(OpenMeteoConfig(model = OpenMeteoModel.IFS_HRES)) {
            respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "https://api.open-meteo.com/v1/forecast?x=1"))
        }
        try {
            assertEquals(WeatherProblemCode.SOURCE_FAILURE, problemOf(named.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS)))
            assertEquals(1, requests.size)
        } finally {
            named.close()
        }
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
