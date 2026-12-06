package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.meridian.Attribution
import io.meridian.Blend
import io.meridian.Forecast
import io.meridian.ForecastModel
import io.meridian.ForecastSource
import io.meridian.LatLon
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.SourceHttp
import io.meridian.blendOf
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.time.Clock

private const val CC_BY_4 = "CC BY 4.0"
private const val CC_BY_4_URL = "https://creativecommons.org/licenses/by/4.0/"

internal val OPEN_METEO_ATTRIBUTION =
    Attribution("Weather data by Open-Meteo.com", "https://open-meteo.com/", CC_BY_4, CC_BY_4_URL)
internal val GEONAMES_ATTRIBUTION =
    Attribution("Location data based on GeoNames", "https://www.geonames.org", CC_BY_4, CC_BY_4_URL)

internal const val MAX_BODY_BYTES = 2_000_000L
private const val FORECAST_DAYS = 10
private const val VARIABLES_PER_WEIGHT_UNIT = 10.0
private const val DAYS_PER_WEIGHT_UNIT = 14.0

internal val CURRENT_VARIABLES = listOf(
    "temperature_2m", "apparent_temperature", "relative_humidity_2m", "precipitation", "wind_speed_10m",
    "wind_direction_10m", "wind_gusts_10m", "cloud_cover", "weather_code", "is_day",
)
internal val HOURLY_VARIABLES = listOf(
    "temperature_2m", "apparent_temperature", "precipitation_probability", "precipitation", "wind_speed_10m",
    "wind_direction_10m", "wind_gusts_10m", "cloud_cover", "uv_index", "weather_code", "is_day",
)
internal val DAILY_VARIABLES = listOf(
    "weather_code", "temperature_2m_max", "temperature_2m_min", "precipitation_sum", "precipitation_probability_max",
    "wind_speed_10m_max", "wind_gusts_10m_max", "uv_index_max", "sunrise", "sunset",
)

/**
 * The Open-Meteo forecast source: one HTTP request returns current conditions, hours and days
 * (M1 spec). Never logs coordinates, URLs or bodies.
 */
internal class OpenMeteoSource(
    client: HttpClient,
    private val clock: Clock,
    budget: OpenMeteoBudget,
    pause: suspend (Long) -> Unit = { delay(it) },
    private val baseUrl: String = "https://api.open-meteo.com/v1/forecast",
) : ForecastSource {
    private val http = SourceHttp(client, pause) { budget.tryAcquire(clock.now().toEpochMilliseconds(), it) }

    override suspend fun forecast(location: LatLon, model: ForecastModel): Forecast {
        val models = MODEL_IDS[model]?.let { "&models=$it" }.orEmpty()
        return parseForecast(http.get(url(location, current = true) + models, MAX_BODY_BYTES, "application/json", WEIGHT))
    }

    /** One request for both models; no current block (the blend takes its own from the blended hours). */
    override suspend fun blend(location: LatLon): Blend {
        val models = BLEND_MODELS.joinToString(",") { MODEL_IDS.getValue(it) }
        val body = http.get(url(location, current = false) + "&models=$models", MAX_BODY_BYTES, "application/json", BLEND_WEIGHT)
        val forecasts = parseModels(body, BLEND_MODELS.map { MODEL_IDS.getValue(it) })
        return blendOf(BLEND_MODELS.zip(forecasts), clock.now()) ?: throw SourceException(Problem.BAD_RESPONSE)
    }

    private fun url(location: LatLon, current: Boolean): String =
        "$baseUrl?latitude=${fixed(location.latitude, 2)}&longitude=${fixed(location.longitude, 2)}" +
            "&timezone=auto&timeformat=unixtime&wind_speed_unit=ms&forecast_days=$FORECAST_DAYS" +
            (if (current) "&current=${CURRENT_VARIABLES.joinToString(",")}" else "") +
            "&hourly=${HOURLY_VARIABLES.joinToString(",")}&daily=${DAILY_VARIABLES.joinToString(",")}"

    private companion object {
        /** Open-Meteo `models=` ids: NOAA GFS Global and ECMWF IFS HRES 9 km. Best Match sends none. */
        val MODEL_IDS = mapOf(ForecastModel.GFS_GLOBAL to "ncep_gfs_global", ForecastModel.ECMWF_IFS to "ecmwf_ifs")
        val BLEND_MODELS = listOf(ForecastModel.GFS_GLOBAL, ForecastModel.ECMWF_IFS)

        /** Without current, counted per model: the pricing page states no model multiplier, so assume one. */
        val BLEND_WEIGHT = max(1.0, (HOURLY_VARIABLES.size + DAILY_VARIABLES.size) / VARIABLES_PER_WEIGHT_UNIT) *
            max(1.0, FORECAST_DAYS / DAYS_PER_WEIGHT_UNIT) * BLEND_MODELS.size
        val WEIGHT = max(1.0, (CURRENT_VARIABLES.size + HOURLY_VARIABLES.size + DAILY_VARIABLES.size) / VARIABLES_PER_WEIGHT_UNIT) *
            max(1.0, FORECAST_DAYS / DAYS_PER_WEIGHT_UNIT)
    }
}
