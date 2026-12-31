@file:UseSerializers(InstantMillisSerializer::class)

package io.meridian

import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * The forecast model behind a result. [BEST_MATCH] is Open-Meteo's own selection and the default.
 * [ACCUWEATHER] is AccuWeather's forecast and needs the user's own key; it is never blended.
 */
@Serializable
public enum class ForecastModel { BEST_MATCH, GFS_GLOBAL, ECMWF_IFS, ACCUWEATHER }

/** An equal-weight blend of [models] (wind as vectors; daily peak wind: GFS alone). [spread] is per hour; no rain probability. */
@Serializable
public data class Blend(val forecast: Forecast, val spread: List<HourSpread>, val models: List<ForecastModel>)

/** Model disagreement at one hour; null with fewer than two values. [rainAgreementPercent] is the share of models with >= 0.1 mm, not a probability. */
@Serializable
public data class HourSpread(
    val time: Instant, val temperatureMinC: Double?, val temperatureMaxC: Double?, val temperatureStdDevC: Double?,
    val precipitationMinMm: Double?, val precipitationMaxMm: Double?, val rainAgreementPercent: Double?,
)

private const val RAIN_MM = 0.1
private const val MODERATE_RAIN_MM = 2.5
private const val HEAVY_RAIN_MM = 7.6
private const val OVERCAST_PERCENT = 88.0
private const val PARTLY_CLOUDY_PERCENT = 50.0
private const val HALF_TURN = 180
private const val FULL_TURN = 360
private const val DIRECTION_SCALE = 1e6 // direction is rounded to 6 decimals
private const val PERCENT = 100.0
private const val MIN_MODELS = 2
private const val HOURS_PER_DAY = 24
private fun List<Double?>.mean(): Double? = filterNotNull().takeIf { it.isNotEmpty() }?.average()
private fun List<Double?>.atLeastTwo(): List<Double>? = filterNotNull().takeIf { it.size >= MIN_MODELS }

/** Rain or snow (light, moderate, heavy from 0.1, 2.5 and 7.6 mm/h) from blended values, else cloud; never a vote. */
@Suppress("CyclomaticComplexMethod") // One flat branch per condition threshold.
private fun blendedCondition(precipitationMm: Double?, temperatureC: Double?, cloudPercent: Double?): WeatherCondition? = when {
    precipitationMm != null && precipitationMm >= RAIN_MM -> {
        val first = if (temperatureC != null && temperatureC <= 0.0) WeatherCondition.SNOW_LIGHT else WeatherCondition.RAIN_LIGHT
        WeatherCondition.entries[first.ordinal + listOf(MODERATE_RAIN_MM, HEAVY_RAIN_MM).count { precipitationMm >= it }]
    }
    cloudPercent == null -> null
    cloudPercent >= OVERCAST_PERCENT -> WeatherCondition.OVERCAST
    cloudPercent >= PARTLY_CLOUDY_PERCENT -> WeatherCondition.PARTLY_CLOUDY
    else -> WeatherCondition.CLEAR
}

/** Mean of the wind vectors as (km/h, degrees): 350 and 10 degrees give 0, not 180. */
private fun windOf(hours: List<Hour>): Pair<Double, Double>? {
    val winds = hours.mapNotNull { h -> h.windKmh?.let { speed -> h.windDirectionDegrees?.let { speed to it * PI / HALF_TURN } } }
    if (winds.isEmpty()) return null
    val u = winds.map { (speed, angle) -> -speed * sin(angle) }.average()
    val v = winds.map { (speed, angle) -> -speed * cos(angle) }.average()
    return hypot(u, v) to round((atan2(-u, -v) * HALF_TURN / PI + FULL_TURN) % FULL_TURN * DIRECTION_SCALE) / DIRECTION_SCALE % FULL_TURN
}

private fun blendHour(time: Instant, hours: List<Hour>): Pair<Hour, HourSpread> {
    val temperature = hours.map { it.temperatureC }
    val precipitation = hours.map { it.precipitationMm }
    val wind = windOf(hours)
    val cloud = hours.map { it.cloudPercent }.mean()
    val hour = Hour(
        time, temperature.mean(), hours.map { it.apparentTemperatureC }.mean(), null, precipitation.mean(), wind?.first, wind?.second,
        hours.map { it.gustKmh }.mean(), cloud, hours.firstNotNullOfOrNull { it.uvIndex },
        blendedCondition(precipitation.mean(), temperature.mean(), cloud), hours.firstNotNullOfOrNull { it.isDay },
    )
    val temps = temperature.atLeastTwo()
    val rain = precipitation.atLeastTwo()
    val deviation = temps?.let { values -> sqrt(values.sumOf { (it - values.average()).let { d -> d * d } } / values.size) }
    val agreement = rain?.let { values -> values.count { it >= RAIN_MM } * PERCENT / values.size }
    return hour to HourSpread(time, temps?.min(), temps?.max(), deviation, rain?.min(), rain?.max(), agreement)
}

/**
 * Days from blended hours (sun times from the first model); a day under 24 hours keeps only its date and sun times.
 * The peak wind is the largest of [gfs]'s own hours, null without 24 of them (D-003).
 */
private fun blendDays(zone: TimeZone, hours: List<Hour>, template: List<Day>, gfs: List<Hour>): List<Day> {
    val byDate = hours.groupBy { it.time.toLocalDateTime(zone).date }
    val gfsWinds = gfs.groupBy({ it.time.toLocalDateTime(zone).date }, { it.windKmh })
    return template.map { day ->
        val of = byDate[day.date].orEmpty().takeIf { it.size >= HOURS_PER_DAY }.orEmpty()
        fun values(pick: (Hour) -> Double?) = of.mapNotNull(pick)
        Day(
            day.date, values { it.temperatureC }.maxOrNull(), values { it.temperatureC }.minOrNull(),
            values { it.precipitationMm }.takeIf { it.isNotEmpty() }?.sum(), null,
            gfsWinds[day.date]?.filterNotNull()?.takeIf { it.size >= HOURS_PER_DAY }?.maxOrNull(),
            values { it.gustKmh }.maxOrNull(), values { it.uvIndex }.maxOrNull(), of.mapNotNull { it.condition }.maxByOrNull { it.ordinal },
            day.sunrise, day.sunset,
        )
    }
}

/** Null when fewer than two models have an hourly temperature: a blend never degrades to one model. */
internal fun blendOf(models: List<Pair<ForecastModel, Forecast>>, now: Instant): Blend? {
    val carrying = models.filter { (_, forecast) -> forecast.hourly.any { it.temperatureC != null } }
    if (carrying.size < MIN_MODELS) return null
    val forecasts = carrying.map { it.second }
    val first = forecasts.first()
    val blended = first.hourly.indices.map { i -> blendHour(first.hourly[i].time, forecasts.mapNotNull { it.hourly.getOrNull(i) }) }
    val hours = blended.map { it.first }
    val current = hours.firstOrNull { now >= it.time && now < it.time + 1.hours }?.run {
        Current(time, temperatureC, apparentTemperatureC, null, precipitationMm, windKmh, windDirectionDegrees, gustKmh, cloudPercent, condition, isDay)
    }
    val gfs = carrying.firstOrNull { it.first == ForecastModel.GFS_GLOBAL }?.second?.hourly.orEmpty()
    val days = blendDays(TimeZone.of(first.timeZone), hours, first.daily, gfs)
    return Blend(Forecast(first.timeZone, current, hours, days), blended.map { it.second }, carrying.map { it.first })
}
