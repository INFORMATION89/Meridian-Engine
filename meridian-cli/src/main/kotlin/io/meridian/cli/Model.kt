package io.meridian.cli

import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.Sample
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.Series
import io.meridian.contractspike.TimeStatistic
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.WeatherCondition
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WmoWeatherCode
import java.util.Locale

internal enum class Kind { TEMPERATURE, SPEED, LENGTH, PERCENT, DEGREES, UV }

/** One shown value: where it comes from in the engine's data and what kind of number it is. */
internal class Field(val key: String, val kind: Kind, val quantity: Quantity, val statistic: TimeStatistic)

internal object Conversions {
    private const val KMH_PER_MS = 3.6
    private const val MPH_PER_MS = 2.2369362920544
    private const val MM_PER_INCH = 25.4

    /** From the engine's canonical units (°C, m/s, mm, fractions) to display units. */
    fun convert(kind: Kind, value: Double, units: Units): Double = when (kind) {
        Kind.TEMPERATURE -> if (units == Units.IMPERIAL) value * 9.0 / 5.0 + 32.0 else value
        Kind.SPEED -> value * if (units == Units.IMPERIAL) MPH_PER_MS else KMH_PER_MS
        Kind.LENGTH -> if (units == Units.IMPERIAL) value / MM_PER_INCH else value
        Kind.PERCENT -> value * 100.0
        Kind.DEGREES, Kind.UV -> value
    }

    fun decimals(kind: Kind, units: Units): Int = when (kind) {
        Kind.LENGTH -> if (units == Units.IMPERIAL) 2 else 1
        Kind.TEMPERATURE, Kind.SPEED, Kind.UV -> 1
        Kind.PERCENT, Kind.DEGREES -> 0
    }

    fun unitName(kind: Kind, units: Units): String = when (kind) {
        Kind.TEMPERATURE -> if (units == Units.IMPERIAL) "°F" else "°C"
        Kind.SPEED -> if (units == Units.IMPERIAL) "mph" else "km/h"
        Kind.LENGTH -> if (units == Units.IMPERIAL) "in" else "mm"
        Kind.PERCENT -> "%"
        Kind.DEGREES -> "°"
        Kind.UV -> "index"
    }

    /** A fixed number of decimals, never "-0.0". */
    fun format(value: Double, decimals: Int): String {
        val text = String.format(Locale.ROOT, "%.${decimals}f", value)
        return if (text.startsWith("-") && text.all { it == '-' || it == '0' || it == '.' }) text.substring(1) else text
    }
}

/** One time step (or day) of one view, with every value already in display units. */
internal class Row(
    /** Epoch millis for the current/hourly views; null for daily rows. */
    val stamp: Long?,
    /** YYYY-MM-DD for daily rows; null otherwise. */
    val date: String?,
    val weatherCode: Int?,
    val isDay: Boolean?,
    val values: Map<String, Double?>,
)

/** One view's content: rows plus the zone, or nothing with the reasons. */
internal class ViewData(val zoneId: String?, val rows: List<Row>, val stale: Boolean)

internal object Fields {
    private val temp = Quantity.AIR_TEMPERATURE
    val now: List<Field> = listOf(
        Field("temperature", Kind.TEMPERATURE, temp, TimeStatistic.INSTANTANEOUS),
        Field("apparentTemperature", Kind.TEMPERATURE, Quantity.APPARENT_TEMPERATURE, TimeStatistic.INSTANTANEOUS),
        Field("humidity", Kind.PERCENT, Quantity.RELATIVE_HUMIDITY, TimeStatistic.INSTANTANEOUS),
        Field("windSpeed", Kind.SPEED, Quantity.WIND_SPEED, TimeStatistic.INSTANTANEOUS),
        Field("windDirection", Kind.DEGREES, Quantity.WIND_FROM_DIRECTION, TimeStatistic.INSTANTANEOUS),
        Field("windGusts", Kind.SPEED, Quantity.WIND_GUST_SPEED, TimeStatistic.MAXIMUM),
        Field("precipitation", Kind.LENGTH, Quantity.PRECIPITATION_AMOUNT, TimeStatistic.ACCUMULATION),
    )
    val hourly: List<Field> = listOf(
        Field("temperature", Kind.TEMPERATURE, temp, TimeStatistic.INSTANTANEOUS),
        Field("apparentTemperature", Kind.TEMPERATURE, Quantity.APPARENT_TEMPERATURE, TimeStatistic.INSTANTANEOUS),
        Field("humidity", Kind.PERCENT, Quantity.RELATIVE_HUMIDITY, TimeStatistic.INSTANTANEOUS),
        Field("precipitation", Kind.LENGTH, Quantity.PRECIPITATION_AMOUNT, TimeStatistic.ACCUMULATION),
        Field("precipitationProbability", Kind.PERCENT, Quantity.PRECIPITATION_PROBABILITY, TimeStatistic.PROBABILITY_WITHIN),
        Field("windSpeed", Kind.SPEED, Quantity.WIND_SPEED, TimeStatistic.INSTANTANEOUS),
        Field("windDirection", Kind.DEGREES, Quantity.WIND_FROM_DIRECTION, TimeStatistic.INSTANTANEOUS),
        Field("windGusts", Kind.SPEED, Quantity.WIND_GUST_SPEED, TimeStatistic.MAXIMUM),
        Field("cloudCover", Kind.PERCENT, Quantity.CLOUD_COVER, TimeStatistic.INSTANTANEOUS),
    )
    val daily: List<Field> = listOf(
        Field("temperatureMax", Kind.TEMPERATURE, temp, TimeStatistic.MAXIMUM),
        Field("temperatureMin", Kind.TEMPERATURE, temp, TimeStatistic.MINIMUM),
        Field("precipitationSum", Kind.LENGTH, Quantity.PRECIPITATION_AMOUNT, TimeStatistic.ACCUMULATION),
        Field("precipitationProbabilityMax", Kind.PERCENT, Quantity.PRECIPITATION_PROBABILITY, TimeStatistic.MAXIMUM),
        Field("windSpeedMax", Kind.SPEED, Quantity.WIND_SPEED, TimeStatistic.MAXIMUM),
        Field("windGustsMax", Kind.SPEED, Quantity.WIND_GUST_SPEED, TimeStatistic.MAXIMUM),
        Field("uvIndexMax", Kind.UV, Quantity.UV_INDEX, TimeStatistic.MAXIMUM),
    )

    fun of(view: View): List<Field> = when (view) {
        View.CURRENT -> now
        View.HOURLY -> hourly
        View.DAILY -> daily
    }
}

internal fun View.feature(): WeatherFeature = when (this) {
    View.CURRENT -> WeatherFeature.CURRENT_CONDITIONS
    View.HOURLY -> WeatherFeature.HOURLY_FORECAST
    View.DAILY -> WeatherFeature.DAILY_FORECAST
}

/** Turns the engine's feature data into display rows. Conversion from m/s etc. happens here and only here. */
internal object Rows {
    private fun stampOf(sample: Sample): Long? = when (val t = sample.validTime) {
        is ValidTime.At -> t.epochMillis
        is ValidTime.Interval -> t.endEpochMillis
        is ValidTime.LocalDay -> null
    }

    private fun dateOf(sample: Sample): String? = (sample.validTime as? ValidTime.LocalDay)?.let {
        String.format(Locale.ROOT, "%04d-%02d-%02d", it.date.year, it.date.month, it.date.day)
    }

    private fun key(sample: Sample): Any? = stampOf(sample) ?: dateOf(sample)

    private fun valueOf(sample: Sample): Double? = (sample.value as? SampleValue.Present)?.value

    private fun find(series: List<Series>, quantity: Quantity, statistic: TimeStatistic): Series? =
        series.firstOrNull { it.quantity == quantity && it.statistic == statistic }

    /**
     * Rows for [view] from [data]. Time steps come from the weather-code series (daily) or the
     * temperature series; values of other series are matched by time. Hours and days that
     * have already ended are left out.
     */
    fun build(view: View, data: FeatureData, units: Units, nowMillis: Long, limit: Int): ViewData {
        val anchorStatistic = if (view == View.DAILY) TimeStatistic.MAXIMUM else TimeStatistic.INSTANTANEOUS
        val anchor = find(data.series, Quantity.WEATHER_CODE, anchorStatistic)
            ?: find(data.series, Quantity.AIR_TEMPERATURE, if (view == View.DAILY) TimeStatistic.MAXIMUM else TimeStatistic.INSTANTANEOUS)
        val code = find(data.series, Quantity.WEATHER_CODE, anchorStatistic)
        val daylight = find(data.series, Quantity.DAYLIGHT, TimeStatistic.INSTANTANEOUS)
        val fields = Fields.of(view).mapNotNull { f -> find(data.series, f.quantity, f.statistic)?.let { f to it } }
        val samples = anchor?.samples.orEmpty().filter { sample ->
            when (val t = sample.validTime) {
                is ValidTime.LocalDay -> t.endEpochMillis > nowMillis
                else -> view != View.HOURLY || (stampOf(sample) ?: 0L) > nowMillis - 3_600_000L
            }
        }
        val kept = if (view == View.CURRENT) samples.take(1) else samples.take(limit)
        val rows = kept.map { sample ->
            val k = key(sample)
            val values = linkedMapOf<String, Double?>()
            for (f in Fields.of(view)) {
                val series = fields.firstOrNull { it.first === f }?.second
                val raw = series?.samples?.firstOrNull { key(it) == k }?.let { valueOf(it) }
                values[f.key] = raw?.let { Conversions.convert(f.kind, it, units) }
            }
            val codeValue = code?.samples?.firstOrNull { key(it) == k }?.let { valueOf(it) }
            val dayValue = daylight?.samples?.firstOrNull { key(it) == k }?.let { valueOf(it) }
            Row(
                stamp = stampOf(sample),
                date = dateOf(sample),
                weatherCode = codeValue?.let { if (it == Math.floor(it)) it.toInt() else null },
                isDay = dayValue?.let { it == 1.0 },
                values = values,
            )
        }
        return ViewData(data.timeZone?.id, rows, data.freshness == io.meridian.contractspike.DataFreshness.STALE)
    }

    fun conditionOf(code: Int?): WeatherCondition? = code?.let { WmoWeatherCode.conditionOf(it) }
}

internal object ConditionText {
    fun of(condition: WeatherCondition?): String = when (condition) {
        null -> "–"
        WeatherCondition.CLEAR -> "Clear"
        WeatherCondition.MAINLY_CLEAR -> "Mainly clear"
        WeatherCondition.PARTLY_CLOUDY -> "Partly cloudy"
        WeatherCondition.OVERCAST -> "Overcast"
        WeatherCondition.FOG -> "Fog"
        WeatherCondition.RIME_FOG -> "Rime fog"
        WeatherCondition.DRIZZLE_LIGHT -> "Light drizzle"
        WeatherCondition.DRIZZLE_MODERATE -> "Drizzle"
        WeatherCondition.DRIZZLE_DENSE -> "Dense drizzle"
        WeatherCondition.FREEZING_DRIZZLE_LIGHT -> "Light freezing drizzle"
        WeatherCondition.FREEZING_DRIZZLE_DENSE -> "Dense freezing drizzle"
        WeatherCondition.RAIN_LIGHT -> "Light rain"
        WeatherCondition.RAIN_MODERATE -> "Rain"
        WeatherCondition.RAIN_HEAVY -> "Heavy rain"
        WeatherCondition.FREEZING_RAIN_LIGHT -> "Light freezing rain"
        WeatherCondition.FREEZING_RAIN_HEAVY -> "Heavy freezing rain"
        WeatherCondition.SNOW_LIGHT -> "Light snow"
        WeatherCondition.SNOW_MODERATE -> "Snow"
        WeatherCondition.SNOW_HEAVY -> "Heavy snow"
        WeatherCondition.SNOW_GRAINS -> "Snow grains"
        WeatherCondition.RAIN_SHOWERS_LIGHT -> "Light rain showers"
        WeatherCondition.RAIN_SHOWERS_MODERATE -> "Rain showers"
        WeatherCondition.RAIN_SHOWERS_VIOLENT -> "Violent rain showers"
        WeatherCondition.SNOW_SHOWERS_LIGHT -> "Light snow showers"
        WeatherCondition.SNOW_SHOWERS_HEAVY -> "Heavy snow showers"
        WeatherCondition.THUNDERSTORM -> "Thunderstorm"
        WeatherCondition.THUNDERSTORM_HAIL_LIGHT -> "Thunderstorm with light hail"
        WeatherCondition.THUNDERSTORM_HEAVY -> "Heavy thunderstorm"
        WeatherCondition.THUNDERSTORM_HAIL_HEAVY -> "Thunderstorm with heavy hail"
    }
}

internal object ProblemText {
    fun of(code: String): String = when (code) {
        "RATE_LIMITED" -> "Open-Meteo's free request limit was reached. Try again in a few minutes."
        "TIMEOUT" -> "Open-Meteo did not answer in time."
        "TRANSPORT_FAILURE" -> "Could not reach Open-Meteo. Check your internet connection."
        "SOURCE_UNAVAILABLE" -> "Open-Meteo is not available right now."
        "SOURCE_FAILURE" -> "Open-Meteo refused the request."
        "SOURCE_RESPONSE_INVALID" -> "Open-Meteo sent data that Meridian could not use."
        else -> "Something went wrong inside Meridian."
    }
}

/** Problems of one outcome, as engine code names. */
internal fun FeatureOutcome.problemCodes(): List<String> = when (this) {
    is FeatureOutcome.Available -> emptyList()
    is FeatureOutcome.Partial -> problems.map { it.code.name }
    is FeatureOutcome.Unavailable -> problems.map { it.code.name }
    is FeatureOutcome.Failed -> problems.map { it.code.name }
}
