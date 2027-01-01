@file:OptIn(InternalMeridianApi::class)

package io.meridian

import io.meridian.accuweather.AccuWeatherSource
import kotlinx.coroutines.CompletableDeferred
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal object NoForecastSource : ForecastSource {
    override suspend fun forecast(location: LatLon, model: ForecastModel): Forecast = error("no forecast source")
    override suspend fun blend(location: LatLon): Blend = error("no forecast source")
}

internal fun testEngine(
    clock: Clock = FixtureClock(1_000),
    storage: Storage = Storage.None,
    forecast: ForecastSource = NoForecastSource,
    alerts: AlertSource = AlertSource { _, _ -> error("no alert source") },
    geocoder: Geocoder = Geocoder { _, _, _ -> error("no geocoder") },
    store: MeridianStorageInternals.Backend? = storage.open(clock),
    timeout: Duration = 15.seconds,
    accuWeather: AccuWeatherSource? = null,
    airQuality: AirQualitySource = AirQualitySource { error("no air quality source") },
): Meridian = Meridian(forecast, alerts, geocoder, store, clock, accuWeather, airQuality).also { it.timeout = timeout }

/** An in-memory store that records writes and can be made to fail or wait. */
internal class SpyStore(clock: Clock) : MeridianStorageInternals.Backend {
    class Write(val key: String, val payload: String, val retainUntilMillis: Long)

    private val inner = InMemoryStore(clock)
    val writes = mutableListOf<Write>()
    var failReads = false
    var failWrites = false

    /** When set, a write waits for it before it reaches the store. */
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun read(key: String): ByteArray? = if (failReads) error("read failed") else inner.read(key)

    override suspend fun clearGeneration(): Long = inner.clearGeneration()

    override suspend fun write(key: String, payload: ByteArray, retainUntilMillis: Long, expectedClearGeneration: Long) {
        gate?.await()
        if (failWrites) error("write failed")
        writes += Write(key, payload.decodeToString(), retainUntilMillis)
        inner.write(key, payload, retainUntilMillis, expectedClearGeneration)
    }

    override suspend fun discard(key: String, payload: ByteArray) = inner.discard(key, payload)

    override suspend fun clear() = inner.clear()
}
