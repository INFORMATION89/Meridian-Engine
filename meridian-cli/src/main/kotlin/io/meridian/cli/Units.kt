package io.meridian.cli

import io.meridian.ForecastModel
import io.meridian.Problem
import io.meridian.WeatherCondition
import java.util.Locale

private const val KMH_PER_MPH = 1.609344
private const val MM_PER_INCH = 25.4
private const val FAHRENHEIT_SCALE = 9.0 / 5.0
private const val FAHRENHEIT_OFFSET = 32.0

/** The kind of a shown number: its metric and imperial unit and decimals, and the conversion from the engine's units (°C, km/h, mm, %). */
internal enum class Kind(
    val metricUnit: String,
    val imperialUnit: String,
    val metricDecimals: Int,
    val imperialDecimals: Int,
    val toImperial: (Double) -> Double,
) {
    TEMPERATURE("°C", "°F", 1, 1, { it * FAHRENHEIT_SCALE + FAHRENHEIT_OFFSET }),
    SPEED("km/h", "mph", 1, 1, { it / KMH_PER_MPH }),
    LENGTH("mm", "in", 1, 2, { it / MM_PER_INCH }),
    PERCENT("%", "%", 0, 0, { it }),
    DEGREES("°", "°", 0, 0, { it }),
    UV("index", "index", 1, 1, { it }),
}

internal object Conversions {
    fun convert(kind: Kind, value: Double, units: Units): Double = if (units == Units.IMPERIAL) kind.toImperial(value) else value

    fun decimals(kind: Kind, units: Units): Int = if (units == Units.IMPERIAL) kind.imperialDecimals else kind.metricDecimals

    fun unitName(kind: Kind, units: Units): String = if (units == Units.IMPERIAL) kind.imperialUnit else kind.metricUnit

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

/** One plain sentence per problem. The live smoke check allow-lists these exact sentences (ci/cli_live_smoke.py). */
internal fun Problem.sentence(model: ForecastModel = ForecastModel.BEST_MATCH): String =
    if (model == ForecastModel.ACCUWEATHER) accuWeatherSentence() else openMeteoSentence()

private fun Problem.accuWeatherSentence(): String = when (this) {
    Problem.KEY_REJECTED -> "AccuWeather did not accept the key. Set MERIDIAN_ACCUWEATHER_KEY to your own AccuWeather API key."
    Problem.RATE_LIMITED -> "AccuWeather is limiting requests or is unavailable. Check your plan's limit and try again later."
    Problem.OFFLINE, Problem.TIMEOUT -> "Could not reach AccuWeather in time. Check your internet connection."
    Problem.SOURCE_ERROR -> "AccuWeather is not available right now."
    Problem.BAD_RESPONSE -> "AccuWeather sent data that Meridian could not use."
    Problem.STORAGE_ERROR -> "Something went wrong inside Meridian."
}

private fun Problem.openMeteoSentence(): String = when (this) {
    Problem.RATE_LIMITED -> "Open-Meteo's free request limit was reached. Try again in a few minutes."
    Problem.TIMEOUT -> "Open-Meteo did not answer in time."
    Problem.OFFLINE -> "Could not reach Open-Meteo. Check your internet connection."
    Problem.SOURCE_ERROR -> "Open-Meteo is not available right now."
    Problem.BAD_RESPONSE -> "Open-Meteo sent data that Meridian could not use."
    // Open-Meteo takes no key, so this cannot happen here.
    Problem.STORAGE_ERROR, Problem.KEY_REJECTED -> "Something went wrong inside Meridian."
}
