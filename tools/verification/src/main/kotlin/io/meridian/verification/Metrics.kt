package io.meridian.verification

import kotlin.math.abs
import kotlin.random.Random

const val RESAMPLES = 2000
const val SEED = 20261214
private const val TAIL = 0.025

class Interval(val lower: Double, val upper: Double) {
    val excludesZero: Boolean get() = lower > 0 || upper < 0
}

/** MAE and bias per method, and MAE(blend) - MAE(model) with its day-block interval, on identical samples. */
class Score(val n: Int, val days: Int, val mae: DoubleArray, val bias: DoubleArray, val difference: DoubleArray, val interval: List<Interval>)

fun score(samples: List<Sample>, resamples: Int = RESAMPLES, seed: Int = SEED): Score? {
    if (samples.isEmpty()) return null
    val blend = METHODS.lastIndex
    val mae = DoubleArray(METHODS.size) { m -> samples.sumOf { abs(it.error(m)) } / samples.size }
    val bias = DoubleArray(METHODS.size) { m -> samples.sumOf { it.error(m) } / samples.size }
    // One block per run date: the sums of |error(blend)| - |error(model)| and the sample count.
    val blocks = samples.groupBy { it.run }.toSortedMap().values.map { day ->
        DoubleArray(blend) { m -> day.sumOf { abs(it.error(blend)) - abs(it.error(m)) } } to day.size
    }
    val random = Random(seed)
    val draws = Array(blend) { DoubleArray(resamples) }
    repeat(resamples) { r ->
        val sums = DoubleArray(blend)
        var count = 0
        repeat(blocks.size) {
            val (difference, n) = blocks[random.nextInt(blocks.size)]
            for (m in 0 until blend) sums[m] += difference[m]
            count += n
        }
        for (m in 0 until blend) draws[m][r] = sums[m] / count
    }
    val interval = (0 until blend).map { m ->
        val sorted = draws[m].sortedArray()
        Interval(sorted[(TAIL * (resamples - 1)).toInt()], sorted[((1 - TAIL) * (resamples - 1)).toInt()])
    }
    return Score(samples.size, blocks.size, mae, bias, DoubleArray(blend) { mae[blend] - mae[it] }, interval)
}

fun verdict(interval: Interval): String = when {
    !interval.excludesZero -> "no detectable difference"
    interval.upper < 0 -> "blend better"
    else -> "blend worse"
}
