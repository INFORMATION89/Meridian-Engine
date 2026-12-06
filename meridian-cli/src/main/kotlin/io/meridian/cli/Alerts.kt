package io.meridian.cli

import io.meridian.AlertCoverage
import io.meridian.Alerts
import io.meridian.Outcome
import java.time.Instant

private const val CHANGES = "Alerts are filtered to the place and ordered; their text is not altered."

/** Text output for `meridian alerts`. Alert wording is the source's; Meridian adds no advice. */
internal object AlertsRenderer {
    fun render(outcome: Outcome<Alerts>, summary: Boolean): String = buildString {
        val coverage = if (outcome is Outcome.Ok) outcome.value.coverage.name.lowercase() else "unknown"
        val alerts = (outcome as? Outcome.Ok)?.value?.alerts.orEmpty()
        val problem = (outcome as? Outcome.Failed)?.problem?.name
        if (summary) {
            append("coverage=").append(coverage).append(" alerts=").append(alerts.size)
            append(" problems=").append(problem ?: "none").append('\n')
            return@buildString
        }
        append("Coverage: ").append(coverage).append(" (").append(describe(outcome)).append(")\n")
        if (outcome is Outcome.Ok) append("Data: ").append(if (outcome.stale) "stale" else "fresh").append('\n')
        if (outcome is Outcome.Ok && outcome.value.coverage == AlertCoverage.COVERED) append("Alerts: ").append(alerts.size).append('\n')
        for ((n, a) in alerts.withIndex()) {
            append('\n').append(n + 1).append(". ").append(a.event).append('\n')
            append("   Severity: ").append(a.severity.name.lowercase()).append('\n')
            append("   Urgency: ").append(a.urgency.name.lowercase()).append('\n')
            append("   Area: ").append(a.areaDescription).append('\n')
            append("   Effective: ").append(Instant.ofEpochMilli(a.effectiveAtEpochMillis)).append('\n')
            append("   Expires: ").append(Instant.ofEpochMilli(a.expiresAtEpochMillis)).append('\n')
            a.headline?.let { append("   Headline: ").append(it).append('\n') }
        }
        problem?.let { append("Problem: ").append(it).append('\n') }
        append('\n')
        val credits = when (outcome) {
            is Outcome.Ok -> outcome.attributions
            is Outcome.Failed -> outcome.attributions
        }
        for (credit in credits) append(credit.creditLine(CHANGES)).append('\n')
    }

    private fun describe(outcome: Outcome<Alerts>) = when {
        outcome is Outcome.Failed -> "inside Mexico, the feed could not be read"
        (outcome as Outcome.Ok).value.coverage == AlertCoverage.COVERED -> "inside Mexico, alerts are current"
        else -> "outside Mexico, no alert source"
    }
}
