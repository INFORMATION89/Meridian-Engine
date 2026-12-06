package io.meridian.cli

import io.meridian.Problem
import io.meridian.WeatherCondition
import java.util.Locale

private const val KMH_PER_MPH = 1.609344
private const val MM_PER_INCH = 25.4
private const val FAHRENHEIT_SCALE = 9.0 / 5.0
private const val FAHRENHEIT_OFFSET = 32.0

/** A unit's name and how many decimals its numbers show. */
internal class Scale(val unit: String, val decimals: Int)

/**
 * The kind of a shown number: its metric and imperial scale, and the conversion from the engine's units
 * (°C, km/h, mm, %).
 */
internal enum class Kind(val metric: Scale, val imperial: Scale, val toImperial: (Double) -> Double) {
    TEMPERATURE(Scale("°C", 1), Scale("°F", 1), { it * FAHRENHEIT_SCALE + FAHRENHEIT_OFFSET }),
    SPEED(Scale("km/h", 1), Scale("mph", 1), { it / KMH_PER_MPH }),
    LENGTH(Scale("mm", 1), Scale("in", 2), { it / MM_PER_INCH }),
    PERCENT(Scale("%", 0), Scale("%", 0), { it }),
    DEGREES(Scale("°", 0), Scale("°", 0), { it }),
    UV(Scale("index", 1), Scale("index", 1), { it }),
}

internal object Conversions {
    private fun Kind.scale(units: Units) = if (units == Units.IMPERIAL) imperial else metric

    fun convert(kind: Kind, value: Double, units: Units): Double =
        if (units == Units.IMPERIAL) kind.toImperial(value) else value

    fun decimals(kind: Kind, units: Units): Int = kind.scale(units).decimals

    fun unitName(kind: Kind, units: Units): String = kind.scale(units).unit

    /** A fixed number of decimals, never "-0.0". */
    fun format(value: Double, decimals: Int): String {
        val text = String.format(Locale.ROOT, "%.${decimals}f", value)
        return if (text.startsWith("-") && text.all { it in "-0." }) text.substring(1) else text
    }
}

internal object ConditionText {
    private val text: Map<WeatherCondition, String> = mapOf(
        WeatherCondition.CLEAR to "Clear",
        WeatherCondition.MAINLY_CLEAR to "Mainly clear",
        WeatherCondition.PARTLY_CLOUDY to "Partly cloudy",
        WeatherCondition.OVERCAST to "Overcast",
        WeatherCondition.FOG to "Fog",
        WeatherCondition.RIME_FOG to "Rime fog",
        WeatherCondition.DRIZZLE_LIGHT to "Light drizzle",
        WeatherCondition.DRIZZLE_MODERATE to "Drizzle",
        WeatherCondition.DRIZZLE_DENSE to "Dense drizzle",
        WeatherCondition.FREEZING_DRIZZLE_LIGHT to "Light freezing drizzle",
        WeatherCondition.FREEZING_DRIZZLE_DENSE to "Dense freezing drizzle",
        WeatherCondition.RAIN_LIGHT to "Light rain",
        WeatherCondition.RAIN_MODERATE to "Rain",
        WeatherCondition.RAIN_HEAVY to "Heavy rain",
        WeatherCondition.FREEZING_RAIN_LIGHT to "Light freezing rain",
        WeatherCondition.FREEZING_RAIN_HEAVY to "Heavy freezing rain",
        WeatherCondition.SNOW_LIGHT to "Light snow",
        WeatherCondition.SNOW_MODERATE to "Snow",
        WeatherCondition.SNOW_HEAVY to "Heavy snow",
        WeatherCondition.SNOW_GRAINS to "Snow grains",
        WeatherCondition.RAIN_SHOWERS_LIGHT to "Light rain showers",
        WeatherCondition.RAIN_SHOWERS_MODERATE to "Rain showers",
        WeatherCondition.RAIN_SHOWERS_VIOLENT to "Violent rain showers",
        WeatherCondition.SNOW_SHOWERS_LIGHT to "Light snow showers",
        WeatherCondition.SNOW_SHOWERS_HEAVY to "Heavy snow showers",
        WeatherCondition.THUNDERSTORM to "Thunderstorm",
        WeatherCondition.THUNDERSTORM_HAIL_LIGHT to "Thunderstorm with light hail",
        WeatherCondition.THUNDERSTORM_HEAVY to "Heavy thunderstorm",
        WeatherCondition.THUNDERSTORM_HAIL_HEAVY to "Thunderstorm with heavy hail",
    )

    fun of(condition: WeatherCondition?): String = condition?.let { text.getValue(it) } ?: "–"
}

private val SENTENCES: Map<Problem, String> = mapOf(
    Problem.RATE_LIMITED to "Open-Meteo's free request limit was reached. Try again in a few minutes.",
    Problem.TIMEOUT to "Open-Meteo did not answer in time.",
    Problem.OFFLINE to "Could not reach Open-Meteo. Check your internet connection.",
    Problem.SOURCE_ERROR to "Open-Meteo is not available right now.",
    Problem.BAD_RESPONSE to "Open-Meteo sent data that Meridian could not use.",
    Problem.STORAGE_ERROR to "Something went wrong inside Meridian.",
)

/** One plain sentence per problem. The live smoke check allow-lists these exact sentences (ci/cli_live_smoke.py). */
internal fun Problem.sentence(): String = SENTENCES.getValue(this)
