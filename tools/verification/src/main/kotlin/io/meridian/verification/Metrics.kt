package io.meridian.verification

import kotlin.math.abs
import kotlin.random.Random

const val RESAMPLES = 2000
const val SEED = 20261214
/** Run dates per moving block: neighbouring runs share valid times and the weather persists for days. */
const val BLOCK_DAYS = 7
private const val TAIL = 0.025

class Interval(val lower: Double, val upper: Double) {
    val excludesZero: Boolean get() = lower > 0 || upper < 0
}

/** MAE and bias per method, and MAE(blend) - MAE(model) with its moving-block interval, on identical samples. */
class Score(val n: Int, val days: Int, val mae: DoubleArray, val bias: DoubleArray, val difference: DoubleArray, val interval: List<Interval>)

fun score(samples: List<Sample>, block: Int = BLOCK_DAYS, resamples: Int = RESAMPLES, seed: Int = SEED): Score? {
    if (samples.isEmpty()) return null
    val blend = METHODS.lastIndex
    val mae = DoubleArray(METHODS.size) { m -> samples.sumOf { abs(it.error(m)) } / samples.size }
    val bias = DoubleArray(METHODS.size) { m -> samples.sumOf { it.error(m) } / samples.size }
    // Per run date, in order: the sums of |error(blend)| - |error(model)| and the sample count.
    val days = samples.groupBy { it.run }.toSortedMap().values.map { day ->
        DoubleArray(blend) { m -> day.sumOf { abs(it.error(blend)) - abs(it.error(m)) } } to day.size
    }
    val random = Random(seed)
    // Overlapping runs of consecutive dates, drawn until there are as many dates as in the sample.
    val length = minOf(block, days.size)
    val draws = Array(blend) { DoubleArray(resamples) }
    repeat(resamples) { r ->
        val sums = DoubleArray(blend)
        var count = 0
        var drawn = 0
        while (drawn < days.size) {
            val start = random.nextInt(days.size - length + 1)
            for (day in start until start + minOf(length, days.size - drawn)) {
                val (difference, n) = days[day]
                for (m in 0 until blend) sums[m] += difference[m]
                count += n
                drawn++
            }
        }
        for (m in 0 until blend) draws[m][r] = sums[m] / count
    }
    val interval = (0 until blend).map { m ->
        val sorted = draws[m].sortedArray()
        Interval(sorted[(TAIL * (resamples - 1)).toInt()], sorted[((1 - TAIL) * (resamples - 1)).toInt()])
    }
    return Score(samples.size, days.size, mae, bias, DoubleArray(blend) { mae[blend] - mae[it] }, interval)
}

fun verdict(interval: Interval): String = when {
    !interval.excludesZero -> "no detectable difference"
    interval.upper < 0 -> "blend better"
    else -> "blend worse"
}
