@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.DataNature
import io.meridian.contractspike.Derivation
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValueObject
import io.meridian.contractspike.WeatherFeature

/*
 * M0.3 verification record contracts (spec section 3.1): issued forecast snapshots.
 *
 * Engine-neutral and internal: nothing here is consumer API, and persistence stays behind the
 * storage boundary of ADR-0004. A snapshot reuses the M0.2 result shape (`FeatureData`: series,
 * samples with their own valid time, shared provenance), so issue time, valid time and lead time
 * keep the semantics proven in M0.2.
 */

/** Where a snapshot's original source payload can be found again: a digest and a locator. */
internal class SourcePayloadReference(
    val sha256: String,
    val byteCount: Long,
    val locator: String,
) : ValueObject() {
    init {
        require(Regex("[0-9a-f]{64}").matches(sha256)) { "A payload reference needs a lowercase SHA-256 digest." }
        require(byteCount >= 0) { "A payload cannot have a negative size." }
        require(locator.isNotBlank()) { "A payload reference needs a locator." }
    }

    override val parts: List<Any?> get() = listOf(sha256, byteCount, locator)
}

/**
 * The verification point a forecast was issued for. It carries only what matching needs: a stable
 * id, the requested position, the grid cell the source actually used, and its elevation.
 */
internal class ForecastPoint(
    val pointId: String,
    val requested: GeoCoordinates,
    val grid: GeoCoordinates?,
    val elevationMeters: Double?,
    val spatialResolutionMeters: Double?,
) : ValueObject() {
    init {
        require(pointId.isNotBlank()) { "A forecast point needs an id." }
        require(elevationMeters == null || elevationMeters.isFinite()) { "Elevation must be finite." }
        require(spatialResolutionMeters == null || spatialResolutionMeters > 0) { "Resolution must be positive." }
    }

    override val parts: List<Any?> get() = listOf(pointId, requested, grid, elevationMeters, spatialResolutionMeters)
}

/** Identity of one issued product at one point: who issued it, which model, when, and where. */
internal class SnapshotKey(
    val providerId: String,
    val productId: String,
    val issuedAtEpochMillis: Long,
    val pointId: String,
) : ValueObject() {
    init {
        require(providerId.isNotBlank() && productId.isNotBlank() && pointId.isNotBlank()) {
            "A snapshot key needs a provider, a product and a point."
        }
    }

    override val parts: List<Any?> get() = listOf(providerId, productId, issuedAtEpochMillis, pointId)
}

/** What a loader hands to the archive. The archive assigns the version and the ingestion time. */
internal class ForecastSnapshotCandidate(
    val key: SnapshotKey,
    val point: ForecastPoint,
    val data: FeatureData,
    val retrievedAtEpochMillis: Long,
    val normalizationVersion: String,
    val sourcePayload: SourcePayloadReference?,
) : ValueObject() {
    init {
        require(normalizationVersion.isNotBlank()) { "A snapshot must name the normalization version used." }
        require(key.pointId == point.pointId) { "The key and the point must name the same point." }
        require(data.feature == WeatherFeature.HOURLY_FORECAST) { "A forecast snapshot holds the hourly forecast feature." }
        require(retrievedAtEpochMillis >= key.issuedAtEpochMillis) { "A forecast cannot be retrieved before it was issued." }
        for (series in data.series) {
            for (sample in series.samples) {
                val provenance = sample.provenance
                // An issued forecast is a forecast: never an observation, a blend, a correction or a
                // reanalysis estimate, and never a transformed series.
                require(provenance.nature == DataNature.FORECAST) { "Only issued forecasts can be archived." }
                require(provenance.derivation == Derivation.Native) { "A snapshot keeps the values as the source issued them." }
                require(provenance.issuedAtEpochMillis == key.issuedAtEpochMillis) {
                    "Every sample must carry the snapshot's issue time."
                }
                val source = provenance.source
                require(source != null && source.providerId == key.providerId && source.productId == key.productId) {
                    "Every sample must come from the snapshot's provider and product."
                }
                require(provenance.retrieval?.fetchedAtEpochMillis == retrievedAtEpochMillis) {
                    "Every sample must carry the snapshot's retrieval time."
                }
                // A forecast value describes the time after the issue. A missing value may label the
                // interval before the run (a source's first accumulation step), but never a number.
                require(sample.value !is SampleValue.Present || sample.validTime.startEpochMillis >= key.issuedAtEpochMillis) {
                    "A forecast value cannot be valid before it was issued."
                }
            }
        }
    }

    /** The facts that define a snapshot's content. Retrieval and ingestion times are left out on purpose. */
    internal fun contentParts(): List<Any?> = listOf(
        key,
        point,
        normalizationVersion,
        sourcePayload?.sha256,
        data.series.map { series ->
            listOf(
                series.quantity,
                series.unit,
                series.statistic,
                series.vertical,
                series.method,
                series.samples.map { listOf(it.validTime, it.value, it.quality, it.provenance.source) },
            )
        },
    )

    override val parts: List<Any?> get() = listOf(key, point, data, retrievedAtEpochMillis, normalizationVersion, sourcePayload)
}

/** A stored snapshot. Immutable; a revised issue is a new version, never an edit. */
internal class IssuedForecastSnapshot(
    val candidate: ForecastSnapshotCandidate,
    val version: Int,
    val ingestedAtEpochMillis: Long,
) : ValueObject() {
    init {
        require(version >= 1) { "Versions start at 1." }
        require(ingestedAtEpochMillis >= candidate.retrievedAtEpochMillis) { "A snapshot cannot be ingested before it was retrieved." }
    }

    val key: SnapshotKey get() = candidate.key
    val point: ForecastPoint get() = candidate.point
    val data: FeatureData get() = candidate.data

    override val parts: List<Any?> get() = listOf(candidate, version, ingestedAtEpochMillis)
}
