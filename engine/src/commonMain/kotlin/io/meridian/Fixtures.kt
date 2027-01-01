@file:OptIn(InternalMeridianApi::class)

package io.meridian

import io.meridian.alerts.AlertFixtureEngine
import io.meridian.alerts.SmnAlertService
import io.meridian.openmeteo.OpenMeteoAirQualitySource
import io.meridian.openmeteo.OpenMeteoBudget
import io.meridian.openmeteo.OpenMeteoFixtureBody
import io.meridian.openmeteo.OpenMeteoFixtureEngine
import io.meridian.openmeteo.OpenMeteoGeocoder
import io.meridian.openmeteo.OpenMeteoSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlin.time.Clock
import kotlin.time.Instant

/** Deterministic scenarios for consumer tests. None of them is a weather provider. */
public enum class FixtureScenario {
    /** Forecast, air quality, place search and alerts answer from built-in sample data. */
    ALL_AVAILABLE,

    /** Every forecast and air quality call fails with [Problem.SOURCE_ERROR]. */
    SOURCE_FAILS,

    /** The first forecast or air quality call succeeds; later ones fail with [Problem.OFFLINE]. */
    AVAILABLE_THEN_FAILS,

    /** The forecast or air quality source call never returns; it only ends when it is cancelled. */
    SOURCE_WAITS_UNTIL_CANCELLED,
}

/** Lets a consumer observe the fixture source: whether a call started and whether it was cancelled. */
public class FixtureObserver {
    private val startedSignal = CompletableDeferred<Unit>()
    private val cancelledSignal = CompletableDeferred<Unit>()

    public val started: Boolean get() = startedSignal.isCompleted
    public val cancelled: Boolean get() = cancelledSignal.isCompleted

    internal fun markStarted() {
        startedSignal.complete(Unit)
    }

    internal fun markCancelled() {
        cancelledSignal.complete(Unit)
    }
}

/** A clock that only moves when a test says so. */
public class FixtureClock(startEpochMillis: Long) : Clock {
    private var millis: Long = startEpochMillis

    public fun advanceBy(millis: Long) {
        require(millis >= 0) { "A fixture clock only moves forward." }
        this.millis += millis
    }

    override fun now(): Instant = Instant.fromEpochMilliseconds(millis)
}

/**
 * Engines for consumer tests, so consumers never implement a source themselves. Everything
 * runs through the real adapters on built-in sample responses (not recorded data); data times
 * follow the clock at each call. Alerts: one synthetic message for an area around Mexico City.
 */
public object MeridianFixtures {
    public fun create(
        scenario: FixtureScenario,
        clock: FixtureClock,
        storage: Storage = Storage.None,
        observer: FixtureObserver? = null,
    ): Meridian {
        val body = { models: Int -> OpenMeteoFixtureBody.forNow(clock.now().toEpochMilliseconds(), models) }
        val client = AlertFixtureEngine.client(OpenMeteoFixtureEngine(body) { OpenMeteoFixtureBody.airForNow(clock.now().toEpochMilliseconds()) })
        val budget = OpenMeteoBudget()
        val air = OpenMeteoAirQualitySource(client, clock, budget)
        val source = ScenarioSource(scenario, OpenMeteoSource(client, clock, budget), air, observer)
        return Meridian(source, SmnAlertService(client, clock), OpenMeteoGeocoder(client, clock, budget), storage.open(clock), clock, airSource = source)
            .also { it.release = client::close }
    }

    private class ScenarioSource(
        private val scenario: FixtureScenario,
        private val real: ForecastSource,
        private val air: AirQualitySource,
        private val observer: FixtureObserver?,
    ) : ForecastSource, AirQualitySource {
        private var calls = 0

        override suspend fun forecast(location: LatLon, model: ForecastModel): Forecast = answer { real.forecast(location, model) }

        override suspend fun blend(location: LatLon): Blend = answer { real.blend(location) }

        override suspend fun airQuality(location: LatLon): AirQuality = answer { air.airQuality(location) }

        private suspend fun <T> answer(call: suspend () -> T): T {
            calls++
            return when (scenario) {
                FixtureScenario.ALL_AVAILABLE -> call()
                FixtureScenario.SOURCE_FAILS -> throw SourceException(Problem.SOURCE_ERROR)
                FixtureScenario.AVAILABLE_THEN_FAILS -> if (calls == 1) call() else throw SourceException(Problem.OFFLINE)
                FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED -> waitUntilCancelled()
            }
        }

        private suspend fun waitUntilCancelled(): Nothing {
            observer?.markStarted()
            try {
                awaitCancellation()
            } catch (cancelled: CancellationException) {
                observer?.markCancelled()
                throw cancelled
            }
        }
    }
}
