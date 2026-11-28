@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.WeatherClock
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What happened to a candidate the archive was asked to store. */
internal sealed interface IngestResult {
    /** First snapshot for this key: stored as version 1. */
    class Stored(val record: IssuedForecastSnapshot) : IngestResult

    /** The same content is already archived: nothing changed (idempotent re-ingest). */
    class Unchanged(val existing: IssuedForecastSnapshot) : IngestResult

    /** Different content for an issue that is already archived: kept as a new version, the old one stays. */
    class NewVersion(val record: IssuedForecastSnapshot, val previousVersion: Int) : IngestResult
}

/**
 * Append-only archive of issued forecast snapshots (spec section 3.1). No operation edits or
 * removes a stored snapshot, so a later correction, reprocessing or revised model version can never
 * silently replace the forecast that was originally issued.
 */
internal interface ForecastSnapshotArchive {
    suspend fun ingest(candidate: ForecastSnapshotCandidate): IngestResult

    /** The snapshot as first archived (version 1): the one an "as issued" evaluation uses. */
    suspend fun original(key: SnapshotKey): IssuedForecastSnapshot?

    suspend fun latest(key: SnapshotKey): IssuedForecastSnapshot?

    /** Every version, oldest first. */
    suspend fun versions(key: SnapshotKey): List<IssuedForecastSnapshot>

    /** Every archived key in a stable order. */
    suspend fun keys(): List<SnapshotKey>
}

internal class InMemoryForecastSnapshotArchive(private val clock: WeatherClock) : ForecastSnapshotArchive {
    private val mutex = Mutex()
    private val entries = mutableMapOf<SnapshotKey, List<IssuedForecastSnapshot>>()

    override suspend fun ingest(candidate: ForecastSnapshotCandidate): IngestResult = mutex.withLock {
        val existing = entries[candidate.key].orEmpty()
        if (existing.isEmpty()) {
            val record = IssuedForecastSnapshot(candidate, 1, clock.nowEpochMillis())
            entries[candidate.key] = listOf(record)
            return@withLock IngestResult.Stored(record)
        }
        // The same content, in any earlier version, is not stored again.
        existing.firstOrNull { it.candidate.contentParts() == candidate.contentParts() }?.let {
            return@withLock IngestResult.Unchanged(it)
        }
        val previous = existing.last()
        val record = IssuedForecastSnapshot(candidate, previous.version + 1, clock.nowEpochMillis())
        entries[candidate.key] = existing + record
        IngestResult.NewVersion(record, previous.version)
    }

    override suspend fun original(key: SnapshotKey): IssuedForecastSnapshot? =
        mutex.withLock { entries[key]?.firstOrNull() }

    override suspend fun latest(key: SnapshotKey): IssuedForecastSnapshot? =
        mutex.withLock { entries[key]?.lastOrNull() }

    override suspend fun versions(key: SnapshotKey): List<IssuedForecastSnapshot> =
        mutex.withLock { entries[key].orEmpty() }

    override suspend fun keys(): List<SnapshotKey> = mutex.withLock {
        entries.keys.sortedWith(
            compareBy<SnapshotKey>({ it.providerId }, { it.productId }, { it.issuedAtEpochMillis }, { it.pointId }),
        )
    }
}
