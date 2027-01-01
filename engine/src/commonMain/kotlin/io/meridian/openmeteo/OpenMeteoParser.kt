package io.meridian.openmeteo

import io.meridian.Current
import io.meridian.Day
import io.meridian.Forecast
import io.meridian.Hour
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.conditionOf
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.abs
import kotlin.math.floor
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val KMH_PER_MS = 3.6
private const val MAX_OFFSET_SECONDS = 18 * 3600
private val PERCENT = 0.0..100.0
internal val NON_NEGATIVE = 0.0..Double.MAX_VALUE
private val ANY = -Double.MAX_VALUE..Double.MAX_VALUE
private val DEGREES = 0.0..360.0
internal val openMeteoJson = Json { ignoreUnknownKeys = true }

/** What Open-Meteo may report as the unit of each variable; any other unit means the response is unusable. */
internal val UNITS: Map<String, Set<String>> = buildMap {
    fun units(vararg keys: String, unit: Set<String>) = keys.forEach { put(it, unit) }
    units("temperature_2m", "apparent_temperature", "temperature_2m_max", "temperature_2m_min", unit = setOf("°C"))
    units("relative_humidity_2m", "precipitation_probability", "cloud_cover", "precipitation_probability_max", unit = setOf("%"))
    units("precipitation", "precipitation_sum", unit = setOf("mm"))
    units("wind_speed_10m", "wind_gusts_10m", "wind_speed_10m_max", "wind_gusts_10m_max", unit = setOf("m/s"))
    units("wind_direction_10m", unit = setOf("°"))
    units("weather_code", unit = setOf("wmo code"))
    units("is_day", unit = setOf("", "0/1"))
    units("uv_index", "uv_index_max", unit = setOf("", "index"))
    units("sunrise", "sunset", unit = setOf("unixtime"))
}

@Serializable
private data class Response(
    val timezone: String,
    @SerialName("utc_offset_seconds") val utcOffsetSeconds: Int,
    val current: JsonObject? = null,
    @SerialName("current_units") val currentUnits: Map<String, String>? = null,
    val hourly: JsonObject,
    @SerialName("hourly_units") val hourlyUnits: Map<String, String>? = null,
    val daily: JsonObject,
    @SerialName("daily_units") val dailyUnits: Map<String, String>? = null,
)

internal fun bad(): Nothing = throw SourceException(Problem.BAD_RESPONSE)

/** A finite number, or null for JSON null or an unusable number; anything else is a bad response. */
internal fun number(element: JsonElement): Double? {
    if (element is JsonNull) return null
    val primitive = (element as? JsonPrimitive)?.takeIf { !it.isString } ?: bad()
    return (primitive.doubleOrNull ?: bad()).takeIf { it.isFinite() }
}

/** A whole number of seconds since 1970, or null where [number] is. */
internal fun unixSeconds(element: JsonElement): Long? = number(element)?.let {
    if (it == floor(it) && abs(it) < Int.MAX_VALUE * 2.0) it.toLong() else bad()
}

internal fun zoneOf(name: String): TimeZone = try {
    TimeZone.of(if (name == "GMT") "UTC" else name)
} catch (_: IllegalArgumentException) {
    bad()
}

/** One response section as columns of numbers. A variable that is absent reads as all missing. */
/** [suffix]: a multi-model response names each variable `<variable>_<model id>`; `time` is shared. */
private class Section(data: JsonObject, private val units: Map<String, String>?, private val flat: Boolean, private val suffix: String = "") {
    private val columns: Map<String, JsonArray> = data.mapValues { (_, value) ->
        if (flat) JsonArray(listOf(value)) else value as? JsonArray ?: bad()
    }
    val size: Int = columns["time"]?.size?.takeIf { it > 0 } ?: bad()
    val times: List<Instant> = seconds("time").map { Instant.fromEpochSeconds(it ?: bad()) }

    private fun seconds(key: String): List<Long?> = columns.getValue(key).map(::unixSeconds)

    /** Values times [scale]; a value outside [range] is missing, as is a variable with unit "undefined" (ECMWF IFS has no UV index). */
    fun column(key: String, range: ClosedFloatingPointRange<Double> = ANY, scale: Double = 1.0): List<Double?> {
        val array = columns[key + suffix]?.takeIf { units?.get(key + suffix) != "undefined" } ?: return List(size) { null }
        if (array.size != size || (units?.get(key + suffix) ?: units?.get(key)) !in UNITS.getValue(key)) bad()
        return array.map { number(it)?.times(scale)?.takeIf { value -> value in range } }
    }

    fun instants(key: String): List<Instant?> = column(key).map {
        it?.let { seconds -> Instant.fromEpochSeconds(seconds.toLong()) }
    }
}

private fun List<Double?>.flags(): List<Boolean?> = map { if (it == 0.0 || it == 1.0) it == 1.0 else null }

private fun decode(body: String): Response = try {
    openMeteoJson.decodeFromString<Response>(body)
} catch (_: SerializationException) {
    bad()
}

internal fun parseForecast(body: String): Forecast = forecastOf(decode(body), "")

internal fun parseModels(body: String, ids: List<String>): List<Forecast> = decode(body).let { r -> ids.map { forecastOf(r, "_$it") } }

private fun forecastOf(response: Response, suffix: String): Forecast {
    val timeZone = zoneOf(response.timezone)
    if (abs(response.utcOffsetSeconds) > MAX_OFFSET_SECONDS) bad()
    val current = response.current?.takeIf { suffix.isEmpty() }?.let { current(Section(it, response.currentUnits, flat = true)) }
    val hourly = hours(Section(response.hourly, response.hourlyUnits, flat = false, suffix))
    val daily = days(Section(response.daily, response.dailyUnits, flat = false, suffix), response.utcOffsetSeconds)
    return Forecast(timeZone.id, current, hourly, daily)
}

private fun current(s: Section): Current = s.run {
    Current(
        times.single(), column("temperature_2m").single(), column("apparent_temperature").single(),
        column("relative_humidity_2m", PERCENT).single(), column("precipitation", NON_NEGATIVE).single(),
        column("wind_speed_10m", NON_NEGATIVE, KMH_PER_MS).single(), column("wind_direction_10m", DEGREES).single(),
        column("wind_gusts_10m", NON_NEGATIVE, KMH_PER_MS).single(), column("cloud_cover", PERCENT).single(),
        conditionOf(column("weather_code").single()), column("is_day").flags().single(),
    )
}

private fun hours(s: Section): List<Hour> = s.run {
    val temperature = column("temperature_2m")
    val apparent = column("apparent_temperature")
    val probability = column("precipitation_probability", PERCENT)
    val precipitation = column("precipitation", NON_NEGATIVE)
    val wind = column("wind_speed_10m", NON_NEGATIVE, KMH_PER_MS)
    val direction = column("wind_direction_10m", DEGREES)
    val gusts = column("wind_gusts_10m", NON_NEGATIVE, KMH_PER_MS)
    val cloud = column("cloud_cover", PERCENT)
    val uv = column("uv_index", NON_NEGATIVE)
    val code = column("weather_code")
    val day = column("is_day").flags()
    List(size) { i ->
        Hour(
            times[i], temperature[i], apparent[i], probability[i], precipitation[i], wind[i], direction[i], gusts[i],
            cloud[i], uv[i], conditionOf(code[i]), day[i],
        )
    }
}

/** Open-Meteo stamps every daily value with the response's one UTC offset, even across a clock change. */
private fun days(s: Section, offsetSeconds: Int): List<Day> = s.run {
    val code = column("weather_code")
    val max = column("temperature_2m_max")
    val min = column("temperature_2m_min")
    val precipitation = column("precipitation_sum", NON_NEGATIVE)
    val probability = column("precipitation_probability_max", PERCENT)
    val wind = column("wind_speed_10m_max", NON_NEGATIVE, KMH_PER_MS)
    val gusts = column("wind_gusts_10m_max", NON_NEGATIVE, KMH_PER_MS)
    val uv = column("uv_index_max", NON_NEGATIVE)
    val sunrise = instants("sunrise")
    val sunset = instants("sunset")
    List(size) { i ->
        val date = (times[i] + offsetSeconds.seconds).toLocalDateTime(TimeZone.UTC).date
        Day(date, max[i], min[i], precipitation[i], probability[i], wind[i], gusts[i], uv[i], conditionOf(code[i]), sunrise[i], sunset[i])
    }
}
