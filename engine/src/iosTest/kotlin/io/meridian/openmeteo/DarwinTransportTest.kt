@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.WeatherProblemCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/**
 * Darwin transport evidence through the internal Open-Meteo HTTP path (no public API needed).
 * Needs `ci/fixture_server.py` on 127.0.0.1:8765, which the apple-and-ios CI job starts.
 *
 * The server accepts `/drop` and closes the connection without a response. NSURLSession retries
 * an idempotent GET after -1005, so the first attempt can take several seconds (PR #82 evidence);
 * the 20 s request timeout is capped to the path's 15 s deadline.
 */
class DarwinTransportTest {
    @Test
    fun droppedConnectionIsATransportFailure() = runBlocking {
        val http = OpenMeteoHttp(
            client = createOpenMeteoHttpClient(),
            clock = FixtureClock(1_000).asWeatherClock(),
            budget = OpenMeteoBudget(),
            pause = { delay(it) },
        )
        val response = http.get("http://127.0.0.1:8765/drop", weight = 1.0, timeoutMillis = 20_000)
        assertIs<OpenMeteoResponse.Problem>(response)
        assertEquals(WeatherProblemCode.TRANSPORT_FAILURE, response.code)
    }
}
