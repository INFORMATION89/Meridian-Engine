@file:OptIn(InternalMeridianApi::class)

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
import io.meridian.AirQuality
import io.meridian.AirQualitySource
import io.meridian.Cache
import io.meridian.EngineClosedException
import io.meridian.FixtureClock
import io.meridian.InternalMeridianApi
import io.meridian.LatLon
import io.meridian.MeridianFixtures
import io.meridian.FixtureScenario
import io.meridian.Meridian
import io.meridian.Outcome
import io.meridian.Pollen
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.SpyStore
import io.meridian.Storage
import io.meridian.testEngine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** 00:00 UTC on 31 December 2026: before every recorded hour, so nothing is dropped. */
private const val BEFORE_ALL = 1_798_675_200_000L

/** 19:30 on 31 December 2026 in Mexico City, the moment of the recording. */
private const val MEXICO_EVENING = 1_798_767_000_000L

/** Index in the recordings that the changed copies touch. */
private const val CHANGED_HOUR = 36

class OpenMeteoAirQualityTest {
    private val requests = mutableListOf<HttpRequestData>()
    private val pauses = mutableListOf<Long>()
    private val mexicoCity = LatLon(19.4326, -99.1332)

    private fun client(handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData) =
        HttpClient(MockEngine { requests += it; handler(it) }) { followRedirects = false }

    private fun source(
        clock: FixtureClock = FixtureClock(BEFORE_ALL),
        budget: OpenMeteoBudget = OpenMeteoBudget(),
        handler: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) = OpenMeteoAirQualitySource(client(handler), clock, budget, pause = { pauses += it })

    private fun problemOf(source: AirQualitySource): Problem =
        assertFailsWith<SourceException> { runBlocking { source.airQuality(mexicoCity) } }.problem

    // ---- parsing ----

    private fun valuesOf(body: String, section: String, key: String): List<Double?> {
        val value = Json.parseToJsonElement(body).jsonObject.getValue(section).jsonObject.getValue(key)
        val list = value as? JsonArray ?: listOf(value)
        return list.map { if (it is JsonNull) null else it.jsonPrimitive.doubleOrNull }
    }

    private fun assertMatchesRecording(body: String) {
        val air = parseAirQuality(body)
        val rows = air.hourly.map {
            listOf(
                it.usAqi, it.europeanAqi, it.pm25, it.pm10, it.ozone, it.nitrogenDioxide, it.sulphurDioxide, it.carbonMonoxide,
            ) + it.pollen.values()
        }
        val now = assertNotNull(air.current).run {
            listOf(usAqi, europeanAqi, pm25, pm10, ozone, nitrogenDioxide, sulphurDioxide, carbonMonoxide) + pollen.values()
        }
        AIR_VARIABLES.forEachIndexed { column, key ->
            assertEquals(valuesOf(body, "hourly", key), rows.map { it[column] }, key)
            assertEquals(valuesOf(body, "current", key).single(), now[column], key)
        }
        assertEquals(120, air.hourly.size)
    }

    private fun Pollen?.values(): List<Double?> =
        if (this == null) List(6) { null } else listOf(alder, birch, grass, mugwort, olive, ragweed)

    @Test
    fun everyValueOfEachRecordedPlaceIsRead() {
        assertMatchesRecording(AirQualityFixtures.MEXICO_CITY)
        assertMatchesRecording(AirQualityFixtures.LOS_ANGELES)
        assertMatchesRecording(AirQualityFixtures.BERLIN)
        assertMatchesRecording(AirQualityFixtures.BERLIN_POLLEN_SEASON)
        val air = parseAirQuality(AirQualityFixtures.MEXICO_CITY)
        assertEquals("America/Mexico_City", air.timeZone)
        assertEquals(85.0, air.current?.usAqi)
        assertEquals(25.0, air.current?.pm25)
    }

    @Test
    fun pollenIsAbsentOutsideEuropeAndPresentInBerlin() {
        for (body in listOf(AirQualityFixtures.MEXICO_CITY, AirQualityFixtures.LOS_ANGELES)) {
            val air = parseAirQuality(body)
            assertFalse(air.hasPollen)
            assertNull(air.current?.pollen)
            assertTrue(air.hourly.all { it.pollen == null })
        }
        // The December recording has only zeros: they are kept, but there is no pollen to show.
        val december = parseAirQuality(AirQualityFixtures.BERLIN)
        assertFalse(december.hasPollen)
        assertEquals(Pollen(0.0, 0.0, 0.0, 0.0, 0.0, 0.0), december.current?.pollen)
        // The season is filled in by hand.
        val season = parseAirQuality(AirQualityFixtures.BERLIN_POLLEN_SEASON)
        assertTrue(season.hasPollen)
        assertEquals(Pollen(1.5, 3.0, 4.5, 6.0, 7.5, 9.0), season.current?.pollen)
        assertNull(season.hourly.last().pollen)
    }

    @Test
    fun nullsStayNullAndInvalidValuesBecomeNull() {
        val nulls = parseAirQuality(AirQualityFixtures.MEXICO_CITY_NULLS).hourly
        assertTrue(nulls.subList(CHANGED_HOUR, CHANGED_HOUR + 3).all { it.pm25 == null && it.pm10 != null })
        assertNotNull(nulls[CHANGED_HOUR - 1].pm25)

        val negative = parseAirQuality(AirQualityFixtures.MEXICO_CITY_NEGATIVE)
        assertNull(negative.current?.pm10)
        assertNull(negative.hourly[CHANGED_HOUR].pm10)

        val high = parseAirQuality(AirQualityFixtures.MEXICO_CITY_AQI_600)
        assertNull(high.current?.usAqi)
        assertNull(high.hourly[CHANGED_HOUR].usAqi)
        assertEquals(600.0, high.hourly[CHANGED_HOUR].europeanAqi)
    }

    @Test
    fun aWrongUnitEmptiesOnlyThatSeries() {
        val air = parseAirQuality(AirQualityFixtures.MEXICO_CITY_WRONG_UNIT)
        assertNull(air.current?.carbonMonoxide)
        assertTrue(air.hourly.all { it.carbonMonoxide == null })
        assertNotNull(air.current?.ozone)
    }

    @Test
    fun aShortArrayMissingTimeOrUnreadableBodyIsABadResponse() {
        val recording = Json.parseToJsonElement(AirQualityFixtures.MEXICO_CITY).jsonObject
        val noTime = JsonObject(recording + ("hourly" to JsonObject(recording.getValue("hourly").jsonObject - "time")))
        val emptyTime = JsonObject(recording + ("hourly" to Json.parseToJsonElement("""{"time":[]}""")))
        val badZone = AirQualityFixtures.MEXICO_CITY.replace("America/Mexico_City", "Nowhere/Nothing")
        for (body in listOf(AirQualityFixtures.MEXICO_CITY_SHORT_ARRAY, noTime.toString(), emptyTime.toString(), badZone, "not json")) {
            assertEquals(Problem.BAD_RESPONSE, assertFailsWith<SourceException> { parseAirQuality(body) }.problem)
        }
    }

    // ---- request, budget and errors ----

    @Test
    fun oneRequestAsksForAllVariablesWithRoundedCoordinates() = runBlocking {
        source { respond(AirQualityFixtures.MEXICO_CITY) }.airQuality(mexicoCity)
        val url = requests.single().url
        assertEquals("air-quality-api.open-meteo.com", url.host)
        assertEquals("/v1/air-quality", url.encodedPath)
        val variables = AIR_VARIABLES.joinToString(",")
        assertEquals(
            mapOf(
                "latitude" to "19.43", "longitude" to "-99.13", "timezone" to "auto", "timeformat" to "unixtime",
                "forecast_days" to "5", "current" to variables, "hourly" to variables,
            ),
            url.parameters.names().associateWith { url.parameters[it] },
        )
        assertEquals(14, AIR_VARIABLES.size)
    }

    @Test
    fun hoursBeforeTheCurrentOneAreDroppedInTheReturnedZone() = runBlocking {
        val air = source(FixtureClock(MEXICO_EVENING)) { respond(AirQualityFixtures.MEXICO_CITY) }.airQuality(mexicoCity)
        val first = air.hourly.first().time.toLocalDateTime(TimeZone.of(air.timeZone))
        assertEquals("2026-12-31T19:00", first.toString())
        assertEquals(101, air.hourly.size)
    }

    @Test
    fun eachRequestTakes2point8FromTheBudgetAndAnExhaustedBudgetSendsNothing() = runBlocking {
        val twice = source(budget = OpenMeteoBudget(perMinute = 5.6)) { respond(AirQualityFixtures.MEXICO_CITY) }
        twice.airQuality(mexicoCity)
        twice.airQuality(mexicoCity)
        assertEquals(Problem.RATE_LIMITED, problemOf(twice))
        assertEquals(2, requests.size)
        assertEquals(Problem.RATE_LIMITED, problemOf(source(budget = OpenMeteoBudget(perMinute = 2.7)) { respond("") }))
        assertEquals(2, requests.size)
    }

    @Test
    fun errorsGiveTheSameProblemsAsForecasts() {
        assertEquals(Problem.SOURCE_ERROR, problemOf(source { respond(AirQualityFixtures.HTTP_400_LATITUDE, HttpStatusCode.BadRequest) }))
        assertEquals(1, requests.size)
        requests.clear()
        val limited = source { respond(RecordedFixtures.HTTP_429_LIMIT, HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "2")) }
        assertEquals(Problem.RATE_LIMITED, problemOf(limited))
        assertEquals(3, requests.size)
        assertEquals(listOf(2_000L, 2_000L), pauses)
        requests.clear()
        assertEquals(Problem.SOURCE_ERROR, problemOf(source { respond("", HttpStatusCode.ServiceUnavailable) }))
        assertEquals(2, requests.size)
        assertEquals(Problem.OFFLINE, problemOf(source { throw RuntimeException("network down") }))
    }

    // ---- saved data, credits, timeout, cancellation and close ----

    @Test
    fun savedDataIsFreshForOneHourFallsBackWhenStaleAndCanBeCleared() = runBlocking {
        val clock = FixtureClock(MEXICO_EVENING)
        var online = true
        val http = client {
            if (online) respond(AirQualityFixtures.MEXICO_CITY) else respond("", HttpStatusCode.ServiceUnavailable)
        }
        Meridian.create(Storage.InMemory, http, clock).use { engine ->
            val first = assertIs<Outcome.Ok<AirQuality>>(engine.airQuality(mexicoCity, Cache.PreferFresh))
            assertEquals(airCredits(first.fetchedAt), first.attributions)
            clock.advanceBy((1.hours - 1.milliseconds).inWholeMilliseconds)
            val saved = assertIs<Outcome.Ok<AirQuality>>(engine.airQuality(mexicoCity, Cache.PreferFresh))
            assertEquals(1, requests.size)
            // 20:29:59 by now, so the 19:00 hour has gone from the saved copy.
            assertEquals(first.value.hourly.drop(1), saved.value.hourly)
            clock.advanceBy(1)
            engine.airQuality(mexicoCity, Cache.PreferFresh)
            assertEquals(2, requests.size)

            online = false
            clock.advanceBy(1.hours.inWholeMilliseconds)
            val stale = assertIs<Outcome.Ok<AirQuality>>(engine.airQuality(mexicoCity, Cache.AllowStale(2.hours)))
            assertTrue(stale.stale)
            assertEquals(airCredits(stale.fetchedAt), stale.attributions)

            engine.clearStoredData()
            // A new minute, so the request budget is not what fails.
            clock.advanceBy(60_000)
            val gone = assertIs<Outcome.Failed>(engine.airQuality(mexicoCity, Cache.AllowStale(2.hours)))
            assertEquals(Problem.SOURCE_ERROR, gone.problem)
            assertEquals(airCredits(clock.now()), gone.attributions)
        }
    }

    @Test
    fun savedDataUsesItsOwnKeyWithRoundedCoordinates() = runBlocking {
        val store = SpyStore(FixtureClock(BEFORE_ALL))
        val source = AirQualitySource { parseAirQuality(AirQualityFixtures.MEXICO_CITY) }
        testEngine(store = store, airQuality = source).use { it.airQuality(mexicoCity) }
        assertEquals("air:19.43:-99.13", store.writes.single().key)
    }

    @Test
    fun aSlowSourceTimesOutAndACancelledOrClosedCallSavesNothing() = runBlocking {
        val store = SpyStore(FixtureClock(BEFORE_ALL))
        var started = CompletableDeferred<Unit>()
        val hanging = AirQualitySource { started.complete(Unit); awaitCancellation() }

        testEngine(store = store, airQuality = hanging, timeout = 20.milliseconds).use {
            val failed = assertIs<Outcome.Failed>(it.airQuality(mexicoCity))
            assertEquals(Problem.TIMEOUT, failed.problem)
            assertEquals(airCredits(Instant.fromEpochMilliseconds(1_000)), failed.attributions)
        }

        val engine = testEngine(store = store, airQuality = hanging)
        started = CompletableDeferred()
        val cancelled = async(start = CoroutineStart.UNDISPATCHED) { engine.airQuality(mexicoCity) }
        started.await()
        cancelled.cancelAndJoin()

        started = CompletableDeferred()
        val closed = async { assertFailsWith<EngineClosedException> { engine.airQuality(mexicoCity) } }
        started.await()
        engine.close()
        closed.await()
        assertFailsWith<EngineClosedException> { engine.airQuality(mexicoCity) }
        assertTrue(store.writes.isEmpty())
    }

    @Test
    fun anAppReadsAirQualityThroughThePublicCallWithBothCreditsAndTheYearOfTheData() = runBlocking {
        // 2027-01-01 01:30 UTC: the credit takes the year in UTC.
        MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(MEXICO_EVENING)).use { engine ->
            val ok = assertIs<Outcome.Ok<AirQuality>>(engine.airQuality(mexicoCity))
            assertEquals(60.0, ok.value.current?.usAqi)
            assertFalse(ok.value.hasPollen)
            val (openMeteo, copernicus) = ok.attributions
            assertEquals("Weather data by Open-Meteo.com", openMeteo.text)
            assertTrue(copernicus.text.startsWith("Contains modified Copernicus Atmosphere Monitoring Service information 2027."))
        }
    }
}
