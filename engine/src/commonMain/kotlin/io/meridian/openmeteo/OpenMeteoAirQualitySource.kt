package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.meridian.AirQuality
import io.meridian.AirQualitySource
import io.meridian.LatLon
import io.meridian.SourceHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.time.Clock

private const val FORECAST_DAYS = 5
private const val VARIABLES_PER_WEIGHT_UNIT = 10.0
private const val DAYS_PER_WEIGHT_UNIT = 14.0

internal val AIR_VARIABLES = listOf(
    "us_aqi", "european_aqi", "pm2_5", "pm10", "ozone", "nitrogen_dioxide", "sulphur_dioxide", "carbon_monoxide",
    "alder_pollen", "birch_pollen", "grass_pollen", "mugwort_pollen", "olive_pollen", "ragweed_pollen",
)

/**
 * The Open-Meteo air quality source (CAMS data): one HTTP request returns current values and hours
 * (M8 spec). Never logs coordinates, URLs or bodies.
 */
internal class OpenMeteoAirQualitySource(
    client: HttpClient,
    private val clock: Clock,
    budget: OpenMeteoBudget,
    pause: suspend (Long) -> Unit = { delay(it) },
    private val baseUrl: String = "https://air-quality-api.open-meteo.com/v1/air-quality",
) : AirQualitySource {
    private val http = SourceHttp(client, pause) { budget.tryAcquire(clock.now().toEpochMilliseconds(), it) }

    override suspend fun airQuality(location: LatLon): AirQuality {
        val variables = AIR_VARIABLES.joinToString(",")
        val url = "$baseUrl?latitude=${fixed(location.latitude, 2)}&longitude=${fixed(location.longitude, 2)}" +
            "&timezone=auto&timeformat=unixtime&forecast_days=$FORECAST_DAYS&current=$variables&hourly=$variables"
        val body = http.get(url, MAX_BODY_BYTES, "application/json", WEIGHT)
        // Parsing is CPU work, so it leaves the caller's thread (often the UI thread).
        return withContext(Dispatchers.Default) { parseAirQuality(body).fromCurrentHour(clock.now()) }
    }

    private companion object {
        /** Current and hourly variables both count, as for forecasts: 28 over 5 days is 2.8. */
        val WEIGHT = max(1.0, AIR_VARIABLES.size * 2 / VARIABLES_PER_WEIGHT_UNIT) * max(1.0, FORECAST_DAYS / DAYS_PER_WEIGHT_UNIT)
    }
}
