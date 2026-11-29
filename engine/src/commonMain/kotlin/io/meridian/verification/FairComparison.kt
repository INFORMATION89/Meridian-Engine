@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.ValueObject

/*
 * M0.3 fair comparison (docs/design/M0_3_SPLITS_AND_LEAKAGE.md section 3).
 * Methods are compared only on the cases every applicable method matched, and the removals are
 * reported per method. The temperature reference is diurnal persistence built through the as-issued
 * boundary. Precipitation has no reference in M0.3.
 */

internal const val PERSISTENCE_RULE_VERSION = "diurnal-persistence-v1"

/** One method's matched cases. [appliesTo] null means every quantity; otherwise the method is judged only on those. */
internal class MethodCases(
    val methodId: String,
    val cases: List<VerificationCase>,
    val appliesTo: Set<Quantity>? = null,
) {
    internal fun applies(quantity: Quantity): Boolean = appliesTo == null || quantity in appliesTo
}

internal class RemovalRow(val methodId: String, val matched: Int, val kept: Int, val removed: Int) : ValueObject() {
    override val parts: List<Any?> get() = listOf(methodId, matched, kept, removed)
}

internal class CommonCases(
    val keys: List<CaseKey>,
    val perMethod: Map<String, List<VerificationCase>>,
    val removals: List<RemovalRow>,
    val ruleVersions: Map<String, List<String>>,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(keys, perMethod, removals, ruleVersions)
}

internal object FairComparison {
    /** Keeps a case only if every method that applies to its quantity matched it. Output is sorted and deterministic. */
    fun intersect(methods: List<MethodCases>): CommonCases {
        require(methods.map { it.methodId }.toSet().size == methods.size) { "Method ids must be unique." }
        val matched = methods.associate { method ->
            method.methodId to method.cases.filter { it.decision.status == MatchStatus.MATCHED }.associateBy { it.caseKey }
        }
        val all = matched.values.flatMap { it.keys }.toSet()
        val common = all.filter { key ->
            methods.filter { it.applies(key.quantity) }.all { key in matched.getValue(it.methodId) }
        }.sortedWith(CASE_KEY_ORDER)
        val kept = common.toSet()
        val perMethod = methods.associate { method ->
            method.methodId to common.filter { it in matched.getValue(method.methodId) }.map { matched.getValue(method.methodId).getValue(it) }
        }
        val removals = methods.map { method ->
            val own = matched.getValue(method.methodId)
            val keptCount = own.keys.count { it in kept }
            RemovalRow(method.methodId, own.size, keptCount, own.size - keptCount)
        }
        val versions = methods.associate { method ->
            method.methodId to method.cases.map { it.decision.ruleVersion }.distinct().sorted()
        }
        return CommonCases(common, perMethod, removals, versions)
    }
}

internal class PersistenceReference(val daysBack: Int, val observation: ObservationRecord) : ValueObject() {
    override val parts: List<Any?> get() = listOf(daysBack, observation)
}

/** Diurnal persistence: the same time of day on an earlier day, from observations known strictly before the issue time. */
internal class DiurnalPersistence(private val toleranceMillis: Long = 30 * 60_000L) {
    fun reference(
        issuedAtEpochMillis: Long,
        validEpochMillis: Long,
        stationId: String,
        observations: List<ObservationRecord>,
    ): PersistenceReference? {
        val pool = observations.filter {
            it.stationId == stationId && it.quantity == Quantity.AIR_TEMPERATURE && it.validTime is ValidTime.At &&
                (it.state == ObservationState.VALID || it.state == ObservationState.FLAGGED)
        }
        val earliest = pool.minOfOrNull { it.validTime.startEpochMillis } ?: return null
        var days = 1
        while (validEpochMillis - days * DAY_MILLIS + toleranceMillis >= earliest) {
            val target = validEpochMillis - days * DAY_MILLIS
            val near = pool.filter { kotlin.math.abs(it.validTime.startEpochMillis - target) <= toleranceMillis }
            val items = near.associateBy { InformationItem.of(it) }
            val allowed = AsOfBoundary.inputsFor(issuedAtEpochMillis, items.keys.toList())
            AsOfBoundary.check(issuedAtEpochMillis, allowed.accepted)
            val best = allowed.accepted.map { items.getValue(it) }
                .maxWithOrNull(compareBy<ObservationRecord>({ it.validTime.startEpochMillis }, { it.rawValue }))
            if (best != null) return PersistenceReference(days, best)
            days++
        }
        return null
    }

    /**
     * The persistence method for the matched temperature cases of a forecast method: same case keys, the
     * reference value as the forecast value. A case with no reference is simply absent, so it leaves the
     * intersection for every method.
     */
    fun methodFor(forecastCases: List<VerificationCase>, observations: List<ObservationRecord>): MethodCases {
        val cases = forecastCases.mapNotNull { case ->
            val decision = case.decision
            if (decision.quantity != Quantity.AIR_TEMPERATURE || decision.status != MatchStatus.MATCHED) return@mapNotNull null
            val reference = reference(case.issuedAtEpochMillis, decision.forecastWindowStartEpochMillis, case.stationId, observations)
                ?: return@mapNotNull null
            val value = (reference.observation.value as SampleValue.Present).value
            VerificationCase(
                case.snapshotKey, case.stationId,
                MatchDecision(
                    decision.quantity, decision.forecastWindowStartEpochMillis, decision.forecastWindowEndEpochMillis, decision.leadMillis,
                    MatchStatus.MATCHED, value, decision.observation, decision.timeDifferenceMillis, null,
                    decision.candidates, decision.aggregatedForecastHours, PERSISTENCE_RULE_VERSION,
                ),
            )
        }
        return MethodCases("diurnal_persistence", cases, setOf(Quantity.AIR_TEMPERATURE))
    }

    private companion object {
        const val DAY_MILLIS = 86_400_000L
    }
}
