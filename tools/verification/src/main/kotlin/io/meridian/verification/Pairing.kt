@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.meridian.verification

import io.meridian.Forecast
import io.meridian.ForecastModel
import io.meridian.Hour
import io.meridian.blendOf
import io.meridian.openmeteo.parseModels
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** The three scored forecasts, in this order everywhere. */
val METHODS = listOf("GFS", "IFS", "Blend")

private val MODEL_IDS = listOf("gfs_global", "ecmwf_ifs")
private const val KMH_PER_MS = 3.6
private const val HOURLY_LEAD_HOURS = 72
private const val HOURS_PER_DAY = 24
const val DAILY_LEAD_DAYS = 10
const val MIN_OBSERVED_HOURS = 20

enum class Daily(val label: String, val variable: Variable) {
    MAX_TEMPERATURE("daily maximum temperature", Variable.TEMPERATURE),
    MIN_TEMPERATURE("daily minimum temperature", Variable.TEMPERATURE),
    MAX_WIND("daily maximum wind", Variable.WIND),
}

/** One identical sample: the observation and the three forecasts ([METHODS] order). */
class Sample(val quantity: String, val station: String, val run: LocalDate, val leadDay: Int, val observed: Double, val forecasts: DoubleArray) {
    fun error(method: Int): Double = forecasts[method] - observed
}

/** The two models and the engine's blend of them, from one Single Runs response. */
class Run(val models: List<Forecast>, val blend: Forecast, val zone: TimeZone)

/** Null when the engine would not blend it: a model has no temperature in this run. */
fun parseRun(body: String): Run? {
    val root = Json.parseToJsonElement(body).jsonObject
    val zone = TimeZone.of(root.getValue("timezone").jsonPrimitive.content)
    // Single Runs gives no daily section outside UTC, and the engine builds blended days from its dates alone.
    val dates = root.getValue("hourly").jsonObject.getValue("time").jsonArray
        .map { Instant.fromEpochSeconds(it.jsonPrimitive.long).toLocalDateTime(zone).date }.distinct()
    val offset = root.getValue("utc_offset_seconds").jsonPrimitive.long
    // The parser reads a day's date as time + the response's offset in UTC.
    val daily = JsonObject(mapOf("time" to JsonArray(dates.map { JsonPrimitive(it.atStartOfDayIn(TimeZone.UTC).epochSeconds - offset) })))
    val models = parseModels(JsonObject(root + ("daily" to daily)).toString(), MODEL_IDS)
    val blend = blendOf(listOf(ForecastModel.GFS_GLOBAL, ForecastModel.ECMWF_IFS).zip(models), Instant.DISTANT_PAST) ?: return null
    return Run(models, blend.forecast, zone)
}

private fun Hour.value(variable: Variable): Double? = when (variable) {
    Variable.TEMPERATURE -> temperatureC
    Variable.WIND -> windKmh?.div(KMH_PER_MS)
}

private fun all(values: List<Double?>): DoubleArray? = values.filterNotNull().takeIf { it.size == values.size }?.toDoubleArray()

/** Hourly samples of lead hours 1..72 and, in [excluded], the counts of hours that could not be paired. */
fun hourlySamples(station: String, date: LocalDate, run: Run, observed: Observations, excluded: MutableMap<String, Int>): List<Sample> {
    val start = date.atStartOfDayIn(TimeZone.UTC)
    val byTime = (run.models + run.blend).map { forecast -> forecast.hourly.associateBy { it.time } }
    return Variable.entries.flatMap { variable ->
        (1..HOURLY_LEAD_HOURS).mapNotNull { lead ->
            val time = start + lead.hours
            val values = all(byTime.map { it[time]?.value(variable) })
            val truth = observed[variable, time]
            if (values == null || truth == null) {
                val reason = if (values == null) "forecast missing" else "observation missing"
                excluded.merge("${variable.label}, hourly: $reason", 1, Int::plus)
                null
            } else {
                Sample(variable.label, station, date, (lead - 1) / HOURS_PER_DAY + 1, truth, values)
            }
        }
    }
}

private fun dailyValue(daily: Daily, values: List<Double>): Double = if (daily == Daily.MIN_TEMPERATURE) values.min() else values.max()

/** Local days 1..10 (day 1 is the run date): 24 forecast hours, at least 20 observed hours. */
fun dailySamples(
    station: String, date: LocalDate, run: Run, observed: Observations, excluded: MutableMap<String, Int>,
    minObservedHours: Int = MIN_OBSERVED_HOURS,
): List<Sample> {
    val byDay = run.models.map { forecast -> forecast.hourly.groupBy { it.time.toLocalDateTime(run.zone).date } }
    val blendDays = run.blend.daily.associateBy { it.date }
    return Daily.entries.flatMap { daily ->
        (1..DAILY_LEAD_DAYS).mapNotNull { lead ->
            val day = date.plus(lead - 1, kotlinx.datetime.DateTimeUnit.DAY)
            val models = byDay.map { days ->
                val values = days[day].orEmpty().mapNotNull { it.value(daily.variable) }
                values.takeIf { it.size >= HOURS_PER_DAY }?.let { dailyValue(daily, it) }
            }
            // The blend column is the engine's own daily value.
            val blended = blendDays[day]?.let {
                when (daily) {
                    Daily.MAX_TEMPERATURE -> it.maxTemperatureC
                    Daily.MIN_TEMPERATURE -> it.minTemperatureC
                    Daily.MAX_WIND -> it.maxWindKmh?.div(KMH_PER_MS)
                }
            }
            val values = all(models + blended)
            val start = day.atStartOfDayIn(run.zone)
            val truth = (0 until HOURS_PER_DAY).mapNotNull { observed[daily.variable, start + it.hours] }
            if (values == null || truth.size < minObservedHours) {
                val reason = if (values == null) "forecast missing" else "observation missing"
                excluded.merge("${daily.label}: $reason", 1, Int::plus)
                null
            } else {
                Sample(daily.label, station, date, lead, dailyValue(daily, truth), values)
            }
        }
    }
}
