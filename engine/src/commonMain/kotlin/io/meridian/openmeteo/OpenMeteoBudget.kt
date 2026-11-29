package io.meridian.openmeteo

/**
 * Per-engine request budget by weight (M1 spec section 7). Counts in memory only, over
 * sliding windows of one minute, one hour and one day. Never settable above the free limits.
 */
internal class OpenMeteoBudget(
    private val perMinute: Double = 10.0,
    private val perHour: Double = 100.0,
    private val perDay: Double = 1_000.0,
) {
    init {
        require(perMinute > 0 && perMinute <= FREE_PER_MINUTE) { "Budget per minute is above the free limit." }
        require(perHour > 0 && perHour <= FREE_PER_HOUR) { "Budget per hour is above the free limit." }
        require(perDay > 0 && perDay <= FREE_PER_DAY) { "Budget per day is above the free limit." }
    }

    private class Spent(val atMillis: Long, val weight: Double)

    private val spent = ArrayDeque<Spent>()

    /** Records [weight] and returns true if every window stays within its limit; otherwise records nothing. */
    fun tryAcquire(nowMillis: Long, weight: Double): Boolean {
        while (spent.isNotEmpty() && nowMillis - spent.first().atMillis >= DAY_MILLIS) spent.removeFirst()
        if (sum(nowMillis, DAY_MILLIS) + weight > perDay) return false
        if (sum(nowMillis, HOUR_MILLIS) + weight > perHour) return false
        if (sum(nowMillis, MINUTE_MILLIS) + weight > perMinute) return false
        spent.addLast(Spent(nowMillis, weight))
        return true
    }

    private fun sum(nowMillis: Long, windowMillis: Long): Double =
        spent.filter { nowMillis - it.atMillis < windowMillis }.sumOf { it.weight }

    companion object {
        const val FREE_PER_MINUTE = 600.0
        const val FREE_PER_HOUR = 5_000.0
        const val FREE_PER_DAY = 10_000.0
        private const val MINUTE_MILLIS = 60_000L
        private const val HOUR_MILLIS = 3_600_000L
        private const val DAY_MILLIS = 86_400_000L
    }
}
