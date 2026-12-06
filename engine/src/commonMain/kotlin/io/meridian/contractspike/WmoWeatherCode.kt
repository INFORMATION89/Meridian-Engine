package io.meridian.contractspike

/** A Meridian weather condition. Display text belongs to the consumer. */
@ExperimentalWeatherContractSpike
public enum class WeatherCondition {
    CLEAR,
    MAINLY_CLEAR,
    PARTLY_CLOUDY,
    OVERCAST,
    FOG,
    RIME_FOG,
    DRIZZLE_LIGHT,
    DRIZZLE_MODERATE,
    DRIZZLE_DENSE,
    FREEZING_DRIZZLE_LIGHT,
    FREEZING_DRIZZLE_DENSE,
    RAIN_LIGHT,
    RAIN_MODERATE,
    RAIN_HEAVY,
    FREEZING_RAIN_LIGHT,
    FREEZING_RAIN_HEAVY,
    SNOW_LIGHT,
    SNOW_MODERATE,
    SNOW_HEAVY,
    SNOW_GRAINS,
    RAIN_SHOWERS_LIGHT,
    RAIN_SHOWERS_MODERATE,
    RAIN_SHOWERS_VIOLENT,
    SNOW_SHOWERS_LIGHT,
    SNOW_SHOWERS_HEAVY,
    THUNDERSTORM,
    THUNDERSTORM_HAIL_LIGHT,
    THUNDERSTORM_HEAVY,
    THUNDERSTORM_HAIL_HEAVY,
}

/** Maps WMO weather codes (M1 spec 6.4) to [WeatherCondition]. Any code not in the table is invalid. */
@ExperimentalWeatherContractSpike
public object WmoWeatherCode {
    private val table: Map<Int, WeatherCondition> = mapOf(
        0 to WeatherCondition.CLEAR,
        1 to WeatherCondition.MAINLY_CLEAR,
        2 to WeatherCondition.PARTLY_CLOUDY,
        3 to WeatherCondition.OVERCAST,
        45 to WeatherCondition.FOG,
        48 to WeatherCondition.RIME_FOG,
        51 to WeatherCondition.DRIZZLE_LIGHT,
        53 to WeatherCondition.DRIZZLE_MODERATE,
        55 to WeatherCondition.DRIZZLE_DENSE,
        56 to WeatherCondition.FREEZING_DRIZZLE_LIGHT,
        57 to WeatherCondition.FREEZING_DRIZZLE_DENSE,
        61 to WeatherCondition.RAIN_LIGHT,
        63 to WeatherCondition.RAIN_MODERATE,
        65 to WeatherCondition.RAIN_HEAVY,
        66 to WeatherCondition.FREEZING_RAIN_LIGHT,
        67 to WeatherCondition.FREEZING_RAIN_HEAVY,
        71 to WeatherCondition.SNOW_LIGHT,
        73 to WeatherCondition.SNOW_MODERATE,
        75 to WeatherCondition.SNOW_HEAVY,
        77 to WeatherCondition.SNOW_GRAINS,
        80 to WeatherCondition.RAIN_SHOWERS_LIGHT,
        81 to WeatherCondition.RAIN_SHOWERS_MODERATE,
        82 to WeatherCondition.RAIN_SHOWERS_VIOLENT,
        85 to WeatherCondition.SNOW_SHOWERS_LIGHT,
        86 to WeatherCondition.SNOW_SHOWERS_HEAVY,
        95 to WeatherCondition.THUNDERSTORM,
        96 to WeatherCondition.THUNDERSTORM_HAIL_LIGHT,
        97 to WeatherCondition.THUNDERSTORM_HEAVY,
        99 to WeatherCondition.THUNDERSTORM_HAIL_HEAVY,
    )

    /** The condition for [code], or null when the code is not in the table. */
    public fun conditionOf(code: Int): WeatherCondition? = table[code]

    /** The condition for a stored code value (a sample's number), or null if it is not a table code. */
    public fun conditionOf(value: Double): WeatherCondition? {
        val whole = value.toInt()
        return if (whole.toDouble() == value) table[whole] else null
    }

    internal fun isValid(code: Int): Boolean = code in table
}
