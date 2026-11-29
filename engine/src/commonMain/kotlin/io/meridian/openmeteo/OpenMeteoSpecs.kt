@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.MethodId
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.TimeStatistic
import io.meridian.contractspike.VerticalReference
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherUnit
import io.meridian.contractspike.WmoWeatherCode

/** How a variable's time is read (M1 spec section 6.2). */
internal enum class TimeKind {
    /** The moment itself. */
    INSTANT,

    /** Hourly: the hour before the timestamp. Current: the `interval` seconds before it. */
    PRECEDING_WINDOW,

    /** A local calendar day. */
    DAY,
}

/** One Open-Meteo variable and how it maps to the Meridian model (M1 spec section 6.3). */
internal class VariableSpec(
    val key: String,
    /** Unit strings Open-Meteo may report for this variable; anything else is a unit mismatch. */
    val units: Set<String>,
    val quantity: Quantity,
    val unit: WeatherUnit,
    val statistic: TimeStatistic,
    val vertical: VerticalReference?,
    val timeKind: TimeKind,
    val divisor: Double = 1.0,
    val min: Double? = null,
    val max: Double? = null,
    val method: MethodId? = null,
    val isAllowed: (Double) -> Boolean = { true },
)

internal object OpenMeteoSpecs {
    private val apparentMethod = MethodId("open-meteo-apparent", "1")
    private val celsius = setOf("°C")
    private val percent = setOf("%")
    private val mm = setOf("mm")
    private val metresPerSecond = setOf("m/s")
    private val degrees = setOf("°")
    private val wmo = setOf("wmo code")
    private val flagUnits = setOf("", "0/1")
    private val uvUnits = setOf("", "index")

    private fun isWhole(v: Double) = v == kotlin.math.floor(v)
    private val weatherCode: (Double) -> Boolean = { isWhole(it) && WmoWeatherCode.isValid(it.toInt()) }
    private val flag: (Double) -> Boolean = { it == 0.0 || it == 1.0 }

    private fun instant(
        key: String, units: Set<String>, q: Quantity, u: WeatherUnit, v: VerticalReference?,
        divisor: Double = 1.0, min: Double? = null, max: Double? = null, method: MethodId? = null,
        allowed: (Double) -> Boolean = { true },
    ) = VariableSpec(key, units, q, u, TimeStatistic.INSTANTANEOUS, v, TimeKind.INSTANT, divisor, min, max, method, allowed)

    private fun window(
        key: String, units: Set<String>, q: Quantity, u: WeatherUnit, s: TimeStatistic, v: VerticalReference?,
        divisor: Double = 1.0, min: Double? = null, max: Double? = null,
    ) = VariableSpec(key, units, q, u, s, v, TimeKind.PRECEDING_WINDOW, divisor, min, max)

    private fun day(
        key: String, units: Set<String>, q: Quantity, u: WeatherUnit, s: TimeStatistic, v: VerticalReference?,
        divisor: Double = 1.0, min: Double? = null, max: Double? = null,
        allowed: (Double) -> Boolean = { true },
    ) = VariableSpec(key, units, q, u, s, v, TimeKind.DAY, divisor, min, max, null, allowed)

    private val temp = VerticalReference.ABOVE_GROUND_2M
    private val wind = VerticalReference.ABOVE_GROUND_10M

    val current: List<VariableSpec> = listOf(
        instant("temperature_2m", celsius, Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, temp),
        instant("apparent_temperature", celsius, Quantity.APPARENT_TEMPERATURE, WeatherUnit.CELSIUS, temp, method = apparentMethod),
        instant("relative_humidity_2m", percent, Quantity.RELATIVE_HUMIDITY, WeatherUnit.FRACTION, temp, 100.0, 0.0, 1.0),
        instant("weather_code", wmo, Quantity.WEATHER_CODE, WeatherUnit.WMO_CODE, null, allowed = weatherCode),
        instant("wind_speed_10m", metresPerSecond, Quantity.WIND_SPEED, WeatherUnit.METRES_PER_SECOND, wind, min = 0.0),
        instant("wind_direction_10m", degrees, Quantity.WIND_FROM_DIRECTION, WeatherUnit.DEGREES, wind, min = 0.0, max = 360.0),
        window("wind_gusts_10m", metresPerSecond, Quantity.WIND_GUST_SPEED, WeatherUnit.METRES_PER_SECOND, TimeStatistic.MAXIMUM, wind, min = 0.0),
        window("precipitation", mm, Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, min = 0.0),
        instant("is_day", flagUnits, Quantity.DAYLIGHT, WeatherUnit.FLAG, null, allowed = flag),
    )

    val hourly: List<VariableSpec> = listOf(
        instant("temperature_2m", celsius, Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, temp),
        instant("apparent_temperature", celsius, Quantity.APPARENT_TEMPERATURE, WeatherUnit.CELSIUS, temp, method = apparentMethod),
        instant("relative_humidity_2m", percent, Quantity.RELATIVE_HUMIDITY, WeatherUnit.FRACTION, temp, 100.0, 0.0, 1.0),
        window("precipitation", mm, Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, min = 0.0),
        window("precipitation_probability", percent, Quantity.PRECIPITATION_PROBABILITY, WeatherUnit.FRACTION, TimeStatistic.PROBABILITY_WITHIN, null, 100.0, 0.0, 1.0),
        instant("weather_code", wmo, Quantity.WEATHER_CODE, WeatherUnit.WMO_CODE, null, allowed = weatherCode),
        instant("wind_speed_10m", metresPerSecond, Quantity.WIND_SPEED, WeatherUnit.METRES_PER_SECOND, wind, min = 0.0),
        instant("wind_direction_10m", degrees, Quantity.WIND_FROM_DIRECTION, WeatherUnit.DEGREES, wind, min = 0.0, max = 360.0),
        window("wind_gusts_10m", metresPerSecond, Quantity.WIND_GUST_SPEED, WeatherUnit.METRES_PER_SECOND, TimeStatistic.MAXIMUM, wind, min = 0.0),
        instant("cloud_cover", percent, Quantity.CLOUD_COVER, WeatherUnit.FRACTION, null, 100.0, 0.0, 1.0),
        instant("is_day", flagUnits, Quantity.DAYLIGHT, WeatherUnit.FLAG, null, allowed = flag),
    )

    val daily: List<VariableSpec> = listOf(
        day("weather_code", wmo, Quantity.WEATHER_CODE, WeatherUnit.WMO_CODE, TimeStatistic.MAXIMUM, null, allowed = weatherCode),
        day("temperature_2m_max", celsius, Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.MAXIMUM, temp),
        day("temperature_2m_min", celsius, Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.MINIMUM, temp),
        day("precipitation_sum", mm, Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, min = 0.0),
        day("precipitation_probability_max", percent, Quantity.PRECIPITATION_PROBABILITY, WeatherUnit.FRACTION, TimeStatistic.MAXIMUM, null, 100.0, 0.0, 1.0),
        day("wind_speed_10m_max", metresPerSecond, Quantity.WIND_SPEED, WeatherUnit.METRES_PER_SECOND, TimeStatistic.MAXIMUM, wind, min = 0.0),
        day("wind_gusts_10m_max", metresPerSecond, Quantity.WIND_GUST_SPEED, WeatherUnit.METRES_PER_SECOND, TimeStatistic.MAXIMUM, wind, min = 0.0),
        day("uv_index_max", uvUnits, Quantity.UV_INDEX, WeatherUnit.UV_INDEX, TimeStatistic.MAXIMUM, null, min = 0.0),
    )

    fun specsOf(feature: WeatherFeature): List<VariableSpec> = when (feature) {
        WeatherFeature.CURRENT_CONDITIONS -> current
        WeatherFeature.HOURLY_FORECAST -> hourly
        WeatherFeature.DAILY_FORECAST -> daily
    }

    /** The JSON section name and the request parameter for a feature. */
    fun sectionOf(feature: WeatherFeature): String = when (feature) {
        WeatherFeature.CURRENT_CONDITIONS -> "current"
        WeatherFeature.HOURLY_FORECAST -> "hourly"
        WeatherFeature.DAILY_FORECAST -> "daily"
    }
}
