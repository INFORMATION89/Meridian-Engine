package io.meridian.contractspike

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation

/** Deterministic scenarios for consumer tests. None of them is a weather provider. */
@ExperimentalWeatherContractSpike
public enum class FixtureScenario {
    /** Every requested feature is available. */
    ALL_AVAILABLE,

    /** Every fetch fails with a source failure. */
    SOURCE_FAILS,

    /** The first fetch of each feature succeeds; later fetches report the source unavailable. */
    AVAILABLE_THEN_FAILS,

    /** The source call never returns; it only ends when it is cancelled. */
    SOURCE_WAITS_UNTIL_CANCELLED,
}

/**
 * Lets a consumer observe the fixture source without implementing one: whether a source
 * call started and whether it was cancelled. Both flags are safe to poll from any thread.
 */
@ExperimentalWeatherContractSpike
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
@ExperimentalWeatherContractSpike
public class FixtureClock(startEpochMillis: Long) {
    private var now: Long = startEpochMillis

    public fun advanceBy(millis: Long) {
        require(millis >= 0) { "A fixture clock only moves forward." }
        now += millis
    }

    public fun nowEpochMillis(): Long = now

    internal fun asWeatherClock(): WeatherClock = object : WeatherClock {
        override fun nowEpochMillis(): Long = this@FixtureClock.nowEpochMillis()
    }
}

/**
 * Fixture engines for consumer tests, so consumers never implement a source themselves.
 * Data times are computed from the fixture clock at the moment of each fetch.
 */
@ExperimentalWeatherContractSpike
public object MeridianFixtures {
    public fun engine(
        scenario: FixtureScenario,
        clock: FixtureClock,
        storage: StorageOption,
        observer: FixtureObserver? = null,
    ): WeatherContractEngine =
        WeatherContractEngine(
            ScenarioSource(scenario, clock.asWeatherClock(), observer),
            clock.asWeatherClock(),
            storage,
        )

    /**
     * An engine created through the public factory path ([MeridianEngine.create]) whose
     * Open-Meteo source reads a fixed, hand-built response instead of the network. Data
     * times follow [clock] at each fetch. All three features are available.
     */
    public fun openMeteoEngine(clock: FixtureClock, storage: StorageOption): WeatherContractEngine =
        MeridianEngine.create(
            EngineConfig(storage = storage),
            io.meridian.openmeteo.OpenMeteoFixtureEngine.client {
                io.meridian.openmeteo.OpenMeteoFixtureBody.forNow(clock.nowEpochMillis())
            },
            clock.asWeatherClock(),
        )

    /**
     * An engine whose SMN alert source reads one synthetic CAP feed and message instead of the
     * network (an area around Mexico City; expires about 9 hours after the fixed fixture clock).
     * Forecast and place search are served by the same Open-Meteo fixture as [openMeteoEngine]. Not recorded data.
     */
    public fun alertsEngine(clock: FixtureClock, storage: StorageOption): WeatherContractEngine =
        MeridianEngine.create(EngineConfig(storage = storage), io.meridian.alerts.AlertFixtureEngine.client(
                io.meridian.openmeteo.OpenMeteoFixtureEngine { io.meridian.openmeteo.OpenMeteoFixtureBody.forNow(clock.nowEpochMillis()) },
            ),
            clock.asWeatherClock(),
        )

    private class ScenarioSource(
        private val scenario: FixtureScenario,
        private val clock: WeatherClock,
        private val observer: FixtureObserver?,
    ) : WeatherSource {
        private val calls = mutableMapOf<WeatherFeature, Int>()

        override suspend fun fetchFeature(
            request: WeatherRequest,
            feature: WeatherFeature,
        ): FeatureOutcome {
            val call = (calls[feature] ?: 0) + 1
            calls[feature] = call
            return when (scenario) {
                FixtureScenario.ALL_AVAILABLE -> available(feature)
                FixtureScenario.SOURCE_FAILS ->
                    FeatureOutcome.Failed(WeatherProblem(WeatherProblemCode.SOURCE_FAILURE))
                FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED -> {
                    observer?.markStarted()
                    try {
                        awaitCancellation()
                    } catch (cancelled: CancellationException) {
                        observer?.markCancelled()
                        throw cancelled
                    }
                }
                FixtureScenario.AVAILABLE_THEN_FAILS ->
                    if (call == 1) {
                        available(feature)
                    } else {
                        FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
                    }
            }
        }

        private fun available(feature: WeatherFeature): FeatureOutcome {
            if (feature == WeatherFeature.DAILY_FORECAST) {
                // The scenario fixtures carry no daily data; the real source does.
                return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
            }
            val now = clock.nowEpochMillis()
            return FeatureOutcome.Available(
                if (feature == WeatherFeature.HOURLY_FORECAST) {
                    FixtureData.hourlyForecast(
                        providerId = "fixture-scenario",
                        productVersion = "m0.2-spike",
                        issuedAt = now - 100,
                        fetchedAt = now,
                        expiresAt = now + 1_000,
                        firstValidAt = now + FixtureData.HOUR_MILLIS,
                        temperatures = listOf(18.0, 19.0, 20.0),
                    )
                } else {
                    FixtureData.currentConditions(
                        providerId = "fixture-scenario",
                        productVersion = "m0.2-spike",
                        validAt = now - 50,
                        fetchedAt = now,
                        expiresAt = now + 1_000,
                        air = 18.0,
                        apparent = 21.0,
                    )
                },
            )
        }
    }
}
