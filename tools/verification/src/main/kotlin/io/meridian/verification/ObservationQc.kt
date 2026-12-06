@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MissingReason
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.ValueObject
import io.meridian.contractspike.WeatherUnit

/*
 * M0.3 observation records and quality control (spec sections 3.2 and 4.1).
 *
 * Every decision is recorded, never silently dropped: a record keeps its raw source text, the
 * source's own quality code, a state, and machine-readable reasons. The rules are deterministic and
 * versioned. They follow the NOAA NCEI ISD format document (isd-format-document.pdf, read
 * 2026-11-29): TMP is tenths of a degree Celsius with a quality code, +9999 is missing; AA1 is
 * liquid precipitation as period (hours), depth (tenths of a millimetre), condition code and
 * quality code, with 9999 missing.
 */

internal const val QC_RULE_VERSION = "isd-qc-v2"

internal enum class ObservationState {
    /** Passed the source's own checks and Meridian's checks. */
    VALID,

    /** Usable, but the source flagged or modified it, or its meaning is not fully settled. */
    FLAGGED,

    /** The source marked it suspect. Not used for verification by default. */
    SUSPECT,

    /** A trace amount of precipitation: something fell, but no number is known. Never zero. */
    TRACE,

    /** No value. Never converted to zero. */
    MISSING,

    /** Not usable: erroneous, malformed, outside physical limits, or an unresolved duplicate. */
    REJECTED,
}

internal enum class QcReason {
    PASSED_SOURCE_QC,
    SOURCE_QC_SUSPECT,
    SOURCE_QC_ERRONEOUS,
    SOURCE_VALUE_FLAGGED_ACCEPTED,
    SOURCE_VALUE_MODIFIED,
    VALUE_MISSING_CODE,
    OUT_OF_PHYSICAL_RANGE,
    MALFORMED_FIELD,
    PERIOD_MISSING,
    PRECIPITATION_TRACE,
    PRECIPITATION_BEGIN_ACCUMULATION,
    PRECIPITATION_AMOUNT_MISSING,
    PRECIPITATION_ESTIMATED,
    PRECIPITATION_CONDITION_UNREPORTED,
    PRECIPITATION_INCOMPLETE,
    MEASUREMENT_IMPOSSIBLE,
    DUPLICATE_IDENTICAL,
    CONFLICTING_DUPLICATE,
}

/** The station facts matching needs, and no more (spec section 3.2). */
internal class StationReference(
    val stationId: String,
    val location: GeoCoordinates,
    val elevationMeters: Double,
) : ValueObject() {
    init {
        require(stationId.isNotBlank()) { "A station needs an id." }
        require(elevationMeters.isFinite()) { "Elevation must be finite." }
    }

    override val parts: List<Any?> get() = listOf(stationId, location, elevationMeters)
}

/** One raw ISD report: the time, the station and the unparsed TMP and AA1 text (null when absent). */
internal class IsdReport(
    val stationId: String,
    val epochMillis: Long,
    val reportType: String,
    val tmp: String?,
    val aa1: String?,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(stationId, epochMillis, reportType, tmp, aa1)
}

/** A normalized observation with its QC decision. */
internal class ObservationRecord(
    val stationId: String,
    val quantity: Quantity,
    val unit: WeatherUnit,
    /** An instant for temperature; the accumulation window [end - period, end) for precipitation. */
    val validTime: ValidTime,
    val value: SampleValue,
    val rawValue: String,
    val sourceQualityCode: String?,
    val reportType: String,
    val state: ObservationState,
    val reasons: List<QcReason>,
    val qcRuleVersion: String,
    val datasetVersion: String,
) : ValueObject() {
    init {
        require(reasons.isNotEmpty()) { "Every observation decision needs a reason." }
        require((state != ObservationState.MISSING && state != ObservationState.TRACE) || value is SampleValue.Missing) {
            "A missing or trace observation carries no number."
        }
        require(!(state == ObservationState.VALID || state == ObservationState.FLAGGED) || value is SampleValue.Present) {
            "A usable observation carries a number."
        }
    }

    internal fun rejected(extra: QcReason): ObservationRecord = ObservationRecord(
        stationId, quantity, unit, validTime, value, rawValue, sourceQualityCode, reportType,
        ObservationState.REJECTED, reasons + extra, qcRuleVersion, datasetVersion,
    )

    override val parts: List<Any?> get() = listOf(
        stationId, quantity, unit, validTime, value, rawValue, sourceQualityCode, reportType,
        state, reasons, qcRuleVersion, datasetVersion,
    )
}

/** Normalizes and quality-controls ISD reports. Deterministic: the same reports give the same records. */
internal class IsdObservationQc(private val datasetVersion: String) {
    fun process(reports: List<IsdReport>): List<ObservationRecord> {
        val records = reports.flatMap { report ->
            listOfNotNull(report.tmp?.let { temperature(report, it) }, report.aa1?.let { precipitation(report, it) })
        }
        return resolveDuplicates(records).sortedWith(
            compareBy<ObservationRecord>(
                { it.stationId },
                { it.quantity.id },
                { it.validTime.startEpochMillis },
                { it.rawValue },
                { it.state.name },
            ),
        )
    }

    private fun temperature(report: IsdReport, raw: String): ObservationRecord {
        val match = Regex("([+-])([0-9]{4}),([0-9A-Za-z])").matchEntire(raw.trim())
            ?: return record(report, Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, ValidTime.At(report.epochMillis), raw,
                null, null, ObservationState.REJECTED, listOf(QcReason.MALFORMED_FIELD))
        val sign = if (match.groupValues[1] == "-") -1 else 1
        val digits = match.groupValues[2]
        val quality = match.groupValues[3]
        val time = ValidTime.At(report.epochMillis)
        if (sign == 1 && digits == "9999") {
            return record(report, Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, time, raw, quality, null,
                ObservationState.MISSING, listOf(QcReason.VALUE_MISSING_CODE))
        }
        val tenths = sign * digits.toInt()
        val (qualityState, qualityReason) = sourceQuality(quality)
        // The physical limits come from the ISD format document, not from climatology, so rare extremes stay.
        val inRange = tenths in MIN_TEMPERATURE_TENTHS..MAX_TEMPERATURE_TENTHS
        val states = mutableListOf(qualityState)
        val reasons = mutableListOf(qualityReason)
        if (!inRange) {
            states += ObservationState.REJECTED
            reasons += QcReason.OUT_OF_PHYSICAL_RANGE
        }
        return record(report, Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, time, raw, quality,
            SampleValue.Present(tenths / 10.0), worst(states), reasons)
    }

    private fun precipitation(report: IsdReport, raw: String): ObservationRecord {
        val quantity = Quantity.PRECIPITATION_AMOUNT
        val match = Regex("([0-9]{2}),([0-9]{4}),([0-9A-Za-z]),([0-9A-Za-z])").matchEntire(raw.trim())
        val instant = ValidTime.At(report.epochMillis)
        if (match == null) {
            return record(report, quantity, WeatherUnit.MILLIMETRES, instant, raw, null, null,
                ObservationState.REJECTED, listOf(QcReason.MALFORMED_FIELD))
        }
        val period = match.groupValues[1].toInt()
        val depth = match.groupValues[2]
        val condition = match.groupValues[3]
        val quality = match.groupValues[4]
        if (period == 99) {
            return record(report, quantity, WeatherUnit.MILLIMETRES, instant, raw, quality, null,
                ObservationState.MISSING, listOf(QcReason.PERIOD_MISSING))
        }
        if (period == 0) {
            return record(report, quantity, WeatherUnit.MILLIMETRES, instant, raw, quality, null,
                ObservationState.REJECTED, listOf(QcReason.MALFORMED_FIELD))
        }
        val window = ValidTime.Interval(report.epochMillis - period * HOUR_MILLIS, report.epochMillis)
        // Condition codes that mean "no usable amount": the depth text (often 0000) is not a zero.
        val noAmount = when (condition) {
            "5", "6", "7", "8" -> QcReason.PRECIPITATION_AMOUNT_MISSING
            "1" -> QcReason.MEASUREMENT_IMPOSSIBLE
            else -> null
        }
        if (noAmount != null || depth == "9999") {
            return record(report, quantity, WeatherUnit.MILLIMETRES, window, raw, quality, null,
                ObservationState.MISSING, listOf(noAmount ?: QcReason.PRECIPITATION_AMOUNT_MISSING))
        }
        if (condition == "2") {
            return record(report, quantity, WeatherUnit.MILLIMETRES, window, raw, quality, null,
                ObservationState.TRACE, listOf(QcReason.PRECIPITATION_TRACE))
        }
        val (qualityState, qualityReason) = sourceQuality(quality)
        val states = mutableListOf(qualityState)
        val reasons = mutableListOf(qualityReason)
        when (condition) {
            "9" -> {
                // The condition field itself was not reported; the amount and its quality code were.
                // Dropping these would keep only wet hours, so the amount is kept but flagged.
                states += ObservationState.FLAGGED
                reasons += QcReason.PRECIPITATION_CONDITION_UNREPORTED
            }
            "4" -> Unit // end of an accumulated period: the amount is the accumulated depth
            "3" -> {
                // The ISD document defines 3 as "begin accumulated period (amount missing until the end)",
                // yet the Mexican METAR reports in the sample carry amounts with code 3 and quality 1.
                // The amount is kept but flagged; an evaluation may include or exclude flagged records.
                states += ObservationState.FLAGGED
                reasons += QcReason.PRECIPITATION_BEGIN_ACCUMULATION
            }
            "E" -> { states += ObservationState.FLAGGED; reasons += QcReason.PRECIPITATION_ESTIMATED }
            "I", "J" -> { states += ObservationState.FLAGGED; reasons += QcReason.PRECIPITATION_INCOMPLETE }
            else -> { states += ObservationState.REJECTED; reasons += QcReason.MALFORMED_FIELD }
        }
        return record(report, quantity, WeatherUnit.MILLIMETRES, window, raw, quality,
            SampleValue.Present(depth.toInt() / 10.0), worst(states), reasons)
    }

    private fun record(
        report: IsdReport,
        quantity: Quantity,
        unit: WeatherUnit,
        validTime: ValidTime,
        raw: String,
        quality: String?,
        value: SampleValue?,
        state: ObservationState,
        reasons: List<QcReason>,
    ) = ObservationRecord(
        report.stationId, quantity, unit, validTime,
        value ?: SampleValue.Missing(MissingReason.NOT_PROVIDED),
        raw, quality, report.reportType, state, reasons, QC_RULE_VERSION, datasetVersion,
    )

    /** The ISD quality codes (format document, quality code domains). */
    private fun sourceQuality(code: String): Pair<ObservationState, QcReason> = when (code) {
        "0", "1", "4", "5", "9" -> ObservationState.VALID to QcReason.PASSED_SOURCE_QC
        "2", "6" -> ObservationState.SUSPECT to QcReason.SOURCE_QC_SUSPECT
        "3", "7" -> ObservationState.REJECTED to QcReason.SOURCE_QC_ERRONEOUS
        "A", "C" -> ObservationState.FLAGGED to QcReason.SOURCE_VALUE_FLAGGED_ACCEPTED
        "I", "M", "P", "R", "U" -> ObservationState.FLAGGED to QcReason.SOURCE_VALUE_MODIFIED
        else -> ObservationState.REJECTED to QcReason.MALFORMED_FIELD
    }

    private fun worst(states: List<ObservationState>): ObservationState = states.maxByOrNull { rank(it) }!!

    private fun rank(state: ObservationState): Int = when (state) {
        ObservationState.VALID -> 0
        ObservationState.FLAGGED -> 1
        ObservationState.SUSPECT -> 2
        ObservationState.TRACE -> 3
        ObservationState.MISSING -> 4
        ObservationState.REJECTED -> 5
    }

    /** Identical duplicates keep one copy; conflicting duplicates are all rejected. Nothing is dropped silently. */
    private fun resolveDuplicates(records: List<ObservationRecord>): List<ObservationRecord> {
        val groups = records.groupBy { Triple(it.stationId, it.quantity, it.validTime) }
        return groups.values.flatMap { group ->
            if (group.size == 1) {
                group
            } else {
                val ordered = group.sortedWith(compareBy<ObservationRecord>({ it.rawValue }, { it.sourceQualityCode ?: "" }))
                val identical = ordered.map { it.value to it.state }.distinct().size == 1
                if (identical) {
                    listOf(ordered.first()) + ordered.drop(1).map { it.rejected(QcReason.DUPLICATE_IDENTICAL) }
                } else {
                    ordered.map { it.rejected(QcReason.CONFLICTING_DUPLICATE) }
                }
            }
        }
    }

    private companion object {
        const val HOUR_MILLIS = 3_600_000L

        // ISD AIR-TEMPERATURE-OBSERVATION limits, in tenths of a degree Celsius: MIN -0932, MAX +0618.
        const val MIN_TEMPERATURE_TENTHS = -932
        const val MAX_TEMPERATURE_TENTHS = 618
    }
}
