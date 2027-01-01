@file:OptIn(InternalAPI::class)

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

/**
 * A network-free HTTP engine that answers every request with a fixed, hand-built Open-Meteo
 * response (Mexico City, UTC-6, no clock changes). It exists so JVM, Android and Swift
 * consumers can run the real Open-Meteo source offline. It is not recorded data.
 */
internal class OpenMeteoFixtureEngine(
    private val body: (models: Int) -> String,
    private val air: () -> String = { "" },
) : HttpClientEngineBase("meridian-fixture") {
    override val config: HttpClientEngineConfig = HttpClientEngineConfig()

    override suspend fun execute(data: HttpRequestData): HttpResponseData = HttpResponseData(
        HttpStatusCode.OK,
        GMTDate(),
        headersOf(HttpHeaders.ContentType, "application/json"),
        HttpProtocolVersion.HTTP_1_1,
        ByteReadChannel(
            (if (data.url.host == GEOCODING_HOST) {
                fixtureGeocodingBody(data.url.parameters["name"].orEmpty())
            } else if (data.url.host == AIR_HOST) {
                air()
            } else {
                body(data.url.parameters["models"]?.split(',')?.size?.takeIf { it > 1 } ?: 0) // one model answers like Best Match
            }).encodeToByteArray(),
        ),
        callContext(),
    )

    companion object {
        fun client(body: (models: Int) -> String): HttpClient = HttpClient(OpenMeteoFixtureEngine(body)) { followRedirects = false }
    }
}

/** Builds the fixed response for a moment in time: 1 current value, 3 hours and 2 days. */
internal object OpenMeteoFixtureBody {
    private const val OFFSET_SECONDS = -21_600L
    private const val DAY = 86_400L
    private const val HOUR = 3_600L
    private const val SUN_OFFSET_HOURS = 6
    private const val MILLIS_PER_SECOND = 1_000L
    private const val HOURS_SHOWN = 3
    private const val DAYS_SHOWN = 2

    /** Made-up air quality for a place outside Europe: no pollen. */
    fun airForNow(nowEpochMillis: Long): String {
        val now = nowEpochMillis / MILLIS_PER_SECOND
        val hour = now - now.mod(HOUR)
        val values = AIR_VARIABLES.filterNot { it.endsWith("_pollen") }.associateWith {
            when (it) {
                "us_aqi" -> "USAQI" to "60"
                "european_aqi" -> "EAQI" to "30"
                else -> "\u03bcg/m³" to "12.5"
            }
        }
        fun fields(text: (Pair<String, String>) -> String) = values.entries.joinToString(",") { "\"${it.key}\":${text(it.value)}" }
        val units = fields { "\"${it.first}\"" }
        val times = List(HOURS_SHOWN) { hour + it * HOUR }.joinToString(",")
        val hourly = fields { value -> List(HOURS_SHOWN) { value.second }.joinToString(",", "[", "]") }
        return "{\"timezone\":\"America/Mexico_City\",\"current_units\":{$units},\"current\":{\"time\":$now,${fields { it.second }}}," +
            "\"hourly_units\":{$units},\"hourly\":{\"time\":[$times],$hourly}}"
    }
    private val fixed: Map<String, String> = buildMap {
        put("weather_code", "3")
        put("wind_direction_10m", "180")
        put("is_day", "1")
        put("temperature_2m_max", "24.0")
        put("temperature_2m_min", "11.0")
        for (key in listOf("temperature_2m", "apparent_temperature")) put(key, "18.0")
        for (key in listOf("precipitation", "precipitation_sum")) put(key, "0.2")
        for (key in listOf("uv_index", "uv_index_max")) put(key, "7.0")
        for (key in listOf("relative_humidity_2m", "cloud_cover", "precipitation_probability", "precipitation_probability_max")) {
            put(key, "40")
        }
    }

    private fun valueOf(key: String, now: Long, model: Int): String = if (key == "temperature_2m" && model == 1) "20.0" else fixed[key] ?: when (key) {
        "sunrise" -> "${now - SUN_OFFSET_HOURS * HOUR}"
        "sunset" -> "${now + SUN_OFFSET_HOURS * HOUR}"
        else -> "2.5"
    }

    /** [ids] are the model suffixes of a multi-model answer (`temperature_2m_<id>`); the second model is 2 °C warmer. */
    private fun section(name: String, variables: List<String>, times: List<Long>, now: Long, ids: List<String> = listOf("")): String {
        val current = name == "current"
        val keys = variables.flatMap { v -> ids.mapIndexed { i, id -> Triple(v, if (id.isEmpty()) v else "${v}_$id", i) } }
        val units = keys.joinToString(",") { (v, key) -> "\"$key\":\"${UNITS.getValue(v).first()}\"" }
        val head = if (current) "\"time\":${times.single()},\"interval\":900" else "\"time\":${times.joinToString(",", "[", "]")}"
        val values = keys.joinToString(",") { (v, key, i) ->
            val value = valueOf(v, now, i)
            if (current) "\"$key\":$value" else "\"$key\":[${times.joinToString(",") { value }}]"
        }
        return "\"${name}_units\":{\"time\":\"unixtime\",$units},\"$name\":{$head,$values}"
    }

    fun forNow(nowEpochMillis: Long, models: Int = 0): String {
        val ids = listOf("ncep_gfs_global", "ecmwf_ifs").take(models).ifEmpty { listOf("") }
        val now = nowEpochMillis / MILLIS_PER_SECOND
        val hour = now - now.mod(HOUR)
        val localMidnight = (now + OFFSET_SECONDS) - (now + OFFSET_SECONDS).mod(DAY) - OFFSET_SECONDS
        return "{\"timezone\":\"America/Mexico_City\",\"utc_offset_seconds\":$OFFSET_SECONDS," +
            (if (models == 0) section("current", CURRENT_VARIABLES, listOf(now), now) + "," else "") +
            section("hourly", HOURLY_VARIABLES, List(HOURS_SHOWN) { hour + it * HOUR }, now, ids) + "," +
            section("daily", DAILY_VARIABLES, List(DAYS_SHOWN) { localMidnight + it * DAY }, now, ids) + "}"
    }
}

@Suppress("MaxLineLength") // One-line sample JSON, as the service returns it.
private const val MEXICO_CITY = """{"results":[{"id":3530597,"name":"Mexico City","latitude":19.42847,"longitude":-99.12766,"elevation":2240.0,"feature_code":"PPLC","country_code":"MX","timezone":"America/Mexico_City","population":12294193,"country":"Mexico","admin1":"Mexico City"}],"generationtime_ms":0.5}"""
private const val AIR_HOST = "air-quality-api.open-meteo.com"
private const val EMPTY = """{"generationtime_ms":0.3}"""
@Suppress("MaxLineLength") // One-line sample JSON, as the service returns it.
private const val SPRINGFIELD = """{"results":[{"id":1,"name":"Springfield","latitude":39.80172,"longitude":-89.64371,"elevation":177.0,"feature_code":"PPLA","country_code":"US","timezone":"America/Chicago","population":114394,"country":"United States","admin1":"Illinois"},{"id":2,"name":"Springfield","latitude":42.10148,"longitude":-72.58981,"elevation":21.0,"feature_code":"PPLA2","country_code":"US","timezone":"America/New_York","population":153060,"country":"United States","admin1":"Massachusetts"},{"id":3,"name":"Springfield","latitude":37.21533,"longitude":-93.29824,"elevation":397.0,"feature_code":"PPLA2","country_code":"US","timezone":"America/Chicago","population":169176,"country":"United States","admin1":"Missouri"}],"generationtime_ms":0.6}"""

private fun fixtureGeocodingBody(name: String): String = when (name.substringBefore(',').trim().lowercase()) {
    "mexico city" -> MEXICO_CITY
    "springfield" -> SPRINGFIELD
    else -> EMPTY
}
