package io.meridian.sample

import io.meridian.AirQuality
import io.meridian.AlertCoverage
import io.meridian.Alerts
import io.meridian.Attribution
import io.meridian.Forecast
import io.meridian.Outcome
import io.meridian.Place

/** Plain-text renderings of Meridian results. No weather logic lives here, only display. */
object Formatting {
    fun place(place: Place): String = listOfNotNull(place.name, place.admin1, place.countryCode).joinToString(", ")

    fun credit(attributions: List<Attribution>, withLicence: Boolean = false): String =
        "Credit: " + attributions.joinToString("; ") { if (withLicence) "${it.text} (${it.licence})" else it.text }

    fun forecast(outcome: Outcome<Forecast>): String = when (outcome) {
        is Outcome.Ok -> {
            val forecast = outcome.value
            listOf(
                if (outcome.stale) "Saved forecast (offline)" else "Forecast (live)",
                "Now: ${forecast.current?.temperatureC?.let { "$it °C" } ?: "unavailable"}",
                "Feels like: ${forecast.current?.apparentTemperatureC?.let { "$it °C" } ?: "unavailable"}",
                "Fetched: ${outcome.fetchedAt}",
                "Hourly: ${forecast.hourly.size} hours, first ${forecast.hourly.firstOrNull()?.temperatureC ?: "missing"} °C",
                "10-day: ${forecast.daily.size} days, first high ${forecast.daily.firstOrNull()?.maxTemperatureC ?: "missing"} °C",
                credit(outcome.attributions, withLicence = true),
            ).joinToString("\n")
        }
        is Outcome.Failed -> "Forecast unavailable (problem: ${outcome.problem})\n" + credit(outcome.attributions, withLicence = true)
    }

    fun airQuality(outcome: Outcome<AirQuality>): String = when (outcome) {
        is Outcome.Ok -> {
            val now = outcome.value.current
            listOf(
                if (outcome.stale) "Saved air quality (offline)" else "Air quality (modelled)",
                "US AQI: ${now?.usAqi ?: "unavailable"}",
                "European AQI: ${now?.europeanAqi ?: "unavailable"}",
                "PM2.5: ${now?.pm25?.let { "$it µg/m³" } ?: "unavailable"}",
                credit(outcome.attributions, withLicence = true),
            ).joinToString("\n")
        }
        is Outcome.Failed -> "Air quality unavailable (problem: ${outcome.problem})\n" + credit(outcome.attributions, withLicence = true)
    }

    fun alerts(outcome: Outcome<Alerts>): String = when (outcome) {
        is Outcome.Ok -> {
            val head = when (outcome.value.coverage) {
                AlertCoverage.COVERED -> "Alerts: ${outcome.value.alerts.size} active"
                AlertCoverage.PARTIAL -> "Alerts: ${outcome.value.alerts.size} active (some sources unavailable)"
                AlertCoverage.NOT_COVERED -> "Alerts: this place is outside the covered region"
            }
            val body = outcome.value.alerts.map { "- ${it.event} [${it.severity}] ${it.headline ?: ""}".trimEnd() }
            (listOf(head) + body + credit(outcome.attributions)).joinToString("\n")
        }
        is Outcome.Failed -> "Alerts: could not be checked (problem: ${outcome.problem})\n" + credit(outcome.attributions)
    }
}
