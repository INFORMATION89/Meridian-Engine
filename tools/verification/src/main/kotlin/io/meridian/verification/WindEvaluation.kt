@file:OptIn(kotlin.time.ExperimentalTime::class)

package io.meridian.verification

import io.meridian.Forecast
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.time.Duration.Companion.hours

// Scores the wind candidates of docs/designs/DAILY_MAXIMUM_WIND.md on identical samples.

/** Column order of every wind sample. FIX is the engine's own blend; PEAKS is the mean of each model's daily maximum. */
private val WIND_METHODS = listOf("GFS", "IFS", "vector (before)", "speed mean (engine)", "mean of daily peaks")
private const val GFS = 0
private const val BEFORE = 2
private const val FIX = 3
private const val PEAKS = 4
private const val HALF_TURN = 180.0
private const val COMPLETE_DAY = 24
private val BLOCKS = listOf(1, BLOCK_DAYS, 14)

/** The blend as it was before D-002: hourly speed is the length of the mean wind vector. */
private fun vectorBlend(run: Run): Forecast {
    val hourly = run.blend.hourly.mapIndexed { i, hour ->
        val winds = run.models.mapNotNull { m ->
            val h = m.hourly.getOrNull(i)
            val speed = h?.windKmh
            val from = h?.windDirectionDegrees
            if (speed == null || from == null) null else speed to from * PI / HALF_TURN
        }
        val length = winds.takeIf { it.isNotEmpty() }?.let { w ->
            hypot(w.map { (s, a) -> s * sin(a) }.average(), w.map { (s, a) -> s * cos(a) }.average())
        }
        hour.copy(windKmh = length)
    }
    val byDate = hourly.groupBy { it.time.toLocalDateTime(run.zone).date }
    val daily = run.blend.daily.map { day ->
        val of = byDate[day.date].orEmpty().takeIf { it.size >= COMPLETE_DAY }.orEmpty()
        day.copy(maxWindKmh = of.mapNotNull { it.windKmh }.maxOrNull())
    }
    return run.blend.copy(hourly = hourly, daily = daily)
}

/** The engine blend with each day's maximum wind replaced by the mean of the models' own daily maxima. */
private fun meanOfPeaks(run: Run): Forecast {
    val peaks = run.models.map { m ->
        m.hourly.groupBy { it.time.toLocalDateTime(run.zone).date }.mapValues { (_, hours) ->
            hours.mapNotNull { it.windKmh }.takeIf { it.size >= COMPLETE_DAY }?.max()
        }
    }
    val daily = run.blend.daily.map { day ->
        val of = peaks.mapNotNull { it[day.date] }
        day.copy(maxWindKmh = of.takeIf { it.size == run.models.size }?.average())
    }
    return run.blend.copy(daily = daily)
}

/** Joins the three variants' samples, which must be the same cases in the same order. */
private fun join(before: List<Sample>, fix: List<Sample>, peaks: List<Sample>): List<Sample> {
    check(before.size == fix.size && peaks.size == fix.size) { "The candidates do not cover identical samples." }
    return fix.indices.map { i ->
        val f = fix[i]
        check(before[i].observed == f.observed && before[i].leadDay == f.leadDay && peaks[i].leadDay == f.leadDay)
        val values = doubleArrayOf(
            f.forecasts[0], f.forecasts[1], before[i].forecasts[2], f.forecasts[2], peaks[i].forecasts[2],
        )
        Sample(f.quantity, f.station, f.run, f.leadDay, f.observed, values)
    }
}

class WindSamples {
    val hourly = mutableListOf<Sample>()
    val daily = mutableListOf<Sample>()
    /** Daily samples whose observed day has all 24 hours, as a check on the 20-hour rule. */
    val complete = mutableListOf<Sample>()

    fun add(station: String, date: LocalDate, run: Run, observed: Observations) {
        val variants = listOf(Run(run.models, vectorBlend(run), run.zone), run, Run(run.models, meanOfPeaks(run), run.zone))
        val ignored = mutableMapOf<String, Int>()
        val h = variants.map { v -> hourlySamples(station, date, v, observed, ignored).filter { it.quantity == Variable.WIND.label } }
        hourly += join(h[0], h[1], h[2])
        for ((minimum, into) in listOf(MIN_OBSERVED_HOURS to daily, COMPLETE_DAY to complete)) {
            val d = variants.map { v ->
                dailySamples(station, date, v, observed, ignored, minimum).filter { it.quantity == Daily.MAX_WIND.label }
            }
            into += join(d[0], d[1], d[2])
        }
    }
}

private fun mae(samples: List<Sample>, m: Int) = samples.sumOf { abs(it.error(m)) } / samples.size

private fun f(value: Double, signed: Boolean = false) = String.format(Locale.ROOT, if (signed) "%+.3f" else "%.3f", value)

/** MAE(candidate) - MAE(reference) with its block interval, from the shared [score]. */
private fun difference(samples: List<Sample>, candidate: Int, reference: Int, block: Int = BLOCK_DAYS): String {
    val three = samples.map {
        Sample(it.quantity, it.station, it.run, it.leadDay, it.observed, doubleArrayOf(it.forecasts[reference], it.forecasts[1], it.forecasts[candidate]))
    }
    val s = score(three, block) ?: return "n/a"
    return "${f(s.difference[0], true)} [${f(s.interval[0].lower, true)}, ${f(s.interval[0].upper, true)}]"
}

private fun table(title: String, first: String, rows: List<Pair<String, List<Sample>>>, candidates: List<Int>) = buildString {
    appendLine("### $title\n")
    val errors = WIND_METHODS.indices.filter { it != PEAKS || PEAKS in candidates }
    val headers = listOf(first, "n") + errors.map { "MAE ${WIND_METHODS[it]}" } + errors.map { "bias ${WIND_METHODS[it]}" } +
        candidates.flatMap { c -> listOf("${WIND_METHODS[c]} − GFS [95 %]", "${WIND_METHODS[c]} − before [95 %]") }
    appendLine("| ${headers.joinToString(" | ")} |")
    appendLine("|${"---|".repeat(headers.size)}")
    for ((label, samples) in rows) {
        if (samples.isEmpty()) continue
        val values = errors.map { f(mae(samples, it)) } +
            errors.map { m -> f(samples.sumOf { it.error(m) } / samples.size, true) } +
            candidates.flatMap { c -> listOf(difference(samples, c, GFS), difference(samples, c, BEFORE)) }
        appendLine("| $label | ${samples.size} | ${values.joinToString(" | ")} |")
    }
}

/** The pre-registered gate, on point estimates: no lead day worse than GFS, and pooled daily MAE below the old blend's. */
private fun gate(samples: WindSamples, candidate: Int): String {
    fun worse(of: List<Sample>, days: IntRange) = days.filter { day ->
        val lead = of.filter { it.leadDay == day }
        lead.isEmpty() || mae(lead, candidate) > mae(lead, GFS)
    }
    val daily = worse(samples.daily, 1..DAILY_LEAD_DAYS)
    val hourly = if (candidate == FIX) worse(samples.hourly, 1..3) else emptyList()
    val better = mae(samples.daily, candidate) < mae(samples.daily, BEFORE)
    val pass = daily.isEmpty() && hourly.isEmpty() && better
    return "- **${WIND_METHODS[candidate]}: ${if (pass) "PASS" else "FAIL"}.** Daily lead days worse than GFS: " +
        "${daily.ifEmpty { "none" }}. Hourly lead days worse than GFS: ${hourly.ifEmpty { "none" }}. " +
        "Daily MAE days 1–10 ${f(mae(samples.daily, candidate))} against ${f(mae(samples.daily, BEFORE))} before."
}

private fun windResults(samples: WindSamples, label: String, stations: Int, runs: String, excludedRuns: Int): String = buildString {
    appendLine("# Wind speed results: $label (generated by `tools/verification`, do not edit)\n")
    appendLine("Plan and decision: [DAILY_MAXIMUM_WIND.md](../designs/DAILY_MAXIMUM_WIND.md). $stations stations, runs $runs, " +
        "$excludedRuns station-runs excluded because a model had no temperature. Units m/s. Negative differences favour " +
        "the candidate. Intervals: moving blocks of $BLOCK_DAYS run dates, $RESAMPLES resamples.\n")
    appendLine("## Gate (candidates in the pre-registered order)\n")
    appendLine(gate(samples, FIX))
    appendLine(gate(samples, PEAKS))
    appendLine()
    val days = 1..DAILY_LEAD_DAYS
    fun byDay(of: List<Sample>, range: IntRange) = range.map { d -> "day $d" to of.filter { it.leadDay == d } }
    appendLine(table("Daily maximum wind", "lead", byDay(samples.daily, days) + ("days 1–10" to samples.daily), listOf(FIX, PEAKS)))
    appendLine(table("Hourly wind speed", "lead", byDay(samples.hourly, 1..3) + ("days 1–3" to samples.hourly), listOf(FIX)))
    appendLine("### Block length sensitivity (speed mean − GFS)\n")
    for ((name, of) in listOf("daily maximum, days 1–10" to samples.daily, "hourly, days 1–3" to samples.hourly)) {
        appendLine("- $name: " + BLOCKS.joinToString("; ") { "$it d: ${difference(of, FIX, GFS, it)}" })
    }
    appendLine()
    appendLine(table("Sensitivity: only observed days with all 24 hours", "lead", byDay(samples.complete, days), listOf(FIX)))
    val stationsOf = { of: List<Sample> -> of.groupBy { it.station }.toSortedMap().map { it.key to it.value } }
    appendLine(table("Daily maximum wind by station, days 1–10", "station", stationsOf(samples.daily), listOf(FIX)))
    appendLine(table("Hourly wind speed by station, days 1–3", "station", stationsOf(samples.hourly), listOf(FIX)))
}

/** Arguments: data directory, dataset directory (manifest and hashes), output file, label. */
fun main(args: Array<String>) {
    val (data, dataset, out) = args.take(3).map(::File)
    val manifest = Json.parseToJsonElement(dataset.resolve("manifest.json").readText()).jsonObject
    val window = manifest.getValue("runs").jsonObject
    val first = LocalDate.parse(window.getValue("first").jsonPrimitive.content)
    val last = LocalDate.parse(window.getValue("last").jsonPrimitive.content)
    val dates = generateSequence(first) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= last }.toList()
    val hashes = dataset.resolve("forecasts.sha256").readLines().associate { it.substringAfter("  ") to it.substringBefore("  ") }
    val from = first.atStartOfDayIn(TimeZone.UTC)
    val until = last.plus(1, DateTimeUnit.DAY).atStartOfDayIn(TimeZone.UTC)
    val samples = WindSamples()
    var stations = 0
    var excludedRuns = 0
    for (station in manifest.getValue("stations").jsonArray) {
        val id = station.jsonObject.getValue("id").jsonPrimitive.content
        val file = data.resolve("ghcnh/GHCNh_${id}_2026.psv")
        if (sha256(file) != station.jsonObject.getValue("sha256").jsonPrimitive.content) {
            println("WARNING: $id observations differ from the manifest")
        }
        val observed = file.useLines { parseObservations(it, from, until) }
        val covered = (0 until dates.size * COMPLETE_DAY).count { observed[Variable.TEMPERATURE, from + it.hours] != null }
        if (!Coverage(id, 0, 0, 0, covered.toDouble() / (dates.size * COMPLETE_DAY)).used) continue
        stations++
        for (date in dates) {
            val forecast = data.resolve("single-runs/$id/$date.json")
            check(sha256(forecast) == hashes["$id/$date.json"]) { "Forecast $id/$date differs from forecasts.sha256." }
            val run = parseRun(forecast.readText())
            if (run == null) excludedRuns++ else samples.add(id, date, run, observed)
        }
    }
    out.writeText(windResults(samples, args[3], stations, "$first to $last", excludedRuns))
    println("Wrote $out (${samples.hourly.size} hourly and ${samples.daily.size} daily samples)")
}
