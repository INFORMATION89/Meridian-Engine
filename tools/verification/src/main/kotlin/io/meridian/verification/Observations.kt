package io.meridian.verification

import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.time.Instant

private const val METAR_SOURCE = "413"
private val PASSED = setOf("", "0", "1", "4", "5", "9")
private const val HALF_HOUR = 1800L
private const val HOUR = 3600L

enum class Variable(val column: String, val label: String, val unit: String) {
    TEMPERATURE("temperature", "2 m temperature", "°C"),
    WIND("wind_speed", "10 m wind speed", "m/s"),
}

private const val MAX_ALTIMETER_DEPARTURE_HPA = 15.0
private const val MAX_TEMPERATURE_STEP_C = 8.0
private const val STEP_GAP_SECONDS = 5400L

/** Observed values by hour: for each variable, the METAR report nearest the hour (within 30 minutes, earlier on a tie). */
class Observations(
    private val values: Map<Variable, Map<Instant, Double>>,
    val reports: Int = 0,
    val removedByAltimeter: Int = 0,
    val removedByStep: Int = 0,
) {
    operator fun get(variable: Variable, hour: Instant): Double? = values.getValue(variable)[hour]
}

private class Report(val time: Long, val values: List<Double?>, val altimeter: Double?)

private fun median(values: List<Double>): Double = values.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }

/** METAR reports of a GHCNh pipe-separated file, in time order; a value without a passing quality code is missing. */
private fun reports(lines: Sequence<String>): List<Report> {
    val iterator = lines.iterator()
    val header = iterator.next().split('|').withIndex().associate { (i, name) -> name to i }
    val date = header.getValue("DATE")
    val columns = (Variable.entries.map { it.column } + "altimeter").map {
        Triple(header.getValue(it), header.getValue("${it}_Source_Code"), header.getValue("${it}_Quality_Code"))
    }
    return iterator.asSequence().mapNotNull { line ->
        val row = line.split('|')
        val values = columns.map { (value, source, quality) ->
            row[value].toDoubleOrNull()?.takeIf { row[source] == METAR_SOURCE && row[quality] in PASSED }
        }
        if (values.dropLast(1).all { it == null }) return@mapNotNull null
        val time = LocalDateTime.parse(row[date]).toInstant(ZoneOffset.UTC).epochSecond
        Report(time, values.dropLast(1), values.last())
    }.sortedBy { it.time }.toList()
}

/**
 * Reads the METAR reports and applies the physical screen: altimeter within 15 hPa of the median over
 * [from] until [until], and no temperature step over 8 °C between reports at most 90 minutes apart.
 */
fun parseObservations(lines: Sequence<String>, from: Instant = Instant.DISTANT_PAST, until: Instant = Instant.DISTANT_FUTURE): Observations {
    val all = reports(lines)
    val inWindow = all.filter { it.time >= from.epochSeconds && it.time < until.epochSeconds }.mapNotNull { it.altimeter }
    val typical = inWindow.takeIf { it.isNotEmpty() }?.let(::median)
    val levelled = all.filter { r -> typical == null || r.altimeter == null || abs(r.altimeter - typical) <= MAX_ALTIMETER_DEPARTURE_HPA }
    val temperature = Variable.TEMPERATURE.ordinal
    val steps = HashSet<Report>()
    levelled.filter { it.values[temperature] != null }.zipWithNext { a, b ->
        if (b.time - a.time <= STEP_GAP_SECONDS && abs(b.values[temperature]!! - a.values[temperature]!!) > MAX_TEMPERATURE_STEP_C) {
            steps += a
            steps += b
        }
    }
    val kept = levelled.filterNot { it in steps }
    val values = Variable.entries.associateWith { variable ->
        // Hour -> the nearest report with a value; reports are in time order, so a tie keeps the earlier one.
        val best = HashMap<Long, Pair<Long, Double>>()
        for (report in kept) {
            val value = report.values[variable.ordinal] ?: continue
            val hour = Math.floorDiv(report.time + HALF_HOUR, HOUR) * HOUR
            val distance = abs(report.time - hour)
            if (best[hour]?.let { distance < it.first } != false) best[hour] = distance to value
        }
        best.entries.associate { Instant.fromEpochSeconds(it.key) to it.value.second }
    }
    return Observations(values, all.size, all.size - levelled.size, steps.size)
}
