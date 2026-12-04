@file:OptIn(ExperimentalWeatherContractSpike::class, InternalAPI::class)

package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.InternalAPI
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.WeatherFeature

/**
 * A network-free HTTP engine that answers every request with a fixed, hand-built Open-Meteo
 * response (Mexico City, UTC-6, no clock changes). It exists so JVM, Android and Swift
 * consumers can run the real Open-Meteo source offline. It is not recorded data.
 */
internal class OpenMeteoFixtureEngine(private val body: () -> String) : HttpClientEngineBase("meridian-fixture") {
    override val config: HttpClientEngineConfig = HttpClientEngineConfig()

    override suspend fun execute(data: HttpRequestData): HttpResponseData = HttpResponseData(
        HttpStatusCode.OK,
        GMTDate(),
        headersOf(HttpHeaders.ContentType, "application/json"),
        HttpProtocolVersion.HTTP_1_1,
        ByteReadChannel(
            (if (data.url.host == OpenMeteoGeocoder.HOST) {
                fixtureGeocodingBody(data.url.parameters["name"].orEmpty())
            } else {
                body()
            }).encodeToByteArray(),
        ),
        callContext(),
    )

    companion object {
        fun client(body: () -> String): HttpClient = HttpClient(OpenMeteoFixtureEngine(body)) { followRedirects = false }
    }
}

/** Builds the fixed response for a moment in time: 1 current value, 3 hours and 2 days. */
internal object OpenMeteoFixtureBody {
    private const val OFFSET_SECONDS = -21_600L
    private const val DAY = 86_400L

    private fun valueOf(key: String): String = when (key) {
        "weather_code" -> "3"
        "relative_humidity_2m", "cloud_cover", "precipitation_probability", "precipitation_probability_max" -> "40"
        "wind_direction_10m" -> "180"
        "is_day" -> "1"
        "temperature_2m_max" -> "24.0"
        "temperature_2m_min" -> "11.0"
        "temperature_2m", "apparent_temperature" -> "18.0"
        "precipitation", "precipitation_sum" -> "0.2"
        "uv_index_max" -> "7.0"
        else -> "2.5"
    }

    private fun section(feature: WeatherFeature, times: List<Long>): String {
        val specs = OpenMeteoSpecs.specsOf(feature)
        val name = OpenMeteoSpecs.sectionOf(feature)
        val current = feature == WeatherFeature.CURRENT_CONDITIONS
        val units = specs.joinToString(",") { "\"${it.key}\":\"${it.units.first()}\"" }
        val unitsHead = if (current) "\"time\":\"unixtime\",\"interval\":\"seconds\"" else "\"time\":\"unixtime\""
        val head = if (current) "\"time\":${times.single()},\"interval\":900" else "\"time\":${times.joinToString(",", "[", "]")}"
        val values = specs.joinToString(",") { s ->
            if (current) "\"${s.key}\":${valueOf(s.key)}" else "\"${s.key}\":[${times.joinToString(",") { valueOf(s.key) }}]"
        }
        return "\"${name}_units\":{$unitsHead,$units},\"$name\":{$head,$values}"
    }

    fun forNow(nowEpochMillis: Long): String {
        val now = nowEpochMillis / 1_000
        val hour = now - now.mod(3_600L)
        val hours = List(3) { hour + it * 3_600L }
        val localMidnight = (now + OFFSET_SECONDS) - (now + OFFSET_SECONDS).mod(DAY) - OFFSET_SECONDS
        val days = List(2) { localMidnight + it * DAY }
        return "{\"timezone\":\"America/Mexico_City\",\"utc_offset_seconds\":$OFFSET_SECONDS," +
            section(WeatherFeature.CURRENT_CONDITIONS, listOf(now)) + "," +
            section(WeatherFeature.HOURLY_FORECAST, hours) + "," +
            section(WeatherFeature.DAILY_FORECAST, days) + "}"
    }
}

private const val MEXICO_CITY = """{"results":[{"id":3530597,"name":"Mexico City","latitude":19.42847,"longitude":-99.12766,"elevation":2240.0,"feature_code":"PPLC","country_code":"MX","timezone":"America/Mexico_City","population":12294193,"country":"Mexico","admin1":"Mexico City"}],"generationtime_ms":0.5}"""
private const val EMPTY = """{"generationtime_ms":0.3}"""
private const val SPRINGFIELD = """{"results":[{"id":1,"name":"Springfield","latitude":39.80172,"longitude":-89.64371,"elevation":177.0,"feature_code":"PPLA","country_code":"US","timezone":"America/Chicago","population":114394,"country":"United States","admin1":"Illinois"},{"id":2,"name":"Springfield","latitude":42.10148,"longitude":-72.58981,"elevation":21.0,"feature_code":"PPLA2","country_code":"US","timezone":"America/New_York","population":153060,"country":"United States","admin1":"Massachusetts"},{"id":3,"name":"Springfield","latitude":37.21533,"longitude":-93.29824,"elevation":397.0,"feature_code":"PPLA2","country_code":"US","timezone":"America/Chicago","population":169176,"country":"United States","admin1":"Missouri"}],"generationtime_ms":0.6}"""

private fun fixtureGeocodingBody(name: String): String = when (name.substringBefore(',').trim().lowercase()) {
    "mexico city" -> MEXICO_CITY
    "springfield" -> SPRINGFIELD
    else -> EMPTY
}
