package io.meridian.verification

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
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

/** Observed values by hour: for each variable, the METAR report nearest the hour (within 30 minutes, earlier on a tie). */
class Observations(private val values: Map<Variable, Map<Instant, Double>>) {
    operator fun get(variable: Variable, hour: Instant): Double? = values.getValue(variable)[hour]
}

/** Reads a GHCNh pipe-separated station file; only METAR rows with a passing quality code count. */
fun parseObservations(lines: Sequence<String>): Observations {
    val iterator = lines.iterator()
    val header = iterator.next().split('|').withIndex().associate { (i, name) -> name to i }
    val date = header.getValue("DATE")
    val columns = Variable.entries.map {
        Triple(header.getValue(it.column), header.getValue("${it.column}_Source_Code"), header.getValue("${it.column}_Quality_Code"))
    }
    // Per variable: hour -> (seconds from the hour, report time, value).
    val best = Variable.entries.map { HashMap<Long, Triple<Long, Long, Double>>() }
    for (line in iterator) {
        val row = line.split('|')
        val time = LocalDateTime.parse(row[date]).toInstant(ZoneOffset.UTC).truncatedTo(ChronoUnit.SECONDS).epochSecond
        val hour = Math.floorDiv(time + HALF_HOUR, HOUR) * HOUR
        columns.forEachIndexed { v, (value, source, quality) ->
            if (row[source] != METAR_SOURCE || row[quality] !in PASSED) return@forEachIndexed
            val number = row[value].toDoubleOrNull() ?: return@forEachIndexed
            val candidate = Triple(abs(time - hour), time, number)
            val current = best[v][hour]
            if (current == null || candidate.first < current.first || candidate.first == current.first && time < current.second) {
                best[v][hour] = candidate
            }
        }
    }
    return Observations(
        Variable.entries.associateWith { variable ->
            best[variable.ordinal].entries.associate { Instant.fromEpochSeconds(it.key) to it.value.third }
        }
    )
}
