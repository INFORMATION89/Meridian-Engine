@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.alerts

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.WeatherProblemCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.io.readByteArray

internal sealed interface AlertHttpResult {
    class Body(val text: String) : AlertHttpResult
    class Problem(val code: WeatherProblemCode) : AlertHttpResult
}

/**
 * One text GET with a size cap, same-host redirects only, bounded retries, and the same
 * User-Agent as the forecast source. It never logs the address or the body.
 */
internal class AlertHttp(
    private val client: HttpClient,
    private val pause: suspend (Long) -> Unit,
) {
    suspend fun get(url: String, maxBytes: Long, timeoutMillis: Long): AlertHttpResult =
        withTimeoutOrNull(timeoutMillis) { call(url, maxBytes) } ?: AlertHttpResult.Problem(WeatherProblemCode.TIMEOUT)

    private suspend fun call(initialUrl: String, maxBytes: Long): AlertHttpResult {
        var url = initialUrl
        var transportRetries = 0
        var serverRetries = 0
        var rateRetries = 0
        var redirects = 0
        while (true) {
            var status = 0
            var location: String? = null
            var retryAfter: Long? = null
            val body: Any? = try {
                client.prepareGet(url) {
                    header(HttpHeaders.UserAgent, MERIDIAN_USER_AGENT)
                    header(HttpHeaders.Accept, "application/atom+xml, application/cap+xml, application/xml")
                }.execute { response ->
                    status = response.status.value
                    location = response.headers[HttpHeaders.Location]
                    retryAfter = response.headers[HttpHeaders.RetryAfter]?.trim()?.toLongOrNull()
                    if (!response.status.isSuccess()) return@execute null
                    val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
                    if (length != null && length > maxBytes) return@execute TooLarge
                    @Suppress("DEPRECATION")
                    val bytes = response.bodyAsChannel().readRemaining(maxBytes + 1).readByteArray()
                    if (bytes.size > maxBytes) TooLarge else bytes.decodeToString()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (transportRetries++ < 1) {
                    pause(1_000)
                    continue
                }
                return AlertHttpResult.Problem(WeatherProblemCode.TRANSPORT_FAILURE)
            }
            if (body === TooLarge) return AlertHttpResult.Problem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
            if (body is String) return AlertHttpResult.Body(body)
            when {
                status in REDIRECTS -> {
                    val target = sameHostTarget(url, location)
                    if (target == null || redirects++ >= 2) return AlertHttpResult.Problem(WeatherProblemCode.SOURCE_FAILURE)
                    url = target
                }
                status == 429 -> {
                    val wait = retryAfter
                    if (rateRetries++ >= 1 || wait == null || wait !in 0..5) {
                        return AlertHttpResult.Problem(WeatherProblemCode.RATE_LIMITED)
                    }
                    pause(wait * 1_000)
                }
                status in 500..599 -> {
                    if (serverRetries++ >= 1) return AlertHttpResult.Problem(WeatherProblemCode.SOURCE_UNAVAILABLE)
                    pause(1_000)
                }
                else -> return AlertHttpResult.Problem(WeatherProblemCode.SOURCE_FAILURE)
            }
        }
    }

    private fun sameHostTarget(current: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        val from = Url(current)
        val to = try {
            URLBuilder(current).takeFrom(location).build()
        } catch (e: Exception) {
            return null
        }
        if (to.host != from.host || (from.protocol.name == "https" && to.protocol.name != "https")) return null
        return to.toString()
    }

    private companion object {
        private object TooLarge
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}

internal const val MERIDIAN_USER_AGENT = "Meridian/0.1.0 (+https://github.com/INFORMATION89/Meridian-Engine)"
