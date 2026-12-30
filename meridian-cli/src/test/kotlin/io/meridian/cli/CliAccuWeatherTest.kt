package io.meridian.cli

import io.meridian.Attribution as SourceAttribution
import io.meridian.Forecast
import io.meridian.ForecastModel
import io.meridian.Problem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CliAccuWeatherTest {
    private val credit = SourceAttribution("Weather data by AccuWeather", "https://www.accuweather.com/", "Terms", "https://example.invalid/terms")

    private fun parse(vararg extra: String) = Args.parse(listOf("forecast", "1", "2", "--model", "accuweather") + extra)

    @Test
    fun theModelIsParsedAndStaysMetricWithoutSampleData() {
        assertEquals(ForecastModel.ACCUWEATHER, (parse() as Command.Forecast).model)
        assertFailsWith<UsageException> { parse("--units", "imperial") }
        assertFailsWith<UsageException> { parse("--fixtures") }
    }

    @Test
    fun outputNamesAccuWeatherAndClaimsNoConversion() {
        val report = Report(
            "Location", 1.0, 2.0, null, credit, null, false, Units.METRIC, Instant.EPOCH,
            Forecast("UTC", null, emptyList(), emptyList()), setOf(View.HOURLY), 24, 10, ForecastModel.ACCUWEATHER,
        )
        val text = TextRenderer.render(report, Style.PLAIN)
        assertTrue("Model: AccuWeather only." in text && "Weather data by AccuWeather" in text, text)
        assertFalse("converted" in text || "Open-Meteo" in text, text)
        val json = Json.parseToJsonElement(JsonRenderer.render(report)).jsonObject
        assertEquals("accuweather", json.getValue("model").jsonPrimitive.content)
        assertFalse("changes" in json.getValue("attribution").jsonObject)
    }

    @Test
    fun failuresNameAccuWeather() {
        val sentence = Problem.KEY_REJECTED.sentence(ForecastModel.ACCUWEATHER)
        assertTrue("MERIDIAN_ACCUWEATHER_KEY" in sentence && "Open-Meteo" !in sentence)
        for (weather in listOf(credit, null)) {
            val json = JsonRenderer.error("key_rejected", emptyMap(), null, JsonRenderer.SCHEMA, FailedSource(ForecastModel.ACCUWEATHER, weather))
            assertTrue("\"model\":\"accuweather\"" in json && "Open-Meteo" !in json, json)
        }
    }
}
