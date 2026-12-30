@file:OptIn(InternalMeridianApi::class)

package io.meridian.accuweather

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.meridian.Cache
import io.meridian.FixtureClock
import io.meridian.ForecastModel
import io.meridian.InternalMeridianApi
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.Outcome
import io.meridian.Problem
import io.meridian.SpyStore
import io.meridian.Storage
import io.meridian.WeatherCondition
import io.meridian.testEngine
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

// Hand-written in the shape of AccuWeather's API reference. These are not recorded responses.
private const val PLACE = """{"Key":"242560","LocalizedName":"Example","TimeZone":{"Name":"America/Mexico_City","GmtOffset":-6.0}}"""

private const val CURRENT = """[{"EpochTime":1700000000,"WeatherIcon":3,"IsDayTime":true,
"Temperature":{"Metric":{"Value":21.5,"Unit":"C","UnitType":17},"Imperial":{"Value":70.7,"Unit":"F","UnitType":18}},
"RealFeelTemperature":{"Metric":{"Value":22.0,"UnitType":17}},"RelativeHumidity":40,"CloudCover":30,"UVIndex":6,
"Precip1hr":{"Metric":{"Value":0.4,"UnitType":3}},
"Wind":{"Direction":{"Degrees":180},"Speed":{"Metric":{"Value":11.1,"UnitType":7}}},
"WindGust":{"Speed":{"Metric":{"Value":24.0,"UnitType":7}}}}]"""

private const val HOURLY = """[{"EpochDateTime":1700003600,"WeatherIcon":18,"IsDaylight":false,
"Temperature":{"Value":19.0,"UnitType":17},"RealFeelTemperature":{"Value":18.0,"UnitType":17},
"Wind":{"Speed":{"Value":9.3,"UnitType":7},"Direction":{"Degrees":90}},"WindGust":{"Speed":{"Value":20.0,"UnitType":7}},
"PrecipitationProbability":70,"TotalLiquid":{"Value":1.2,"UnitType":3},"CloudCover":95,"UVIndex":0}]"""

private const val DAILY = """{"Headline":{"Text":"Example"},"DailyForecasts":[{"Date":"2026-12-30T07:00:00-06:00",
"Sun":{"EpochRise":1700010000,"EpochSet":1700050000},
"Temperature":{"Minimum":{"Value":8.0,"UnitType":17},"Maximum":{"Value":23.0,"UnitType":17}},
"Day":{"Icon":15,"PrecipitationProbability":60,"TotalLiquid":{"Value":2.0,"UnitType":3},
"Wind":{"Speed":{"Value":12.0,"UnitType":7}},"WindGust":{"Speed":{"Value":30.0,"UnitType":7}},"UVIndexFloat":{"Minimum":0.0,"Maximum":7.5}},
"Night":{"Icon":33,"PrecipitationProbability":20,"TotalLiquid":{"Value":0.5,"UnitType":3},
"Wind":{"Speed":{"Value":15.0,"UnitType":7}},"WindGust":{"Speed":{"Value":22.0,"UnitType":7}}}}]}"""

private const val KEY = "secret-test-key-4f9a"

class AccuWeatherSourceTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val clock = FixtureClock(1_000)
    private val mexicoCity = LatLon(19.4326, -99.1332)
    private var status = HttpStatusCode.OK
    private var current = CURRENT
    private var hourly = HOURLY
    private var daily = DAILY

    private val client = HttpClient(
        MockEngine { request ->
            requests += request
            val path = request.url.encodedPath
            val body = when {
                "geoposition" in path -> PLACE
                "currentconditions" in path -> current
                "hourly" in path -> hourly
                else -> daily
            }
            respond(body, status)
        },
    ) { followRedirects = false }

    private val store = SpyStore(clock)

    private fun engine() = testEngine(clock = clock, store = store, accuWeather = AccuWeatherSource(client, KEY))

    private fun Meridian.accu(at: LatLon = mexicoCity, cache: Cache = Cache.NetworkOnly) =
        runBlocking { forecast(at, cache, ForecastModel.ACCUWEATHER) }

    private fun problem(): Problem = assertIs<Outcome.Failed>(engine().accu()).problem

    @Test
    fun mapsTheThreeResponsesAndCreditsOnlyAccuWeather() {
        val outcome = assertIs<Outcome.Ok<io.meridian.Forecast>>(engine().accu())
        assertEquals(listOf(ACCUWEATHER_ATTRIBUTION), outcome.attributions)
        val forecast = outcome.value
        assertEquals("America/Mexico_City", forecast.timeZone)
        val now = forecast.current!!
        assertEquals(21.5, now.temperatureC)
        assertEquals(22.0, now.apparentTemperatureC)
        assertEquals(11.1, now.windKmh)
        assertEquals(24.0, now.gustKmh)
        assertEquals(0.4, now.precipitationMm)
        assertEquals(WeatherCondition.PARTLY_CLOUDY, now.condition)
        val hour = forecast.hourly.single()
        assertEquals(70.0, hour.precipitationProbabilityPercent)
        assertEquals(1.2, hour.precipitationMm)
        assertEquals(WeatherCondition.RAIN_MODERATE, hour.condition)
        val day = forecast.daily.single()
        assertEquals(LocalDate(2026, 12, 30), day.date)
        assertEquals(23.0, day.maxTemperatureC)
        assertEquals(8.0, day.minTemperatureC)
        assertEquals(2.5, day.precipitationMm)
        assertEquals(60.0, day.precipitationProbabilityPercent)
        assertEquals(15.0, day.maxWindKmh)
        assertEquals(30.0, day.maxGustKmh)
        assertEquals(7.5, day.uvIndexMax)
        assertEquals(WeatherCondition.THUNDERSTORM, day.condition)
        assertEquals(Instant.fromEpochSeconds(1_700_010_000), day.sunrise)
    }

    @Test
    fun sendsMetricDetailedRequestsWithTheKeyOnlyInTheHeader() {
        engine().accu()
        assertEquals(4, requests.size)
        assertEquals("19.43,-99.13", requests.first().url.parameters["q"])
        for (request in requests) {
            assertEquals("https", request.url.protocol.name)
            assertEquals("dataservice.accuweather.com", request.url.host)
            assertEquals("Bearer $KEY", request.headers[HttpHeaders.Authorization])
            assertFalse(KEY in request.url.toString())
        }
        for (request in requests.drop(1)) {
            assertEquals("true", request.url.parameters["metric"])
            assertEquals("true", request.url.parameters["details"])
        }
    }

    @Test
    fun theLocationKeyIsLookedUpOncePerRoundedCoordinate() {
        val engine = engine()
        engine.accu()
        engine.accu(LatLon(19.4329, -99.1334))
        assertEquals(1, requests.count { "geoposition" in it.url.encodedPath })
        assertEquals(7, requests.size)
        engine.accu(LatLon(20.6597, -103.3496))
        assertEquals(2, requests.count { "geoposition" in it.url.encodedPath })
    }

    @Test
    fun missingFieldsStayNull() {
        current = """[{"EpochTime":1700000000}]"""
        hourly = """[{"EpochDateTime":1700003600,"WeatherIcon":32,"UVIndex":null}]"""
        daily = """{"DailyForecasts":[{"Date":"2026-12-30T07:00:00-06:00","Day":{"TotalLiquid":{"Value":1.0,"UnitType":3}}}]}"""
        val forecast = assertIs<Outcome.Ok<io.meridian.Forecast>>(engine().accu()).value
        assertNull(forecast.current!!.temperatureC)
        assertNull(forecast.current.condition)
        assertNull(forecast.hourly.single().condition)
        assertNull(forecast.hourly.single().uvIndex)
        assertNull(forecast.daily.single().maxTemperatureC)
        assertNull(forecast.daily.single().precipitationMm) // the night half is missing
        assertNull(forecast.daily.single().sunrise)
    }

    @Test
    fun unusableResponsesAreBadResponses() {
        hourly = "[]"
        assertEquals(Problem.BAD_RESPONSE, problem())
        hourly = """[{"EpochDateTime":1700003600,"Temperature":{"Value":66.0,"UnitType":18}}]"""
        assertEquals(Problem.BAD_RESPONSE, problem())
        hourly = "<html>"
        assertEquals(Problem.BAD_RESPONSE, problem())
    }

    @Test
    fun refusedCallsAreNotRetried() {
        val expected = mapOf(
            HttpStatusCode.Unauthorized to Problem.KEY_REJECTED,
            HttpStatusCode.Forbidden to Problem.KEY_REJECTED,
            HttpStatusCode.TooManyRequests to Problem.RATE_LIMITED,
            HttpStatusCode.ServiceUnavailable to Problem.RATE_LIMITED,
        )
        for ((code, problem) in expected) {
            status = code
            requests.clear()
            assertEquals(problem, problem(), "$code")
            assertEquals(1, requests.size, "$code")
        }
    }

    @Test
    fun noKeyFailsWithoutANetworkCall() {
        for (key in listOf(null, "", "  ")) {
            Meridian.create(Storage.None, client, clock, key).use { engine ->
                val failed = assertIs<Outcome.Failed>(engine.accu())
                assertEquals(Problem.KEY_REJECTED, failed.problem)
                assertEquals(listOf(ACCUWEATHER_ATTRIBUTION), failed.attributions)
            }
        }
        assertTrue(requests.isEmpty())
    }

    @Test
    fun theKeyNeverReachesStorageOrText() {
        val engine = engine()
        val ok = engine.accu()
        val saved = engine.accu(cache = Cache.PreferFresh)
        status = HttpStatusCode.Unauthorized
        val failed = engine.accu()
        assertTrue(store.writes.single().key.startsWith("forecast:ACCUWEATHER:"))
        val texts = store.writes.flatMap { listOf(it.key, it.payload) } + listOf(ok, saved, failed, engine).map { it.toString() }
        for (text in texts) assertFalse(KEY in text, text)
    }

    @Test
    fun blendNeverAsksAccuWeather() {
        status = HttpStatusCode.NotFound
        Meridian.create(Storage.None, client, clock, KEY).use { engine ->
            val outcome = runBlocking { engine.blend(mexicoCity) }
            assertFalse(ACCUWEATHER_ATTRIBUTION in assertIs<Outcome.Failed>(outcome).attributions)
        }
        assertTrue(requests.isNotEmpty())
        for (request in requests) {
            assertTrue("open-meteo" in request.url.host, request.url.host)
            assertNull(request.headers[HttpHeaders.Authorization])
        }
    }
}
