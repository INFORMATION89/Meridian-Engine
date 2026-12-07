package io.meridian.openmeteo

import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.WeatherCondition
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Offline tests on responses recorded from the live Open-Meteo API (docs/fixtures/open-meteo/README.md).
 * Cases the live service did not produce (nulls, wrong unit, unknown code, short array) are made by
 * changing the built-in sample response or a recorded one; each such test says so.
 */
class OpenMeteoParserTest {
    private val sample = OpenMeteoFixtureBody.forNow(1_700_000_000_000)

    private fun problemOf(body: String): Problem = assertFailsWith<SourceException> { parseForecast(body) }.problem

    private fun column(json: String, section: String, key: String): List<Double?> =
        (Json.parseToJsonElement(json).jsonObject[section] as JsonObject).getValue(key).let { it as JsonArray }
            .map { it.jsonPrimitive.doubleOrNull }

    @Test
    fun everyRecordedCityParsesWithItsZoneAndMatchesTheRecordedValues() {
        val cities = mapOf(
            RecordedFixtures.MEXICO_CITY to "America/Mexico_City", RecordedFixtures.NEW_YORK to "America/New_York",
            RecordedFixtures.SYDNEY to "Australia/Sydney", RecordedFixtures.TROMSO to "Europe/Oslo",
        )
        for ((json, zone) in cities) {
            val forecast = parseForecast(json)
            assertEquals(zone, forecast.timeZone)
            assertEquals(240, forecast.hourly.size)
            assertEquals(10, forecast.daily.size)
            assertNotNull(forecast.current)
            assertEquals(column(json, "hourly", "temperature_2m")[0], forecast.hourly[0].temperatureC)
            // Wind is converted from metres per second to km/h; percentages pass through.
            assertEquals(column(json, "hourly", "wind_speed_10m")[1]!! * 3.6, forecast.hourly[1].windKmh!!, 1e-9)
            assertEquals(column(json, "hourly", "cloud_cover")[1], forecast.hourly[1].cloudPercent)
        }
        val current = parseForecast(RecordedFixtures.MEXICO_CITY).current!!
        assertEquals(59.0, current.humidityPercent)
        assertEquals(WeatherCondition.CLEAR, current.condition)
        assertEquals(true, current.isDay)
    }

    @Test
    fun hourlyTimesAreContiguousAcrossBerlinsEndOfSummerTime() {
        val forecast = parseForecast(RecordedFixtures.BERLIN_DST_PAST35)
        assertEquals(864, forecast.hourly.size)
        val seconds = forecast.hourly.map { it.time.epochSeconds }
        assertTrue(seconds.zipWithNext().all { (a, b) -> b - a == 3_600L })
        assertEquals(LocalDate(2026, 10, 25), forecast.daily.first().date)
        assertEquals(36, forecast.daily.size)
    }

    @Test
    fun dailyDatesFollowThePlacesZoneNotUtc() {
        // Recorded at 17:27 UTC on 29 Nov 2026: already 30 Nov in Sydney, still 29 Nov in Mexico City.
        assertEquals(LocalDate(2026, 11, 30), parseForecast(RecordedFixtures.SYDNEY).daily.first().date)
        assertEquals(LocalDate(2026, 11, 29), parseForecast(RecordedFixtures.MEXICO_CITY).daily.first().date)
    }

    @Test
    fun polarNightRecordingKeepsDaylightFalse() {
        // Tromso, 29 Nov 2026 (not June: see the fixture README).
        assertTrue(parseForecast(RecordedFixtures.TROMSO).hourly.take(24).all { it.isDay == false })
    }

    @Test
    fun sunTimesAndUvAreReadWhenPresent() {
        val day = parseForecast(sample).daily.first()
        assertEquals(1_700_000_000L - 6 * 3_600, day.sunrise?.epochSeconds)
        assertEquals(1_700_000_000L + 6 * 3_600, day.sunset?.epochSeconds)
        assertEquals(7.0, day.uvIndexMax)
        assertNull(parseForecast(RecordedFixtures.MEXICO_CITY).daily.first().sunrise)
    }

    /** Live ECMWF IFS answers (2026-12-07) give uv_index and uv_index_max the unit "undefined" and only nulls; made by changing the sample. */
    @Test
    fun aVariableWithUndefinedUnitIsMissingNotABadResponse() {
        val undefined = listOf("uv_index", "uv_index_max").fold(sample) { body, key -> body.replace("\"$key\":\"\"", "\"$key\":\"undefined\"") }
        val forecast = parseForecast(undefined)
        assertTrue(forecast.hourly.all { it.uvIndex == null } && forecast.daily.all { it.uvIndexMax == null })
        assertEquals(18.0, forecast.hourly.first().temperatureC)
    }

    @Test
    fun everyWeatherCodeInTheTableMapsAndOthersAreUnknown() {
        val valid = listOf(0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 97, 99)
        val conditions = valid.map { code -> parseForecast(sample.replace("\"weather_code\":3", "\"weather_code\":$code")).current?.condition }
        assertEquals(WeatherCondition.entries, conditions)
        for (code in listOf("4", "44", "98", "100", "-1", "1.5")) {
            assertNull(parseForecast(sample.replace("\"weather_code\":3", "\"weather_code\":$code")).current?.condition, code)
        }
    }

    @Test
    fun valuesOutsideTheirRangeAreMissingAndEdgesAreKept() {
        fun current(key: String, value: String) = parseForecast(sample.replace("\"$key\":${valueIn(key)}", "\"$key\":$value")).current!!
        assertNull(current("relative_humidity_2m", "101").humidityPercent)
        assertNull(current("relative_humidity_2m", "-1").humidityPercent)
        assertNull(current("wind_direction_10m", "361").windDirectionDegrees)
        assertNull(current("wind_speed_10m", "-0.1").windKmh)
        assertNull(current("precipitation", "-0.1").precipitationMm)
        assertNull(current("is_day", "2").isDay)
        assertNull(current("is_day", "0.5").isDay)
        assertEquals(0.0, current("relative_humidity_2m", "0").humidityPercent)
        assertEquals(360.0, current("wind_direction_10m", "360").windDirectionDegrees)
        assertEquals(false, current("is_day", "0").isDay)
    }

    private fun valueIn(key: String): String = Regex("\"current\":\\{[^}]*\"$key\":([^,}]+)").find(sample)!!.groupValues[1]

    @Test
    fun aNullValueIsMissingAndTheRestOfTheSeriesIsKept() {
        // Made by changing a recorded response: the first cloud cover value becomes null.
        val json = Regex("\"cloud_cover\":\\[[^,\\]]+").replaceFirst(RecordedFixtures.MEXICO_CITY, "\"cloud_cover\":[null")
        assertTrue(json != RecordedFixtures.MEXICO_CITY)
        val hourly = parseForecast(json).hourly
        assertNull(hourly[0].cloudPercent)
        assertNotNull(hourly[1].cloudPercent)
        assertEquals(240, hourly.size)
    }

    @Test
    fun unusableResponsesAreBadResponses() {
        // Wrong unit, short array (both made from a recorded response), missing section, not JSON.
        assertEquals(Problem.BAD_RESPONSE, problemOf(RecordedFixtures.NEW_YORK.replace("\"temperature_2m\":\"°C\"", "\"temperature_2m\":\"°F\"")))
        val short = Regex("\"wind_speed_10m\":\\[[^,\\]]+,").replaceFirst(RecordedFixtures.TROMSO, "\"wind_speed_10m\":[")
        assertTrue(short != RecordedFixtures.TROMSO)
        assertEquals(Problem.BAD_RESPONSE, problemOf(short))
        assertEquals(Problem.BAD_RESPONSE, problemOf("""{"timezone":"UTC","utc_offset_seconds":0}"""))
        assertEquals(Problem.BAD_RESPONSE, problemOf("not json"))
        assertEquals(Problem.BAD_RESPONSE, problemOf(sample.replace("America/Mexico_City", "Nowhere/Atlantis")))
    }
}
