@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.WeatherClock
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblem
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.WeatherRequest
import io.meridian.contractspike.WeatherSource
import io.meridian.verification.fixed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.roundToInt

/** A single Open-Meteo forecast product per request. Best Match uses the provider default. */
internal enum class OpenMeteoModel(val productId: String, val maxForecastDays: Int) {
    BEST_MATCH("best_match", 16),
    GFS_GLOBAL("ncep_gfs_global", 16),
    IFS_HRES("ecmwf_ifs", 15),
}

/** Settings for [OpenMeteoSource]. Budget limits above the free limits are refused. */
internal class OpenMeteoConfig(
    val baseUrl: String = "https://api.open-meteo.com/v1/forecast",
    val forecastDays: Int = 10,
    val budgetPerMinute: Double = 10.0,
    val budgetPerHour: Double = 100.0,
    val budgetPerDay: Double = 1_000.0,
    /** Waits between retries. Tests replace it so they never sleep. */
    val pause: suspend (Long) -> Unit = { delay(it) },
    val model: OpenMeteoModel = OpenMeteoModel.BEST_MATCH,
) {
    init {
        require(forecastDays in 1..model.maxForecastDays) {
            "forecast_days must be 1 to ${model.maxForecastDays} for ${model.productId}."
        }
    }
}

/**
 * The Open-Meteo source (M1 spec). The engine calls [fetchFeature] once per feature; all
 * calls for one request share a single HTTP call, so the source makes one call per request.
 * Never logs coordinates, URLs or bodies.
 */
internal class OpenMeteoSource(
    private val client: HttpClient,
    clock: WeatherClock,
    private val config: OpenMeteoConfig = OpenMeteoConfig(),
    private val ownsClient: Boolean = true,
    /** Supply the same budget to forecast models and place search. */
    budget: OpenMeteoBudget = OpenMeteoBudget(config.budgetPerMinute, config.budgetPerHour, config.budgetPerDay),
) : WeatherSource {

    private val http = OpenMeteoHttp(
        client, clock, budget, config.pause,
        redirectModel = config.model.takeUnless { it == OpenMeteoModel.BEST_MATCH }?.productId,
    )

    private class InFlight {
        val result = CompletableDeferred<OpenMeteoResponse>()
        var waiters = 0
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val inFlight = HashMap<WeatherRequest, InFlight>()

    override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
        val flight = mutex.withLock {
            inFlight.getOrPut(request) {
                InFlight().also { created ->
                    val job = scope.launch {
                        val outcome = try {
                            http.get(buildUrl(request), weightOf(request), request.timeoutMillis)
                        } catch (e: CancellationException) {
                            created.result.cancel(e)
                            throw e
                        } catch (e: Exception) {
                            OpenMeteoResponse.Problem(WeatherProblemCode.INTERNAL_ERROR)
                        }
                        withContext(NonCancellable) {
                            mutex.withLock { if (inFlight[request] === created) inFlight.remove(request) }
                        }
                        created.result.complete(outcome)
                    }
                    created.result.invokeOnCompletion { job.cancel() }
                }
            }.also { it.waiters++ }
        }
        try {
            return when (val result = flight.result.await()) {
                is OpenMeteoResponse.Parsed -> OpenMeteoParser.parse(result.root, feature, result.fetchedAt, config.model)
                is OpenMeteoResponse.Problem -> problemOutcome(result.code)
            }
        } finally {
            withContext(NonCancellable) {
                mutex.withLock {
                    flight.waiters--
                    if (flight.waiters == 0) {
                        if (inFlight[request] === flight) inFlight.remove(request)
                        // No one is waiting any more: stop the HTTP call.
                        flight.result.cancel()
                    }
                }
            }
        }
    }

    override fun close() {
        scope.cancel()
        if (ownsClient) client.close()
    }

    private fun problemOutcome(code: WeatherProblemCode): FeatureOutcome {
        val problem = WeatherProblem(code)
        return when (code) {
            WeatherProblemCode.RATE_LIMITED, WeatherProblemCode.SOURCE_UNAVAILABLE -> FeatureOutcome.Unavailable(problem)
            else -> FeatureOutcome.Failed(problem)
        }
    }

    // ---- request construction ----

    private fun hasForecast(request: WeatherRequest) =
        WeatherFeature.HOURLY_FORECAST in request.features || WeatherFeature.DAILY_FORECAST in request.features

    private fun weightOf(request: WeatherRequest): Double {
        val variables = request.features.sumOf { OpenMeteoSpecs.specsOf(it).size }
        val days = if (hasForecast(request)) config.forecastDays else 1
        return max(1.0, variables / 10.0) * max(1.0, days / 14.0)
    }

    private fun buildUrl(request: WeatherRequest): String {
        val location: GeoCoordinates = request.location
        val query = StringBuilder(config.baseUrl)
            .append("?latitude=").append(fixed(location.latitude, 2))
            .append("&longitude=").append(fixed(location.longitude, 2))
            .append("&timezone=auto&timeformat=unixtime&wind_speed_unit=ms")
        request.elevationMeters?.let { query.append("&elevation=").append(it.roundToInt()) }
        if (hasForecast(request)) query.append("&forecast_days=").append(config.forecastDays)
        if (config.model != OpenMeteoModel.BEST_MATCH) query.append("&models=").append(config.model.productId)
        for (feature in WeatherFeature.entries) {
            if (feature in request.features) {
                query.append('&').append(OpenMeteoSpecs.sectionOf(feature)).append('=')
                    .append(OpenMeteoSpecs.specsOf(feature).joinToString(",") { it.key })
            }
        }
        return query.toString()
    }
}
