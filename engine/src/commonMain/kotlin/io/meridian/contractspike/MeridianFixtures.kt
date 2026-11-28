package io.meridian.contractspike

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation

/** Deterministic scenarios for consumer tests. None of them is a weather provider. */
@ExperimentalWeatherContractSpike
enum class FixtureScenario {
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
class FixtureObserver {
    private val startedSignal = CompletableDeferred<Unit>()
    private val cancelledSignal = CompletableDeferred<Unit>()

    val started: Boolean get() = startedSignal.isCompleted
    val cancelled: Boolean get() = cancelledSignal.isCompleted

    internal fun markStarted() {
        startedSignal.complete(Unit)
    }

    internal fun markCancelled() {
        cancelledSignal.complete(Unit)
    }
}

/** A clock that only moves when a test says so. */
@ExperimentalWeatherContractSpike
class FixtureClock(startEpochMillis: Long) {
    private var now: Long = startEpochMillis

    fun advanceBy(millis: Long) {
        require(millis >= 0) { "A fixture clock only moves forward." }
        now += millis
    }

    fun nowEpochMillis(): Long = now

    internal fun asWeatherClock(): WeatherClock = object : WeatherClock {
        override fun nowEpochMillis(): Long = this@FixtureClock.nowEpochMillis()
    }
}

/**
 * Fixture engines for consumer tests, so consumers never implement a source themselves.
 * Data times are computed from the fixture clock at the moment of each fetch.
 */
@ExperimentalWeatherContractSpike
object MeridianFixtures {
    fun engine(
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
            val now = clock.nowEpochMillis()
            val isForecast = feature == WeatherFeature.HOURLY_FORECAST
            return FeatureOutcome.Available(
                WeatherFeatureData(
                    feature = feature,
                    values = listOf(
                        WeatherValue(WeatherVariable.AIR_TEMPERATURE, 18.0, WeatherUnit.CELSIUS),
                        WeatherValue(WeatherVariable.APPARENT_TEMPERATURE, 21.0, WeatherUnit.CELSIUS),
                    ),
                    provenance = SourceProvenance("fixture-scenario", "m0.2-spike"),
                    issuedAtEpochMillis = if (isForecast) now - 100 else null,
                    observedAtEpochMillis = if (isForecast) null else now - 50,
                    fetchedAtEpochMillis = now,
                    validAtEpochMillis = if (isForecast) now + 3_600_000 else now - 50,
                    expiresAtEpochMillis = now + 1_000,
                ),
            )
        }
    }
}
