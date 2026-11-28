package io.meridian.contractspike

/** Deterministic scenarios for consumer tests. None of them is a weather provider. */
@ExperimentalWeatherContractSpike
enum class FixtureScenario {
    /** Every requested feature is available. */
    ALL_AVAILABLE,

    /** Every fetch fails with a source failure. */
    SOURCE_FAILS,

    /** The first fetch of each feature succeeds; later fetches report the source unavailable. */
    AVAILABLE_THEN_FAILS,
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
    ): WeatherContractEngine =
        WeatherContractEngine(ScenarioSource(scenario, clock.asWeatherClock()), clock.asWeatherClock(), storage)

    private class ScenarioSource(
        private val scenario: FixtureScenario,
        private val clock: WeatherClock,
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
