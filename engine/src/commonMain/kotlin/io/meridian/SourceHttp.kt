package io.meridian

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.URLBuilder
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.http.takeFrom
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.io.readByteArray

internal const val MERIDIAN_USER_AGENT = "Meridian/0.1.0 (+https://github.com/INFORMATION89/Meridian-Engine)"

private val REDIRECTS = setOf(301, 302, 303, 307, 308)
private const val MAX_REDIRECTS = 2
private const val MAX_RATE_RETRIES = 2
private const val MAX_RETRY_AFTER_SECONDS = 5L
private const val RETRY_PAUSE_MILLIS = 1_000L
private const val BAD_REQUEST = 400
private const val TOO_MANY_REQUESTS = 429
private val SERVER_ERRORS = 500..599

/**
 * One text GET with a size cap, same-host redirects only and bounded retries. Failures are
 * [SourceException]s. It never logs the address or the body. [charge] is asked before every
 * attempt (Open-Meteo's request budget); the deadline is the engine's.
 */
internal class SourceHttp(
    private val client: HttpClient,
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val authorization: String? = null,
    private val refusal: (status: Int) -> Problem? = { null },
    private val charge: suspend (weight: Double) -> Boolean = { true },
) {
    class Reply(val status: Int, val headers: Headers, val body: String?)

    private class Tries(var transport: Int = 0, var server: Int = 0, var rate: Int = 0, var redirects: Int = 0)

    suspend fun get(initialUrl: String, maxBytes: Long, accept: String, weight: Double = 0.0): String =
        checkNotNull(getReply(initialUrl, maxBytes, accept, weight).body)

    suspend fun getReply(
        initialUrl: String, maxBytes: Long, accept: String, weight: Double = 0.0, readBadRequest: Boolean = false,
    ): Reply {
        var url = initialUrl
        val tries = Tries()
        while (true) {
            if (!charge(weight)) throw SourceException(Problem.RATE_LIMITED)
            val reply = attempt(url, maxBytes, accept, tries, readBadRequest) ?: continue
            if (reply.body != null) return reply
            refusal(reply.status)?.let { throw SourceException(it) }
            url = retry(reply, url, tries)
        }
    }

    /** One request; null after a transport failure that is worth one more try. */
    private suspend fun attempt(
        url: String, maxBytes: Long, accept: String, tries: Tries, readBadRequest: Boolean,
    ): Reply? = try {
        once(url, maxBytes, accept, readBadRequest)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: SourceException) {
        throw failure
    } catch (_: Exception) {
        if (tries.transport++ >= 1) throw SourceException(Problem.OFFLINE)
        pause(RETRY_PAUSE_MILLIS)
        null
    }

    /** What to do after a reply without a body: the next URL to ask, or a failure. */
    private suspend fun retry(reply: Reply, url: String, tries: Tries): String = when {
        reply.status in REDIRECTS -> redirect(url, reply.headers[HttpHeaders.Location], tries)
        reply.status == TOO_MANY_REQUESTS -> url.also { backOff(reply.headers[HttpHeaders.RetryAfter], tries) }
        reply.status in SERVER_ERRORS -> url.also { serverBackOff(tries) }
        else -> throw SourceException(Problem.SOURCE_ERROR)
    }

    private suspend fun once(url: String, maxBytes: Long, accept: String, readBadRequest: Boolean): Reply =
        client.prepareGet(url) {
            header(HttpHeaders.UserAgent, MERIDIAN_USER_AGENT)
            header(HttpHeaders.Accept, accept)
            authorization?.let { header(HttpHeaders.Authorization, it) }
        }.execute { response ->
            if (!hasBody(response.status.value, response.status.isSuccess(), readBadRequest)) {
                return@execute Reply(response.status.value, response.headers, null)
            }
            val length = response.headers[HttpHeaders.ContentLength]?.toLongOrNull()
            @Suppress("DEPRECATION")
            val bytes = if (length != null && length > maxBytes) null else response.bodyAsChannel().readRemaining(maxBytes + 1).readByteArray()
            if (bytes == null || bytes.size > maxBytes) throw SourceException(Problem.BAD_RESPONSE)
            Reply(response.status.value, response.headers, bytes.decodeToString())
        }

    private fun hasBody(status: Int, success: Boolean, readBadRequest: Boolean): Boolean =
        success || (readBadRequest && status == BAD_REQUEST)

    private suspend fun serverBackOff(tries: Tries) {
        if (tries.server++ >= 1) throw SourceException(Problem.SOURCE_ERROR)
        pause(RETRY_PAUSE_MILLIS)
    }

    private suspend fun backOff(retryAfter: String?, tries: Tries) {
        if (tries.rate++ >= MAX_RATE_RETRIES) throw SourceException(Problem.RATE_LIMITED)
        val seconds = retryAfter?.trim()?.toLongOrNull()?.takeIf { it in 0..MAX_RETRY_AFTER_SECONDS }
        pause(seconds?.times(RETRY_PAUSE_MILLIS) ?: (tries.rate * RETRY_PAUSE_MILLIS))
    }

    /** The redirect target if it stays on the same host (and is not downgraded from https), else a failure. */
    private fun redirect(current: String, location: String?, tries: Tries): String {
        if (tries.redirects++ >= MAX_REDIRECTS) throw SourceException(Problem.SOURCE_ERROR)
        return sameHost(current, location) ?: throw SourceException(Problem.SOURCE_ERROR)
    }

    private fun sameHost(current: String, location: String?): String? {
        if (location.isNullOrBlank()) return null
        val from = Url(current)
        val to = try {
            URLBuilder(current).takeFrom(location).build()
        } catch (_: IllegalArgumentException) {
            return null
        }
        val downgraded = from.protocol.name == "https" && to.protocol.name != "https"
        return to.toString().takeIf { to.host == from.host && !downgraded }
    }
}
