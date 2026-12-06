package io.meridian.cli

import io.meridian.contractspike.AlertCoverage
import io.meridian.contractspike.AlertResult
import java.time.Instant

/** Text output for `meridian alerts`. Alert wording is the source's; Meridian adds no advice. */
internal object AlertsRenderer {
    fun render(result: AlertResult, summary: Boolean): String = buildString {
        val coverage = result.coverage.name.lowercase()
        if (summary) {
            val codes = result.problems.map { it.code.name }
            append("coverage=").append(coverage).append(" alerts=").append(result.alerts.size)
            append(" problems=").append(if (codes.isEmpty()) "none" else codes.joinToString(",")).append('\n')
            return@buildString
        }
        append("Coverage: ").append(coverage).append(" (").append(describe(result.coverage)).append(")\n")
        append("Data: ").append(result.freshness.name.lowercase()).append('\n')
        if (result.coverage == AlertCoverage.COVERED) append("Alerts: ").append(result.alerts.size).append('\n')
        for ((n, a) in result.alerts.withIndex()) {
            append('\n').append(n + 1).append(". ").append(a.event).append('\n')
            append("   Severity: ").append(a.severity.name.lowercase()).append('\n')
            append("   Urgency: ").append(a.urgency.name.lowercase()).append('\n')
            append("   Area: ").append(a.areaDescription).append('\n')
            append("   Effective: ").append(Instant.ofEpochMilli(a.effectiveAtEpochMillis)).append('\n')
            append("   Expires: ").append(Instant.ofEpochMilli(a.expiresAtEpochMillis)).append('\n')
            a.headline?.let { append("   Headline: ").append(it).append('\n') }
        }
        for (p in result.problems) append("Problem: ").append(p.code.name).append('\n')
        append('\n')
        for (credit in result.attributions) append(credit.weatherText()).append('\n')
    }

    private fun describe(c: AlertCoverage) = when (c) {
        AlertCoverage.COVERED -> "inside Mexico, alerts are current"
        AlertCoverage.NOT_COVERED -> "outside Mexico, no alert source"
        AlertCoverage.UNKNOWN -> "inside Mexico, the feed could not be read"
    }
}
