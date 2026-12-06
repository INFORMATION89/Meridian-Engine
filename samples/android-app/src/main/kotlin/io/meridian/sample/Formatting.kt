package io.meridian.sample

import io.meridian.contractspike.AlertCoverage
import io.meridian.contractspike.AlertResult
import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.Place
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblem
import io.meridian.contractspike.WeatherResult

/** Plain-text renderings of Meridian results. No weather logic lives here, only display. */
object Formatting {
    fun problems(problems: List<WeatherProblem>): String =
        if (problems.isEmpty()) "none" else problems.joinToString(",") { it.code.name }

    fun place(place: Place): String =
        listOfNotNull(place.name, place.admin1, place.countryCode).joinToString(", ")

    fun forecast(result: WeatherResult): String {
        val lines = WeatherFeature.entries.map { feature ->
            when (val outcome = result.outcomes[feature]) {
                is FeatureOutcome.Available -> "${label(feature)}: ${summary(outcome.data)}"
                is FeatureOutcome.Partial ->
                    "${label(feature)}: ${summary(outcome.data)} (problems: ${problems(outcome.problems)})"
                is FeatureOutcome.Unavailable ->
                    "${label(feature)}: unavailable (problems: ${problems(outcome.problems)})"
                else -> "${label(feature)}: not requested"
            }
        }
        val saved = result.outcomes.values.any { freshness(it) == DataFreshness.STALE }
        val header = if (saved) "Saved forecast (offline)" else "Forecast (live)"
        val credits = result.attributions.joinToString("; ") { "${it.text} (${it.licence})" }
        return (listOf(header) + lines + "Credit: $credits").joinToString("\n")
    }

    fun alerts(result: AlertResult): String {
        val head = when (result.coverage) {
            AlertCoverage.COVERED -> "Alerts: ${result.alerts.size} active (SMN)"
            AlertCoverage.NOT_COVERED -> "Alerts: this place is outside the covered region"
            AlertCoverage.UNKNOWN -> "Alerts: could not be checked (problems: ${problems(result.problems)})"
        }
        val body = result.alerts.map { "- ${it.event} [${it.severity}] ${it.headline ?: ""}".trimEnd() }
        val credits = result.attributions.joinToString("; ") { it.text }
        return (listOf(head) + body + "Credit: $credits").joinToString("\n")
    }

    private fun label(feature: WeatherFeature) = when (feature) {
        WeatherFeature.CURRENT_CONDITIONS -> "Now"
        WeatherFeature.HOURLY_FORECAST -> "Hourly"
        WeatherFeature.DAILY_FORECAST -> "10-day"
    }

    private fun freshness(outcome: FeatureOutcome): DataFreshness? = when (outcome) {
        is FeatureOutcome.Available -> outcome.data.freshness
        is FeatureOutcome.Partial -> outcome.data.freshness
        else -> null
    }

    private fun summary(data: FeatureData): String {
        val first = data.series.first()
        val value = (first.samples.firstOrNull()?.value as? SampleValue.Present)?.value
        val count = first.samples.size
        return "$count values, first ${first.quantity.id} ${value ?: "missing"} ${first.unit.name.lowercase()}"
    }
}
