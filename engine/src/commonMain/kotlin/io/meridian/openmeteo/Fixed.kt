package io.meridian.openmeteo

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.pow

private const val DECIMAL_BASE = 10.0
private const val ROUND_HALF = 0.5

/** Fixed-point decimal text without locale or platform dependence. NaN and infinities are written as text. */
internal fun fixed(value: Double, decimals: Int): String {
    if (value.isNaN()) return "NaN"
    if (value.isInfinite()) return if (value > 0) "inf" else "-inf"
    val scale = DECIMAL_BASE.pow(decimals)
    val scaled = floor(abs(value) * scale + ROUND_HALF).toLong()
    val whole = scaled / scale.toLong()
    val fraction = (scaled % scale.toLong()).toString().padStart(decimals, '0')
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    return if (decimals == 0) "$sign$whole" else "$sign$whole.$fraction"
}
