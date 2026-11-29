@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MissingReason
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.WeatherRequest
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Offline tests on responses recorded from the live Open-Meteo API (docs/fixtures/open-meteo/README.md).
 * Cases the live service did not produce (nulls, wrong unit, unknown code, short array) are made by
 * changing a recorded response; each such test says so.
 */
class RecordedFixtureTest {
    private val hour = 3_600_000L

    private fun root(json: String) = MiniJson.parse(json) as Map<*, *>

    private fun parse(json: String, feature: WeatherFeature) = OpenMeteoParser.parse(root(json), feature, 1_000L)

    private fun dataOf(outcome: FeatureOutcome): FeatureData = when (outcome) {
        is FeatureOutcome.Available -> outcome.data
        is FeatureOutcome.Partial -> outcome.data
        else -> error("Expected data, got $outcome")
    }

    private fun samplesOf(data: FeatureData, q: Quantity) = data.series.first { it.quantity == q }.samples

    private val cities = listOf(
        Triple(RecordedFixtures.MEXICO_CITY, "America/Mexico_City", "Mexico City"),
        Triple(RecordedFixtures.NEW_YORK, "America/New_York", "New York"),
        Triple(RecordedFixtures.SYDNEY, "Australia/Sydney", "Sydney"),
        Triple(RecordedFixtures.TROMSO, "Europe/Oslo", "Tromso"),
    )

    @Test
    fun everyRecordedCityParsesCleanlyForAllThreeFeatures() {
        for ((json, zone, name) in cities) {
            val current = dataOf(assertIs<FeatureOutcome.Available>(parse(json, WeatherFeature.CURRENT_CONDITIONS), name))
            assertEquals(9, current.series.size, name)
            assertEquals(zone, current.timeZone?.id, name)
            val hourly = dataOf(assertIs<FeatureOutcome.Available>(parse(json, WeatherFeature.HOURLY_FORECAST), name))
            assertEquals(11, hourly.series.size, name)
            assertTrue(hourly.series.all { it.samples.size == 240 }, name)
            val daily = dataOf(assertIs<FeatureOutcome.Available>(parse(json, WeatherFeature.DAILY_FORECAST), name))
            assertEquals(8, daily.series.size, name)
            assertTrue(daily.series.all { it.samples.size == 10 }, name)
        }
    }

    @Test
    fun hourlyUnitConversionsMatchTheRecordedRawValues() {
        val json = RecordedFixtures.MEXICO_CITY
        val hourlyRaw = root(json)["hourly"] as Map<*, *>
        val data = dataOf(parse(json, WeatherFeature.HOURLY_FORECAST))
        for ((key, quantity) in listOf(
            "relative_humidity_2m" to Quantity.RELATIVE_HUMIDITY,
            "cloud_cover" to Quantity.CLOUD_COVER,
            "precipitation_probability" to Quantity.PRECIPITATION_PROBABILITY,
        )) {
            val raw = hourlyRaw[key] as List<*>
            val samples = samplesOf(data, quantity)
            samples.forEachIndexed { i, s ->
                assertEquals((raw[i] as Double) / 100.0, assertIs<SampleValue.Present>(s.value).value, 1e-9, "$key[$i]")
            }
        }
        // Metres per second and millimetres pass through unchanged.
        val wind = hourlyRaw["wind_speed_10m"] as List<*>
        samplesOf(data, Quantity.WIND_SPEED).forEachIndexed { i, s ->
            assertEquals(wind[i] as Double, assertIs<SampleValue.Present>(s.value).value, 0.0)
        }
    }

    @Test
    fun hourlyTimesAreContiguousAcrossBerlinsEndOfSummerTime() {
        val data = dataOf(parse(RecordedFixtures.BERLIN_DST_PAST35, WeatherFeature.HOURLY_FORECAST))
        val ends = samplesOf(data, Quantity.AIR_TEMPERATURE).map { assertIs<ValidTime.At>(it.validTime).epochMillis }
        assertEquals(864, ends.size)
        for (i in 1 until ends.size) assertEquals(hour, ends[i] - ends[i - 1], "gap at $i")
        val precipitation = samplesOf(data, Quantity.PRECIPITATION_AMOUNT).map { assertIs<ValidTime.Interval>(it.validTime) }
        assertTrue(precipitation.all { it.endEpochMillis - it.startEpochMillis == hour })
    }

    @Test
    fun berlinsDstDayHas25HoursAndTheDaysAroundItHave24() {
        val data = dataOf(parse(RecordedFixtures.BERLIN_DST_PAST35, WeatherFeature.DAILY_FORECAST))
        val days = samplesOf(data, Quantity.WEATHER_CODE).map { assertIs<ValidTime.LocalDay>(it.validTime) }
        assertEquals(36, days.size)
        val first = days.first()
        assertEquals(Triple(2026, 10, 25), Triple(first.date.year, first.date.month, first.date.day))
        assertEquals(25L, (first.endEpochMillis - first.startEpochMillis) / hour)
        assertTrue(days.drop(1).all { (it.endEpochMillis - it.startEpochMillis) / hour == 24L })
        // The hours of the long day, counted from the hourly series, agree with the daily bounds.
        val hourly = dataOf(parse(RecordedFixtures.BERLIN_DST_PAST35, WeatherFeature.HOURLY_FORECAST))
        val hoursInFirstDay = samplesOf(hourly, Quantity.AIR_TEMPERATURE).count {
            val t = assertIs<ValidTime.At>(it.validTime).epochMillis
            t >= first.startEpochMillis && t < first.endEpochMillis
        }
        // The recording's hourly series starts at 01:00 local (Open-Meteo's fixed offset), so the
        // 25-hour day holds 24 recorded hours: 01:00 CEST to 23:00 CET with 02:00 occurring twice.
        assertEquals(24, hoursInFirstDay)
    }

    @Test
    fun dailyDatesFollowThePlacesZoneNotUtc() {
        // Recorded at 17:27 UTC on 29 Nov 2026: already 30 Nov in Sydney, still 29 Nov in Mexico City.
        val sydney = dataOf(parse(RecordedFixtures.SYDNEY, WeatherFeature.DAILY_FORECAST))
        val day = assertIs<ValidTime.LocalDay>(samplesOf(sydney, Quantity.WEATHER_CODE).first().validTime)
        assertEquals(Triple(2026, 11, 30), Triple(day.date.year, day.date.month, day.date.day))
        val mexico = dataOf(parse(RecordedFixtures.MEXICO_CITY, WeatherFeature.DAILY_FORECAST))
        val mday = assertIs<ValidTime.LocalDay>(samplesOf(mexico, Quantity.WEATHER_CODE).first().validTime)
        assertEquals(Triple(2026, 11, 29), Triple(mday.date.year, mday.date.month, mday.date.day))
    }

    @Test
    fun polarNightRecordingKeepsDaylightAtZero() {
        // Tromso, 29 Nov 2026 (not June: see the fixture README).
        val data = dataOf(parse(RecordedFixtures.TROMSO, WeatherFeature.HOURLY_FORECAST))
        val firstDay = samplesOf(data, Quantity.DAYLIGHT).take(24)
        assertTrue(firstDay.all { assertIs<SampleValue.Present>(it.value).value == 0.0 })
    }

    @Test
    fun everyWeatherCodeInTheTableIsAcceptedAndOthersAreInvalid() {
        val valid = listOf(
            0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77,
            80, 81, 82, 85, 86, 95, 96, 97, 99,
        )
        for (code in valid) {
            val outcome = parse(SyntheticResponses.current(mapOf("weather_code" to "$code")), WeatherFeature.CURRENT_CONDITIONS)
            assertIs<FeatureOutcome.Available>(outcome, "code $code")
        }
        for (code in listOf("4", "44", "98", "100", "-1", "1.5")) {
            val outcome = parse(SyntheticResponses.current(mapOf("weather_code" to code)), WeatherFeature.CURRENT_CONDITIONS)
            val partial = assertIs<FeatureOutcome.Partial>(outcome, "code $code")
            val value = samplesOf(partial.data, Quantity.WEATHER_CODE).single().value
            assertEquals(MissingReason.INVALID_AT_SOURCE, assertIs<SampleValue.Missing>(value).reason)
        }
    }

    @Test
    fun rangesAreEnforcedPerQuantity() {
        val rejected = listOf(
            "relative_humidity_2m" to "101", "relative_humidity_2m" to "-1", "wind_direction_10m" to "361",
            "wind_speed_10m" to "-0.1", "wind_gusts_10m" to "-0.1", "precipitation" to "-0.1",
            "is_day" to "2", "is_day" to "0.5",
        )
        for ((key, value) in rejected) {
            val outcome = parse(SyntheticResponses.current(mapOf(key to value)), WeatherFeature.CURRENT_CONDITIONS)
            assertIs<FeatureOutcome.Partial>(outcome, "$key=$value")
        }
        val accepted = listOf(
            "relative_humidity_2m" to "0", "relative_humidity_2m" to "100", "wind_direction_10m" to "0",
            "wind_direction_10m" to "360", "is_day" to "0",
        )
        for ((key, value) in accepted) {
            val outcome = parse(SyntheticResponses.current(mapOf(key to value)), WeatherFeature.CURRENT_CONDITIONS)
            assertIs<FeatureOutcome.Available>(outcome, "$key=$value")
        }
    }

    // ---- cases made by changing a recorded response ----

    @Test
    fun derivedNullsBecomeNotProvidedAndAreNotProblems() {
        val json = Regex("\"cloud_cover\":\\[[^,\\]]+").replaceFirst(RecordedFixtures.MEXICO_CITY, "\"cloud_cover\":[null")
        assertTrue(json != RecordedFixtures.MEXICO_CITY)
        val data = dataOf(assertIs<FeatureOutcome.Available>(parse(json, WeatherFeature.HOURLY_FORECAST)))
        val cloud = samplesOf(data, Quantity.CLOUD_COVER)
        assertEquals(MissingReason.NOT_PROVIDED, assertIs<SampleValue.Missing>(cloud.first().value).reason)
        assertIs<SampleValue.Present>(cloud[1].value)
        assertEquals(240, cloud.size)
    }

    @Test
    fun derivedWrongUnitMakesThatSeriesInvalidWithOneProblem() {
        val json = RecordedFixtures.NEW_YORK.replace("\"temperature_2m\":\"°C\"", "\"temperature_2m\":\"°F\"")
        assertTrue(json != RecordedFixtures.NEW_YORK)
        val partial = assertIs<FeatureOutcome.Partial>(parse(json, WeatherFeature.HOURLY_FORECAST))
        assertEquals(listOf(WeatherProblemCode.SOURCE_RESPONSE_INVALID), partial.problems.map { it.code })
        assertTrue(samplesOf(partial.data, Quantity.AIR_TEMPERATURE).all {
            assertIs<SampleValue.Missing>(it.value).reason == MissingReason.INVALID_AT_SOURCE
        })
        assertIs<SampleValue.Present>(samplesOf(partial.data, Quantity.WIND_SPEED).first().value)
    }

    @Test
    fun derivedUnknownWeatherCodeIsInvalidAtSourceForThatHourOnly() {
        val json = Regex("\"weather_code\":\\[[^,\\]]+").replaceFirst(RecordedFixtures.SYDNEY.substringAfter("\"hourly\":"), "\"weather_code\":[123")
            .let { RecordedFixtures.SYDNEY.substringBefore("\"hourly\":") + "\"hourly\":" + it }
        val partial = assertIs<FeatureOutcome.Partial>(parse(json, WeatherFeature.HOURLY_FORECAST))
        val codes = samplesOf(partial.data, Quantity.WEATHER_CODE)
        assertEquals(MissingReason.INVALID_AT_SOURCE, assertIs<SampleValue.Missing>(codes.first().value).reason)
        assertIs<SampleValue.Present>(codes[1].value)
        assertEquals(1, partial.problems.size)
    }

    @Test
    fun derivedShortArrayDropsTheFeature() {
        val json = Regex("\"wind_speed_10m\":\\[[^,\\]]+,").replaceFirst(RecordedFixtures.TROMSO, "\"wind_speed_10m\":[")
        assertTrue(json != RecordedFixtures.TROMSO)
        val failed = assertIs<FeatureOutcome.Failed>(parse(json, WeatherFeature.HOURLY_FORECAST))
        assertEquals(WeatherProblemCode.SOURCE_RESPONSE_INVALID, failed.problems.single().code)
    }

    // ---- through the source, with the recorded error bodies ----

    private val pauses = mutableListOf<Long>()
    private val request = WeatherRequest(GeoCoordinates(19.4326, -99.1332), setOf(WeatherFeature.CURRENT_CONDITIONS))

    private fun source(handler: io.ktor.client.engine.mock.MockRequestHandleScope.(Int) -> io.ktor.client.request.HttpResponseData): OpenMeteoSource {
        var calls = 0
        val engine = MockEngine { handler(calls++) }
        return OpenMeteoSource(
            HttpClient(engine) { followRedirects = false },
            FixtureClock(1_000).asWeatherClock(),
            OpenMeteoConfig(pause = { pauses += it }),
        )
    }

    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun recordedBadRequestBodyFailsWithoutCopyingSourceText() = runBlocking {
        val s = source { respond(RecordedFixtures.HTTP_400_LATITUDE, HttpStatusCode.BadRequest, jsonHeaders) }
        val failed = assertIs<FeatureOutcome.Failed>(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
        assertEquals(WeatherProblemCode.SOURCE_FAILURE, failed.problems.single().code)
        assertFalse(failed.toString().contains("Latitude must be"))
        s.close()
    }

    @Test
    fun recordedRateLimitBodyWithRetryAfterIsRetriedThenSucceeds() = runBlocking {
        val s = source { call ->
            if (call == 0) {
                respond(RecordedFixtures.HTTP_429_LIMIT, HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "2"))
            } else {
                respond(RecordedFixtures.MEXICO_CITY, HttpStatusCode.OK, jsonHeaders)
            }
        }
        val outcome = assertIs<FeatureOutcome.Available>(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
        assertEquals(listOf(2_000L), pauses)
        assertEquals("America/Mexico_City", outcome.data.timeZone?.id)
        s.close()
    }

    @Test
    fun recordedForecastThroughTheSourceGivesFreshValuesWithTheSourceIdentity() = runBlocking {
        val s = source { respond(RecordedFixtures.MEXICO_CITY, HttpStatusCode.OK, jsonHeaders) }
        val outcome = assertIs<FeatureOutcome.Available>(s.fetchFeature(request, WeatherFeature.CURRENT_CONDITIONS))
        val temperature = samplesOf(outcome.data, Quantity.AIR_TEMPERATURE).single()
        assertEquals(15.1, assertIs<SampleValue.Present>(temperature.value).value, 1e-9)
        assertEquals("open-meteo", temperature.provenance.source?.providerId)
        s.close()
    }

    // ---- geocoding fixtures: frozen shapes for the CLI (task 28) ----

    @Test
    fun geocodingFixturesHaveTheShapesTheCliWillRely() {
        val hit = root(RecordedFixtures.GEOCODING_HIT_MEXICO_CITY)["results"] as List<*>
        assertEquals(1, hit.size)
        val place = hit.single() as Map<*, *>
        for (key in listOf("name", "latitude", "longitude", "elevation", "country_code", "timezone", "population", "country", "admin1")) {
            assertTrue(place.containsKey(key), key)
        }
        assertFalse(root(RecordedFixtures.GEOCODING_EMPTY).containsKey("results"))
        val many = root(RecordedFixtures.GEOCODING_AMBIGUOUS_SPRINGFIELD)["results"] as List<*>
        assertEquals(5, many.size)
        val regions = many.map { (it as Map<*, *>)["admin1"] }.toSet()
        assertEquals(5, regions.size)
        assertTrue(many.all { (it as Map<*, *>)["name"] == "Springfield" })
    }
}
