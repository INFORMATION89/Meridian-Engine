@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.MissingReason
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblemCode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OpenMeteoParserTest {
    private fun parse(json: String, feature: WeatherFeature) =
        OpenMeteoParser.parse(MiniJson.parse(json) as Map<*, *>, feature, 1_000L)

    private fun valueOf(data: io.meridian.contractspike.FeatureData, q: Quantity): SampleValue =
        data.series.first { it.quantity == q }.samples.single().value

    @Test
    fun currentMapsUnitsAndTimes() {
        val outcome = assertIs<FeatureOutcome.Available>(parse(SyntheticResponses.current(), WeatherFeature.CURRENT_CONDITIONS))
        val humidity = valueOf(outcome.data, Quantity.RELATIVE_HUMIDITY)
        assertEquals(0.45, assertIs<SampleValue.Present>(humidity).value, 1e-9)
        val gust = outcome.data.series.first { it.quantity == Quantity.WIND_GUST_SPEED }.samples.single().validTime
        val interval = assertIs<ValidTime.Interval>(gust)
        assertEquals(SyntheticResponses.CURRENT_TIME * 1000, interval.endEpochMillis)
        assertEquals(900_000L, interval.endEpochMillis - interval.startEpochMillis)
        assertEquals("America/Mexico_City", outcome.data.timeZone?.id)
    }

    @Test
    fun nullIsNotProvidedAndIsNotAProblem() {
        val outcome = parse(SyntheticResponses.current(mapOf("precipitation" to "null")), WeatherFeature.CURRENT_CONDITIONS)
        val data = assertIs<FeatureOutcome.Available>(outcome).data
        assertEquals(MissingReason.NOT_PROVIDED, assertIs<SampleValue.Missing>(valueOf(data, Quantity.PRECIPITATION_AMOUNT)).reason)
    }

    @Test
    fun wrongUnitAndUnknownCodeBecomeInvalidAtSourceWithOneProblem() {
        val outcome = parse(
            SyntheticResponses.current(mapOf("weather_code" to "1234"), mapOf("temperature_2m" to "°F")),
            WeatherFeature.CURRENT_CONDITIONS,
        )
        val partial = assertIs<FeatureOutcome.Partial>(outcome)
        assertEquals(listOf(WeatherProblemCode.SOURCE_RESPONSE_INVALID), partial.problems.map { it.code })
        assertEquals(MissingReason.INVALID_AT_SOURCE, assertIs<SampleValue.Missing>(valueOf(partial.data, Quantity.WEATHER_CODE)).reason)
        assertEquals(MissingReason.INVALID_AT_SOURCE, assertIs<SampleValue.Missing>(valueOf(partial.data, Quantity.AIR_TEMPERATURE)).reason)
    }

    @Test
    fun missingSectionDropsTheFeature() {
        val outcome = parse("""{"timezone":"UTC"}""", WeatherFeature.CURRENT_CONDITIONS)
        assertIs<FeatureOutcome.Failed>(outcome)
    }

    @Test
    fun dailyDaysUseLocalMidnightBoundsAcrossDst() {
        val zone = TimeZone.of("Europe/Berlin")
        val days = listOf(LocalDate(2026, 3, 28), LocalDate(2026, 3, 29), LocalDate(2026, 3, 30))
        val times = days.map { it.atStartOfDayIn(zone).epochSeconds }
        val outcome = assertIs<FeatureOutcome.Available>(parse(SyntheticResponses.daily(times, "Europe/Berlin"), WeatherFeature.DAILY_FORECAST))
        val lengths = outcome.data.series.first().samples.map {
            val day = assertIs<ValidTime.LocalDay>(it.validTime)
            (day.endEpochMillis - day.startEpochMillis) / 3_600_000L
        }
        assertEquals(listOf(24L, 23L, 24L), lengths)
    }

    @Test
    fun dailyTimeThatIsNotLocalMidnightDropsTheFeature() {
        val outcome = parse(SyntheticResponses.daily(listOf(1_700_000_000L), "Europe/Berlin"), WeatherFeature.DAILY_FORECAST)
        assertIs<FeatureOutcome.Failed>(outcome)
    }
}
