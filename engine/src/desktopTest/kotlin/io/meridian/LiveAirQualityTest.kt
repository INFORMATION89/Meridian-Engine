package io.meridian

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * Manual live check of `airQuality()` for two public city points, through the public API. Does
 * nothing unless MERIDIAN_LIVE_AIR=true, so ordinary runs stay offline. Writes only the values
 * seen, credit texts and problem codes. A pass says nothing about how accurate the model is.
 */
class LiveAirQualityTest {
    @Test
    fun readsLiveAirQualityForMexicoCityAndLosAngeles() = runBlocking<Unit> {
        if (System.getenv("MERIDIAN_LIVE_AIR") != "true") return@runBlocking
        val places = listOf("Mexico City" to LatLon(19.4326, -99.1332), "Los Angeles" to LatLon(34.05, -118.24))
        val lines = mutableListOf<String>()
        val failures = mutableListOf<String>()
        Meridian.create().use { engine ->
            for ((name, point) in places) {
                val outcome = engine.airQuality(point)
                if (outcome !is Outcome.Ok) {
                    lines += "$name: failed problem=${(outcome as Outcome.Failed).problem}"
                    failures += name
                    continue
                }
                val now = outcome.value.current
                val credits = outcome.attributions.map { it.text }
                lines += "$name: ok usAqi=${now?.usAqi} europeanAqi=${now?.europeanAqi} pm25=${now?.pm25} " +
                    "pm10=${now?.pm10} ozone=${now?.ozone} hours=${outcome.value.hourly.size} " +
                    "hasPollen=${outcome.value.hasPollen}"
                lines += "$name: credits=${credits.joinToString(" | ")}"
                val hasValue = now != null &&
                    listOf(now.usAqi, now.europeanAqi, now.pm25, now.pm10, now.ozone).any { it != null }
                val hasCredits = credits.any { "Open-Meteo" in it } && credits.any { "Copernicus" in it }
                if (!hasValue || outcome.value.hasPollen || !hasCredits) failures += name
            }
        }
        File("build/live-air.txt").apply { parentFile.mkdirs() }.writeText(lines.joinToString("\n", postfix = "\n"))
        assertTrue(failures.isEmpty(), "Live air quality check failed for $failures")
    }
}
