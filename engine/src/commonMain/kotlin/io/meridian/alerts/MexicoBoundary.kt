package io.meridian.alerts

/**
 * "Inside Mexico" for alert coverage: Natural Earth's 1:10m country outline, simplified to
 * at most 1 km of error, plus a 5 km margin so coastal towns and islands are not misreported.
 * A bounding box would call San Diego covered.
 */
internal object MexicoBoundary {
    const val MARGIN_KM = 5.0

    private class Ring(val points: List<LatLon>) {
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
                    LatLon(lat.toDouble(), lon.toDouble())
                },
            )
        }
    }

    fun contains(point: LatLon): Boolean {
        // About 5 km of margin expressed in degrees (generous at these latitudes) for the cheap test.
        val pad = 0.06
        for (ring in rings) {
            if (point.lat < ring.minLat - pad || point.lat > ring.maxLat + pad ||
                point.lon < ring.minLon - pad || point.lon > ring.maxLon + pad
            ) {
                continue
            }
            if (Geometry.inRing(point, ring.points)) return true
            if (Geometry.distanceToRingKm(point, ring.points) <= MARGIN_KM) return true
        }
        return false
    }
}
