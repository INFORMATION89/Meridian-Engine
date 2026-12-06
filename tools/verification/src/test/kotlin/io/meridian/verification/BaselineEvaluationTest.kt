@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.openmeteo.fixed

import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.DataNature
import io.meridian.contractspike.Derivation
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.NativeResolution
import io.meridian.contractspike.Provenance
import io.meridian.contractspike.QualityState
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.Retrieval
import io.meridian.contractspike.Sample
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.Series
import io.meridian.contractspike.SourceIdentity
import io.meridian.contractspike.TimeStatistic
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.VerticalReference
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deterministic metric, bootstrap, formatting and end-to-end tests for the baseline evaluation (spec sections 6 and 7). */
class BaselineEvaluationTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val t0 = 1_752_451_200_000L // 2025-07-14T00:00:00Z
    private val stationId = "766793-99999"

    // Metrics

    @Test
    fun errorStatsMatchHandComputedValues() {
        val s = errorStats(listOf(1.0, -3.0, 2.0))!!
        assertEquals(3, s.n)
        assertEquals(2.0, s.mae, 1e-12)
        assertEquals(kotlin.math.sqrt(14.0 / 3.0), s.rmse, 1e-12)
        assertEquals(0.0, s.bias, 1e-12)
        assertNull(errorStats(emptyList()))
    }

    @Test
    fun splitMixMatchesTheReferenceVectorForSeedZero() {
        val g = SplitMix64(0L)
        assertEquals(-0x1ddf57c684e23251L, g.nextLong()) // 0xE220A8397B1DCDAF
        assertEquals(0x6e789e6aa1b965f4L, g.nextLong())
    }

    @Test
    fun theBootstrapIsReproducibleAndNeedsEnoughClusters() {
        val rules = BootstrapRules()
        val values = doubleArrayOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0)
        val mean = { picked: IntArray -> picked.map { values[it] }.average() }
        val a = ClusterBootstrap.interval(rules, 7, mean)!!
        val b = ClusterBootstrap.interval(rules, 7, mean)!!
        assertEquals(a.lower, b.lower)
        assertEquals(a.upper, b.upper)
        assertTrue(a.lower < 4.0 && 4.0 < a.upper)
        assertNull(ClusterBootstrap.interval(rules, 5, mean))
    }

    @Test
    fun aNullStatisticInTooManyResamplesGivesNoInterval() {
        assertNull(ClusterBootstrap.interval(BootstrapRules(), 7) { null })
    }

    @Test
    fun sufficiencyFollowsTheDeclaredThresholds() {
        val r = BootstrapRules()
        assertEquals(Sufficiency.NO_VALUES, r.sufficiency(0, 10))
        assertEquals(Sufficiency.INSUFFICIENT, r.sufficiency(50, 5))
        assertEquals(Sufficiency.INDICATIVE, r.sufficiency(50, 6))
        assertEquals(Sufficiency.INDICATIVE, r.sufficiency(500, 29))
        assertEquals(Sufficiency.SUFFICIENT, r.sufficiency(500, 30))
        assertFailsWith<IllegalArgumentException> { BootstrapRules(minClustersForInterval = 6, minClustersForRanking = 3) }
    }

    @Test
    fun fixedPointTextIsLocaleFreeAndRoundsHalfAwayFromZero() {
        assertEquals("1.50", fixed(1.5, 2))
        assertEquals("-0.13", fixed(-0.125, 2))
        assertEquals("0.00", fixed(-0.001, 2))
        assertEquals("12", fixed(11.6, 0))
        assertEquals("NaN", fixed(Double.NaN, 2))
        assertEquals("33.3%", percent(1, 3))
        assertEquals("n/a", percent(0, 0))
    }

    // End to end on a synthetic sample: forecast = observation + 1.0 everywhere, and each day is 0.5 degrees warmer than the last.

    private val station = StationReference(stationId, GeoCoordinates(19.436, -99.072), 2223.0)
    private val qc = IsdObservationQc("synthetic-1")

    private fun tenths(d: Int, h: Int) = 150 + h + 5 * d

    private fun observations(): List<ObservationRecord> = qc.process(
        (-3..6).flatMap { d ->
            (0..23).map { h ->
                val raw = "+" + tenths(d, h).toString().padStart(4, '0') + ",1"
                IsdReport(stationId, t0 + d * day + h * hour, "FM-15", raw, null)
            }
        },
    )

    private fun snapshot(d: Int): IssuedForecastSnapshot {
        val issued = t0 + d * day
        val provenance = Provenance(
            DataNature.FORECAST, SourceIdentity("open-meteo", "ecmwf_ifs", null, null), issued,
            Retrieval(issued + hour, Long.MAX_VALUE, DataFreshness.FRESH), NativeResolution(hour, 9_000.0), Derivation.Native,
        )
        val samples = (0..23).map { h ->
            Sample(ValidTime.At(issued + h * hour), SampleValue.Present(tenths(d, h) / 10.0 + 1.0), QualityState.VALID, provenance)
        }
        val data = FeatureData(
            WeatherFeature.HOURLY_FORECAST, null,
            listOf(Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, VerticalReference.ABOVE_GROUND_2M, null, samples)),
        )
        val point = ForecastPoint(stationId, station.location, GeoCoordinates(19.4376, -99.10715), 2223.0, 9_000.0)
        val candidate = ForecastSnapshotCandidate(SnapshotKey("open-meteo", "ecmwf_ifs", issued, stationId), point, data, issued + hour, "v1", null)
        return IssuedForecastSnapshot(candidate, 1, issued + 2 * hour)
    }

    private fun manifest() = SplitManifest(
        "synthetic-1", SPLIT_RULE_VERSION, EmbargoBasis(72 * hour, 6 * hour, 30 * 60_000L),
        listOf(SplitPeriod("development", PeriodKind.DEVELOPMENT, t0, t0 + 7 * day, setOf(stationId), setOf("ecmwf_ifs"))),
    )

    private fun cases(observations: List<ObservationRecord>): List<VerificationCase> =
        (0..6).flatMap { d ->
            val snap = snapshot(d)
            ForecastObservationMatcher().match(snap, station, observations).map { VerificationCase(snap.key, stationId, it) }
        }

    private fun evaluate(parameters: BaselineParameters = BaselineParameters()): BaselineResult {
        val obs = observations()
        val selection = SplitSelector(manifest(), "hash").select(PeriodKind.DEVELOPMENT, cases(obs))
        return BaselineEvaluator(parameters).evaluate(selection, obs)
    }

    @Test
    fun theSyntheticSampleGivesTheKnownErrorsAndCounts() {
        val r = evaluate()
        assertEquals(168, r.selectedCases)
        assertEquals(7, r.runsUsed)
        val count = r.counts.single()
        assertEquals(168, count.matched)
        val all = r.strata.filter { it.dimension == "all" }.associateBy { it.methodId }
        val forecast = all.getValue("ecmwf_ifs").stats!!
        assertEquals(168, forecast.n)
        assertEquals(1.0, forecast.mae, 1e-9)
        assertEquals(1.0, forecast.bias, 1e-9)
        val persistence = all.getValue("diurnal_persistence").stats!!
        assertEquals(0.5, persistence.mae, 1e-9)
        assertEquals(-0.5, persistence.bias, 1e-9)
        val paired = r.paired.first { it.dimension == "all" }
        assertEquals(0.5, paired.difference, 1e-9)
        assertEquals(-1.0, paired.skill!!, 1e-9)
        assertEquals(Sufficiency.INDICATIVE, paired.sufficiency)
        assertNotNull(paired.differenceInterval)
    }

    @Test
    fun theStratifiedRowsPartitionTheCases() {
        val r = evaluate()
        for (dimension in listOf("lead time", "station", "valid hour (UTC)")) {
            val rows = r.strata.filter { it.dimension == dimension && it.methodId == "ecmwf_ifs" }
            assertEquals(168, rows.sumOf { it.stats!!.n }, dimension)
        }
        assertEquals(listOf("00-06 h", "06-12 h", "12-18 h", "18-24 h"), r.strata.filter { it.dimension == "valid hour (UTC)" && it.methodId == "ecmwf_ifs" }.map { it.stratum })
    }

    @Test
    fun theSameInputsGiveByteIdenticalReports() {
        val context = ReportContext("synthetic-1", "abc", "start", "end", listOf(ReportInput("p", "role", "h", true)), "cmd", "commit", mapOf("kotlin" to "x"))
        val first = BaselineReport.markdown(evaluate(), context)
        assertEquals(first, BaselineReport.markdown(evaluate(), context))
        assertEquals(BaselineReport.manifestJson(evaluate(), context), BaselineReport.manifestJson(evaluate(), context))
    }

    @Test
    fun theReportStatesItsLimitsAndMakesNoUnearnedClaim() {
        val context = ReportContext("synthetic-1", "abc", "start", "end", emptyList(), "cmd", "commit", emptyMap())
        val text = BaselineReport.markdown(evaluate(), context)
        assertTrue(text.contains("## Not measured"))
        assertTrue(text.contains("every adaptive method is disabled"))
        assertTrue(text.contains("final evaluations opened: 0"))
        assertTrue(text.contains("INDICATIVE"))
        for (word in listOf("improved", "improvement over", "calibrated by", "is more accurate")) assertFalse(text.contains(word), word)
    }

    @Test
    fun theBaselineRefusesTheHeldOutPeriod() {
        val obs = observations()
        val held = SplitSelection(PeriodKind.HELD_OUT, emptyList(), emptyList())
        assertFailsWith<IllegalArgumentException> { BaselineEvaluator().evaluate(held, obs) }
    }

    @Test
    fun withoutPersistenceReferencesTheForecastIsStillReportedAndTheRemovalIsCounted() {
        val obs = observations().filter { (it.validTime as ValidTime.At).epochMillis >= t0 } // no day before the first run
        val selection = SplitSelector(manifest(), "hash").select(PeriodKind.DEVELOPMENT, cases(obs))
        val r = BaselineEvaluator().evaluate(selection, obs)
        val forecast = r.removals.single { it.methodId == "ecmwf_ifs" }
        assertEquals(168, forecast.matched)
        assertEquals(144, forecast.kept)
        assertEquals(24, forecast.removed)
        assertEquals(6, r.paired.first { it.dimension == "all" }.clusters)
        assertTrue(r.removals.all { it.methodId == "ecmwf_ifs" || it.removed == 0 })
    }

    @Test
    fun theLimitsStateTheExactPairedRunCount() {
        val context = ReportContext("synthetic-1", "abc", "start", "end", emptyList(), "cmd", "commit", emptyMap())
        assertTrue(BaselineReport.markdown(evaluate(), context).contains("use 7 of 7 forecast runs"))
        val obs = observations().filter { (it.validTime as ValidTime.At).epochMillis >= t0 }
        val selection = SplitSelector(manifest(), "hash").select(PeriodKind.DEVELOPMENT, cases(obs))
        assertTrue(BaselineReport.markdown(BaselineEvaluator().evaluate(selection, obs), context).contains("use 6 of 7 forecast runs"))
    }
}
