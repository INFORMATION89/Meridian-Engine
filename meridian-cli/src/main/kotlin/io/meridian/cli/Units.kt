package io.meridian.cli

import io.meridian.Problem
import io.meridian.WeatherCondition
import java.util.Locale

internal enum class Kind { TEMPERATURE, SPEED, LENGTH, PERCENT, DEGREES, UV }

internal object Conversions {
    private const val KMH_PER_MPH = 1.609344
    private const val MM_PER_INCH = 25.4

    /** From the engine's units (°C, km/h, mm, %) to display units. */
    fun convert(kind: Kind, value: Double, units: Units): Double = when (kind) {
        Kind.TEMPERATURE -> if (units == Units.IMPERIAL) value * 9.0 / 5.0 + 32.0 else value
        Kind.SPEED -> if (units == Units.IMPERIAL) value / KMH_PER_MPH else value
        Kind.LENGTH -> if (units == Units.IMPERIAL) value / MM_PER_INCH else value
        Kind.PERCENT, Kind.DEGREES, Kind.UV -> value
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

/** One plain sentence per problem. The live smoke check allow-lists these exact sentences (ci/cli_live_smoke.py). */
internal fun Problem.sentence(): String = when (this) {
    Problem.RATE_LIMITED -> "Open-Meteo's free request limit was reached. Try again in a few minutes."
    Problem.TIMEOUT -> "Open-Meteo did not answer in time."
    Problem.OFFLINE -> "Could not reach Open-Meteo. Check your internet connection."
    Problem.SOURCE_ERROR -> "Open-Meteo is not available right now."
    Problem.BAD_RESPONSE -> "Open-Meteo sent data that Meridian could not use."
    Problem.STORAGE_ERROR -> "Something went wrong inside Meridian."
}
