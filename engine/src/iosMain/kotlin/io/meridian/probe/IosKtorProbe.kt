package io.meridian.probe

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/**
 * Probe client. CI run 46181727364 showed a refused connection to 127.0.0.1 reaching the
 * client about 15 s after the OS reported it, and the first requests of a fresh simulator
 * process taking 2 s to 23 s. These documented session settings test two suspects: waiting
 * for connectivity, and system proxy discovery, which the loopback fixtures never need.
 */
private fun newClient(): HttpClient = HttpClient(Darwin) {
    engine {
        configureSession {
            waitsForConnectivity = false
            connectionProxyDictionary = emptyMap<Any?, Any?>()
        }
    }
}

/** iOS Darwin Ktor engine probes; fixture traffic must stay on a local CI server. */
object IosKtorProbe {
    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun fetchFixture(url: String, timeoutMillis: Long = 5_000): String {
        val client = newClient()
        try { return FixtureHttpProbe.fetch(client, url, timeoutMillis) } finally { client.close() }
    }

    /**
     * Fetches once and reports where the time went, for diagnosing slow first requests:
     * `clientCreateMs` is Darwin client construction, `requestMs` the fetch itself.
     * Throws [ProbeFailure] (never crashes the process) when the fetch fails.
     */
    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun timedFetchFixture(url: String, timeoutMillis: Long = 5_000): String {
        val start = TimeSource.Monotonic.markNow()
        val client = newClient()
        val createdMs = start.elapsedNow().inWholeMilliseconds
        try {
            FixtureHttpProbe.fetch(client, url, timeoutMillis)
            return "clientCreateMs=$createdMs;requestMs=${start.elapsedNow().inWholeMilliseconds - createdMs}"
        } finally {
            client.close()
        }
    }

    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun verifyFixtureFailure(url: String, expectedCode: ProbeErrorCode, timeoutMillis: Long = 5_000): Boolean {
        val client = newClient()
        try {
            FixtureHttpProbe.fetch(client, url, timeoutMillis)
            return false
        } catch (failure: ProbeFailure) {
            return failure.code == expectedCode
        } finally {
            client.close()
        }
    }

    /**
     * Diagnostic for a fixture request that should fail: names the code that actually came back,
     * how long it took, and (for the `/drop` fixture) how many times the server saw the request,
     * which shows whether NSURLSession retried it. Never throws for a request failure.
     */
    @Throws(CancellationException::class)
    suspend fun describeFixtureFailure(url: String, timeoutMillis: Long = 5_000): String {
        val client = newClient()
        val start = TimeSource.Monotonic.markNow()
        try {
            val outcome = try {
                FixtureHttpProbe.fetch(client, url, timeoutMillis)
                "NO_FAILURE"
            } catch (failure: ProbeFailure) {
                "${failure.code} (${failure.message})"
            }
            val elapsed = start.elapsedNow().inWholeMilliseconds
            val seen = try {
                client.get(url.substringBeforeLast('/') + "/drop/count").bodyAsText()
            } catch (_: Exception) {
                "unavailable"
            }
            return "code=$outcome; elapsedMs=$elapsed; serverSawDropRequests=$seen"
        } finally {
            client.close()
        }
    }

    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun verifyEmptyResponseFailure(url: String): Boolean =
        verifyFixtureFailure(url, ProbeErrorCode.EMPTY_RESPONSE)

    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun verifyPartialResponseFailure(url: String): Boolean =
        verifyFixtureFailure(url, ProbeErrorCode.PARTIAL_RESPONSE)

    @Throws(ProbeFailure::class, IllegalStateException::class, CancellationException::class)
    suspend fun verifyFixtureCancellation(url: String): Boolean {
        val client = newClient()
        try { return FixtureHttpProbe.verifyCancellation(client, url) } finally { client.close() }
    }

    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun verifyHttpStatusFailure(url: String): Boolean =
        verifyFixtureFailure(url, ProbeErrorCode.HTTP_STATUS)

    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun verifyMalformedResponseFailure(url: String): Boolean =
        verifyFixtureFailure(url, ProbeErrorCode.MALFORMED_RESPONSE)

    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun verifyTimeoutFailure(url: String): Boolean =
        verifyFixtureFailure(url, ProbeErrorCode.TIMEOUT, 50)

    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun verifyTransportFailure(url: String): Boolean =
        verifyFixtureFailure(url, ProbeErrorCode.TRANSPORT)

    fun verifyClientLifecycle(): Boolean {
        val client = newClient()
        try { return true } finally { client.close() }
    }
}
