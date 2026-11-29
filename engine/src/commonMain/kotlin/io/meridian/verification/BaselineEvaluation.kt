@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import kotlin.math.sqrt

/*
 * M0.3 baseline evaluation (spec sections 6 and 7). One issued forecast product is scored against
 * matched observations on the DEVELOPMENT period only, next to the diurnal-persistence reference, on
 * the cases both methods share. Every adaptive method is disabled: there is nothing fitted, no weight,
 * no learned correction. The result is a pure function of its inputs and parameters.
 */

internal const val BASELINE_METHOD_VERSION = "baseline-ifs-vs-diurnal-persistence-v1"

internal class BaselineParameters(
    val bootstrap: BootstrapRules = BootstrapRules(),
    val leadBucketHours: Int = 24,
    val validHourBlockHours: Int = 6,
    val persistenceToleranceMillis: Long = 30 * 60_000L,
    val forecastMethodId: String = "ecmwf_ifs",
    val methodVersion: String = BASELINE_METHOD_VERSION,
) {
    init {
        require(leadBucketHours > 0 && validHourBlockHours in 1..24 && 24 % validHourBlockHours == 0) { "Sensible buckets." }
    }
}

/** Forecast and reference errors (forecast minus observation) of one shared case. */
internal class ScoredCase(
    val key: CaseKey,
    val leadMillis: Long,
    val windowHours: Int,
    val forecastError: Double,
    val referenceError: Double?,
)

internal class CountRow(val group: String, val total: Int, val matched: Int, val unmatchedByReason: Map<String, Int>)

internal class StationCoverageRow(val group: String, val stationId: String, val total: Int, val matched: Int)

internal class StratumRow(
    val group: String,
    val dimension: String,
    val stratum: String,
    val methodId: String,
    val stats: ErrorStats?,
    val clusters: Int,
    val sufficiency: Sufficiency,
    val maeInterval: Interval?,
    val rmseInterval: Interval?,
    val biasInterval: Interval?,
)

internal class PairedRow(
    val group: String,
    val dimension: String,
    val stratum: String,
    val n: Int,
    val clusters: Int,
    val forecastMae: Double,
    val referenceMae: Double,
    /** Forecast MAE minus reference MAE: negative means the forecast's mean absolute error is the smaller. */
    val difference: Double,
    val differenceInterval: Interval?,
    /** 1 - forecast MAE / reference MAE: positive means the forecast's mean absolute error is the smaller. */
    val skill: Double?,
    val skillInterval: Interval?,
    val sufficiency: Sufficiency,
)

internal class BaselineResult(
    val parameters: BaselineParameters,
    val splitExcluded: Map<String, Int>,
    val selectedCases: Int,
    val counts: List<CountRow>,
    val stationCoverage: List<StationCoverageRow>,
    val removals: List<RemovalRow>,
    val ruleVersions: Map<String, String>,
    val strata: List<StratumRow>,
    val paired: List<PairedRow>,
    val runsUsed: Int,
    /** Forecast runs that have no persistence-paired case (for example the first run: no earlier day of observations). */
    val runsWithoutReference: Int,
)

/** Sums that are enough to recompute MAE, RMSE and bias for any set of clusters. */
private class Agg(val n: Int = 0, val abs: Double = 0.0, val sq: Double = 0.0, val sum: Double = 0.0) {
    operator fun plus(other: Agg) = Agg(n + other.n, abs + other.abs, sq + other.sq, sum + other.sum)
    fun add(error: Double) = Agg(n + 1, abs + kotlin.math.abs(error), sq + error * error, sum + error)
    val mae: Double get() = abs / n
    val rmse: Double get() = sqrt(sq / n)
    val bias: Double get() = sum / n
    fun stats(): ErrorStats? = if (n == 0) null else ErrorStats(n, mae, rmse, bias)
}

private class Cluster(val forecast: Agg, val reference: Agg)

internal class BaselineEvaluator(private val parameters: BaselineParameters = BaselineParameters()) {
    private val rules = parameters.bootstrap

    /** [selection] must be the DEVELOPMENT selection; the held-out period is never an input here. */
    fun evaluate(selection: SplitSelection, observations: List<ObservationRecord>): BaselineResult {
        require(selection.kind == PeriodKind.DEVELOPMENT) { "The baseline is evaluated on the development period only." }
        val cases = selection.cases
        val persistence = DiurnalPersistence(parameters.persistenceToleranceMillis).methodFor(cases, observations)
        val forecast = MethodCases(parameters.forecastMethodId, cases)
        val common = FairComparison.intersect(listOf(forecast, persistence))
        // The removal table describes the paired comparison only, so it counts the quantities the reference applies to.
        val removals = FairComparison.intersect(
            listOf(MethodCases(forecast.methodId, cases.filter { persistence.applies(it.decision.quantity) }), persistence),
        ).removals
        val reference = common.perMethod.getValue(persistence.methodId).associateBy { it.caseKey }
        val scored = common.perMethod.getValue(forecast.methodId).map { case ->
            val decision = case.decision
            val observed = (decision.observation!!.value as SampleValue.Present).value
            val referenceError = reference[case.caseKey]?.let { it.decision.forecastValue!! - observed }
            ScoredCase(case.caseKey, decision.leadMillis, decision.aggregatedForecastHours, decision.forecastValue!! - observed, referenceError)
        }
        val strata = mutableListOf<StratumRow>()
        val paired = mutableListOf<PairedRow>()
        for ((group, groupCases) in scored.groupBy { groupOf(it.key.quantity, it.windowHours) }.sortedByKey()) {
            for ((dimension, stratum, members) in strataOf(groupCases)) {
                val clusters = clustersOf(members)
                strata += row(group, dimension, stratum, forecast.methodId, clusters) { it.forecast }
                if (members.all { it.referenceError != null }) {
                    strata += row(group, dimension, stratum, persistence.methodId, clusters) { it.reference }
                    paired += pairedRow(group, dimension, stratum, clusters)
                }
            }
        }
        val versions = linkedMapOf(
            "split" to SPLIT_RULE_VERSION,
            "matching" to MATCHING_RULE_VERSION,
            "qc" to (observations.map { it.qcRuleVersion }.distinct().sorted().joinToString("+").ifEmpty { QC_RULE_VERSION }),
            "persistence" to PERSISTENCE_RULE_VERSION,
            "metrics" to METRIC_VERSION,
            "method" to parameters.methodVersion,
        )
        return BaselineResult(
            parameters,
            selection.excluded.groupingBy { it.reason.name }.eachCount().sortedByKey(),
            cases.size,
            countRows(cases),
            stationRows(cases),
            removals,
            versions,
            strata,
            paired,
            cases.map { it.issuedAtEpochMillis }.distinct().size,
            cases.map { it.issuedAtEpochMillis }.distinct().size -
                scored.filter { it.referenceError != null }.map { it.key.issuedAtEpochMillis }.distinct().size,
        )
    }

    private fun groupOf(quantity: Quantity, windowHours: Int) =
        if (quantity == Quantity.PRECIPITATION_AMOUNT) "${quantity.id} (${windowHours} h windows)" else quantity.id

    private fun groupOf(case: VerificationCase) = groupOf(case.decision.quantity, case.decision.aggregatedForecastHours)

    private fun countRows(cases: List<VerificationCase>): List<CountRow> =
        cases.groupBy { groupOf(it) }.sortedByKey().map { (group, members) ->
            val unmatched = members.filter { it.decision.status == MatchStatus.UNMATCHED }
            CountRow(group, members.size, members.size - unmatched.size, unmatched.groupingBy { it.decision.unmatchedReason!!.name }.eachCount().sortedByKey())
        }

    private fun stationRows(cases: List<VerificationCase>): List<StationCoverageRow> =
        cases.groupBy { groupOf(it) to it.stationId }
            .entries.sortedWith(compareBy({ it.key.first }, { it.key.second }))
            .map { (key, members) -> StationCoverageRow(key.first, key.second, members.size, members.count { it.decision.status == MatchStatus.MATCHED }) }

    private data class Stratum(val dimension: String, val label: String, val members: List<ScoredCase>)

    private fun strataOf(cases: List<ScoredCase>): List<Stratum> {
        val hour = 3_600_000L
        val day = 24 * hour
        val out = mutableListOf(Stratum("all", "all", cases))
        fun split(dimension: String, label: (ScoredCase) -> String) {
            cases.groupBy(label).sortedByKey().forEach { (name, members) -> out += Stratum(dimension, name, members) }
        }
        split("lead time") {
            val bucket = (it.leadMillis / (parameters.leadBucketHours * hour)).toInt()
            "${pad(bucket * parameters.leadBucketHours)}-${pad((bucket + 1) * parameters.leadBucketHours)} h"
        }
        split("station") { it.key.stationId }
        split("valid hour (UTC)") {
            val hourOfDay = (((it.key.windowStartEpochMillis % day) + day) % day / hour).toInt()
            val start = hourOfDay / parameters.validHourBlockHours * parameters.validHourBlockHours
            "${pad(start)}-${pad(start + parameters.validHourBlockHours)} h"
        }
        return out
    }

    private fun pad(hours: Int) = hours.toString().padStart(2, '0')

    private fun clustersOf(members: List<ScoredCase>): List<Cluster> =
        members.groupBy { it.key.issuedAtEpochMillis }.sortedByKey().values.map { run ->
            var f = Agg()
            var r = Agg()
            for (case in run) {
                f = f.add(case.forecastError)
                case.referenceError?.let { r = r.add(it) }
            }
            Cluster(f, r)
        }

    private fun total(clusters: List<Cluster>, picked: IntArray, side: (Cluster) -> Agg): Agg =
        picked.fold(Agg()) { acc, i -> acc + side(clusters[i]) }

    private fun row(group: String, dimension: String, stratum: String, methodId: String, clusters: List<Cluster>, side: (Cluster) -> Agg): StratumRow {
        val all = clusters.fold(Agg()) { acc, c -> acc + side(c) }
        val n = all.n
        fun ci(stat: (Agg) -> Double) = ClusterBootstrap.interval(rules, clusters.size) { picked ->
            total(clusters, picked, side).takeIf { it.n > 0 }?.let(stat)
        }
        return StratumRow(
            group, dimension, stratum, methodId, all.stats(), clusters.size, rules.sufficiency(n, clusters.size),
            if (n > 0) ci { it.mae } else null, if (n > 0) ci { it.rmse } else null, if (n > 0) ci { it.bias } else null,
        )
    }

    private fun pairedRow(group: String, dimension: String, stratum: String, clusters: List<Cluster>): PairedRow {
        val f = clusters.fold(Agg()) { acc, c -> acc + c.forecast }
        val r = clusters.fold(Agg()) { acc, c -> acc + c.reference }
        val skill = if (r.abs > 0.0) 1.0 - f.mae / r.mae else null
        val diffInterval = ClusterBootstrap.interval(rules, clusters.size) { picked ->
            val pf = total(clusters, picked) { it.forecast }
            val pr = total(clusters, picked) { it.reference }
            if (pf.n > 0 && pr.n > 0) pf.mae - pr.mae else null
        }
        val skillInterval = ClusterBootstrap.interval(rules, clusters.size) { picked ->
            val pf = total(clusters, picked) { it.forecast }
            val pr = total(clusters, picked) { it.reference }
            if (pf.n > 0 && pr.abs > 0.0) 1.0 - pf.mae / pr.mae else null
        }
        return PairedRow(
            group, dimension, stratum, f.n, clusters.size, f.mae, r.mae, f.mae - r.mae, diffInterval, skill, skillInterval,
            rules.sufficiency(f.n, clusters.size),
        )
    }
}
