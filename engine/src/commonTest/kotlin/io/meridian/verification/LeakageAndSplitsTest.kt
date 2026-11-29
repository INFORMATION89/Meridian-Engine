@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.DataNature
import io.meridian.contractspike.Derivation
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.NativeResolution
import io.meridian.contractspike.GeoCoordinates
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
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Deterministic, offline tests for the as-issued boundary, chronological splits and fair comparison (design M0_3_SPLITS_AND_LEAKAGE section 4). */
class LeakageAndSplitsTest {
    private val hour = 3_600_000L
    private val minute = 60_000L
    private val day = 24 * hour
    private val t0 = 1_752_451_200_000L // 2025-07-14T00:00:00Z
    private val stationId = "766793-99999"
    private val qc = IsdObservationQc("test-dataset-1")

    private fun item(time: Long?, kind: InformationKind = InformationKind.OBSERVATION, id: String = "item-$time") =
        InformationItem(id, kind, time)

    private fun tmp(at: Long, raw: String, id: String = stationId) =
        qc.process(listOf(IsdReport(id, at, "FM-15", raw, null))).single()

    private fun rain(at: Long, raw: String) = qc.process(listOf(IsdReport(stationId, at, "FM-15", null, raw))).single()

    private fun snapshot(issuedAt: Long, retrievedAt: Long, version: Int): IssuedForecastSnapshot {
        val provenance = Provenance(
            DataNature.FORECAST, SourceIdentity("open-meteo", "ecmwf_ifs", null, null), issuedAt,
            Retrieval(retrievedAt, Long.MAX_VALUE, DataFreshness.FRESH), NativeResolution(hour, 9_000.0), Derivation.Native,
        )
        val samples = listOf(Sample(ValidTime.At(issuedAt), SampleValue.Present(15.0), QualityState.VALID, provenance))
        val data = FeatureData(
            WeatherFeature.HOURLY_FORECAST, null,
            listOf(Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, VerticalReference.ABOVE_GROUND_2M, null, samples)),
        )
        val point = ForecastPoint(stationId, GeoCoordinates(19.436, -99.072), GeoCoordinates(19.4376, -99.10715), 2223.0, 9_000.0)
        val candidate = ForecastSnapshotCandidate(SnapshotKey("open-meteo", "ecmwf_ifs", issuedAt, stationId), point, data, retrievedAt, "v1", null)
        return IssuedForecastSnapshot(candidate, version, retrievedAt + hour)
    }

    // 1-9: the as-issued boundary

    @Test
    fun anInputOneMillisecondBeforeTheIssueTimeIsAccepted() {
        val set = AsOfBoundary.inputsFor(t0, listOf(item(t0 - 1)))
        assertEquals(1, set.accepted.size)
        assertTrue(set.rejected.isEmpty())
    }

    @Test
    fun anInputAtTheIssueTimeIsRejectedAsAtIssueTime() {
        assertEquals(LeakReason.AT_ISSUE_TIME, AsOfBoundary.inputsFor(t0, listOf(item(t0))).rejected.single().reason)
    }

    @Test
    fun anInputAfterTheIssueTimeIsRejectedAsAfterIssueTime() {
        assertEquals(LeakReason.AFTER_ISSUE_TIME, AsOfBoundary.inputsFor(t0, listOf(item(t0 + 1))).rejected.single().reason)
    }

    @Test
    fun anAccumulationEndingExactlyAtTheIssueTimeIsRejectedAndOneEndingAnHourEarlierIsAccepted() {
        val observation = rain(t0 - 2 * hour, "01,0010,3,1")
        val window = observation.validTime as ValidTime.Interval
        val informationItem = InformationItem.of(observation)
        assertEquals(window.endEpochMillis, informationItem.informationTimeEpochMillis)
        assertEquals(LeakReason.AT_ISSUE_TIME, AsOfBoundary.inputsFor(window.endEpochMillis, listOf(informationItem)).rejected.single().reason)
        assertEquals(1, AsOfBoundary.inputsFor(window.endEpochMillis + hour, listOf(informationItem)).accepted.size)
    }

    @Test
    fun anIssuedSnapshotIsAcceptedAndItsRevisionIsRejected() {
        val v1 = InformationItem.of(snapshot(t0 - hour, t0 + hour, 1))
        val v2 = InformationItem.of(snapshot(t0 - hour, t0 + hour, 2))
        assertEquals(InformationKind.ISSUED_FORECAST, v1.kind)
        val set = AsOfBoundary.inputsFor(t0, listOf(v1, v2))
        assertEquals(listOf(v1), set.accepted)
        assertEquals(LeakReason.REVISION_NOT_AS_ISSUED, set.rejected.single().reason)
    }

    @Test
    fun aRetrospectiveProductIsRejectedWhateverItsTime() {
        val early = item(t0 - 10 * day, InformationKind.RETROSPECTIVE, "reanalysis-early")
        val untimed = item(null, InformationKind.RETROSPECTIVE, "reanalysis-untimed")
        val set = AsOfBoundary.inputsFor(t0, listOf(early, untimed))
        assertTrue(set.accepted.isEmpty())
        assertTrue(set.rejected.all { it.reason == LeakReason.RETROSPECTIVE_PRODUCT })
        assertEquals(2, set.rejected.size)
    }

    @Test
    fun aRetrievalTimeAfterTheIssueTimeDoesNotRejectAnInputThatWasKnownBefore() {
        val snapshot = snapshot(t0 - day, t0 + hour, 1) // issued a day before T, fetched an hour after T
        assertEquals(1, AsOfBoundary.inputsFor(t0, listOf(InformationItem.of(snapshot))).accepted.size)
    }

    @Test
    fun aDeliberatelyLeakingMethodIsCaughtAndNamed() {
        val honest = item(t0 - hour, id = "obs-before")
        val leak = item(t0 + hour, id = "obs-after")
        val failure = assertFailsWith<LeakageDetected> { AsOfBoundary.check(t0, listOf(honest, leak)) }
        assertEquals(listOf("obs-after"), failure.violations.map { it.item.id })
        assertEquals(LeakReason.AFTER_ISSUE_TIME, failure.violations.single().reason)
        assertTrue(failure.message!!.contains("obs-after"))
        AsOfBoundary.check(t0, listOf(honest))
    }

    @Test
    fun shufflingTheCandidatesWithAFixedSeedGivesTheSameInputSet() {
        val items = (-5..5).map { item(t0 + it * hour, id = "i$it") } + item(t0 - 1, InformationKind.RETROSPECTIVE, "r")
        val expected = AsOfBoundary.inputsFor(t0, items)
        repeat(5) { round -> assertEquals(expected, AsOfBoundary.inputsFor(t0, items.shuffled(Random(42 + round)))) }
    }

    // 10-16: chronological splits

    private val basis = EmbargoBasis(72 * hour, 6 * hour, 30 * minute)
    private val stations = setOf(stationId, "766133-99999")

    private fun period(name: String, kind: PeriodKind, start: Long, end: Long, ids: Set<String> = stations) =
        SplitPeriod(name, kind, start, end, ids, setOf("ecmwf_ifs"))

    private val development = period("development", PeriodKind.DEVELOPMENT, t0, t0 + 7 * day)
    private val heldOut = period("held_out", PeriodKind.HELD_OUT, t0 + 13 * day, t0 + 20 * day)
    private val manifest = SplitManifest("0.1.0", SPLIT_RULE_VERSION, basis, listOf(heldOut, development))
    private val frozenHash = "frozen-hash"

    private fun matched(issuedAt: Long, h: Int, station: String = stationId, rule: String = "match-v1"): VerificationCase {
        val at = issuedAt + h * hour
        val observation = tmp(at, "+0182,1", station)
        val decision = MatchDecision(
            Quantity.AIR_TEMPERATURE, at, at, h * hour, MatchStatus.MATCHED, 15.0, observation, 0L, null,
            listOf(CandidateDecision(observation, CandidateOutcome.SELECTED)), 1, rule,
        )
        return VerificationCase(SnapshotKey("open-meteo", "ecmwf_ifs", issuedAt, station), station, decision)
    }

    @Test
    fun aCaseBelongsToThePeriodThatContainsItsIssueTime() {
        fun kind(issuedAt: Long) = (manifest.assign(issuedAt, stationId, "ecmwf_ifs") as SplitAssignment.Assigned).period.kind
        assertEquals(PeriodKind.DEVELOPMENT, kind(t0))
        assertEquals(PeriodKind.DEVELOPMENT, kind(t0 + 7 * day - 1))
        assertEquals(PeriodKind.HELD_OUT, kind(t0 + 13 * day))
        // A forecast issued in development whose valid time reaches into the embargo still belongs to development.
        val selector = SplitSelector(manifest, frozenHash)
        val late = matched(t0 + 7 * day - hour, 70)
        assertEquals(listOf(late), selector.select(PeriodKind.DEVELOPMENT, listOf(late)).cases)
    }

    @Test
    fun anEmbargoOfExactlyTheRequiredLengthIsAcceptedAndAShorterOneIsRejected() {
        assertEquals(78 * hour + 30 * minute, basis.requiredMillis)
        val first = period("a", PeriodKind.DEVELOPMENT, t0, t0 + day)
        SplitManifest("0.1.0", SPLIT_RULE_VERSION, basis, listOf(first, period("b", PeriodKind.HELD_OUT, t0 + day + basis.requiredMillis, t0 + 10 * day)))
        assertFailsWith<IllegalArgumentException> {
            SplitManifest("0.1.0", SPLIT_RULE_VERSION, basis, listOf(first, period("b", PeriodKind.HELD_OUT, t0 + day + basis.requiredMillis - 1, t0 + 10 * day)))
        }
    }

    @Test
    fun overlappingPeriodsAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            SplitManifest("0.1.0", SPLIT_RULE_VERSION, basis, listOf(development, period("x", PeriodKind.HELD_OUT, t0 + 6 * day, t0 + 20 * day)))
        }
    }

    @Test
    fun anIssueTimeInsideTheEmbargoIsExcludedWithAReason() {
        val inEmbargo = matched(t0 + 8 * day, 1)
        val before = matched(t0 - hour, 1)
        val selection = SplitSelector(manifest, frozenHash).select(PeriodKind.DEVELOPMENT, listOf(inEmbargo, before))
        assertTrue(selection.cases.isEmpty())
        assertEquals(
            mapOf(inEmbargo to ExclusionReason.IN_EMBARGO, before to ExclusionReason.OUTSIDE_ALL_PERIODS),
            selection.excluded.associate { it.case to it.reason },
        )
    }

    @Test
    fun theHeldOutPeriodIsRefusedOutsideFinalEvaluationMode() {
        val selector = SplitSelector(manifest, frozenHash)
        val heldCase = matched(t0 + 13 * day, 1)
        val refused = assertFailsWith<SplitAccessRefused> { selector.select(PeriodKind.HELD_OUT, listOf(heldCase)) }
        assertEquals(HELD_OUT_SEALED, refused.code)
        assertFailsWith<SplitAccessRefused> {
            selector.select(PeriodKind.HELD_OUT, listOf(heldCase), EvaluationMode.DEVELOPMENT, frozenHash, "m1")
        }
        // Development selection never returns a held-out case.
        assertTrue(selector.select(PeriodKind.DEVELOPMENT, listOf(heldCase)).cases.isEmpty())
        assertTrue(selector.finalEvaluations.isEmpty())
    }

    @Test
    fun aWrongManifestHashIsRefusedAndTheRightOneOpensAndIsLogged() {
        val selector = SplitSelector(manifest, frozenHash)
        val heldCase = matched(t0 + 13 * day, 1)
        assertEquals(
            HELD_OUT_SEALED,
            assertFailsWith<SplitAccessRefused> {
                selector.select(PeriodKind.HELD_OUT, listOf(heldCase), EvaluationMode.FINAL_EVALUATION, "other-hash", "m1")
            }.code,
        )
        assertTrue(selector.finalEvaluations.isEmpty())
        val opened = selector.select(PeriodKind.HELD_OUT, listOf(heldCase), EvaluationMode.FINAL_EVALUATION, frozenHash, "m1", 123L)
        assertEquals(listOf(heldCase), opened.cases)
        assertEquals(listOf(FinalEvaluationRecord(123L, "m1", frozenHash)), selector.finalEvaluations)
    }

    @Test
    fun aStationThatThePeriodDoesNotListIsExcludedWithAReason() {
        val stranger = matched(t0, 1, station = "999999-99999")
        val selection = SplitSelector(manifest, frozenHash).select(PeriodKind.DEVELOPMENT, listOf(stranger))
        assertTrue(selection.cases.isEmpty())
        assertEquals(ExclusionReason.STATION_NOT_LISTED, selection.excluded.single().reason)
    }

    // 18-21: fair comparison (17 is the desktop test that reads the committed splits.json)

    @Test
    fun theIntersectionDropsACaseOnlyOneMethodMatchedAndTheRemovalTableCountsIt() {
        val shared = matched(t0, 1)
        val onlyA = matched(t0, 2)
        val result = FairComparison.intersect(
            listOf(MethodCases("a", listOf(shared, onlyA)), MethodCases("b", listOf(shared))),
        )
        assertEquals(listOf(shared.caseKey), result.keys)
        assertEquals(listOf(RemovalRow("a", 2, 1, 1), RemovalRow("b", 1, 1, 0)), result.removals)
        assertEquals(listOf(shared), result.perMethod.getValue("a"))
    }

    @Test
    fun aThirtyHourLeadUsesTheObservationFortyEightHoursBackWhenTwentyFourHoursBackIsAfterTheIssueTime() {
        val valid = t0 + 30 * hour
        val afterIssue = tmp(valid - 24 * hour, "+0300,1") // t0 + 6 h: not known at t0
        val usable = tmp(valid - 48 * hour, "+0100,1") // t0 - 18 h
        val reference = DiurnalPersistence().reference(t0, valid, stationId, listOf(afterIssue, usable))
        assertNotNull(reference)
        assertEquals(2, reference.daysBack)
        assertEquals(usable, reference.observation)
    }

    @Test
    fun persistenceNeverAcceptsAnObservationAtOrAfterTheIssueTime() {
        val valid = t0 + 24 * hour
        val atIssue = tmp(t0, "+0300,1") // exactly V - 24 h, known only at T
        val nearlyAtIssue = tmp(t0 + 10 * minute, "+0310,1") // inside the tolerance, after T
        val before = tmp(t0 - 24 * hour, "+0100,1")
        val reference = DiurnalPersistence().reference(t0, valid, stationId, listOf(atIssue, nearlyAtIssue, before))
        assertNotNull(reference)
        assertEquals(before, reference.observation)
        assertNull(DiurnalPersistence().reference(t0, valid, stationId, listOf(atIssue, nearlyAtIssue)))
    }

    @Test
    fun aRerunGivesIdenticalOutputIncludingRuleVersions() {
        val forecastCases = listOf(matched(t0, 1), matched(t0, 2), matched(t0, 3))
        val observations = listOf(tmp(t0 - 23 * hour, "+0100,1"), tmp(t0 - 22 * hour, "+0110,1")) // none for lead 3
        fun run(): CommonCases {
            val persistence = DiurnalPersistence().methodFor(forecastCases, observations)
            return FairComparison.intersect(listOf(MethodCases("forecast", forecastCases), persistence))
        }
        val first = run()
        assertEquals(first, run())
        assertEquals(2, first.keys.size) // lead 3 has no reference, so it leaves the intersection for every method
        assertEquals(listOf("match-v1"), first.ruleVersions.getValue("forecast"))
        assertEquals(listOf(PERSISTENCE_RULE_VERSION), first.ruleVersions.getValue("diurnal_persistence"))
        assertEquals(RemovalRow("forecast", 3, 2, 1), first.removals.first())
    }
}
