package io.meridian.verification

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sqrt

/*
 * M0.3 baseline metrics (spec section 6). Plain error statistics, a deterministic cluster bootstrap
 * for uncertainty, and fixed-point number formatting so a report is byte-identical on every platform.
 * Nothing here is adaptive: no fitted weight, no tuned threshold, no learned state.
 */

internal const val METRIC_VERSION = "metrics-v1"

/** Forecast minus observation: positive means the forecast was too high (or too wet). */
internal class ErrorStats(val n: Int, val mae: Double, val rmse: Double, val bias: Double)

internal fun errorStats(errors: List<Double>): ErrorStats? {
    if (errors.isEmpty()) return null
    val n = errors.size
    return ErrorStats(n, errors.sumOf { abs(it) } / n, sqrt(errors.sumOf { it * it } / n), errors.sum() / n)
}

internal class Interval(val lower: Double, val upper: Double)

/** How much a stratum can support. Only SUFFICIENT may be used to rank methods. */
internal enum class Sufficiency { NO_VALUES, INSUFFICIENT, INDICATIVE, SUFFICIENT }

/** Fixed rules for the bootstrap and the sufficiency labels. Declared, not tuned to the result. */
internal class BootstrapRules(
    val seed: Long = 20250714L,
    val resamples: Int = 2000,
    /** Fewest independent clusters (forecast runs) that still get an interval. */
    val minClustersForInterval: Int = 6,
    /** Fewest clusters that allow a ranking statement. The sample has far fewer, so none is made. */
    val minClustersForRanking: Int = 30,
    val confidence: Double = 0.95,
) {
    init {
        require(resamples >= 100 && minClustersForInterval >= 2 && minClustersForRanking >= minClustersForInterval) { "Sensible bootstrap rules." }
        require(confidence > 0.0 && confidence < 1.0) { "Confidence is a fraction." }
    }

    fun sufficiency(n: Int, clusters: Int): Sufficiency = when {
        n == 0 -> Sufficiency.NO_VALUES
        clusters < minClustersForInterval -> Sufficiency.INSUFFICIENT
        clusters < minClustersForRanking -> Sufficiency.INDICATIVE
        else -> Sufficiency.SUFFICIENT
    }
}

/** SplitMix64: a tiny, specified generator, so the same seed gives the same draws on every platform. */
internal class SplitMix64(private var state: Long) {
    fun nextLong(): Long {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** A draw in [0, bound). The small modulo bias is below 1e-15 for the bounds used here. */
    fun nextInt(bound: Int): Int = ((nextLong() ushr 1) % bound).toInt()
}

/**
 * Cluster bootstrap. Forecast hours of one run, and the stations of one run, are not independent, so
 * the resampling unit is the forecast run. [statistic] receives the resampled cluster indices and
 * returns the statistic, or null when it is undefined for that resample.
 */
internal object ClusterBootstrap {
    fun interval(rules: BootstrapRules, clusterCount: Int, statistic: (IntArray) -> Double?): Interval? {
        if (clusterCount < rules.minClustersForInterval) return null
        val random = SplitMix64(rules.seed)
        val draws = ArrayList<Double>(rules.resamples)
        repeat(rules.resamples) {
            val picked = IntArray(clusterCount) { random.nextInt(clusterCount) }
            statistic(picked)?.let { if (it.isFinite()) draws += it }
        }
        if (draws.size < rules.resamples / 2) return null
        draws.sort()
        val tail = (1.0 - rules.confidence) / 2.0
        val lo = floor(tail * draws.size).toInt().coerceIn(0, draws.size - 1)
        val hi = (ceil((1.0 - tail) * draws.size).toInt() - 1).coerceIn(0, draws.size - 1)
        return Interval(draws[lo], draws[hi])
    }
}

/** Fixed-point decimal text without locale or platform dependence. NaN and infinities are written as text. */
internal fun fixed(value: Double, decimals: Int): String {
    if (value.isNaN()) return "NaN"
    if (value.isInfinite()) return if (value > 0) "inf" else "-inf"
    val scale = 10.0.pow(decimals)
    val scaled = floor(abs(value) * scale + 0.5).toLong()
    val whole = scaled / scale.toLong()
    val fraction = (scaled % scale.toLong()).toString().padStart(decimals, '0')
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    return if (decimals == 0) "$sign$whole" else "$sign$whole.$fraction"
}

internal fun percent(part: Int, whole: Int): String = if (whole == 0) "n/a" else fixed(100.0 * part / whole, 1) + "%"

/** Common-stdlib replacement for the JVM-only toSortedMap(): same ascending key order, insertion-ordered result. */
internal fun <K : Comparable<K>, V> Map<K, V>.sortedByKey(): Map<K, V> =
    entries.sortedBy { it.key }.associate { it.key to it.value }
