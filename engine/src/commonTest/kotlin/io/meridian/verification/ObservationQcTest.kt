@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValidTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** Deterministic, offline tests for ISD observation normalization and quality control (spec section 4.1). */
class ObservationQcTest {
    private val hour = 3_600_000L
    private val reportTime = 1_752_451_200_000L + 11 * hour + 51 * 60_000L // 2025-07-14T11:51:00Z
    private val qc = IsdObservationQc("test-dataset-1")

    private fun one(tmp: String? = null, aa1: String? = null): ObservationRecord =
        qc.process(listOf(IsdReport("766793-99999", reportTime, "FM-15", tmp, aa1))).single()

    private fun number(record: ObservationRecord) = (record.value as SampleValue.Present).value

    @Test
    fun aTemperatureIsScaledFromTenthsAndKeepsItsRawTextCodeAndVersions() {
        val record = one(tmp = "+0220,1")

        assertEquals(22.0, number(record))
        assertEquals(ObservationState.VALID, record.state)
        assertEquals(listOf(QcReason.PASSED_SOURCE_QC), record.reasons)
        assertEquals("+0220,1", record.rawValue)
        assertEquals("1", record.sourceQualityCode)
        assertEquals(ValidTime.At(reportTime), record.validTime)
        assertEquals("isd-qc-v2", record.qcRuleVersion)
        assertEquals("test-dataset-1", record.datasetVersion)
        assertEquals(-5.7, number(one(tmp = "-0057,1")))
    }

    @Test
    fun aMissingTemperatureIsMissingNeverZero() {
        val record = one(tmp = "+9999,9")

        assertEquals(ObservationState.MISSING, record.state)
        assertIs<SampleValue.Missing>(record.value)
        assertEquals(listOf(QcReason.VALUE_MISSING_CODE), record.reasons)
    }

    @Test
    fun physicalLimitsComeFromTheFormatDocumentAndRareExtremesStay() {
        // ISD limits are -93.2 and +61.8 degrees Celsius, inclusive.
        assertEquals(ObservationState.VALID, one(tmp = "-0932,1").state)
        assertEquals(ObservationState.VALID, one(tmp = "+0618,1").state)
        assertEquals(ObservationState.VALID, one(tmp = "+0580,1").state) // 58 degrees: extreme but valid
        val tooCold = one(tmp = "-0933,1")
        val tooHot = one(tmp = "+0619,1")
        assertEquals(ObservationState.REJECTED, tooCold.state)
        assertEquals(ObservationState.REJECTED, tooHot.state)
        assertEquals(QcReason.OUT_OF_PHYSICAL_RANGE, tooHot.reasons.last())
        // The raw value is preserved, not discarded.
        assertEquals(61.9, number(tooHot))
        assertEquals("+0619,1", tooHot.rawValue)
    }

    @Test
    fun sourceQualityCodesMapToStates() {
        fun state(code: String) = one(tmp = "+0200,$code").state
        for (code in listOf("0", "1", "4", "5", "9")) assertEquals(ObservationState.VALID, state(code), code)
        for (code in listOf("2", "6")) assertEquals(ObservationState.SUSPECT, state(code), code)
        for (code in listOf("3", "7")) assertEquals(ObservationState.REJECTED, state(code), code)
        for (code in listOf("A", "C", "I", "M", "P", "R", "U")) assertEquals(ObservationState.FLAGGED, state(code), code)
        assertEquals(QcReason.SOURCE_VALUE_MODIFIED, one(tmp = "+0200,M").reasons.single())
        assertEquals(QcReason.SOURCE_VALUE_FLAGGED_ACCEPTED, one(tmp = "+0200,A").reasons.single())
        val unknown = one(tmp = "+0200,Z")
        assertEquals(ObservationState.REJECTED, unknown.state)
        assertEquals(QcReason.MALFORMED_FIELD, unknown.reasons.single())
    }

    @Test
    fun malformedFieldsAreRejectedWithTheRawTextKept() {
        for (raw in listOf("garbage", "+02200,1", "0220,1", "+0220", "")) {
            val record = one(tmp = raw)
            assertEquals(ObservationState.REJECTED, record.state, raw)
            assertEquals(QcReason.MALFORMED_FIELD, record.reasons.single(), raw)
            assertEquals(raw, record.rawValue)
        }
        assertEquals(ObservationState.REJECTED, one(aa1 = "1,0018,4,1").state)
    }

    @Test
    fun precipitationBecomesADatedAccumulationWindowInMillimetres() {
        val oneHour = one(aa1 = "01,0018,4,1")
        val sixHours = one(aa1 = "06,0054,4,1")

        assertEquals(1.8, number(oneHour))
        assertEquals(ObservationState.VALID, oneHour.state)
        assertEquals(ValidTime.Interval(reportTime - hour, reportTime), oneHour.validTime)
        assertEquals(5.4, number(sixHours))
        assertEquals(ValidTime.Interval(reportTime - 6 * hour, reportTime), sixHours.validTime)
        assertEquals(Quantity.PRECIPITATION_AMOUNT, oneHour.quantity)
    }

    @Test
    fun unreportedConditionKeepsAValidAmountAsFlaggedAndNeverAsMissing() {
        val zero = one(aa1 = "01,0000,9,1")
        val wet = one(aa1 = "01,0034,9,1")
        val badQuality = one(aa1 = "01,0000,9,3")

        for (r in listOf(zero, wet)) {
            assertEquals(ObservationState.FLAGGED, r.state)
            assertEquals(listOf(QcReason.PASSED_SOURCE_QC, QcReason.PRECIPITATION_CONDITION_UNREPORTED), r.reasons)
        }
        assertEquals(0.0, (zero.value as SampleValue.Present).value)
        assertEquals(3.4, (wet.value as SampleValue.Present).value)
        assertEquals(ObservationState.REJECTED, badQuality.state)
    }

    @Test
    fun missingTraceAndZeroPrecipitationAreThreeDifferentThings() {
        val missing = one(aa1 = "01,9999,9,1")
        val trace = one(aa1 = "01,0000,2,1")
        val zero = one(aa1 = "01,0000,4,1")

        assertEquals(ObservationState.MISSING, missing.state)
        assertIs<SampleValue.Missing>(missing.value)
        assertEquals(ObservationState.TRACE, trace.state)
        assertIs<SampleValue.Missing>(trace.value)
        assertEquals(QcReason.PRECIPITATION_TRACE, trace.reasons.single())
        assertEquals(ObservationState.VALID, zero.state)
        assertEquals(0.0, number(zero)) // only a reported 0.0 mm is a zero
        assertEquals(ObservationState.MISSING, one(aa1 = "01,9999,4,1").state)
        assertEquals(QcReason.PERIOD_MISSING, one(aa1 = "99,0010,4,1").reasons.single())
        assertEquals(QcReason.MEASUREMENT_IMPOSSIBLE, one(aa1 = "01,0010,1,1").reasons.single())
        assertEquals(ObservationState.MISSING, one(aa1 = "01,0010,5,1").state)
        assertEquals(ObservationState.REJECTED, one(aa1 = "00,0010,4,1").state)
    }

    @Test
    fun precipitationConditionAndQualityCodesAreRecordedNotHidden() {
        val begin = one(aa1 = "01,0018,3,1")
        // The format document says code 3 means the amount is missing until the period ends, yet the
        // sample carries amounts with it. The amount is kept and flagged for the evaluation to decide.
        assertEquals(ObservationState.FLAGGED, begin.state)
        assertEquals(1.8, number(begin))
        assertEquals(listOf(QcReason.PASSED_SOURCE_QC, QcReason.PRECIPITATION_BEGIN_ACCUMULATION), begin.reasons)
        assertEquals(QcReason.PRECIPITATION_ESTIMATED, one(aa1 = "01,0100,E,1").reasons.last())
        assertEquals(QcReason.PRECIPITATION_INCOMPLETE, one(aa1 = "01,0100,J,1").reasons.last())
        assertEquals(ObservationState.SUSPECT, one(aa1 = "01,0100,4,2").state)
        assertEquals(ObservationState.REJECTED, one(aa1 = "01,0100,4,3").state)
        assertEquals(ObservationState.REJECTED, one(aa1 = "01,0100,X,1").state)
        // A very large amount is rare, not invalid.
        assertEquals(ObservationState.VALID, one(aa1 = "01,9998,4,1").state)
        assertEquals(999.8, number(one(aa1 = "01,9998,4,1")))
    }

    @Test
    fun oneReportWithBothFieldsGivesTwoRecords() {
        val records = qc.process(listOf(IsdReport("s", reportTime, "FM-15", "+0200,1", "01,0010,4,1")))

        assertEquals(setOf(Quantity.AIR_TEMPERATURE, Quantity.PRECIPITATION_AMOUNT), records.map { it.quantity }.toSet())
    }

    @Test
    fun duplicatesAreResolvedWithoutDroppingAnything() {
        val a = IsdReport("s", reportTime, "FM-15", "+0200,1", null)
        val sameValue = IsdReport("s", reportTime, "FM-16", "+0200,1", null)
        val other = IsdReport("s", reportTime, "FM-16", "+0210,1", null)

        val identical = qc.process(listOf(a, sameValue))
        assertEquals(2, identical.size)
        assertEquals(1, identical.count { it.state == ObservationState.VALID })
        assertEquals(listOf(QcReason.PASSED_SOURCE_QC, QcReason.DUPLICATE_IDENTICAL), identical.single { it.state == ObservationState.REJECTED }.reasons)

        val conflicting = qc.process(listOf(a, other))
        assertEquals(2, conflicting.size)
        assertEquals(listOf(ObservationState.REJECTED, ObservationState.REJECTED), conflicting.map { it.state })
        assertEquals(QcReason.CONFLICTING_DUPLICATE, conflicting.first().reasons.last())
    }

    @Test
    fun theSameReportsGiveTheSameRecordsInAnyOrder() {
        val reports = (0 until 12).map { i ->
            IsdReport("s", reportTime + i * hour, "FM-15", if (i % 5 == 0) "+9999,9" else "+0${180 + i},1", if (i % 3 == 0) "01,00${10 + i},3,1" else null)
        }

        assertEquals(qc.process(reports), qc.process(reports.reversed()))
        assertEquals(qc.process(reports), qc.process(reports))
    }
}
