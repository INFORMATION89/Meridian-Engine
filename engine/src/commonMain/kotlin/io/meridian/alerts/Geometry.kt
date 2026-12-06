package io.meridian.alerts

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A point is (latitude, longitude) in degrees. Rings are closed lists of such points. */
internal class Point(val lat: Double, val lon: Double)

internal object Geometry {
    private const val EARTH_RADIUS_KM = 6371.0088

    /**
     * Ray casting on latitude/longitude as a plane, with points on an edge or vertex counted as
     * inside (no buffer). Adequate for alert areas, which are far smaller than a hemisphere and
     * do not cross the antimeridian in Mexico.
     */
    @Suppress("NestedBlockDepth", "MagicNumber") // Ray casting; 4 is the smallest closed ring.
    fun inRing(point: Point, ring: List<Point>): Boolean {
        if (ring.size < 4) return false
        var inside = false
        var j = ring.size - 1
        for (k in ring.indices) {
            val a = ring[k]
            val b = ring[j]
            if (onSegment(point, a, b)) return true
            if ((a.lat > point.lat) != (b.lat > point.lat)) {
                val crossLon = (b.lon - a.lon) * (point.lat - a.lat) / (b.lat - a.lat) + a.lon
                if (point.lon < crossLon) inside = !inside
            }
            j = k
        }
        return inside
    }

    @Suppress("MagicNumber") // Floating-point tolerance.
    private fun onSegment(p: Point, a: Point, b: Point): Boolean {
        val cross = (b.lat - a.lat) * (p.lon - a.lon) - (b.lon - a.lon) * (p.lat - a.lat)
        if (kotlin.math.abs(cross) > 1e-12) return false
        return p.lat >= min(a.lat, b.lat) - 1e-12 && p.lat <= maxOf(a.lat, b.lat) + 1e-12 &&
            p.lon >= min(a.lon, b.lon) - 1e-12 && p.lon <= maxOf(a.lon, b.lon) + 1e-12
    }

    @Suppress("MagicNumber") // Degrees to radians.
    fun greatCircleKm(a: Point, b: Point): Double {
        val p1 = a.lat * PI / 180
        val p2 = b.lat * PI / 180
        val dp = p2 - p1
        val dl = (b.lon - a.lon) * PI / 180
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * EARTH_RADIUS_KM * asin(min(1.0, sqrt(h)))
    }

    /** Edges count as inside. */
    @Suppress("MagicNumber") // Floating-point tolerance.
    fun inCircle(point: Point, center: Point, radiusKm: Double): Boolean =
        greatCircleKm(point, center) <= radiusKm + 1e-9

    /** Distance in km from [point] to the nearest point of the ring's boundary (local flat approximation). */
    @Suppress("MagicNumber") // Kilometres per degree.
    fun distanceToRingKm(point: Point, ring: List<Point>): Double {
        var best = Double.MAX_VALUE
        val kmPerDegLat = 111.195
        val kmPerDegLon = 111.195 * cos(point.lat * PI / 180)
        for (k in 0 until ring.size - 1) {
            val ax = (ring[k].lon - point.lon) * kmPerDegLon
            val ay = (ring[k].lat - point.lat) * kmPerDegLat
            val bx = (ring[k + 1].lon - point.lon) * kmPerDegLon
            val by = (ring[k + 1].lat - point.lat) * kmPerDegLat
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else ((-ax) * dx + (-ay) * dy) / len2
            val c = t.coerceIn(0.0, 1.0)
            val px = ax + c * dx
            val py = ay + c * dy
            best = min(best, sqrt(px * px + py * py))
        }
        return best
    }
}
