package io.meridian.accuweather

import io.meridian.Current
import io.meridian.Day
import io.meridian.Forecast
import io.meridian.Hour
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.WeatherCondition
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.time.Instant

// Field names and unit codes follow AccuWeather's API reference (developer.accuweather.com).
private const val MILLIMETRES = 3
private const val KILOMETRES_PER_HOUR = 7
private const val CELSIUS = 17
private const val DATE_LENGTH = 10
private val PERCENT = 0.0..100.0
private val NON_NEGATIVE = 0.0..Double.MAX_VALUE
private val DEGREES = 0.0..360.0
private val LOCATION_KEY = Regex("[A-Za-z0-9_-]{1,64}")
private val json = Json { ignoreUnknownKeys = true }

internal class AccuPlace(val key: String, val timeZone: String)

@Serializable
private class Location(@SerialName("Key") val key: String, @SerialName("TimeZone") val timeZone: Zone)

@Serializable
private class Zone(@SerialName("Name") val name: String)

@Serializable
private class Value(@SerialName("Value") val value: Double? = null, @SerialName("UnitType") val unit: Int? = null)

/** Current conditions carry both unit systems; only the metric one is read. */
@Serializable
private class Both(@SerialName("Metric") val metric: Value? = null)

@Serializable
private class Direction(@SerialName("Degrees") val degrees: Double? = null)

@Serializable
private class CurrentWind(@SerialName("Speed") val speed: Both? = null, @SerialName("Direction") val direction: Direction? = null)

@Serializable
private class Wind(@SerialName("Speed") val speed: Value? = null, @SerialName("Direction") val direction: Direction? = null)

@Suppress("LongParameterList") // AccuWeather's response fields.
@Serializable
private class Now(
    @SerialName("EpochTime") val epoch: Long,
    @SerialName("WeatherIcon") val icon: Int? = null,
    @SerialName("IsDayTime") val isDay: Boolean? = null,
    @SerialName("Temperature") val temperature: Both? = null,
    @SerialName("RealFeelTemperature") val realFeel: Both? = null,
    @SerialName("RelativeHumidity") val humidity: Double? = null,
    @SerialName("Precip1hr") val precipitation: Both? = null,
    @SerialName("Wind") val wind: CurrentWind? = null,
    @SerialName("WindGust") val gust: CurrentWind? = null,
    @SerialName("CloudCover") val cloud: Double? = null,
)

@Suppress("LongParameterList") // AccuWeather's response fields.
@Serializable
private class Hourly(
    @SerialName("EpochDateTime") val epoch: Long,
    @SerialName("WeatherIcon") val icon: Int? = null,
    @SerialName("IsDaylight") val isDay: Boolean? = null,
    @SerialName("Temperature") val temperature: Value? = null,
    @SerialName("RealFeelTemperature") val realFeel: Value? = null,
    @SerialName("PrecipitationProbability") val probability: Double? = null,
    @SerialName("TotalLiquid") val liquid: Value? = null,
    @SerialName("Wind") val wind: Wind? = null,
    @SerialName("WindGust") val gust: Wind? = null,
    @SerialName("CloudCover") val cloud: Double? = null,
    @SerialName("UVIndex") val uv: Double? = null,
)

@Serializable
private class Daily(@SerialName("DailyForecasts") val days: List<DayEntry>)

@Serializable
private class DayEntry(
    @SerialName("Date") val date: String,
    @SerialName("Sun") val sun: Sun? = null,
    @SerialName("Temperature") val temperature: Range? = null,
    @SerialName("Day") val day: Half? = null,
    @SerialName("Night") val night: Half? = null,
)

@Serializable
private class Sun(@SerialName("EpochRise") val rise: Long? = null, @SerialName("EpochSet") val set: Long? = null)

@Serializable
private class Range(@SerialName("Minimum") val minimum: Value? = null, @SerialName("Maximum") val maximum: Value? = null)

@Serializable
private class Peak(@SerialName("Maximum") val maximum: Double? = null)

@Suppress("LongParameterList") // AccuWeather's response fields.
@Serializable
private class Half(
    @SerialName("Icon") val icon: Int? = null,
    @SerialName("PrecipitationProbability") val probability: Double? = null,
    @SerialName("TotalLiquid") val liquid: Value? = null,
    @SerialName("Wind") val wind: Wind? = null,
    @SerialName("WindGust") val gust: Wind? = null,
    @SerialName("UVIndexFloat") val uv: Peak? = null,
)

private fun bad(): Nothing = throw SourceException(Problem.BAD_RESPONSE)

// Every decoding failure, a date that does not parse included, is an IllegalArgumentException.
private inline fun <T> reading(block: () -> T): T = try {
    block()
} catch (_: IllegalArgumentException) {
    bad()
}

internal fun parseAccuPlace(body: String): AccuPlace = reading {
    val location = json.decodeFromString<Location>(body)
    if (!LOCATION_KEY.matches(location.key)) bad()
    AccuPlace(location.key, TimeZone.of(location.timeZone.name).id)
}

internal fun parseAccuForecast(place: AccuPlace, current: String, hourly: String, daily: String): Forecast = reading {
    val now = json.decodeFromString<List<Now>>(current).firstOrNull() ?: bad()
    val hours = json.decodeFromString<List<Hourly>>(hourly).ifEmpty { bad() }
    val days = json.decodeFromString<Daily>(daily).days.ifEmpty { bad() }
    Forecast(place.timeZone, currentOf(now), hours.map(::hourOf), days.map(::dayOf))
}

/** A value in any other unit than the expected one means the response is unusable. */
private fun Value?.read(unit: Int, range: ClosedFloatingPointRange<Double>? = null): Double? {
    if (this?.value == null) return null
    if (this.unit != unit) bad()
    return value.within(range)
}

private fun Double?.within(range: ClosedFloatingPointRange<Double>?): Double? =
    this?.takeIf { it.isFinite() && (range == null || it in range) }

private fun currentOf(now: Now) = Current(
    time = Instant.fromEpochSeconds(now.epoch),
    temperatureC = now.temperature?.metric.read(CELSIUS),
    apparentTemperatureC = now.realFeel?.metric.read(CELSIUS),
    humidityPercent = now.humidity.within(PERCENT),
    precipitationMm = now.precipitation?.metric.read(MILLIMETRES, NON_NEGATIVE),
    windKmh = now.wind?.speed?.metric.read(KILOMETRES_PER_HOUR, NON_NEGATIVE),
    windDirectionDegrees = now.wind?.direction?.degrees.within(DEGREES),
    gustKmh = now.gust?.speed?.metric.read(KILOMETRES_PER_HOUR, NON_NEGATIVE),
    cloudPercent = now.cloud.within(PERCENT),
    condition = accuCondition(now.icon),
    isDay = now.isDay,
)

private fun hourOf(hour: Hourly) = Hour(
    time = Instant.fromEpochSeconds(hour.epoch),
    temperatureC = hour.temperature.read(CELSIUS),
    apparentTemperatureC = hour.realFeel.read(CELSIUS),
    precipitationProbabilityPercent = hour.probability.within(PERCENT),
    precipitationMm = hour.liquid.read(MILLIMETRES, NON_NEGATIVE),
    windKmh = hour.wind?.speed.read(KILOMETRES_PER_HOUR, NON_NEGATIVE),
    windDirectionDegrees = hour.wind?.direction?.degrees.within(DEGREES),
    gustKmh = hour.gust?.speed.read(KILOMETRES_PER_HOUR, NON_NEGATIVE),
    cloudPercent = hour.cloud.within(PERCENT),
    uvIndex = hour.uv.within(NON_NEGATIVE),
    condition = accuCondition(hour.icon),
    isDay = hour.isDay,
)

/**
 * AccuWeather splits a day into a day and a night half: peaks take the higher one, precipitation
 * needs both, and the condition is the day's. The date is the local date in AccuWeather's text.
 */
private fun dayOf(entry: DayEntry): Day {
    val halves = listOfNotNull(entry.day, entry.night)
    val liquid = halves.mapNotNull { it.liquid.read(MILLIMETRES, NON_NEGATIVE) }
    return Day(
        date = LocalDate.parse(entry.date.take(DATE_LENGTH)),
        maxTemperatureC = entry.temperature?.maximum.read(CELSIUS),
        minTemperatureC = entry.temperature?.minimum.read(CELSIUS),
        precipitationMm = liquid.takeIf { it.size == 2 }?.sum(),
        precipitationProbabilityPercent = halves.mapNotNull { it.probability.within(PERCENT) }.maxOrNull(),
        maxWindKmh = halves.mapNotNull { it.wind?.speed.read(KILOMETRES_PER_HOUR, NON_NEGATIVE) }.maxOrNull(),
        maxGustKmh = halves.mapNotNull { it.gust?.speed.read(KILOMETRES_PER_HOUR, NON_NEGATIVE) }.maxOrNull(),
        uvIndexMax = halves.mapNotNull { it.uv?.maximum.within(NON_NEGATIVE) }.maxOrNull(),
        condition = accuCondition(entry.day?.icon),
        sunrise = entry.sun?.rise?.let(Instant::fromEpochSeconds),
        sunset = entry.sun?.set?.let(Instant::fromEpochSeconds),
    )
}

/** AccuWeather's icon numbers. Hot, cold, windy and unlisted numbers name no weather condition. */
private val ICONS: Map<Int, WeatherCondition> = buildMap {
    fun icons(condition: WeatherCondition, vararg numbers: Int) = numbers.forEach { put(it, condition) }
    icons(WeatherCondition.CLEAR, 1, 33)
    icons(WeatherCondition.MAINLY_CLEAR, 2, 5, 34, 37)
    icons(WeatherCondition.PARTLY_CLOUDY, 3, 4, 6, 35, 36, 38)
    icons(WeatherCondition.OVERCAST, 7, 8)
    icons(WeatherCondition.FOG, 11)
    icons(WeatherCondition.RAIN_SHOWERS_MODERATE, 12, 13, 14, 39, 40)
    icons(WeatherCondition.THUNDERSTORM, 15, 16, 17, 41, 42)
    icons(WeatherCondition.RAIN_MODERATE, 18)
    icons(WeatherCondition.SNOW_SHOWERS_LIGHT, 19, 20, 21, 43)
    icons(WeatherCondition.SNOW_MODERATE, 22, 23, 44)
    icons(WeatherCondition.FREEZING_RAIN_LIGHT, 24, 25, 26)
    icons(WeatherCondition.SNOW_LIGHT, 29)
}

internal fun accuCondition(icon: Int?): WeatherCondition? = ICONS[icon]
