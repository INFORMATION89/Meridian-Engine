package io.meridian.cli

import io.meridian.contractspike.Attribution as SourceAttribution
import io.meridian.contractspike.Place as SearchPlace
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Everything one run shows. Built by [Cli], printed by [TextRenderer] or [JsonRenderer]. */
internal class Report(
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val country: String?,
    val admin: String?,
    val weatherAttribution: SourceAttribution,
    val locationCredit: String?,
    val fixtures: Boolean,
    val units: Units,
    val fetchedAtMillis: Long,
    /** Requested views in display order; null data = could not be shown. */
    val views: Map<View, ViewData?>,
    /** (view, engine problem code) pairs. */
    val problems: List<Pair<View, String>>,
) {
    val zone: ZoneId = views.values.firstNotNullOfOrNull { it?.zoneId }
        ?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
}

internal object Fmt {
    fun two(v: Double): String = Conversions.format(v, 2)

    fun time(millis: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).format(Instant.ofEpochMilli(millis).atZone(zone))

    fun dateTime(millis: Long, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).format(Instant.ofEpochMilli(millis).atZone(zone))

    fun iso(millis: Long, zone: ZoneId): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(millis).atZone(zone).toOffsetDateTime().withNano(0))

    fun value(fieldKey: String, kind: Kind, v: Double?, units: Units, withUnit: Boolean): String {
        if (v == null) return "–"
        val text = Conversions.format(v, Conversions.decimals(kind, units))
        return if (withUnit) "$text ${Conversions.unitName(kind, units)}" else text
    }
}

internal object TextRenderer {
    private fun kindOf(view: View, key: String): Kind = Fields.of(view).first { it.key == key }.kind

    private fun v(view: View, row: Row, key: String, units: Units, unit: Boolean = true): String =
        Fmt.value(key, kindOf(view, key), row.values[key], units, unit)

    private fun condition(row: Row): String = ConditionText.of(Rows.conditionOf(row.weatherCode))

    private fun table(header: List<String>, rows: List<List<String>>): List<String> {
        val widths = header.indices.map { c -> (rows.map { it[c] } + header[c]).maxOf { it.length } }
        fun line(cells: List<String>) = "  " + cells.indices.joinToString("  ") { cells[it].padEnd(widths[it]) }.trimEnd()
        return listOf(line(header)) + rows.map { line(it) }
    }

    fun render(r: Report): String {
        val lines = mutableListOf<String>()
        lines += "${r.label} (${Fmt.two(r.latitude)}, ${Fmt.two(r.longitude)})"
        lines += "Time zone ${r.zone.id}, fetched ${Fmt.dateTime(r.fetchedAtMillis, r.zone)}"
        if (r.fixtures) lines += "Note: built-in sample data, not a real forecast."
        val u = r.units
        for ((view, data) in r.views) {
            lines += ""
            when (view) {
                View.CURRENT -> {
                    val row = data?.rows?.firstOrNull()
                    if (row == null) {
                        lines += "Now: not available"
                    } else {
                        lines += "Now (${Fmt.time(row.stamp ?: r.fetchedAtMillis, r.zone)})"
                        lines += "  ${condition(row)}, ${v(view, row, "temperature", u)}, feels like ${v(view, row, "apparentTemperature", u)}"
                        lines += "  Humidity ${v(view, row, "humidity", u)}, wind ${v(view, row, "windSpeed", u)} from ${v(view, row, "windDirection", u)}, gusts ${v(view, row, "windGusts", u)}"
                        lines += "  Precipitation ${v(view, row, "precipitation", u)}"
                    }
                }
                View.HOURLY -> {
                    val rows = data?.rows.orEmpty()
                    if (rows.isEmpty()) {
                        lines += "Hourly: not available"
                    } else {
                        lines += "Hourly"
                        val wind = Conversions.unitName(Kind.SPEED, u)
                        val temp = Conversions.unitName(Kind.TEMPERATURE, u)
                        val rain = Conversions.unitName(Kind.LENGTH, u)
                        lines += table(
                            listOf("Time", "Conditions", "Temp $temp", "Rain $rain", "Chance %", "Wind $wind"),
                            rows.map {
                                listOf(
                                    Fmt.time(it.stamp ?: 0L, r.zone), condition(it),
                                    v(view, it, "temperature", u, false), v(view, it, "precipitation", u, false),
                                    v(view, it, "precipitationProbability", u, false), v(view, it, "windSpeed", u, false),
                                )
                            },
                        )
                    }
                }
                View.DAILY -> {
                    val rows = data?.rows.orEmpty()
                    if (rows.isEmpty()) {
                        lines += "Daily: not available"
                    } else {
                        lines += "Daily"
                        val wind = Conversions.unitName(Kind.SPEED, u)
                        val temp = Conversions.unitName(Kind.TEMPERATURE, u)
                        val rain = Conversions.unitName(Kind.LENGTH, u)
                        lines += table(
                            listOf("Date", "Conditions", "High $temp", "Low $temp", "Rain $rain", "Chance %", "Wind $wind", "UV"),
                            rows.map {
                                listOf(
                                    it.date ?: "–", condition(it),
                                    v(view, it, "temperatureMax", u, false), v(view, it, "temperatureMin", u, false),
                                    v(view, it, "precipitationSum", u, false), v(view, it, "precipitationProbabilityMax", u, false),
                                    v(view, it, "windSpeedMax", u, false), v(view, it, "uvIndexMax", u, false),
                                )
                            },
                        )
                    }
                }
            }
        }
        if (r.problems.isNotEmpty()) {
            lines += ""
            for (code in r.problems.map { it.second }.distinct()) lines += "Note: ${ProblemText.of(code)}"
        }
        lines += ""
        // The weather credit is always the last line.
        r.locationCredit?.let { lines += it }
        lines += r.weatherAttribution.weatherText()
        return lines.joinToString("\n") + "\n"
    }
}

internal object JsonRenderer {
    private fun num(v: Double?, kind: Kind, units: Units): Any? =
        v?.let { Json.Raw(Conversions.format(it, Conversions.decimals(kind, units))) }

    private fun row(view: View, row: Row, r: Report): Map<String, Any?> {
        val m = linkedMapOf<String, Any?>()
        if (view == View.DAILY) m["date"] = row.date else m["time"] = row.stamp?.let { Fmt.iso(it, r.zone) }
        m["condition"] = Rows.conditionOf(row.weatherCode)?.name?.lowercase()
        m["weatherCode"] = row.weatherCode?.let { Json.Raw(it.toString()) }
        if (view != View.DAILY) m["isDay"] = row.isDay
        for (f in Fields.of(view)) m[f.key] = num(row.values[f.key], f.kind, r.units)
        return m
    }

    private fun unitsMap(u: Units): Map<String, Any?> = linkedMapOf(
        "system" to u.name.lowercase(),
        "temperature" to Conversions.unitName(Kind.TEMPERATURE, u),
        "speed" to Conversions.unitName(Kind.SPEED, u),
        "precipitation" to Conversions.unitName(Kind.LENGTH, u),
        "humidity" to "%",
        "probability" to "%",
        "cloudCover" to "%",
        "direction" to "°",
    )

    private fun attribution(credit: SourceAttribution? = null): Map<String, Any?> = linkedMapOf(
        "text" to (credit?.text ?: Attribution.WEATHER_TEXT),
        "url" to (credit?.url ?: Attribution.WEATHER_URL),
        "licence" to (credit?.licence ?: Attribution.LICENCE),
        "licenceUrl" to (credit?.licenceUrl ?: Attribution.LICENCE_URL),
        "changes" to (if (credit == null) Attribution.CHANGES else credit.changes),
    )

    fun render(r: Report): String {
        val root = linkedMapOf<String, Any?>()
        root["schema"] = SCHEMA
        if (r.fixtures) root["fixtures"] = true
        root["units"] = unitsMap(r.units)
        root["place"] = linkedMapOf(
            "name" to r.label,
            "latitude" to Json.Raw(Fmt.two(r.latitude)),
            "longitude" to Json.Raw(Fmt.two(r.longitude)),
            "timezone" to r.zone.id,
            "country" to r.country,
            "admin" to r.admin,
        )
        root["fetchedAt"] = Fmt.iso(r.fetchedAtMillis, r.zone)
        for ((view, data) in r.views) {
            val key = view.name.lowercase()
            root[key] = when {
                data == null || data.rows.isEmpty() -> null
                view == View.CURRENT -> row(view, data.rows.first(), r)
                else -> data.rows.map { row(view, it, r) }
            }
        }
        root["problems"] = r.problems.map { linkedMapOf("view" to it.first.name.lowercase(), "code" to it.second.lowercase()) }
        root["attribution"] = attribution(r.weatherAttribution)
        r.locationCredit?.let { root["locationAttribution"] = it }
        return Json.write(root) + "\n"
    }

    /** Output for a place that was not found or is ambiguous. */
    fun placeError(code: String, query: String, candidates: List<SearchPlace>, locationCredit: String): String {
        val root = linkedMapOf<String, Any?>()
        root["schema"] = SCHEMA
        root["error"] = linkedMapOf(
            "code" to code,
            "query" to query,
            "candidates" to candidates.map {
                linkedMapOf(
                    "name" to it.label(),
                    "latitude" to Json.Raw(Fmt.two(it.location.latitude)),
                    "longitude" to Json.Raw(Fmt.two(it.location.longitude)),
                )
            },
        )
        root["attribution"] = attribution()
        root["locationAttribution"] = locationCredit
        return Json.write(root) + "\n"
    }

    const val SCHEMA = "meridian-cli/1"
}
