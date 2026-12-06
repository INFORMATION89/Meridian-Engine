@file:OptIn(ExperimentalSerializationApi::class)

package io.meridian.cli

import io.meridian.Attribution as SourceAttribution
import io.meridian.Current
import io.meridian.Day
import io.meridian.Forecast
import io.meridian.Hour
import io.meridian.Place
import io.meridian.WeatherCondition
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val SECONDS_PER_HOUR = 3_600L

/** One shown number: the engine's value in display units, and what kind of number it is. */
internal class Cell(val value: Double?, val kind: Kind)

/** One shown value of a row: where it comes from in the engine's data and what kind of number it is. */
internal class Field<T>(val key: String, val kind: Kind, val get: (T) -> Double?) {
    fun cell(item: T, units: Units) = Cell(get(item)?.let { Conversions.convert(kind, it, units) }, kind)
}

internal object Fields {
    val current = listOf<Field<Current>>(
        Field("temperature", Kind.TEMPERATURE) { it.temperatureC },
        Field("apparentTemperature", Kind.TEMPERATURE) { it.apparentTemperatureC },
        Field("humidity", Kind.PERCENT) { it.humidityPercent },
        Field("windSpeed", Kind.SPEED) { it.windKmh },
        Field("windDirection", Kind.DEGREES) { it.windDirectionDegrees },
        Field("windGusts", Kind.SPEED) { it.gustKmh },
        Field("precipitation", Kind.LENGTH) { it.precipitationMm },
        Field("cloudCover", Kind.PERCENT) { it.cloudPercent },
    )
    val hourly = listOf<Field<Hour>>(
        Field("temperature", Kind.TEMPERATURE) { it.temperatureC },
        Field("apparentTemperature", Kind.TEMPERATURE) { it.apparentTemperatureC },
        Field("precipitation", Kind.LENGTH) { it.precipitationMm },
        Field("precipitationProbability", Kind.PERCENT) { it.precipitationProbabilityPercent },
        Field("windSpeed", Kind.SPEED) { it.windKmh },
        Field("windDirection", Kind.DEGREES) { it.windDirectionDegrees },
        Field("windGusts", Kind.SPEED) { it.gustKmh },
        Field("cloudCover", Kind.PERCENT) { it.cloudPercent },
        Field("uvIndex", Kind.UV) { it.uvIndex },
    )
    val daily = listOf<Field<Day>>(
        Field("temperatureMax", Kind.TEMPERATURE) { it.maxTemperatureC },
        Field("temperatureMin", Kind.TEMPERATURE) { it.minTemperatureC },
        Field("precipitationSum", Kind.LENGTH) { it.precipitationMm },
        Field("precipitationProbabilityMax", Kind.PERCENT) { it.precipitationProbabilityPercent },
        Field("windSpeedMax", Kind.SPEED) { it.maxWindKmh },
        Field("windGustsMax", Kind.SPEED) { it.maxGustKmh },
        Field("uvIndexMax", Kind.UV) { it.uvIndexMax },
    )
}

/** Everything one run shows. Built by [Cli], printed by [TextRenderer] or [JsonRenderer]. */
internal data class Report(
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val place: Place?,
    val weather: SourceAttribution,
    val locationCredit: String?,
    val fixtures: Boolean,
    val units: Units,
    val fetchedAt: Instant,
    val forecast: Forecast,
    val views: Set<View>,
    val hours: Int,
    val days: Int,
) {
    val zone: ZoneId = ZoneId.of(forecast.timeZone)

    /** The current view, then hours that have not ended and days that have not passed, limited to what was asked. */
    val current: Current? = forecast.current.takeIf { View.CURRENT in views }
    val hourly: List<Hour> = forecast.hourly
        .filter { Instant.ofEpochMilli(it.time.toEpochMilliseconds()) > fetchedAt.minusSeconds(SECONDS_PER_HOUR) }
        .take(hours)
    val daily: List<Day> = forecast.daily
        .filter { LocalDate.parse(it.date.toString()) >= fetchedAt.atZone(zone).toLocalDate() }
        .take(days)

    /** How many of the requested views have something to show. */
    fun shown(): Int = listOf(
        View.CURRENT in views && current != null,
        View.HOURLY in views && hourly.isNotEmpty(),
        View.DAILY in views && daily.isNotEmpty(),
    ).count { it }
}

internal object Fmt {
    fun two(v: Double): String = Conversions.format(v, 2)

    private fun at(time: kotlin.time.Instant, zone: ZoneId) =
        Instant.ofEpochMilli(time.toEpochMilliseconds()).atZone(zone)

    fun time(time: kotlin.time.Instant, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT).format(at(time, zone))

    fun dateTime(instant: Instant, zone: ZoneId): String =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT).format(instant.atZone(zone))

    fun iso(time: kotlin.time.Instant, zone: ZoneId): String =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(at(time, zone).toOffsetDateTime().withNano(0))

    fun cell(c: Cell, units: Units, withUnit: Boolean = true): String {
        val v = c.value ?: return "–"
        val text = Conversions.format(v, Conversions.decimals(c.kind, units))
        return if (withUnit) "$text ${Conversions.unitName(c.kind, units)}" else text
    }
}

internal object TextRenderer {
    private fun <T> row(fields: List<Field<T>>, item: T, units: Units) =
        fields.associate { it.key to it.cell(item, units) }

    private fun table(header: List<String>, rows: List<List<String>>): List<String> {
        val widths = header.indices.map { c -> (rows.map { it[c] } + header[c]).maxOf { it.length } }
        fun line(cells: List<String>) =
            "  " + cells.indices.joinToString("  ") { cells[it].padEnd(widths[it]) }.trimEnd()
        return listOf(line(header)) + rows.map { line(it) }
    }

    fun render(r: Report): String {
        val lines = mutableListOf(
            "${r.label} (${Fmt.two(r.latitude)}, ${Fmt.two(r.longitude)})",
            "Time zone ${r.zone.id}, fetched ${Fmt.dateTime(r.fetchedAt, r.zone)}",
        )
        if (r.fixtures) lines += "Note: built-in sample data, not a real forecast."
        for (view in View.entries.filter { it in r.views }) {
            lines += ""
            lines += section(r, view)
        }
        lines += ""
        // The weather credit is always the last line.
        r.locationCredit?.let { lines += it }
        lines += r.weather.creditLine(Attribution.CHANGES)
        return lines.joinToString("\n") + "\n"
    }

    private fun section(r: Report, view: View): List<String> = when (view) {
        View.CURRENT -> now(r)
        View.HOURLY -> hourly(r)
        View.DAILY -> daily(r)
    }

    private fun now(r: Report): List<String> {
        val current = r.current ?: return listOf("Now: not available")
        val c = row(Fields.current, current, r.units)
        fun shown(key: String) = Fmt.cell(c.getValue(key), r.units)
        return listOf(
            "Now (${Fmt.time(current.time, r.zone)})",
            "  ${ConditionText.of(current.condition)}, ${shown("temperature")}, " +
                "feels like ${shown("apparentTemperature")}",
            "  Humidity ${shown("humidity")}, wind ${shown("windSpeed")} from " +
                "${shown("windDirection")}, gusts ${shown("windGusts")}",
            "  Precipitation ${shown("precipitation")}",
        )
    }

    private fun hourly(r: Report): List<String> {
        if (r.hourly.isEmpty()) return listOf("Hourly: not available")
        val u = r.units
        val header = listOf(
            "Time", "Conditions", "Temp ${Conversions.unitName(Kind.TEMPERATURE, u)}",
            "Rain ${Conversions.unitName(Kind.LENGTH, u)}", "Chance %", "Wind ${Conversions.unitName(Kind.SPEED, u)}",
        )
        val rows = r.hourly.map { hour ->
            val c = row(Fields.hourly, hour, u)
            listOf(Fmt.time(hour.time, r.zone), ConditionText.of(hour.condition)) +
                listOf("temperature", "precipitation", "precipitationProbability", "windSpeed")
                    .map { Fmt.cell(c.getValue(it), u, false) }
        }
        return listOf("Hourly") + table(header, rows)
    }

    private fun daily(r: Report): List<String> {
        if (r.daily.isEmpty()) return listOf("Daily: not available")
        val u = r.units
        val header = listOf(
            "Date", "Conditions", "High ${Conversions.unitName(Kind.TEMPERATURE, u)}",
            "Low ${Conversions.unitName(Kind.TEMPERATURE, u)}", "Rain ${Conversions.unitName(Kind.LENGTH, u)}",
            "Chance %", "Wind ${Conversions.unitName(Kind.SPEED, u)}", "UV",
        )
        val rows = r.daily.map { day ->
            val c = row(Fields.daily, day, u)
            listOf(day.date.toString(), ConditionText.of(day.condition)) + listOf(
                "temperatureMax", "temperatureMin", "precipitationSum", "precipitationProbabilityMax",
                "windSpeedMax", "uvIndexMax",
            ).map { Fmt.cell(c.getValue(it), u, false) }
        }
        return listOf("Daily") + table(header, rows)
    }
}

internal object JsonRenderer {
    const val SCHEMA = "meridian-cli/2"

    private fun num(c: Cell, units: Units): JsonElement =
        c.value?.let { JsonUnquotedLiteral(Conversions.format(it, Conversions.decimals(c.kind, units))) } ?: JsonNull

    private fun condition(c: WeatherCondition?): JsonElement = c?.let { JsonPrimitive(it.name.lowercase()) } ?: JsonNull

    private fun <T> fields(item: T, list: List<Field<T>>, units: Units): Map<String, JsonElement> =
        list.associate { it.key to num(it.cell(item, units), units) }

    private fun units(u: Units) = buildJsonObject {
        put("system", u.name.lowercase())
        put("temperature", Conversions.unitName(Kind.TEMPERATURE, u))
        put("speed", Conversions.unitName(Kind.SPEED, u))
        put("precipitation", Conversions.unitName(Kind.LENGTH, u))
        put("humidity", "%")
        put("probability", "%")
        put("cloudCover", "%")
        put("direction", "°")
    }

    private fun attribution(credit: SourceAttribution?) = buildJsonObject {
        put("text", credit?.text ?: Attribution.WEATHER_TEXT)
        put("url", credit?.url ?: Attribution.WEATHER_URL)
        put("licence", credit?.licence ?: Attribution.LICENCE)
        put("licenceUrl", credit?.licenceUrl ?: Attribution.LICENCE_URL)
        put("changes", Attribution.CHANGES)
    }

    fun render(r: Report): String {
        val u = r.units
        val root = buildJsonObject {
            put("schema", SCHEMA)
            if (r.fixtures) put("fixtures", true)
            put("units", units(u))
            put("place", buildJsonObject {
                put("name", r.label)
                put("latitude", JsonUnquotedLiteral(Fmt.two(r.latitude)))
                put("longitude", JsonUnquotedLiteral(Fmt.two(r.longitude)))
                put("timezone", r.zone.id)
                put("country", r.place?.country)
                put("admin", r.place?.admin1)
            })
            put("fetchedAt", Fmt.iso(kotlin.time.Instant.fromEpochMilliseconds(r.fetchedAt.toEpochMilli()), r.zone))
            for (view in View.entries.filter { it in r.views }) put(view.name.lowercase(), body(r, view))
            put("attribution", attribution(r.weather))
            r.locationCredit?.let { put("locationAttribution", it) }
        }
        return root.toString() + "\n"
    }

    private fun row(
        time: String,
        condition: WeatherCondition?,
        isDay: Boolean?,
        fields: Map<String, JsonElement>,
    ): JsonObject = JsonObject(
        mapOf("time" to JsonPrimitive(time), "condition" to condition(condition), "isDay" to isDay(isDay)) + fields,
    )

    private fun body(r: Report, view: View): JsonElement = when (view) {
        View.CURRENT -> current(r)
        View.HOURLY -> hourly(r)
        View.DAILY -> daily(r)
    }

    private fun current(r: Report): JsonElement = r.current?.let {
        row(Fmt.iso(it.time, r.zone), it.condition, it.isDay, fields(it, Fields.current, r.units))
    } ?: JsonNull

    private fun hourly(r: Report): JsonElement = r.hourly.takeIf { it.isNotEmpty() }?.let { hours ->
        JsonArray(
            hours.map { row(Fmt.iso(it.time, r.zone), it.condition, it.isDay, fields(it, Fields.hourly, r.units)) },
        )
    } ?: JsonNull

    private fun daily(r: Report): JsonElement = r.daily.takeIf { it.isNotEmpty() }?.let { days ->
        val head = { day: Day ->
            mapOf("date" to JsonPrimitive(day.date.toString()), "condition" to condition(day.condition))
        }
        JsonArray(days.map { JsonObject(head(it) + fields(it, Fields.daily, r.units)) })
    } ?: JsonNull

    private fun isDay(value: Boolean?): JsonElement = value?.let { JsonPrimitive(it) } ?: JsonNull

    /** A failure or an ambiguous place, as JSON. */
    fun error(code: String, extra: Map<String, JsonElement>, locationCredit: String?): String = buildJsonObject {
        put("schema", SCHEMA)
        put("error", JsonObject(mapOf("code" to JsonPrimitive(code)) + extra))
        put("attribution", attribution(null))
        put("locationAttribution", locationCredit)
    }.toString() + "\n"

    fun candidates(query: String, places: List<Place>): Map<String, JsonElement> = mapOf(
        "query" to JsonPrimitive(query),
        "candidates" to JsonArray(
            places.map {
                buildJsonObject {
                    put("name", it.label())
                    put("latitude", JsonUnquotedLiteral(Fmt.two(it.location.latitude)))
                    put("longitude", JsonUnquotedLiteral(Fmt.two(it.location.longitude)))
                }
            },
        ),
    )
}
