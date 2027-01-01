package io.meridian.consumer

import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.Outcome

/**
 * Manual live check of `airQuality()` for two public city points. Prints only the values seen,
 * credit texts and problem codes. A pass proves the call works, not that the model is accurate.
 */
internal suspend fun liveAirQuality() {
    val places = listOf("Mexico City" to LatLon(19.4326, -99.1332), "Los Angeles" to LatLon(34.05, -118.24))
    var passed = true
    Meridian.create().use { engine ->
        for ((name, point) in places) {
            when (val outcome = engine.airQuality(point)) {
                is Outcome.Failed -> {
                    println("$name: failed, problem=${outcome.problem}")
                    passed = false
                }
                is Outcome.Ok -> {
                    val air = outcome.value
                    val now = air.current
                    val credits = outcome.attributions.map { it.text }
                    println(
                        "$name: ok usAqi=${now?.usAqi} europeanAqi=${now?.europeanAqi} pm25=${now?.pm25} " +
                            "pm10=${now?.pm10} ozone=${now?.ozone} hours=${air.hourly.size} hasPollen=${air.hasPollen}",
                    )
                    println("$name: credits=${credits.joinToString(" | ")}")
                    val hasValue = now != null &&
                        listOf(now.usAqi, now.europeanAqi, now.pm25, now.pm10, now.ozone).any { it != null }
                    val hasCredits = credits.any { "Open-Meteo" in it } && credits.any { "Copernicus" in it }
                    if (!hasValue || air.hasPollen || !hasCredits) passed = false
                }
            }
        }
    }
    check(passed) { "Live air quality check failed" }
}
