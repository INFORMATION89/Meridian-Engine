@file:UseSerializers(InstantMillisSerializer::class)

package io.meridian

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.PI
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The forecast model behind a result. [BEST_MATCH] is Open-Meteo's own selection and the default. */
@Serializable
public enum class ForecastModel { BEST_MATCH, GFS_GLOBAL, ECMWF_IFS }

/**
 * An equal-weight blend of the named [models] (each hour is the mean of the models that have a
 * value; wind is averaged as vectors). [spread] has one entry per hour of [forecast] and shows
 * how far the models disagree. Precipitation probability is not blended and is null.
 */
@Serializable
public data class Blend(val forecast: Forecast, val spread: List<HourSpread>, val models: List<ForecastModel>)

/**
 * Disagreement between the models at one hour. Every field is null when fewer than two models
 * have a value. [rainAgreementPercent] is the share of models with at least 0.1 mm; it is
 * agreement, never a probability.
 */
@Serializable
public data class HourSpread(
    val time: Instant,
    val temperatureMinC: Double?,
    val temperatureMaxC: Double?,
    val temperatureStdDevC: Double?,
    val precipitationMinMm: Double?,
    val precipitationMaxMm: Double?,
    val rainAgreementPercent: Double?,
)

private const val RAIN_MM = 0.1
private const val OVERCAST_PERCENT = 88.0
private const val PARTLY_CLOUDY_PERCENT = 50.0
private const val MODERATE_MM = 2.5
private const val HEAVY_MM = 7.6
private const val FULL_CIRCLE = 360.0
private const val PERCENT = 100.0
private const val DEGREE_DECIMALS = 1e6
private const val HOURS_PER_DAY = 24
private const val MIN_MODELS = 2

private fun List<Double?>.mean(): Double? = filterNotNull().takeIf { it.isNotEmpty() }?.average()

/** Min, max (and so on) need at least two values to say anything about disagreement. */
private fun List<Double?>.pair(): List<Double>? = filterNotNull().takeIf { it.size >= MIN_MODELS }

private val RAIN_BY_LEVEL = listOf(WeatherCondition.RAIN_LIGHT, WeatherCondition.RAIN_MODERATE, WeatherCondition.RAIN_HEAVY)
private val SNOW_BY_LEVEL = listOf(WeatherCondition.SNOW_LIGHT, WeatherCondition.SNOW_MODERATE, WeatherCondition.SNOW_HEAVY)

/** Rain or snow by intensity from the blended precipitation, else cloud; never a vote of the models. */
private fun blendedCondition(precipitationMm: Double?, temperatureC: Double?, cloudPercent: Double?): WeatherCondition? =
    if (precipitationMm != null && precipitationMm >= RAIN_MM) {
        val level = listOf(MODERATE_MM, HEAVY_MM).count { precipitationMm >= it }
        (if (temperatureC != null && temperatureC <= 0.0) SNOW_BY_LEVEL else RAIN_BY_LEVEL)[level]
    } else {
        cloudPercent?.let(::cloudCondition)
    }

private fun cloudCondition(cloudPercent: Double): WeatherCondition = when {
    cloudPercent >= OVERCAST_PERCENT -> WeatherCondition.OVERCAST
    cloudPercent >= PARTLY_CLOUDY_PERCENT -> WeatherCondition.PARTLY_CLOUDY
    else -> WeatherCondition.CLEAR
}

/** Mean of the wind vectors, back to (speed km/h, direction degrees). 350 and 10 degrees give 0, not 180. */
private fun windOf(hours: List<Hour>): Pair<Double, Double>? {
    val winds = hours.mapNotNull { h -> h.windKmh?.let { speed -> h.windDirectionDegrees?.let { speed to it } } }
    if (winds.isEmpty()) return null
    val toward = winds.map { (speed, degrees) -> degrees.toRadians() to speed }
    val u = toward.map { (angle, speed) -> -speed * sin(angle) }.average()
    val v = toward.map { (angle, speed) -> -speed * cos(angle) }.average()
    val degrees = atan2(-u, -v) * HALF_CIRCLE / PI
    // Rounding hides float noise (359.9999999 would show as 360).
    return hypot(u, v) to (round(((degrees + FULL_CIRCLE) % FULL_CIRCLE) * DEGREE_DECIMALS) / DEGREE_DECIMALS) % FULL_CIRCLE
}

private const val HALF_CIRCLE = 180.0
private fun Double.toRadians() = this * PI / HALF_CIRCLE

private fun standardDeviation(values: List<Double>): Double {
    val mean = values.average()
    return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
}

private fun blendHour(time: Instant, hours: List<Hour>): Pair<Hour, HourSpread> {
    val temperature = hours.map { it.temperatureC }
    val precipitation = hours.map { it.precipitationMm }
    val wind = windOf(hours)
    val blendedTemperature = temperature.mean()
    val blendedPrecipitation = precipitation.mean()
    val blendedCloud = hours.map { it.cloudPercent }.mean()
    val hour = Hour(
        time, blendedTemperature, hours.map { it.apparentTemperatureC }.mean(), null, blendedPrecipitation,
        wind?.first, wind?.second, hours.map { it.gustKmh }.mean(), blendedCloud,
        hours.firstNotNullOfOrNull { it.uvIndex }, blendedCondition(blendedPrecipitation, blendedTemperature, blendedCloud),
        hours.firstNotNullOfOrNull { it.isDay },
    )
    val temperatures = temperature.pair()
    val rain = precipitation.pair()
    val spread = HourSpread(
        time, temperatures?.min(), temperatures?.max(),
        temperatures?.let(::standardDeviation),
        rain?.min(), rain?.max(), rain?.let { values -> values.count { it >= RAIN_MM } * PERCENT / values.size },
    )
    return hour to spread
}

/** Days are made from blended hours; a day with fewer than 24 hours keeps only its date and sun times. */
private fun blendDays(zone: TimeZone, hours: List<Hour>, template: List<Day>): List<Day> {
    val byDate = hours.groupBy { it.time.toLocalDateTime(zone).date }
    return template.map { day ->
        val of = byDate[day.date].orEmpty().takeIf { it.size >= HOURS_PER_DAY }
        fun values(pick: (Hour) -> Double?) = of?.mapNotNull(pick).orEmpty()
        val temperatures = values { it.temperatureC }
        val precipitation = values { it.precipitationMm }
        Day(
            day.date, temperatures.maxOrNull(), temperatures.minOrNull(), precipitation.takeIf { it.isNotEmpty() }?.sum(), null,
            values { it.windKmh }.maxOrNull(), values { it.gustKmh }.maxOrNull(), values { it.uvIndex }.maxOrNull(),
            of?.mapNotNull { it.condition }?.maxByOrNull { it.ordinal }, day.sunrise, day.sunset,
        )
    }
}

/**
 * Blends per-model forecasts that share one time grid. Returns null when fewer than two models
 * have an hourly temperature: a blend never silently degrades to one model.
 */
internal fun blendOf(models: List<Pair<ForecastModel, Forecast>>, now: Instant): Blend? {
    val carrying = models.filter { (_, forecast) -> forecast.hourly.any { it.temperatureC != null } }
    if (carrying.size < MIN_MODELS) return null
    val forecasts = carrying.map { it.second }
    val first = forecasts.first()
    val blended = first.hourly.indices.map { i ->
        blendHour(first.hourly[i].time, forecasts.mapNotNull { it.hourly.getOrNull(i) })
    }
    val hours = blended.map { it.first }
    val zone = TimeZone.of(first.timeZone)
    val template = forecasts.firstOrNull { it.daily.isNotEmpty() }?.daily.orEmpty().map { day ->
        day.copy(
            sunrise = forecasts.firstNotNullOfOrNull { f -> f.daily.firstOrNull { it.date == day.date }?.sunrise },
            sunset = forecasts.firstNotNullOfOrNull { f -> f.daily.firstOrNull { it.date == day.date }?.sunset },
        )
    }
    val current = hours.firstOrNull { now >= it.time && now < it.time + 1.hours }?.let {
        Current(
            it.time, it.temperatureC, it.apparentTemperatureC, null, it.precipitationMm, it.windKmh, it.windDirectionDegrees,
            it.gustKmh, it.cloudPercent, it.condition, it.isDay,
        )
    }
    return Blend(Forecast(first.timeZone, current, hours, blendDays(zone, hours, template)), blended.map { it.second }, carrying.map { it.first })
}
