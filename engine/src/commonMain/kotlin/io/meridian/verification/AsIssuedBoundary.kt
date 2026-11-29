@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.ValueObject

/*
 * M0.3 as-issued boundary (docs/design/M0_3_SPLITS_AND_LEAKAGE.md section 1).
 * All times are UTC epoch milliseconds. A forecast issued at T may only use inputs whose information
 * time is strictly before T and whose role is allowed. Scoring observations never go through this
 * boundary as inputs: callers keep them in a separate list.
 */

internal enum class InformationKind { ISSUED_FORECAST, FORECAST_REVISION, OBSERVATION, RETROSPECTIVE }

internal enum class LeakReason { AFTER_ISSUE_TIME, AT_ISSUE_TIME, REVISION_NOT_AS_ISSUED, RETROSPECTIVE_PRODUCT, UNKNOWN_INFORMATION_TIME }

/** One candidate input. The information time is when the fact became true, never when it was retrieved. */
internal class InformationItem(
    val id: String,
    val kind: InformationKind,
    val informationTimeEpochMillis: Long?,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(id, kind, informationTimeEpochMillis)

    companion object {
        /** Snapshot v1 is as issued at its issue time; v2 and later are revisions and never inputs. */
        fun of(snapshot: IssuedForecastSnapshot): InformationItem {
            val key = snapshot.key
            return InformationItem(
                "forecast:${key.providerId}/${key.productId}/${key.issuedAtEpochMillis}/${key.pointId}/v${snapshot.version}",
                if (snapshot.version == 1) InformationKind.ISSUED_FORECAST else InformationKind.FORECAST_REVISION,
                key.issuedAtEpochMillis,
            )
        }

        /** An observation is known at its instant; an accumulation is known at the end of its window. */
        fun of(observation: ObservationRecord): InformationItem {
            val time = observation.validTime
            val known = if (time is ValidTime.Interval) time.endEpochMillis else time.startEpochMillis
            return InformationItem(
                "observation:${observation.stationId}/${observation.quantity.id}/${time.startEpochMillis}/$known",
                InformationKind.OBSERVATION,
                known,
            )
        }
    }
}

internal class RejectedItem(val item: InformationItem, val reason: LeakReason) : ValueObject() {
    override val parts: List<Any?> get() = listOf(item, reason)
}

/** The result of filtering candidates. Both lists are sorted by id, so the order of the input never matters. */
internal class InputSet(val accepted: List<InformationItem>, val rejected: List<RejectedItem>) : ValueObject() {
    override val parts: List<Any?> get() = listOf(accepted, rejected)
}

internal class LeakageDetected(val violations: List<RejectedItem>) : IllegalStateException(
    "Leakage: " + violations.joinToString { "${it.item.id} (${it.reason})" },
)

internal object AsOfBoundary {
    /** The reason an item cannot be an input for a forecast issued at [issuedAtEpochMillis], or null if it can. */
    fun violation(issuedAtEpochMillis: Long, item: InformationItem): LeakReason? {
        if (item.kind == InformationKind.RETROSPECTIVE) return LeakReason.RETROSPECTIVE_PRODUCT
        if (item.kind == InformationKind.FORECAST_REVISION) return LeakReason.REVISION_NOT_AS_ISSUED
        val time = item.informationTimeEpochMillis ?: return LeakReason.UNKNOWN_INFORMATION_TIME
        return when {
            time > issuedAtEpochMillis -> LeakReason.AFTER_ISSUE_TIME
            time == issuedAtEpochMillis -> LeakReason.AT_ISSUE_TIME
            else -> null
        }
    }

    fun inputsFor(issuedAtEpochMillis: Long, items: List<InformationItem>): InputSet {
        val accepted = mutableListOf<InformationItem>()
        val rejected = mutableListOf<RejectedItem>()
        for (item in items) {
            val reason = violation(issuedAtEpochMillis, item)
            if (reason == null) accepted += item else rejected += RejectedItem(item, reason)
        }
        return InputSet(accepted.sortedBy { it.id }, rejected.sortedBy { it.item.id })
    }

    /** Throws [LeakageDetected] naming every used item that breaks the boundary. */
    fun check(issuedAtEpochMillis: Long, usedItems: List<InformationItem>) {
        val bad = inputsFor(issuedAtEpochMillis, usedItems).rejected
        if (bad.isNotEmpty()) throw LeakageDetected(bad)
    }
}
