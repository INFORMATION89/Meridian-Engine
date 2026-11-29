@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.ValueObject

/*
 * M0.3 chronological splits (docs/design/M0_3_SPLITS_AND_LEAKAGE.md section 2).
 * A case belongs to the period that contains its forecast's ISSUE time. Periods are half-open
 * [start, end), never overlap, and are separated by an embargo no shorter than the forecast can
 * reach forward. The HELD_OUT period is sealed: it opens only in FINAL_EVALUATION mode with the
 * frozen manifest hash, and every opening is logged.
 */

internal const val SPLIT_RULE_VERSION = "split-v1"

internal enum class PeriodKind { DEVELOPMENT, HELD_OUT }

/** What the embargo must cover: the longest lead, the longest accumulation window and the largest matching tolerance. */
internal class EmbargoBasis(
    val maxLeadMillis: Long,
    val longestAccumulationMillis: Long,
    val matchingToleranceMillis: Long,
) : ValueObject() {
    init {
        require(maxLeadMillis >= 0 && longestAccumulationMillis >= 0 && matchingToleranceMillis >= 0) { "Embargo parts cannot be negative." }
    }

    val requiredMillis: Long get() = maxLeadMillis + longestAccumulationMillis + matchingToleranceMillis

    override val parts: List<Any?> get() = listOf(maxLeadMillis, longestAccumulationMillis, matchingToleranceMillis)
}

internal class SplitPeriod(
    val name: String,
    val kind: PeriodKind,
    val startEpochMillis: Long,
    val endEpochMillis: Long,
    val stationIds: Set<String>,
    val productIds: Set<String>,
) : ValueObject() {
    init {
        require(endEpochMillis > startEpochMillis) { "A period must end after it starts." }
    }

    fun contains(issuedAtEpochMillis: Long): Boolean = issuedAtEpochMillis >= startEpochMillis && issuedAtEpochMillis < endEpochMillis

    override val parts: List<Any?> get() = listOf(name, kind, startEpochMillis, endEpochMillis, stationIds.sorted(), productIds.sorted())
}

internal enum class ExclusionReason { IN_EMBARGO, OUTSIDE_ALL_PERIODS, STATION_NOT_LISTED, PRODUCT_NOT_LISTED }

internal sealed interface SplitAssignment {
    class Assigned(val period: SplitPeriod) : SplitAssignment
    class Excluded(val reason: ExclusionReason) : SplitAssignment
}

/** Periods in time order. Construction fails on overlap or on a gap shorter than the embargo. */
internal class SplitManifest(
    val datasetVersion: String,
    val ruleVersion: String,
    val embargo: EmbargoBasis,
    periods: List<SplitPeriod>,
) : ValueObject() {
    val periods: List<SplitPeriod> = periods.sortedBy { it.startEpochMillis }

    init {
        require(this.periods.isNotEmpty()) { "A split manifest needs at least one period." }
        this.periods.zipWithNext().forEach { (before, after) ->
            require(after.startEpochMillis >= before.endEpochMillis) { "Periods ${before.name} and ${after.name} overlap." }
            require(after.startEpochMillis - before.endEpochMillis >= embargo.requiredMillis) {
                "The embargo between ${before.name} and ${after.name} is shorter than the required ${embargo.requiredMillis} ms."
            }
        }
    }

    override val parts: List<Any?> get() = listOf(datasetVersion, ruleVersion, embargo, this.periods)

    fun assign(issuedAtEpochMillis: Long, stationId: String, productId: String): SplitAssignment {
        val period = periods.firstOrNull { it.contains(issuedAtEpochMillis) } ?: return SplitAssignment.Excluded(
            if (periods.first().startEpochMillis <= issuedAtEpochMillis && issuedAtEpochMillis < periods.last().endEpochMillis) {
                ExclusionReason.IN_EMBARGO
            } else {
                ExclusionReason.OUTSIDE_ALL_PERIODS
            },
        )
        return when {
            stationId !in period.stationIds -> SplitAssignment.Excluded(ExclusionReason.STATION_NOT_LISTED)
            productId !in period.productIds -> SplitAssignment.Excluded(ExclusionReason.PRODUCT_NOT_LISTED)
            else -> SplitAssignment.Assigned(period)
        }
    }
}

/** One forecast-observation decision with the identity of the forecast it came from. */
internal class VerificationCase(
    val snapshotKey: SnapshotKey,
    val stationId: String,
    val decision: MatchDecision,
) : ValueObject() {
    val issuedAtEpochMillis: Long get() = snapshotKey.issuedAtEpochMillis

    val caseKey: CaseKey
        get() = CaseKey(stationId, decision.quantity, issuedAtEpochMillis, decision.forecastWindowStartEpochMillis, decision.forecastWindowEndEpochMillis)

    override val parts: List<Any?> get() = listOf(snapshotKey, stationId, decision)
}

internal class ExcludedCase(val case: VerificationCase, val reason: ExclusionReason) : ValueObject() {
    override val parts: List<Any?> get() = listOf(case, reason)
}

internal class SplitSelection(val kind: PeriodKind, val cases: List<VerificationCase>, val excluded: List<ExcludedCase>) : ValueObject() {
    override val parts: List<Any?> get() = listOf(kind, cases, excluded)
}

internal enum class EvaluationMode { DEVELOPMENT, FINAL_EVALUATION }

/** The record kept for every opening of the sealed period. */
internal class FinalEvaluationRecord(
    val evaluatedAtEpochMillis: Long,
    val methodVersion: String,
    val manifestHash: String,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(evaluatedAtEpochMillis, methodVersion, manifestHash)
}

internal class SplitAccessRefused(val code: String, detail: String) : IllegalStateException("$code: $detail")

internal const val HELD_OUT_SEALED = "HELD_OUT_SEALED"

internal class SplitSelector(private val manifest: SplitManifest, private val frozenManifestHash: String) {
    private val log = mutableListOf<FinalEvaluationRecord>()

    /** Every opening of the sealed period so far, oldest first. */
    val finalEvaluations: List<FinalEvaluationRecord> get() = log.toList()

    /**
     * The cases of one period kind, sorted by case key, plus the cases that fit no period with the reason.
     * Cases that belong to the other kind are neither returned nor counted as excluded.
     */
    fun select(
        kind: PeriodKind,
        cases: List<VerificationCase>,
        mode: EvaluationMode = EvaluationMode.DEVELOPMENT,
        presentedManifestHash: String? = null,
        methodVersion: String? = null,
        evaluatedAtEpochMillis: Long = 0L,
    ): SplitSelection {
        if (kind == PeriodKind.HELD_OUT) {
            if (mode != EvaluationMode.FINAL_EVALUATION) throw SplitAccessRefused(HELD_OUT_SEALED, "The held-out period opens only in FINAL_EVALUATION mode.")
            if (presentedManifestHash != frozenManifestHash) throw SplitAccessRefused(HELD_OUT_SEALED, "The presented manifest hash is not the frozen one.")
            if (methodVersion.isNullOrBlank()) throw SplitAccessRefused(HELD_OUT_SEALED, "A final evaluation names its method version.")
            log += FinalEvaluationRecord(evaluatedAtEpochMillis, methodVersion, frozenManifestHash)
        }
        val chosen = mutableListOf<VerificationCase>()
        val excluded = mutableListOf<ExcludedCase>()
        for (case in cases) {
            when (val assignment = manifest.assign(case.issuedAtEpochMillis, case.stationId, case.snapshotKey.productId)) {
                is SplitAssignment.Assigned -> if (assignment.period.kind == kind) chosen += case
                is SplitAssignment.Excluded -> excluded += ExcludedCase(case, assignment.reason)
            }
        }
        return SplitSelection(kind, chosen.sortedWith(CASE_ORDER), excluded.sortedWith(compareBy<ExcludedCase, VerificationCase>(CASE_ORDER) { it.case }))
    }
}

internal class CaseKey(
    val stationId: String,
    val quantity: Quantity,
    val issuedAtEpochMillis: Long,
    val windowStartEpochMillis: Long,
    val windowEndEpochMillis: Long,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(stationId, quantity, issuedAtEpochMillis, windowStartEpochMillis, windowEndEpochMillis)
}

internal val CASE_KEY_ORDER: Comparator<CaseKey> = compareBy<CaseKey>(
    { it.stationId }, { it.quantity.id }, { it.issuedAtEpochMillis }, { it.windowStartEpochMillis }, { it.windowEndEpochMillis },
)

internal val CASE_ORDER: Comparator<VerificationCase> = compareBy<VerificationCase, CaseKey>(CASE_KEY_ORDER) { it.caseKey }
