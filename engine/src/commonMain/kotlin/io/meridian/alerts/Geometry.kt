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
    private const val KM_PER_DEGREE = 111.195
    private const val RADIANS_PER_DEGREE = PI / 180
    private const val MIN_RING_POINTS = 4
    private const val EDGE_TOLERANCE = 1e-12
    private const val CIRCLE_TOLERANCE_KM = 1e-9

    /**
     * Ray casting on latitude/longitude as a plane, with points on an edge or vertex counted as
     * inside (no buffer). Adequate for alert areas, which are far smaller than a hemisphere and
     * do not cross the antimeridian in Mexico.
     */
    fun inRing(point: Point, ring: List<Point>): Boolean {
        if (ring.size < MIN_RING_POINTS) return false
        var inside = false
        var j = ring.size - 1
        for (k in ring.indices) {
            val a = ring[k]
            val b = ring[j]
            if (onSegment(point, a, b)) return true
            if (crossesRay(point, a, b)) inside = !inside
            j = k
        }
        return inside
    }

    /** Whether the edge a-b crosses the horizontal ray from [p] towards increasing longitude. */
    private fun crossesRay(p: Point, a: Point, b: Point): Boolean {
        if ((a.lat > p.lat) == (b.lat > p.lat)) return false
        return p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon
    }

    private fun onSegment(p: Point, a: Point, b: Point): Boolean {
        val cross = (b.lat - a.lat) * (p.lon - a.lon) - (b.lon - a.lon) * (p.lat - a.lat)
        if (kotlin.math.abs(cross) > EDGE_TOLERANCE) return false
        return within(p.lat, a.lat, b.lat) && within(p.lon, a.lon, b.lon)
    }

    private fun within(v: Double, a: Double, b: Double): Boolean =
        v >= min(a, b) - EDGE_TOLERANCE && v <= maxOf(a, b) + EDGE_TOLERANCE

    fun greatCircleKm(a: Point, b: Point): Double {
        val p1 = a.lat * RADIANS_PER_DEGREE
        val p2 = b.lat * RADIANS_PER_DEGREE
        val dp = p2 - p1
        val dl = (b.lon - a.lon) * RADIANS_PER_DEGREE
        val h = sin(dp / 2) * sin(dp / 2) + cos(p1) * cos(p2) * sin(dl / 2) * sin(dl / 2)
        return 2 * EARTH_RADIUS_KM * asin(min(1.0, sqrt(h)))
    }

    /** Edges count as inside. */
    fun inCircle(point: Point, center: Point, radiusKm: Double): Boolean =
        greatCircleKm(point, center) <= radiusKm + CIRCLE_TOLERANCE_KM

    /** Distance in km from [point] to the nearest point of the ring's boundary (local flat approximation). */
    fun distanceToRingKm(point: Point, ring: List<Point>): Double {
        var best = Double.MAX_VALUE
        val kmPerDegLat = KM_PER_DEGREE
        val kmPerDegLon = KM_PER_DEGREE * cos(point.lat * RADIANS_PER_DEGREE)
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
