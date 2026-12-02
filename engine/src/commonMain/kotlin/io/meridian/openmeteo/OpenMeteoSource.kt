@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.SourceResponseInvalidException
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
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray
import kotlin.math.max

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
    private val clock: WeatherClock,
    private val config: OpenMeteoConfig = OpenMeteoConfig(),
    private val ownsClient: Boolean = true,
    /** Supply the same budget to sources that fetch different models from this service. */
    private val budget: OpenMeteoBudget = OpenMeteoBudget(config.budgetPerMinute, config.budgetPerHour, config.budgetPerDay),
) : WeatherSource {

    private sealed interface CallResult {
        class Parsed(val root: Map<*, *>, val fetchedAt: Long) : CallResult
        class Problem(val code: WeatherProblemCode) : CallResult
    }

    private class InFlight {
        val result = CompletableDeferred<CallResult>()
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
                            call(request)
                        } catch (e: CancellationException) {
                            created.result.cancel(e)
                            throw e
                        } catch (e: Exception) {
                            CallResult.Problem(WeatherProblemCode.INTERNAL_ERROR)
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
                is CallResult.Parsed -> OpenMeteoParser.parse(result.root, feature, result.fetchedAt, config.model)
                is CallResult.Problem -> problemOutcome(result.code)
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

    // ---- one HTTP call with retries ----

    private suspend fun call(request: WeatherRequest): CallResult {
        val deadline = minOf(request.timeoutMillis ?: DEFAULT_DEADLINE_MILLIS, DEFAULT_DEADLINE_MILLIS)
        return withTimeoutOrNull(deadline) { callWithRetries(request) }
            ?: CallResult.Problem(WeatherProblemCode.TIMEOUT)
    }

    private suspend fun callWithRetries(request: WeatherRequest): CallResult {
        val weight = weightOf(request)
        var url = buildUrl(request)
        var rateLimitRetries = 0
        var serverRetries = 0
        var transportRetries = 0
        var redirects = 0
        while (true) {
            if (!budget.tryAcquire(clock.nowEpochMillis(), weight)) {
                return CallResult.Problem(WeatherProblemCode.RATE_LIMITED)
            }
            val response: HttpResponse
            try {
                response = client.get(url) {
                    header(HttpHeaders.UserAgent, USER_AGENT)
                    header(HttpHeaders.Accept, "application/json")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (transportRetries++ < 1) {
                    config.pause(1_000)
                    continue
                }
                return CallResult.Problem(WeatherProblemCode.TRANSPORT_FAILURE)
            }
            val status = response.status.value
            when {
                response.status.isSuccess() -> return readBody(response)
                status in REDIRECTS -> {
                    val target = sameHostTarget(url, response.headers[HttpHeaders.Location])
                    if (target == null || redirects++ >= MAX_REDIRECTS) {
                        return CallResult.Problem(WeatherProblemCode.SOURCE_FAILURE)
                    }
                    url = target
                }
                status == 429 -> {
                    if (rateLimitRetries >= 2) return CallResult.Problem(WeatherProblemCode.RATE_LIMITED)
                    val retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
                    val wait = if (retryAfter != null && retryAfter in 0..5) retryAfter * 1_000 else if (rateLimitRetries == 0) 1_000L else 2_000L
                    rateLimitRetries++
                    config.pause(wait)
                }
                status in 500..599 -> {
                    if (serverRetries++ >= 1) return CallResult.Problem(WeatherProblemCode.SOURCE_UNAVAILABLE)
                    config.pause(1_000)
                }
                else -> return CallResult.Problem(WeatherProblemCode.SOURCE_FAILURE)
            }
        }
    }

    private suspend fun readBody(response: HttpResponse): CallResult {
        val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (length != null && length > MAX_BODY_BYTES) return CallResult.Problem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
        val text = try {
            val bytes = response.bodyAsChannel().readRemaining(MAX_BODY_BYTES + 1).readByteArray()
            if (bytes.size > MAX_BODY_BYTES) return CallResult.Problem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
            bytes.decodeToString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return CallResult.Problem(WeatherProblemCode.TRANSPORT_FAILURE)
        }
        val root = try {
            MiniJson.parse(text) as? Map<*, *>
        } catch (e: JsonFormatException) {
            null
        } ?: return CallResult.Problem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
        return CallResult.Parsed(root, clock.nowEpochMillis())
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

    /** The redirect target if it stays on the same host (and is not downgraded from https), else null. */
    private fun sameHostTarget(current: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        val from = Url(current)
        val explicitModel = config.model != OpenMeteoModel.BEST_MATCH
        val to = try {
            val target = URLBuilder(current)
            // Do not let the original query mask a missing model in the redirect location.
            if (explicitModel) target.parameters.clear()
            target.takeFrom(location).build()
        } catch (e: Exception) {
            return null
        }
        if (to.host != from.host || (from.protocol.name == "https" && to.protocol.name != "https")) return null
        if (explicitModel && to.parameters.getAll("models") != listOf(config.model.productId)) return null
        return to.toString()
    }

    private companion object {
        const val DEFAULT_DEADLINE_MILLIS = 15_000L
        const val MAX_BODY_BYTES = 2_000_000L
        const val MAX_REDIRECTS = 2
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        const val USER_AGENT = "Meridian/0.1.0 (+https://github.com/INFORMATION89/Meridian-Engine)"
    }
}
