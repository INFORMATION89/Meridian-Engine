@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.WeatherClock
import io.meridian.contractspike.WeatherProblemCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray

internal sealed interface OpenMeteoResponse {
    class Parsed(val root: Map<*, *>, val fetchedAt: Long) : OpenMeteoResponse
    class Problem(val code: WeatherProblemCode) : OpenMeteoResponse
}

/** One Open-Meteo JSON request, including the budget charges for its retries and redirects. */
internal class OpenMeteoHttp(
    private val client: HttpClient,
    private val clock: WeatherClock,
    private val budget: OpenMeteoBudget,
    private val pause: suspend (Long) -> Unit,
    private val redirectModel: String? = null,
) {
    suspend fun get(url: String, weight: Double, timeoutMillis: Long?): OpenMeteoResponse {
        val deadline = minOf(timeoutMillis ?: DEFAULT_DEADLINE_MILLIS, DEFAULT_DEADLINE_MILLIS)
        return withTimeoutOrNull(deadline) { callWithRetries(url, weight) }
            ?: OpenMeteoResponse.Problem(WeatherProblemCode.TIMEOUT)
    }

    private class Attempt(val status: Int, val headers: Headers, val result: OpenMeteoResponse?)

    private suspend fun callWithRetries(initialUrl: String, weight: Double): OpenMeteoResponse {
        var url = initialUrl
        var rateLimitRetries = 0
        var serverRetries = 0
        var transportRetries = 0
        var redirects = 0
        while (true) {
            if (!budget.tryAcquire(clock.nowEpochMillis(), weight)) {
                return OpenMeteoResponse.Problem(WeatherProblemCode.RATE_LIMITED)
            }
            val attempt = try {
                client.prepareGet(url) {
                    header(HttpHeaders.UserAgent, USER_AGENT)
                    header(HttpHeaders.Accept, "application/json")
                }.execute { response ->
                    val result = if (response.status.isSuccess()) readBody(response) else null
                    Attempt(response.status.value, response.headers, result)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (transportRetries++ < 1) {
                    pause(1_000)
                    continue
                }
                return OpenMeteoResponse.Problem(WeatherProblemCode.TRANSPORT_FAILURE)
            }
            attempt.result?.let { return it }
            val status = attempt.status
            when {
                status in REDIRECTS -> {
                    val target = sameHostTarget(url, attempt.headers[HttpHeaders.Location])
                    if (target == null || redirects++ >= MAX_REDIRECTS) {
                        return OpenMeteoResponse.Problem(WeatherProblemCode.SOURCE_FAILURE)
                    }
                    url = target
                }
                status == 429 -> {
                    if (rateLimitRetries >= 2) return OpenMeteoResponse.Problem(WeatherProblemCode.RATE_LIMITED)
                    val retryAfter = attempt.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
                    val wait = if (retryAfter != null && retryAfter in 0..5) retryAfter * 1_000 else if (rateLimitRetries == 0) 1_000L else 2_000L
                    rateLimitRetries++
                    pause(wait)
                }
                status in 500..599 -> {
                    if (serverRetries++ >= 1) return OpenMeteoResponse.Problem(WeatherProblemCode.SOURCE_UNAVAILABLE)
                    pause(1_000)
                }
                else -> return OpenMeteoResponse.Problem(WeatherProblemCode.SOURCE_FAILURE)
            }
        }
    }

    private suspend fun readBody(response: HttpResponse): OpenMeteoResponse {
        val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
        if (length != null && length > MAX_BODY_BYTES) return OpenMeteoResponse.Problem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
        val text = try {
            @Suppress("DEPRECATION")
            val bytes = response.bodyAsChannel().readRemaining(MAX_BODY_BYTES + 1).readByteArray()
            if (bytes.size > MAX_BODY_BYTES) return OpenMeteoResponse.Problem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
            bytes.decodeToString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return OpenMeteoResponse.Problem(WeatherProblemCode.TRANSPORT_FAILURE)
        }
        val root = try {
            MiniJson.parse(text) as? Map<*, *>
        } catch (e: JsonFormatException) {
            null
        } ?: return OpenMeteoResponse.Problem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
        return OpenMeteoResponse.Parsed(root, clock.nowEpochMillis())
    }

    /** The redirect target if it stays on the same host (and is not downgraded from https), else null. */
    private fun sameHostTarget(current: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        val from = Url(current)
        val explicitModel = redirectModel != null
        val to = try {
            val target = URLBuilder(current)
            // Do not let the original query mask a missing model in the redirect location.
            if (explicitModel) target.parameters.clear()
            target.takeFrom(location).build()
        } catch (e: Exception) {
            return null
        }
        if (to.host != from.host || (from.protocol.name == "https" && to.protocol.name != "https")) return null
        if (explicitModel && to.parameters.getAll("models") != listOf(redirectModel)) return null
        return to.toString()
    }

    private companion object {
        const val DEFAULT_DEADLINE_MILLIS = 15_000L
        const val MAX_BODY_BYTES = 2_000_000L
        const val MAX_REDIRECTS = 2
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
        val USER_AGENT = io.meridian.alerts.MERIDIAN_USER_AGENT
    }
}
