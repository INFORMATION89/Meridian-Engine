@file:OptIn(ExperimentalWeatherContractSpike::class, InternalMeridianApi::class)

package io.meridian.contractspike

import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.jvm.JvmSynthetic
import kotlin.native.HiddenFromObjC

/** Module wiring reserved for official Meridian storage implementations. */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
public annotation class InternalMeridianApi

/**
 * The byte-store boundary for the official SQLite module. Record encoding and cache
 * policy stay in the engine. This hook has no consumer compatibility guarantee.
 */
@InternalMeridianApi
@OptIn(ExperimentalObjCRefinement::class)
@HiddenFromObjC
public object MeridianStorageInternals {
    public interface Backend {
        public suspend fun read(key: String): ByteArray?
        /** The number of clears the store has seen. Shared by every engine using the same store. */
        public suspend fun clearGeneration(): Long

        /** Writes nothing when the stored clear generation differs from [expectedClearGeneration]. */
        public suspend fun write(key: String, payload: ByteArray, retainUntilMillis: Long, expectedClearGeneration: Long)
        public suspend fun discard(key: String, payload: ByteArray)
        /** Deletes every record and increments the clear generation, atomically. */
        public suspend fun clear()
    }

    @JvmSynthetic
    public fun persistent(factory: (nowEpochMillis: () -> Long) -> Backend): StorageOption =
        StorageOption(StorageOption.Kind.PERSISTENT) { clock ->
            PersistentWeatherStore(factory(clock::nowEpochMillis), clock)
        }
}

private class PersistentWeatherStore(
    private val backend: MeridianStorageInternals.Backend,
    private val clock: WeatherClock,
) : WeatherStore {
    override suspend fun read(key: FeatureCacheKey): FeatureData? {
        val identity = key.persistenceIdentity()
        val bytes = backend.read(identity) ?: return null
        return try {
            WeatherRecordCodec.decode(bytes).also { check(it.feature == key.feature) }
        } catch (_: Exception) {
            // Delete only the record we inspected. Another engine might have replaced it.
            backend.discard(identity, bytes)
            error("Stored forecast failed its integrity check.")
        }
    }

    override suspend fun write(key: FeatureCacheKey, data: FeatureData) = write(key, data, 0)

    override suspend fun clearGeneration(): Long = backend.clearGeneration()

    override suspend fun write(key: FeatureCacheKey, data: FeatureData, maxStaleAgeMillis: Long) =
        write(key, data, maxStaleAgeMillis, backend.clearGeneration())

    override suspend fun write(
        key: FeatureCacheKey,
        data: FeatureData,
        maxStaleAgeMillis: Long,
        expectedClearGeneration: Long,
    ) {
        val retrievals = data.retrievals()
        val expiry = retrievals.minOfOrNull { it.expiresAtEpochMillis } ?: return
        val fetched = retrievals.minOf { it.fetchedAtEpochMillis }
        val retainUntil = minOf(
            expiry.plusRetention(maxStaleAgeMillis.coerceAtMost(MAX_PERSISTENT_AGE_MILLIS)),
            fetched.plusRetention(MAX_PERSISTENT_AGE_MILLIS),
        )
        if (retainUntil > clock.nowEpochMillis()) {
            backend.write(
                key.persistenceIdentity(), WeatherRecordCodec.encode(data), retainUntil, expectedClearGeneration,
            )
        }
    }

    override suspend fun clear() = backend.clear()

    private fun FeatureCacheKey.persistenceIdentity(): String = "${feature.name}:$latitude:$longitude:${elevationMeters ?: ""}"

    private fun Long.plusRetention(duration: Long): Long =
        if (this > Long.MAX_VALUE - duration) Long.MAX_VALUE else this + duration

    private companion object {
        const val MAX_PERSISTENT_AGE_MILLIS = 7 * 24 * 60 * 60 * 1_000L
    }
}
