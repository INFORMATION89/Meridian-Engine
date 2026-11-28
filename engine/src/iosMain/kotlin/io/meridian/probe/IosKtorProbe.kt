package io.meridian.probe

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.TimeSource

/** iOS Darwin Ktor engine probes; fixture traffic must stay on a local CI server. */
object IosKtorProbe {
    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun fetchFixture(url: String, timeoutMillis: Long = 5_000): String {
        val client = HttpClient(Darwin)
        try { return FixtureHttpProbe.fetch(client, url, timeoutMillis) } finally { client.close() }
    }

    /**
     * Fetches once and reports where the time went, for diagnosing slow first requests:
     * `clientCreateMs` is Darwin client construction, `requestMs` the fetch itself.
     */
    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun timedFetchFixture(url: String, timeoutMillis: Long = 5_000): String {
        val start = TimeSource.Monotonic.markNow()
        val client = HttpClient(Darwin)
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
        return fixtureFailureCode(url, timeoutMillis) == expectedCode.name
    }

    /**
     * Returns the actual mapped code so native consumer tests can diagnose
     * platform-specific transport and response handling failures.
     */
    @Throws(ProbeFailure::class, CancellationException::class)
    suspend fun fixtureFailureCode(url: String, timeoutMillis: Long = 5_000): String {
        val client = HttpClient(Darwin)
        try {
            FixtureHttpProbe.fetch(client, url, timeoutMillis)
            return "NO_FAILURE"
        } catch (failure: ProbeFailure) {
            return failure.code.name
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
        val client = HttpClient(Darwin)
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
        val client = HttpClient(Darwin)
        try { return true } finally { client.close() }
    }
}
