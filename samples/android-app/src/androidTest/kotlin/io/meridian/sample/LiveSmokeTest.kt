package io.meridian.sample

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.meridian.AlertCoverage
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.Outcome
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in live check: reads real Open-Meteo (forecast and air quality) and the real alert feeds.
 * Skipped unless the instrumentation argument `live=true` is passed. Logs only coverage, alert
 * count, outcome kinds, problem codes, air quality values and credits (tag MeridianLive). It never logs coordinates,
 * alert text or response bodies, and it makes no weather-accuracy claim.
 */
@RunWith(AndroidJUnit4::class)
class LiveSmokeTest {
    @Test
    fun readsLiveForecastAndSmnAlertsForMexicoCity() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("live=true not set", args.getString("live") == "true")
        val mexicoCity = LatLon(19.4326, -99.1332)
        Meridian.create().use { engine ->
            val forecast = engine.forecast(mexicoCity)
            Log.i(TAG, "forecast outcomes=${forecast.javaClass.simpleName} problems=${(forecast as? Outcome.Failed)?.problem ?: "none"}")

            val alerts = engine.alerts(mexicoCity, language = "es")
            val coverage = (alerts as? Outcome.Ok)?.value?.coverage ?: "UNKNOWN"
            val count = (alerts as? Outcome.Ok)?.value?.alerts?.size ?: 0
            Log.i(TAG, "alerts coverage=$coverage count=$count problems=${(alerts as? Outcome.Failed)?.problem ?: "none"}")

            assertTrue("Live forecast returned nothing usable", forecast is Outcome.Ok)

            val usAlerts = engine.alerts(LatLon(34.05, -118.24))
            val usCoverage = (usAlerts as? Outcome.Ok)?.value?.coverage
            val usCount = (usAlerts as? Outcome.Ok)?.value?.alerts?.size ?: 0
            Log.i(TAG, "US alerts coverage=$usCoverage count=$usCount problems=${(usAlerts as? Outcome.Failed)?.problem ?: "none"}")
            assertTrue("US alert source did not cover Los Angeles", usCoverage == AlertCoverage.COVERED)
        }
    }

    @Test
    fun readsLiveAirQualityForMexicoCityAndLosAngeles() = runBlocking<Unit> {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("live=true not set", args.getString("live") == "true")
        val places = listOf("Mexico City" to LatLon(19.4326, -99.1332), "Los Angeles" to LatLon(34.05, -118.24))
        val failures = mutableListOf<String>()
        Meridian.create().use { engine ->
            for ((name, point) in places) {
                val outcome = engine.airQuality(point)
                if (outcome !is Outcome.Ok) {
                    Log.i(TAG, "air $name failed problem=${(outcome as Outcome.Failed).problem}")
                    failures += name
                    continue
                }
                val now = outcome.value.current
                val credits = outcome.attributions.map { it.text }
                Log.i(
                    TAG,
                    "air $name ok usAqi=${now?.usAqi} europeanAqi=${now?.europeanAqi} pm25=${now?.pm25} " +
                        "pm10=${now?.pm10} ozone=${now?.ozone} hours=${outcome.value.hourly.size} " +
                        "hasPollen=${outcome.value.hasPollen}",
                )
                Log.i(TAG, "air $name credits=${credits.joinToString(" | ")}")
                val hasValue = now != null &&
                    listOf(now.usAqi, now.europeanAqi, now.pm25, now.pm10, now.ozone).any { it != null }
                val hasCredits = credits.any { "Open-Meteo" in it } && credits.any { "Copernicus" in it }
                if (!hasValue || outcome.value.hasPollen || !hasCredits) failures += name
            }
        }
        assertTrue("Live air quality check failed for $failures", failures.isEmpty())
    }

    private companion object {
        const val TAG = "MeridianLive"
    }
}
