package io.meridian.cli

import io.meridian.AlertCoverage
import io.meridian.Alerts
import io.meridian.OfficialAlert
import io.meridian.Outcome
import java.time.Instant

private const val CHANGES = "Alerts are filtered to the place and ordered; their text is not altered."

/** Text output for `meridian alerts`. Alert wording is the source's; Meridian adds no advice. */
internal object AlertsRenderer {
    fun render(outcome: Outcome<Alerts>, summary: Boolean): String = when (outcome) {
        is Outcome.Failed -> if (summary) line("unknown", 0, outcome.problem.name) else failed(outcome)
        is Outcome.Ok ->
            if (summary) line(outcome.value.coverage.name.lowercase(), outcome.value.alerts.size, "none") else full(outcome)
    }

    private fun line(coverage: String, count: Int, problems: String) = "coverage=$coverage alerts=$count problems=$problems\n"

    private fun failed(outcome: Outcome.Failed) = buildString {
        append("Coverage: unknown (the alert sources could not be read)\n")
        append("Problem: ").append(outcome.problem.name).append("\n\n")
        credits(outcome.attributions)
    }

    private fun full(outcome: Outcome.Ok<Alerts>) = buildString {
        val alerts = outcome.value.alerts
        val coverage = outcome.value.coverage
        append("Coverage: ").append(coverage.name.lowercase())
        append(
            when (coverage) {
                AlertCoverage.COVERED -> " (all sources for this place answered)\n"
                AlertCoverage.PARTIAL -> " (one source answered, additional alerts may exist)\n"
                AlertCoverage.NOT_COVERED -> " (no alert source for this place)\n"
            },
        )
        append("Data: ").append(if (outcome.stale) "stale" else "fresh").append('\n')
        if (coverage != AlertCoverage.NOT_COVERED) append("Alerts: ").append(alerts.size).append('\n')
        for ((n, alert) in alerts.withIndex()) append(alert(n + 1, alert))
        append('\n')
        credits(outcome.attributions)
    }

    private fun StringBuilder.credits(attributions: List<io.meridian.Attribution>) {
        for (credit in attributions) append(credit.creditLine(CHANGES)).append('\n')
    }

    private fun alert(number: Int, a: OfficialAlert) = buildString {
        append('\n').append(number).append(". ").append(a.event).append('\n')
        append("   Severity: ").append(a.severity.name.lowercase()).append('\n')
        append("   Urgency: ").append(a.urgency.name.lowercase()).append('\n')
        append("   Area: ").append(a.areaDescription).append('\n')
        append("   Effective: ").append(Instant.ofEpochMilli(a.effectiveAtEpochMillis)).append('\n')
        append("   Expires: ").append(Instant.ofEpochMilli(a.expiresAtEpochMillis)).append('\n')
        a.endsAtEpochMillis?.let { append("   Ends: ").append(Instant.ofEpochMilli(it)).append('\n') }
        a.headline?.let { append("   Headline: ").append(it).append('\n') }
    }
}
