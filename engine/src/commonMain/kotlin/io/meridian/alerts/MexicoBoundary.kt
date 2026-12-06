package io.meridian.alerts

/**
 * "Inside Mexico" for alert coverage: Natural Earth's 1:10m country outline, simplified to
 * at most 1 km of error, plus a 5 km margin so coastal towns and islands are not misreported.
 * A bounding box would call San Diego covered.
 */
internal object MexicoBoundary {
    const val MARGIN_KM = 5.0
    private const val PAD_DEGREES = 0.06

    private class Ring(val points: List<Point>) {
        val minLat = points.minOf { it.lat }
        val maxLat = points.maxOf { it.lat }
        val minLon = points.minOf { it.lon }
        val maxLon = points.maxOf { it.lon }
    }

    private val rings: List<Ring> by lazy {
        MexicoBoundaryData.rings.map { encoded ->
            Ring(
                encoded.split(';').map {
                    val (lat, lon) = it.split(',')
                    Point(lat.toDouble(), lon.toDouble())
                },
            )
        }
    }

    fun contains(point: Point): Boolean = rings.any { ring ->
        near(point, ring) &&
            (Geometry.inRing(point, ring.points) || Geometry.distanceToRingKm(point, ring.points) <= MARGIN_KM)
    }

    /** The cheap bounding-box test, padded by about 5 km in degrees (generous at these latitudes). */
    private fun near(point: Point, ring: Ring): Boolean =
        point.lat in ring.minLat - PAD_DEGREES..ring.maxLat + PAD_DEGREES &&
            point.lon in ring.minLon - PAD_DEGREES..ring.maxLon + PAD_DEGREES
}
