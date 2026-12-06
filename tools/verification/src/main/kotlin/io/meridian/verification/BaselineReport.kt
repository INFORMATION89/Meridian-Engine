package io.meridian.verification

import io.meridian.openmeteo.fixed

/*
 * Renders a BaselineResult as Markdown and JSON with hand-written, fixed-point text, so the same inputs
 * give byte-identical files on every platform. The wording is part of the contract: the report states its
 * limits and never calls an unverified or aggregate-only result an improvement, an accuracy gain or calibrated.
 */

internal class ReportInput(val path: String, val role: String, val sha256: String, val committed: Boolean)

internal class ReportContext(
    val datasetVersion: String,
    val splitsSha256: String,
    val periodStart: String,
    val periodEnd: String,
    val inputs: List<ReportInput>,
    val command: String,
    val codeCommit: String,
    val toolchain: Map<String, String>,
)

internal object BaselineReport {
    private val NOT_MEASURED = listOf(
        "Held-out generalisation: the held-out period is sealed and was not downloaded or opened (final evaluations opened: 0).",
        "Probabilistic quality, calibration and reliability: the product is a single deterministic run.",
        "Categorical events (rain / no rain, thresholds): no threshold was chosen, so none is scored.",
        "Region, climate and elevation classes: three stations in one country are too few to separate them.",
        "Season and month: one 7-day July window (rainy season) is covered.",
        "Weather regimes and severe events: none were identified or scored.",
        "Other products, models and sources: one product (ecmwf_ifs) via one provider is scored.",
        "Precipitation against a reference method: no reference exists in M0.3, so precipitation rows describe the forecast only.",
        "Station-to-grid representativeness beyond the matcher's distance and elevation checks.",
    )

    fun markdown(r: BaselineResult, c: ReportContext): String = buildString {
        val p = r.parameters
        appendLine("# Baseline evaluation (development period)")
        appendLine()
        appendLine("Descriptive baseline, produced by one command. It is **not** a ranking and it makes **no** claim that any method")
        appendLine("is better, more accurate or calibrated: the sample has ${r.runsUsed} forecast runs, which is below the ${p.bootstrap.minClustersForRanking} needed to rank.")
        appendLine()
        appendLine("## Scope")
        appendLine()
        appendLine("- Dataset version: ${c.datasetVersion}; period `${c.periodStart}` to `${c.periodEnd}` (half-open, UTC, on forecast issue time).")
        appendLine("- Evaluated: development period only. Held-out period: sealed, not downloaded, final evaluations opened: 0.")
        appendLine("- Methods: `${p.forecastMethodId}` as issued, and diurnal persistence (temperature only), compared on the cases both have.")
        appendLine("- Adaptive methods: none. Nothing is fitted, weighted, tuned or learned; every adaptive method is disabled.")
        appendLine("- Error sign: forecast minus observation (positive bias means too warm, or too wet).")
        appendLine("- Rule versions: " + r.ruleVersions.entries.joinToString(", ") { "${it.key} `${it.value}`" } + ".")
        appendLine("- Splits file SHA-256: `${c.splitsSha256}`.")
        appendLine()
        appendLine("## Sample counts")
        appendLine()
        appendLine("Cases selected for the development period: ${r.selectedCases}. Split exclusions: " +
            (if (r.splitExcluded.isEmpty()) "none" else r.splitExcluded.entries.joinToString(", ") { "${it.key} ${it.value}" }) + ".")
        appendLine()
        appendLine("| Quantity group | Cases | Matched | Coverage | Unmatched by reason |")
        appendLine("|---|---:|---:|---:|---|")
        for (row in r.counts) {
            val reasons = if (row.unmatchedByReason.isEmpty()) "none" else row.unmatchedByReason.entries.joinToString("; ") { "${it.key} ${it.value}" }
            appendLine("| ${row.group} | ${row.total} | ${row.matched} | ${percent(row.matched, row.total)} | $reasons |")
        }
        appendLine()
        appendLine("Coverage by station:")
        appendLine()
        appendLine("| Quantity group | Station | Cases | Matched | Coverage |")
        appendLine("|---|---|---:|---:|---:|")
        for (row in r.stationCoverage) appendLine("| ${row.group} | ${row.stationId} | ${row.total} | ${row.matched} | ${percent(row.matched, row.total)} |")
        appendLine()
        appendLine("Fair comparison (temperature): a case is kept only if every method matched it.")
        appendLine()
        appendLine("| Method | Matched | Kept | Removed |")
        appendLine("|---|---:|---:|---:|")
        for (row in r.removals) appendLine("| ${row.methodId} | ${row.matched} | ${row.kept} | ${row.removed} |")
        appendLine()
        appendLine("## Results by stratum")
        appendLine()
        appendLine("Intervals are ${percentText(p.bootstrap.confidence)} cluster-bootstrap percentile intervals (forecast run = cluster, ${p.bootstrap.resamples} resamples, seed ${p.bootstrap.seed}).")
        appendLine("Sufficiency: INSUFFICIENT under ${p.bootstrap.minClustersForInterval} runs (no interval), INDICATIVE ${p.bootstrap.minClustersForInterval}-${p.bootstrap.minClustersForRanking - 1} runs (description only, no ranking), SUFFICIENT ${p.bootstrap.minClustersForRanking} or more.")
        appendLine("Units: temperature in degrees Celsius, precipitation in millimetres per window.")
        for ((group, rows) in r.strata.groupBy { it.group }) {
            appendLine()
            appendLine("### $group")
            appendLine()
            appendLine("| Dimension | Stratum | Method | n | Runs | Sufficiency | MAE [interval] | RMSE [interval] | Bias [interval] |")
            appendLine("|---|---|---|---:|---:|---|---|---|---|")
            for (row in rows) {
                val s = row.stats
                if (s == null) {
                    appendLine("| ${row.dimension} | ${row.stratum} | ${row.methodId} | 0 | ${row.clusters} | ${row.sufficiency} | - | - | - |")
                } else {
                    appendLine("| ${row.dimension} | ${row.stratum} | ${row.methodId} | ${s.n} | ${row.clusters} | ${row.sufficiency} | ${withInterval(s.mae, row.maeInterval)} | ${withInterval(s.rmse, row.rmseInterval)} | ${withInterval(s.bias, row.biasInterval)} |")
                }
            }
        }
        appendLine()
        appendLine("## Forecast versus diurnal persistence (temperature, same cases)")
        appendLine()
        appendLine("Difference = forecast MAE minus persistence MAE (negative: the forecast's mean absolute error is smaller). Skill = 1 minus forecast MAE over persistence MAE.")
        appendLine("These are descriptions of one 7-run sample. No row is a ranking, and none supports a claim of improvement.")
        appendLine()
        appendLine("| Dimension | Stratum | n | Runs | Sufficiency | Forecast MAE | Persistence MAE | Difference [interval] | Skill [interval] |")
        appendLine("|---|---|---:|---:|---|---:|---:|---|---|")
        for (row in r.paired) {
            val skill = row.skill?.let { withInterval(it, row.skillInterval) } ?: "-"
            appendLine("| ${row.dimension} | ${row.stratum} | ${row.n} | ${row.clusters} | ${row.sufficiency} | ${fixed(row.forecastMae, 2)} | ${fixed(row.referenceMae, 2)} | ${withInterval(row.difference, row.differenceInterval)} | $skill |")
        }
        appendLine()
        appendLine("## Limits")
        appendLine()
        appendLine("- ${r.runsUsed} forecast runs, 3 stations, one 7-day window: intervals are wide and only indicative, and the sample cannot rank methods.")
        r.paired.firstOrNull { it.dimension == "all" }?.let {
            appendLine("- The forecast-versus-persistence rows use ${it.clusters} of ${r.runsUsed} forecast runs: a run with no persistence reference (the first run has no earlier day) is left out of the comparison.")
        }
        appendLine("- Forecast hours of one run are strongly dependent; the bootstrap resamples whole runs for that reason, which also means few effective samples.")
        appendLine("- A passing computation here is not evidence of meteorological accuracy; it shows only that the verification path runs and is reproducible.")
        appendLine("- Observations are not redistributed: only aggregates are committed. Retrieve them with `fetch.py observations`; their hashes are in the manifest.")
        appendLine()
        appendLine("## Not measured")
        appendLine()
        for (item in NOT_MEASURED) appendLine("- $item")
        appendLine()
        appendLine("## Reproduce")
        appendLine()
        appendLine("`${c.command}`")
        appendLine()
        appendLine("Inputs, parameters, versions and hashes are in `manifest.json` beside this report. A rerun on the same inputs gives identical files.")
    }

    fun manifestJson(r: BaselineResult, c: ReportContext): String {
        val p = r.parameters
        val j = JsonOut()
        return j.obj {
            str("report", "baseline-evaluation-v1")
            str("dataset_version", c.datasetVersion)
            str("period_start_utc", c.periodStart)
            str("period_end_utc", c.periodEnd)
            str("period_kind", "DEVELOPMENT")
            num("final_evaluations_opened", 0)
            str("held_out", "sealed; not downloaded; not opened")
            str("adaptive_methods", "none; all disabled")
            str("splits_sha256", c.splitsSha256)
            str("code_commit", c.codeCommit)
            str("command", c.command)
            raw("rule_versions", j.obj { r.ruleVersions.forEach { (k, v) -> str(k, v) } })
            raw("parameters", j.obj {
                str("forecast_method", p.forecastMethodId)
                num("bootstrap_seed", p.bootstrap.seed)
                num("bootstrap_resamples", p.bootstrap.resamples)
                str("bootstrap_confidence", fixed(p.bootstrap.confidence, 2))
                num("min_runs_for_interval", p.bootstrap.minClustersForInterval)
                num("min_runs_for_ranking", p.bootstrap.minClustersForRanking)
                num("lead_bucket_hours", p.leadBucketHours)
                num("valid_hour_block_hours", p.validHourBlockHours)
                num("persistence_tolerance_minutes", p.persistenceToleranceMillis / 60_000L)
            })
            raw("inputs", j.list(c.inputs.map { i -> j.obj { str("path", i.path); str("role", i.role); str("sha256", i.sha256); bool("committed", i.committed) } }))
            raw("toolchain", j.obj { c.toolchain.sortedByKey().forEach { (k, v) -> str(k, v) } })
            num("forecast_runs", r.runsUsed)
            num("selected_cases", r.selectedCases)
        }
    }

    private fun percentText(confidence: Double) = fixed(confidence * 100.0, 0) + "%"

    private fun withInterval(value: Double, interval: Interval?): String =
        if (interval == null) fixed(value, 2) else "${fixed(value, 2)} [${fixed(interval.lower, 2)}, ${fixed(interval.upper, 2)}]"
}

/** A very small JSON writer: fixed key order, escaped strings, two-space indent. */
internal class JsonOut {
    inner class Builder {
        val entries = mutableListOf<Pair<String, String>>()
        fun str(key: String, value: String) { entries += key to quote(value) }
        fun num(key: String, value: Number) { entries += key to value.toString() }
        fun bool(key: String, value: Boolean) { entries += key to value.toString() }
        fun raw(key: String, value: String) { entries += key to value }
    }

    fun obj(body: Builder.() -> Unit): String {
        val b = Builder().apply(body)
        if (b.entries.isEmpty()) return "{}"
        return "{\n" + b.entries.joinToString(",\n") { (k, v) -> "  " + quote(k) + ": " + v.replace("\n", "\n  ") } + "\n}"
    }

    fun list(items: List<String>): String =
        if (items.isEmpty()) "[]" else "[\n" + items.joinToString(",\n") { "  " + it.replace("\n", "\n  ") } + "\n]"

    private fun quote(s: String): String = buildString {
        append('"')
        for (ch in s) when (ch) {
            '"' -> append("\\\"")
            '\\' -> append("\\\\")
            '\n' -> append("\\n")
            else -> if (ch < ' ') append("\\u" + ch.code.toString(16).padStart(4, '0')) else append(ch)
        }
        append('"')
    }
}
