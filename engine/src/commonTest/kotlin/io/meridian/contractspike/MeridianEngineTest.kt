@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

/** The public factory (task 27): an Open-Meteo forecast through the real source, offline. */
class MeridianEngineTest {
    private val request = WeatherRequest(
        GeoCoordinates(19.4326, -99.1332),
        setOf(WeatherFeature.CURRENT_CONDITIONS, WeatherFeature.HOURLY_FORECAST, WeatherFeature.DAILY_FORECAST),
    )

    @Test
    fun factoryEngineReturnsAllThreeFeaturesFromTheFixture() = runBlocking<Unit> {
        MeridianFixtures.openMeteoEngine(FixtureClock(1_700_000_000_000), StorageOption.none()).use { engine ->
            val result = engine.fetch(request)
            for (feature in request.features) {
                val outcome = result.outcomes[feature]
                assertIs<FeatureOutcome.Available>(outcome, "$feature: $outcome")
                assertEquals(DataFreshness.FRESH, outcome.data.freshness)
            }
        }
    }

    @Test
    fun alertsFixtureEngineServesForecastAndAlerts() = runBlocking<Unit> {
        MeridianFixtures.alertsEngine(FixtureClock(1_700_000_000_000), StorageOption.none()).use { engine ->
            val result = engine.fetch(request)
            for (feature in request.features) assertIs<FeatureOutcome.Available>(result.outcomes[feature], "$feature")
            val alerts = engine.getAlerts(AlertRequest(request.location))
            assertEquals(1, alerts.alerts.size)
        }
    }

    @Test
    fun inMemoryStorageServesTheSecondFetchFromCache() = runBlocking<Unit> {
        val clock = FixtureClock(1_700_000_000_000)
        MeridianFixtures.openMeteoEngine(clock, StorageOption.inMemory()).use { engine ->
            val first = engine.fetch(request)
            clock.advanceBy(1_000)
            val second = engine.fetch(request.copy(cachePolicy = CachePolicy.PREFER_FRESH))
            assertEquals(first.outcomes.keys, second.outcomes.keys)
            assertIs<FeatureOutcome.Available>(second.outcomes[WeatherFeature.CURRENT_CONDITIONS])
        }
    }

    @Test
    fun configNeedsExactlyOneSource() {
        assertFailsWith<IllegalArgumentException> { EngineConfig(sources = emptyList()) }
        assertEquals(StorageOption.Kind.NONE, EngineConfig().storage.kind)
    }

    @Test
    fun creatingAndClosingTheDefaultEngineDoesNoWork() {
        val engine = MeridianEngine.create()
        engine.close()
        engine.close()
    }
}
