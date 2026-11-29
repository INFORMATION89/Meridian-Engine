package io.meridian.openmeteo

/**
 * SYNTHETIC test responses, built by hand from the documented Open-Meteo response shape.
 * They are not recorded from the live service; recorded fixtures are task 26.
 */
internal object SyntheticResponses {
    const val CURRENT_TIME = 1_700_000_000L

    fun current(
        overrides: Map<String, String> = emptyMap(),
        unitOverrides: Map<String, String> = emptyMap(),
        timezone: String = "America/Mexico_City",
    ): String {
        val values = mapOf(
            "temperature_2m" to "21.5", "apparent_temperature" to "20.0", "relative_humidity_2m" to "45",
            "weather_code" to "3", "wind_speed_10m" to "2.5", "wind_direction_10m" to "180",
            "wind_gusts_10m" to "6.0", "precipitation" to "0.2", "is_day" to "1",
        ) + overrides
        val units = mapOf(
            "temperature_2m" to "°C", "apparent_temperature" to "°C", "relative_humidity_2m" to "%",
            "weather_code" to "wmo code", "wind_speed_10m" to "m/s", "wind_direction_10m" to "°",
            "wind_gusts_10m" to "m/s", "precipitation" to "mm", "is_day" to "",
        ) + unitOverrides
        fun obj(m: Map<String, String>, quote: Boolean) =
            m.entries.joinToString(",") { (k, v) -> if (quote) "\"$k\":\"$v\"" else "\"$k\":$v" }
        return """{"timezone":"$timezone","current_units":{"time":"unixtime","interval":"seconds",${obj(units, true)}},""" +
            """"current":{"time":$CURRENT_TIME,"interval":900,${obj(values, false)}}}"""
    }

    /** A daily response for [times] (epoch seconds), all variables filled with simple values. */
    fun daily(times: List<Long>, timezone: String): String {
        val keys = OpenMeteoSpecs.daily.map { it.key }
        val units = mapOf("weather_code" to "wmo code", "precipitation_sum" to "mm", "precipitation_probability_max" to "%", "uv_index_max" to "")
        val unitJson = keys.joinToString(",") { """"$it":"${units[it] ?: if (it.startsWith("temperature")) "°C" else "m/s"}"""" }
        val data = keys.joinToString(",") { key ->
            val v = when (key) {
                "weather_code" -> "3"
                "precipitation_probability_max" -> "40"
                else -> "1.5"
            }
            """"$key":[${times.joinToString(",") { v }}]"""
        }
        return """{"timezone":"$timezone","daily_units":{"time":"unixtime",$unitJson},"daily":{"time":[${times.joinToString(",")}],$data}}"""
    }
}
