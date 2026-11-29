@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.DataNature
import io.meridian.contractspike.Derivation
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MethodId
import io.meridian.contractspike.MissingReason
import io.meridian.contractspike.NativeResolution
import io.meridian.contractspike.Provenance
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.QualityState
import io.meridian.contractspike.Retrieval
import io.meridian.contractspike.Sample
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.Series
import io.meridian.contractspike.SourceIdentity
import io.meridian.contractspike.TimeStatistic
import io.meridian.contractspike.TransformationKind
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.VerticalReference
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Deterministic, offline tests for issued forecast snapshots and their append-only archive. */
class ForecastSnapshotArchiveTest {
    private val hour = 3_600_000L
    private val issuedAt = 1_752_451_200_000L // 2025-07-14T00:00:00Z
    private val retrievedAt = issuedAt + 1_000_000_000L

    private fun provenance(
        nature: DataNature = DataNature.FORECAST,
        issued: Long? = issuedAt,
        product: String = "ecmwf_ifs",
        derivation: Derivation = Derivation.Native,
        retrieved: Long = retrievedAt,
    ) = Provenance(
        nature,
        SourceIdentity("open-meteo", product, null, null),
        issued,
        Retrieval(retrieved, Long.MAX_VALUE, DataFreshness.FRESH),
        NativeResolution(hour, null),
        derivation,
    )

    /** Hourly temperature (instants) and precipitation (preceding-hour sums); the first sum is missing. */
    private fun data(temperatures: List<Double>, prov: Provenance = provenance(), validShift: Long = 0): FeatureData {
        val temperature = temperatures.mapIndexed { h, value ->
            Sample(ValidTime.At(issuedAt + h * hour + validShift), SampleValue.Present(value), QualityState.VALID, prov)
        }
        val precipitation = temperatures.indices.map { h ->
            val interval = ValidTime.Interval(issuedAt + (h - 1) * hour, issuedAt + h * hour)
            val value = if (h == 0) SampleValue.Missing(MissingReason.NOT_PROVIDED) else SampleValue.Present(h * 0.1)
            Sample(interval, value, QualityState.VALID, prov)
        }
        return FeatureData(
            WeatherFeature.HOURLY_FORECAST,
            null,
            listOf(
                Series(Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, null, precipitation),
                Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, VerticalReference.ABOVE_GROUND_2M, null, temperature),
            ),
        )
    }

    private fun key(point: String = "766793-99999", issued: Long = issuedAt, product: String = "ecmwf_ifs") =
        SnapshotKey("open-meteo", product, issued, point)

    private fun point(id: String = "766793-99999") =
        ForecastPoint(id, GeoCoordinates(19.436, -99.072), GeoCoordinates(19.4376, -99.10715), 2223.0, 9_000.0)

    private fun candidate(
        temperatures: List<Double> = listOf(17.0, 17.5, 16.0, 15.5),
        retrieved: Long = retrievedAt,
        payloadDigest: String = "a".repeat(64),
    ) = ForecastSnapshotCandidate(
        key(),
        point(),
        data(temperatures, provenance(retrieved = retrieved)),
        retrieved,
        "open-meteo-single-run-v1",
        SourcePayloadReference(payloadDigest, 7_000, "forecasts/ecmwf_ifs_run_2025-07-14T0000Z.json"),
    )

    private fun archive(clock: FixtureClock = FixtureClock(retrievedAt + 10)) =
        InMemoryForecastSnapshotArchive(clock.asWeatherClock())

    @Test
    fun issueValidAndLeadTimesSurviveStorage() = runBlocking {
        val stored = assertIs<IngestResult.Stored>(archive().ingest(candidate()))

        val back = archive().let { a -> a.ingest(candidate()); a.original(key()) }!!
        assertEquals(1, stored.record.version)
        assertEquals(stored.record.data, back.data)

        val series = back.data.series.associateBy { it.quantity }
        val temperature = series.getValue(Quantity.AIR_TEMPERATURE).samples
        assertEquals(listOf(issuedAt, issuedAt + hour, issuedAt + 2 * hour, issuedAt + 3 * hour), temperature.map { it.validTime.startEpochMillis })
        assertEquals(listOf(0L, hour, 2 * hour, 3 * hour), temperature.map { it.forecastLeadMillis })
        assertEquals(issuedAt, temperature.first().provenance.issuedAtEpochMillis)
        // One shared provenance instance for the run, as in M0.2.
        assertSame(temperature.first().provenance, temperature.last().provenance)

        val precipitation = series.getValue(Quantity.PRECIPITATION_AMOUNT).samples
        // The first accumulation step has no value and labels the hour before the run: missing, not zero.
        assertEquals(MissingReason.NOT_PROVIDED, assertIs<SampleValue.Missing>(precipitation[0].value).reason)
        assertEquals(ValidTime.Interval(issuedAt - hour, issuedAt), precipitation[0].validTime)
        assertEquals(ValidTime.Interval(issuedAt, issuedAt + hour), precipitation[1].validTime)
        assertEquals(0L, precipitation[1].forecastLeadMillis)
        assertEquals(1.0, (precipitation[1].value as SampleValue.Present).value * 10, 1e-9)
    }

    @Test
    fun reingestingTheSameRunChangesNothing() = runBlocking {
        val clock = FixtureClock(retrievedAt + 10)
        val archive = archive(clock)
        val first = assertIs<IngestResult.Stored>(archive.ingest(candidate())).record

        clock.advanceBy(5_000)
        // The run is fetched again later: same content, new retrieval time.
        val again = archive.ingest(candidate(retrieved = retrievedAt + 4_000))

        assertSame(first, assertIs<IngestResult.Unchanged>(again).existing)
        assertEquals(1, archive.versions(key()).size)
        assertEquals(retrievedAt + 10, archive.original(key())!!.ingestedAtEpochMillis)
    }

    @Test
    fun aRevisedIssueIsKeptAsANewVersionAndTheOriginalIsNeverReplaced() = runBlocking {
        val archive = archive()
        val original = assertIs<IngestResult.Stored>(archive.ingest(candidate())).record

        val revised = archive.ingest(candidate(temperatures = listOf(17.0, 18.5, 16.0, 15.5), payloadDigest = "b".repeat(64)))

        val newVersion = assertIs<IngestResult.NewVersion>(revised)
        assertEquals(1, newVersion.previousVersion)
        assertEquals(2, newVersion.record.version)
        assertSame(original, archive.original(key()))
        assertEquals(newVersion.record, archive.latest(key()))
        assertEquals(listOf(1, 2), archive.versions(key()).map { it.version })
        assertNotEquals(original.data, newVersion.record.data)
        // Sending the first content again does not create a third version.
        assertIs<IngestResult.Unchanged>(archive.ingest(candidate()))
        assertEquals(2, archive.versions(key()).size)
    }

    @Test
    fun anythingThatIsNotAnIssuedForecastIsRejected() {
        fun candidateWith(prov: Provenance, key: SnapshotKey = key(), shift: Long = 0) = ForecastSnapshotCandidate(
            key, point(), data(listOf(17.0, 17.5), prov, shift), retrievedAt, "v1", null,
        )
        // A reanalysis or any estimate is not what a consumer was issued.
        assertFailsWith<IllegalArgumentException> { candidateWith(provenance(nature = DataNature.ESTIMATE)) }
        assertFailsWith<IllegalArgumentException> { candidateWith(provenance(nature = DataNature.OBSERVATION, issued = null)) }
        assertFailsWith<IllegalArgumentException> { candidateWith(provenance(nature = DataNature.BLEND)) }
        // A transformed series is not the value the source issued.
        val derived = Derivation.Transformed(TransformationKind.RESAMPLED, MethodId("m", "1"), provenance())
        assertFailsWith<IllegalArgumentException> { candidateWith(provenance(derivation = derived)) }
        // The issue time on every sample must be the snapshot's issue time.
        assertFailsWith<IllegalArgumentException> { candidateWith(provenance(issued = issuedAt + hour)) }
        // Provider and product must match the key.
        assertFailsWith<IllegalArgumentException> { candidateWith(provenance(product = "icon_global")) }
        // A forecast value cannot be valid before it was issued.
        assertFailsWith<IllegalArgumentException> { candidateWith(provenance(), shift = -hour) }
        // A forecast cannot be retrieved before it was issued.
        assertFailsWith<IllegalArgumentException> {
            ForecastSnapshotCandidate(key(), point(), data(listOf(1.0), provenance(retrieved = issuedAt - 1)), issuedAt - 1, "v1", null)
        }
        // The key and the point must agree, and a payload reference needs a real digest.
        assertFailsWith<IllegalArgumentException> {
            ForecastSnapshotCandidate(key("other"), point(), data(listOf(1.0)), retrievedAt, "v1", null)
        }
        assertFailsWith<IllegalArgumentException> { SourcePayloadReference("not-a-digest", 1, "x") }
    }

    @Test
    fun concurrentIngestOfTheSameRunStoresOneVersion() = runBlocking {
        val archive = archive()

        val results = (1..8).map { async { archive.ingest(candidate()) } }.awaitAll()

        assertEquals(1, results.count { it is IngestResult.Stored })
        assertEquals(7, results.count { it is IngestResult.Unchanged })
        assertEquals(1, archive.versions(key()).size)
    }

    @Test
    fun differentPointsProductsAndRunsAreSeparateIssuesListedInAStableOrder() = runBlocking {
        val archive = archive()
        fun other(pointId: String, issued: Long, product: String): ForecastSnapshotCandidate {
            val prov = Provenance(
                DataNature.FORECAST, SourceIdentity("open-meteo", product, null, null), issued,
                Retrieval(retrievedAt, Long.MAX_VALUE, DataFreshness.FRESH), null, Derivation.Native,
            )
            val samples = listOf(Sample(ValidTime.At(issued), SampleValue.Present(1.0), QualityState.VALID, prov))
            return ForecastSnapshotCandidate(
                SnapshotKey("open-meteo", product, issued, pointId), point(pointId),
                FeatureData(WeatherFeature.HOURLY_FORECAST, null, listOf(Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, null, null, samples))),
                retrievedAt, "v1", null,
            )
        }
        archive.ingest(other("b-point", issuedAt + hour, "ecmwf_ifs"))
        archive.ingest(other("a-point", issuedAt + hour, "ecmwf_ifs"))
        archive.ingest(other("a-point", issuedAt, "ecmwf_ifs"))
        archive.ingest(other("a-point", issuedAt, "icon_global"))

        val keys = archive.keys()

        assertEquals(
            listOf(
                Triple("ecmwf_ifs", issuedAt, "a-point"),
                Triple("ecmwf_ifs", issuedAt + hour, "a-point"),
                Triple("ecmwf_ifs", issuedAt + hour, "b-point"),
                Triple("icon_global", issuedAt, "a-point"),
            ),
            keys.map { Triple(it.productId, it.issuedAtEpochMillis, it.pointId) },
        )
        assertNull(archive.original(key("missing-point")))
    }
}
