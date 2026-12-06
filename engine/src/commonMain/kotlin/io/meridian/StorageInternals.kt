@file:OptIn(ExperimentalObjCRefinement::class)

package io.meridian

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.experimental.ExperimentalObjCRefinement
import kotlin.jvm.JvmSynthetic
import kotlin.native.HiddenFromObjC
import kotlin.time.Clock

/** Module wiring reserved for official Meridian storage implementations. */
@RequiresOptIn(level = RequiresOptIn.Level.ERROR)
@Retention(AnnotationRetention.BINARY)
public annotation class InternalMeridianApi

/**
 * The byte-store boundary for the official SQLite module. Record encoding and cache policy
 * stay in the engine. This hook has no consumer compatibility guarantee.
 */
@InternalMeridianApi
@HiddenFromObjC
public object MeridianStorageInternals {
    public interface Backend {
        public suspend fun read(key: String): ByteArray?

        /** The number of clears the store has seen. Shared by every engine using the same store. */
        public suspend fun clearGeneration(): Long

        /** Writes nothing when the stored clear generation differs from [expectedClearGeneration]. */
        public suspend fun write(
            key: String,
            payload: ByteArray,
            retainUntilMillis: Long,
            expectedClearGeneration: Long,
        )

        public suspend fun discard(key: String, payload: ByteArray)

        /** Deletes every record and increments the clear generation, atomically. */
        public suspend fun clear()
    }

    @JvmSynthetic
    public fun persistent(factory: (nowEpochMillis: () -> Long) -> Backend): Storage =
        Storage { clock -> factory { clock.now().toEpochMilliseconds() } }
}

@OptIn(InternalMeridianApi::class)
internal class InMemoryStore(private val clock: Clock) : MeridianStorageInternals.Backend {
    private class Entry(val payload: ByteArray, val retainUntilMillis: Long)

    private val mutex = Mutex()
    private val entries = mutableMapOf<String, Entry>()
    private var generation = 0L

    override suspend fun read(key: String): ByteArray? = mutex.withLock {
        entries[key]?.takeIf { it.retainUntilMillis > clock.now().toEpochMilliseconds() }?.payload
    }

    override suspend fun clearGeneration(): Long = mutex.withLock { generation }

    override suspend fun write(
        key: String,
        payload: ByteArray,
        retainUntilMillis: Long,
        expectedClearGeneration: Long,
    ) =
        mutex.withLock {
            if (expectedClearGeneration == generation) entries[key] = Entry(payload, retainUntilMillis)
        }

    override suspend fun discard(key: String, payload: ByteArray) = mutex.withLock {
        if (entries[key]?.payload?.contentEquals(payload) == true) entries.remove(key)
        Unit
    }

    override suspend fun clear() = mutex.withLock {
        entries.clear()
        generation++
        Unit
    }
}
