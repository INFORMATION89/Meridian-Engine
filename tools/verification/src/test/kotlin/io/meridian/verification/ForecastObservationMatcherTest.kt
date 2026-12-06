@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.DataNature
import io.meridian.contractspike.Derivation
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MissingReason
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deterministic, offline tests for forecast-observation matching (spec section 4.2), including boundaries. */
class ForecastObservationMatcherTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val issued = 1_752_451_200_000L // 2025-07-14T00:00:00Z
    private val qc = IsdObservationQc("test-dataset-1")
    private val stationId = "766793-99999"

    private val grid = GeoCoordinates(19.4376, -99.10715)
    private val station = StationReference(stationId, GeoCoordinates(19.436, -99.072), 2229.9)

    /** Twelve hourly steps: temperature is 15 + h; precipitation step h is the sum of the preceding hour (h * 0.1), step 0 missing. */
    private fun snapshot(elevation: Double? = 2223.0, gridPoint: GeoCoordinates? = grid, steps: Int = 12): IssuedForecastSnapshot {
        val provenance = Provenance(
            DataNature.FORECAST, SourceIdentity("open-meteo", "ecmwf_ifs", null, null), issued,
            Retrieval(issued + 100 * hour, Long.MAX_VALUE, DataFreshness.FRESH), NativeResolution(hour, 9_000.0), Derivation.Native,
        )
        val temperature = (0 until steps).map { h ->
            Sample(ValidTime.At(issued + h * hour), SampleValue.Present(15.0 + h), QualityState.VALID, provenance)
        }
        val precipitation = (0 until steps).map { h ->
            val value = if (h == 0) SampleValue.Missing(MissingReason.NOT_PROVIDED) else SampleValue.Present(h * 0.1)
            Sample(ValidTime.Interval(issued + (h - 1) * hour, issued + h * hour), value, QualityState.VALID, provenance)
        }
        val data = FeatureData(
            WeatherFeature.HOURLY_FORECAST, null,
            listOf(
                Series(Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, null, precipitation),
                Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, VerticalReference.ABOVE_GROUND_2M, null, temperature),
            ),
        )
        val point = ForecastPoint(stationId, GeoCoordinates(19.436, -99.072), gridPoint, elevation, 9_000.0)
        val candidate = ForecastSnapshotCandidate(
            SnapshotKey("open-meteo", "ecmwf_ifs", issued, stationId), point, data, issued + 100 * hour, "v1", null,
        )
        return IssuedForecastSnapshot(candidate, 1, issued + 101 * hour)
    }

    private fun tmp(at: Long, raw: String, id: String = stationId) =
        qc.process(listOf(IsdReport(id, at, "FM-15", raw, null))).single()

    private fun rain(at: Long, raw: String, id: String = stationId) =
        qc.process(listOf(IsdReport(id, at, "FM-15", null, raw))).single()

    private fun matchTemperature(
        observations: List<ObservationRecord>,
        rules: MatchingRules = MatchingRules(),
        snap: IssuedForecastSnapshot = snapshot(),
        stationRef: StationReference = station,
    ) = ForecastObservationMatcher(rules).match(snap, stationRef, observations).filter { it.quantity == Quantity.AIR_TEMPERATURE }

    private fun at(h: Int, decisions: List<MatchDecision>) = decisions.single { it.forecastWindowStartEpochMillis == issued + h * hour }

    @Test
    fun theNearestReportWithinToleranceIsMatchedAndKeepsLeadAndTimeDifference() {
        val near = tmp(issued + 3 * hour - 17 * minute, "+0182,1")
        val far = tmp(issued + 3 * hour + 52 * minute, "+0300,1") // outside the 30 minute tolerance

        val decision = at(3, matchTemperature(listOf(near, far)))

        assertEquals(MatchStatus.MATCHED, decision.status)
        assertEquals(near, decision.observation)
        assertEquals(17 * minute, decision.timeDifferenceMillis)
        assertEquals(3 * hour, decision.leadMillis)
        assertEquals(18.0, decision.forecastValue)
        assertEquals("match-v1", decision.ruleVersion)
        assertEquals(listOf(CandidateOutcome.SELECTED), decision.candidates.map { it.outcome })
        assertEquals("isd-qc-v2", decision.observation!!.qcRuleVersion)
    }

    @Test
    fun theTemporalToleranceIsInclusiveAtItsBoundary() {
        val onTheEdge = tmp(issued + 2 * hour + 30 * minute, "+0170,1")
        val justOutside = tmp(issued + 5 * hour + 30 * minute + 1, "+0200,1")

        val decisions = matchTemperature(listOf(onTheEdge, justOutside))

        assertEquals(MatchStatus.MATCHED, at(2, decisions).status)
        assertEquals(30 * minute, at(2, decisions).timeDifferenceMillis)
        val outside = at(5, decisions)
        assertEquals(MatchStatus.UNMATCHED, outside.status)
        assertEquals(UnmatchedReason.NO_ELIGIBLE_OBSERVATION, outside.unmatchedReason)
        assertTrue(outside.candidates.isEmpty())
    }

    @Test
    fun theNearestWinsAndEqualDistancesPickTheEarlierObservation() {
        val nearer = tmp(issued + 4 * hour + 5 * minute, "+0190,1")
        val further = tmp(issued + 4 * hour - 20 * minute, "+0180,1")
        val earlier = tmp(issued + 6 * hour - 10 * minute, "+0200,1")
        val later = tmp(issued + 6 * hour + 10 * minute, "+0210,1")

        val decisions = matchTemperature(listOf(nearer, further, earlier, later))

        val four = at(4, decisions)
        assertEquals(nearer, four.observation)
        assertEquals(CandidateOutcome.REJECTED_NOT_NEAREST, four.candidates.single { it.observation == further }.outcome)
        val six = at(6, decisions)
        assertEquals(earlier, six.observation) // equal distance: the earlier one, deterministically
        assertEquals(CandidateOutcome.REJECTED_TIE_LATER_OBSERVATION, six.candidates.single { it.observation == later }.outcome)
    }

    @Test
    fun anObservationThatFailedQcIsRecordedAsRejectedAndNeverMatched() {
        val erroneous = tmp(issued + 7 * hour, "+0300,3")
        val suspect = tmp(issued + 8 * hour - 10 * minute, "+0300,2")
        val good = tmp(issued + 7 * hour + 20 * minute, "+0220,1")

        val decisions = matchTemperature(listOf(erroneous, suspect, good))

        val seven = at(7, decisions)
        assertEquals(good, seven.observation)
        assertEquals(CandidateOutcome.REJECTED_BY_QC, seven.candidates.single { it.observation == erroneous }.outcome)
        val eight = at(8, decisions)
        assertEquals(UnmatchedReason.NO_ELIGIBLE_OBSERVATION, eight.unmatchedReason)
        assertEquals(CandidateOutcome.REJECTED_BY_QC, eight.candidates.single().outcome)
    }

    @Test
    fun flaggedObservationsAreIncludedOrExcludedByNamedConfiguration() {
        val flagged = tmp(issued + 2 * hour, "+0200,A")

        val included = at(2, matchTemperature(listOf(flagged), MatchingRules(includeFlagged = true)))
        val excluded = at(2, matchTemperature(listOf(flagged), MatchingRules(includeFlagged = false)))

        assertEquals(MatchStatus.MATCHED, included.status)
        assertEquals(MatchStatus.UNMATCHED, excluded.status)
        assertEquals(CandidateOutcome.REJECTED_FLAGGED_EXCLUDED, excluded.candidates.single().outcome)
    }

    @Test
    fun observationsOfOtherStationsAreIgnored() {
        val other = tmp(issued + 2 * hour, "+0200,1", id = "999999-99999")

        val decision = at(2, matchTemperature(listOf(other)))

        assertEquals(UnmatchedReason.NO_ELIGIBLE_OBSERVATION, decision.unmatchedReason)
        assertTrue(decision.candidates.isEmpty())
    }

    @Test
    fun representativenessLimitsAreInclusiveAtTheirBoundaries() {
        val observations = listOf(tmp(issued + 2 * hour, "+0200,1"))
        val distance = distanceMeters(station.location, grid)

        assertEquals(MatchStatus.MATCHED, at(2, matchTemperature(observations, MatchingRules(maxStationToGridDistanceMeters = distance))).status)
        val tooFar = matchTemperature(observations, MatchingRules(maxStationToGridDistanceMeters = distance - 0.001))
        assertTrue(tooFar.all { it.unmatchedReason == UnmatchedReason.STATION_TOO_FAR_FROM_FORECAST_POINT })

        // Exactly representable elevations: station 2300.0 m against grid 2200.0 m is 100 m (inclusive), 2199.9 m is 100.1 m.
        val high = StationReference(stationId, station.location, 2300.0)
        val at100 = matchTemperature(observations, snap = snapshot(elevation = 2200.0), stationRef = high)
        assertEquals(MatchStatus.MATCHED, at(2, at100).status)
        val at1001 = matchTemperature(observations, snap = snapshot(elevation = 2199.9), stationRef = high)
        assertTrue(at1001.all { it.unmatchedReason == UnmatchedReason.STATION_ELEVATION_TOO_DIFFERENT })
        val unknown = matchTemperature(observations, snap = snapshot(elevation = null))
        assertTrue(unknown.all { it.unmatchedReason == UnmatchedReason.ELEVATION_UNKNOWN })
        // Every forecast value is still accounted for, even when the station is not representative.
        assertEquals(12, tooFar.size)
    }

    @Test
    fun anHourlyAccumulationMatchesAReportWhoseWindowEndsNearTheHour() {
        val report = rain(issued + 3 * hour - 9 * minute, "01,0018,4,1")

        val decisions = ForecastObservationMatcher().match(snapshot(), station, listOf(report))
        val decision = decisions.single { it.quantity == Quantity.PRECIPITATION_AMOUNT && it.status == MatchStatus.MATCHED }

        assertEquals(report, decision.observation)
        assertEquals(issued + 2 * hour, decision.forecastWindowStartEpochMillis)
        assertEquals(issued + 3 * hour, decision.forecastWindowEndEpochMillis)
        assertEquals(2 * hour, decision.leadMillis)
        assertEquals(0.30000000000000004, decision.forecastValue!!, 1e-12)
        assertEquals(1, decision.aggregatedForecastHours)
        assertEquals(9 * minute, decision.timeDifferenceMillis)
        assertEquals(1.8, (decision.observation!!.value as SampleValue.Present).value)
    }

    @Test
    fun aSixHourAccumulationIsComparedWithTheSumOfSixForecastHours() {
        val report = rain(issued + 6 * hour - 10 * minute, "06,0054,4,1")

        val decision = ForecastObservationMatcher().match(snapshot(), station, listOf(report))
            .single { it.quantity == Quantity.PRECIPITATION_AMOUNT && it.aggregatedForecastHours == 6 }

        assertEquals(MatchStatus.MATCHED, decision.status)
        assertEquals(0.1 + 0.2 + 0.3 + 0.4 + 0.5 + 0.6, decision.forecastValue!!, 1e-9)
        assertEquals(issued, decision.forecastWindowStartEpochMillis)
        assertEquals(issued + 6 * hour, decision.forecastWindowEndEpochMillis)
    }

    @Test
    fun aWindowThatReachesBeforeTheForecastIsIncompatibleNotInterpolated() {
        val report = rain(issued + 3 * hour - 5 * minute, "06,0054,4,1") // a 6 hour window that starts 3 hours before the run

        val decision = ForecastObservationMatcher().match(snapshot(), station, listOf(report))
            .single { it.quantity == Quantity.PRECIPITATION_AMOUNT && it.aggregatedForecastHours == 6 }

        assertEquals(UnmatchedReason.INCOMPATIBLE_FORECAST_WINDOW, decision.unmatchedReason)
    }

    @Test
    fun theMissingFirstForecastStepIsUnmatchedAndNeverTreatedAsZero() {
        val report = rain(issued - 9 * minute, "01,0030,4,1")

        val decisions = ForecastObservationMatcher().match(snapshot(), station, listOf(report))
            .filter { it.quantity == Quantity.PRECIPITATION_AMOUNT && it.forecastWindowEndEpochMillis == issued }

        assertEquals(UnmatchedReason.FORECAST_VALUE_MISSING, decisions.single().unmatchedReason)
        assertNull(decisions.single().forecastValue)
    }

    @Test
    fun missingTraceAndMissingReportsNeverBecomeAZeroObservation() {
        val missing = rain(issued + 2 * hour - 10 * minute, "01,9999,9,1")
        val trace = rain(issued + 3 * hour - 10 * minute, "01,0000,2,1")
        val realZero = rain(issued + 4 * hour - 10 * minute, "01,0000,4,1")

        val decisions = ForecastObservationMatcher().match(snapshot(), station, listOf(missing, trace, realZero))
            .filter { it.quantity == Quantity.PRECIPITATION_AMOUNT }

        fun ending(h: Int) = decisions.single { it.forecastWindowEndEpochMillis == issued + h * hour && it.aggregatedForecastHours == 1 }
        assertEquals(UnmatchedReason.NO_ELIGIBLE_OBSERVATION, ending(2).unmatchedReason)
        assertEquals(CandidateOutcome.REJECTED_BY_QC, ending(2).candidates.single().outcome)
        assertEquals(UnmatchedReason.NO_ELIGIBLE_OBSERVATION, ending(3).unmatchedReason)
        assertEquals(MatchStatus.MATCHED, ending(4).status)
        assertEquals(0.0, (ending(4).observation!!.value as SampleValue.Present).value)
    }

    @Test
    fun onlyAccumulationWindowsMatchAccumulationsAndOnlyInstantsMatchInstants() {
        val temperatureReport = tmp(issued + 2 * hour, "+0200,1")
        val rainReport = rain(issued + 5 * hour - 10 * minute, "01,0020,4,1")

        val decisions = ForecastObservationMatcher().match(snapshot(), station, listOf(temperatureReport, rainReport))

        val rainMatches = decisions.filter { it.status == MatchStatus.MATCHED }
        assertEquals(setOf(Quantity.AIR_TEMPERATURE, Quantity.PRECIPITATION_AMOUNT), rainMatches.map { it.quantity }.toSet())
        assertEquals(1, rainMatches.count { it.quantity == Quantity.AIR_TEMPERATURE })
        assertEquals(1, rainMatches.count { it.quantity == Quantity.PRECIPITATION_AMOUNT })
    }

    @Test
    fun twoReportsForTheSameForecastHourKeepTheNearestAndExplainTheOther() {
        val nearer = rain(issued + 5 * hour - 8 * minute, "01,0020,4,1")
        val further = rain(issued + 5 * hour - 25 * minute, "01,0021,4,1")

        val decision = ForecastObservationMatcher().match(snapshot(), station, listOf(further, nearer))
            .single { it.quantity == Quantity.PRECIPITATION_AMOUNT && it.status == MatchStatus.MATCHED }

        assertEquals(nearer, decision.observation)
        assertEquals(CandidateOutcome.REJECTED_NOT_NEAREST, decision.candidates.single { it.observation == further }.outcome)
    }

    @Test
    fun everyForecastValueIsAccountedForAndTheResultDoesNotDependOnInputOrder() {
        val observations = listOf(
            tmp(issued + 1 * hour - 12 * minute, "+0161,1"),
            tmp(issued + 3 * hour + 40 * minute, "+0190,1"),
            rain(issued + 4 * hour - 9 * minute, "01,0010,3,1"),
            rain(issued + 9 * hour - 15 * minute, "06,0030,4,1"),
        )
        val matcher = ForecastObservationMatcher()

        val forward = matcher.match(snapshot(), station, observations)
        val backward = matcher.match(snapshot(), station, observations.reversed())

        assertEquals(forward, backward)
        assertEquals(12, forward.count { it.quantity == Quantity.AIR_TEMPERATURE })
        // One decision per forecast hour for precipitation, plus one for the observed 6 hour window.
        assertEquals(12 + 1, forward.count { it.quantity == Quantity.PRECIPITATION_AMOUNT })
        assertTrue(forward.all { (it.status == MatchStatus.MATCHED) == (it.unmatchedReason == null) })
        assertNotNull(forward.firstOrNull { it.status == MatchStatus.MATCHED })
    }
}
