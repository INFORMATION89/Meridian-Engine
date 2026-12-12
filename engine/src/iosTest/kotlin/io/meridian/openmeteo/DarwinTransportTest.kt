package io.meridian.openmeteo

import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.SourceHttp
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Darwin transport evidence through the internal HTTP path (no public API needed).
 * Needs `ci/fixture_server.py` on 127.0.0.1:8765, which the apple-and-ios CI job starts.
 *
 * The server accepts `/drop` and closes the connection without a response. NSURLSession retries
 * an idempotent GET after -1005, so the first attempt can take several seconds (PR #82 evidence).
 */
class DarwinTransportTest {
    @Test
    fun droppedConnectionIsOffline() = runBlocking {
        val http = SourceHttp(createOpenMeteoHttpClient())
        val failure = assertFailsWith<SourceException> {
            withTimeout(20_000) { http.get("http://127.0.0.1:8765/drop", 1_000, "application/json") }
        }
        assertEquals(Problem.OFFLINE, failure.problem)
    }
}
