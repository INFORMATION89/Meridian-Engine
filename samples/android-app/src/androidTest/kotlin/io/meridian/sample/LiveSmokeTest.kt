package io.meridian.sample

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.meridian.contractspike.AlertRequest
import io.meridian.contractspike.CachePolicy
import io.meridian.contractspike.EngineConfig
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MeridianEngine
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherRequest
import io.meridian.contractspike.fetchAsync
import io.meridian.contractspike.getAlertsAsync
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Opt-in live check: reads real Open-Meteo and the real SMN feed for Mexico City from the device.
 * Skipped unless the instrumentation argument `live=true` is passed. Logs only coverage, alert
 * count, feature outcome kinds and problem codes (tag MeridianLive). It never logs coordinates,
 * alert text or response bodies, and it makes no weather-accuracy claim.
 */
@RunWith(AndroidJUnit4::class)
class LiveSmokeTest {
    @Test
    fun readsLiveForecastAndSmnAlertsForMexicoCity() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue("live=true not set", args.getString("live") == "true")
        val mexicoCity = GeoCoordinates(19.4326, -99.1332)
        MeridianEngine.create(EngineConfig()).use { engine ->
            val forecast = engine.fetchAsync(
                WeatherRequest(mexicoCity, WeatherFeature.entries.toSet(), CachePolicy.NETWORK_ONLY, timeoutMillis = 20_000),
            ).get(60, TimeUnit.SECONDS)
            val outcomes = forecast.outcomes.entries.joinToString(",") { (feature, outcome) ->
                "${feature.name}=${outcome.javaClass.simpleName}"
            }
            val forecastProblems = forecast.outcomes.values.flatMap {
                when (it) {
                    is FeatureOutcome.Partial -> it.problems
                    is FeatureOutcome.Unavailable -> it.problems
                    else -> emptyList()
                }
            }.joinToString(",") { it.code.name }
            Log.i(TAG, "forecast outcomes=$outcomes problems=${forecastProblems.ifEmpty { "none" }}")

            val alerts = engine.getAlertsAsync(AlertRequest(mexicoCity, languageTag = "es")).get(90, TimeUnit.SECONDS)
            val alertProblems = alerts.problems.joinToString(",") { it.code.name }
            Log.i(TAG, "alerts coverage=${alerts.coverage} count=${alerts.alerts.size} problems=${alertProblems.ifEmpty { "none" }}")

            assertTrue(
                "Live forecast returned nothing usable",
                forecast.outcomes.values.any { it is FeatureOutcome.Available || it is FeatureOutcome.Partial },
            )
        }
    }

    private companion object {
        const val TAG = "MeridianLive"
    }
}
