package io.meridian.alerts

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos

internal enum class AlertRoute { SMN, NWS }

internal object UsAlertRouting {
    private const val COAST_MARGIN_KM = 5.0
    private const val MEXICO_BORDER_MARGIN_KM = 5.0
    private const val CANADA_BORDER_MARGIN_KM = 1.0
    private const val KM_PER_DEGREE = 111.195
    private const val HALF_TURN_DEGREES = 180.0
    private const val FULL_TURN_DEGREES = 360.0
    private const val MAX_LATITUDE_DEGREES = 90.0
    private const val MIN_LONGITUDE_SCALE = 0.000001

    private class Path(val points: List<Point>) {
        private val minLat = points.minOf { it.lat }
        private val maxLat = points.maxOf { it.lat }
        private val minLon = points.minOf { it.lon }
        private val maxLon = points.maxOf { it.lon }

        fun adjusted(point: Point): Point {
            val center = (minLon + maxLon) / 2
            val lon = when {
                point.lon - center > HALF_TURN_DEGREES -> point.lon - FULL_TURN_DEGREES
                point.lon - center < -HALF_TURN_DEGREES -> point.lon + FULL_TURN_DEGREES
                else -> point.lon
            }
            return if (lon == point.lon) point else Point(point.lat, lon)
        }

        fun near(point: Point, distanceKm: Double): Boolean {
            val p = adjusted(point)
            val latPad = distanceKm / KM_PER_DEGREE
            val lonPad = (latPad / abs(cos(p.lat * PI / HALF_TURN_DEGREES)).coerceAtLeast(MIN_LONGITUDE_SCALE)).coerceAtMost(HALF_TURN_DEGREES)
            return p.lat in (minLat - latPad)..(maxLat + latPad) &&
                p.lon in (minLon - lonPad)..(maxLon + lonPad)
        }

        fun within(point: Point, distanceKm: Double): Boolean =
            near(point, distanceKm) && Geometry.distanceToRingKm(adjusted(point), points) <= distanceKm
    }

    private class Ring(val land: Path, val coasts: List<Path>, val borders: List<Pair<UsBoundaryData.Country, Path>>)

    private val rings: List<Ring> by lazy {
        UsBoundaryData.rings.mapIndexed { index, encoded ->
            val points = encoded.split(';').map {
                val (lat, lon) = it.split(',')
                Point(lat.toDouble(), lon.toDouble())
            }
            val ranges = UsBoundaryData.borders[index].orEmpty()
            val borders = ranges.map { it.country to Path(points.subList(it.first, it.last + 1)) }
            val coasts = mutableListOf<Path>()
            var start = 0
            for (range in ranges) {
                if (start < range.first) coasts.add(Path(points.subList(start, range.first + 1)))
                start = range.last
            }
            if (start < points.lastIndex) coasts.add(Path(points.subList(start, points.size)))
            Ring(Path(points), coasts, borders)
        }
    }

    fun sources(point: Point): Set<AlertRoute> {
        if (!valid(point)) return emptySet()
        if (isNearMexicoBorder(point)) return setOf(AlertRoute.NWS, AlertRoute.SMN)
        if (isOnUsLand(point)) return setOf(AlertRoute.NWS)
        if (MexicoBoundary.contains(point)) return setOf(AlertRoute.SMN)
        return if (isWithinUsMargin(point)) setOf(AlertRoute.NWS) else emptySet()
    }

    private fun isNearMexicoBorder(point: Point): Boolean = rings.any { ring ->
        ring.borders.any { (country, path) ->
            country == UsBoundaryData.Country.MEXICO && path.within(point, MEXICO_BORDER_MARGIN_KM)
        }
    }

    private fun isWithinUsMargin(point: Point): Boolean = rings.any { ring ->
        ring.coasts.any { it.within(point, COAST_MARGIN_KM) } ||
            ring.borders.any { (country, path) ->
                val margin = when (country) {
                    UsBoundaryData.Country.CANADA -> CANADA_BORDER_MARGIN_KM
                    UsBoundaryData.Country.MEXICO -> MEXICO_BORDER_MARGIN_KM
                }
                path.within(point, margin)
            }
    }

    fun isOnUsLand(point: Point): Boolean = valid(point) && rings.any { ring ->
        ring.land.near(point, 0.0) && Geometry.inRing(ring.land.adjusted(point), ring.land.points)
    }

    private fun valid(point: Point): Boolean =
        point.lat in -MAX_LATITUDE_DEGREES..MAX_LATITUDE_DEGREES &&
            point.lon in -HALF_TURN_DEGREES..HALF_TURN_DEGREES
}
