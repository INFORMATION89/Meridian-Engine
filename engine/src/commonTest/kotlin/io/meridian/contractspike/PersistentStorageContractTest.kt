@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class PersistentStorageContractTest {
    @Test
    fun recordRoundTripPreservesNormalizedForecastAndRejectsCorruption() = runBlocking {
        val engine = MeridianFixtures.openMeteoEngine(FixtureClock(1_700_000_000_000), StorageOption.none())
        engine.use {
            val request = WeatherRequest(
                GeoCoordinates(19.43, -99.13), WeatherFeature.entries.toSet(),
            )
            for (outcome in it.fetch(request).outcomes.values) {
                val data = assertIs<FeatureOutcome.Available>(outcome).data
                val bytes = WeatherRecordCodec.encode(data)
                assertEquals(data, WeatherRecordCodec.decode(bytes))
                bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
                assertFailsWith<IllegalArgumentException> { WeatherRecordCodec.decode(bytes) }
            }
        }
    }

    @Test
    fun clearingDuringAFetchPreventsThatFetchFromRefillingTheCache() = runBlocking {
        val started = CompletableDeferred<Unit>()
        val finish = CompletableDeferred<Unit>()
        val store = InMemoryWeatherStore()
        val data = FixtureData.currentConditions("fixture", null, 999, 1_000, 2_000, 18.0, null)
        val source = object : WeatherSource {
            var calls = 0

            override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                if (++calls == 1) {
                    started.complete(Unit)
                    finish.await()
                    return FeatureOutcome.Available(data)
                }
                return FeatureOutcome.Unavailable(WeatherProblem(WeatherProblemCode.SOURCE_UNAVAILABLE))
            }
        }
        val clock = FixtureClock(1_000).asWeatherClock()
        val request = WeatherRequest(
            GeoCoordinates(19.43, -99.13), setOf(WeatherFeature.CURRENT_CONDITIONS),
            CachePolicy.PREFER_FRESH,
        )
        WeatherContractEngine(source, clock, store).use { engine ->
            val pending = async { engine.fetch(request) }
            started.await()
            engine.clearStoredData()
            finish.complete(Unit)
            assertIs<FeatureOutcome.Available>(pending.await().outcomes[WeatherFeature.CURRENT_CONDITIONS])
            assertIs<FeatureOutcome.Unavailable>(engine.fetch(request).outcomes[WeatherFeature.CURRENT_CONDITIONS])
        }
        Unit
    }
}
