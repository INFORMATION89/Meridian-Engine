package io.meridian.alerts

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UsAlertRoutingTest {
    private fun routes(lat: Double, lon: Double) = UsAlertRouting.sources(Point(lat, lon))

    @Test
    fun usPlacesUseNws() {
        val places = mapOf(
            "Los Angeles" to Point(34.0522, -118.2437),
            "San Diego" to Point(32.7157, -117.1611),
            "Key West" to Point(24.5551, -81.7800),
            "Avalon" to Point(33.3428, -118.3280),
            "Honolulu" to Point(21.3099, -157.8581),
            "Anchorage" to Point(61.2181, -149.9003),
            "San Juan" to Point(18.4655, -66.1057),
            "Hagåtña" to Point(13.4757, 144.7489),
            "Pago Pago" to Point(-14.2756, -170.7020),
            "Saipan" to Point(15.1778, 145.7509),
            "Detroit" to Point(42.3314, -83.0458),
        )
        for ((name, point) in places) assertEquals(setOf(AlertRoute.NWS), UsAlertRouting.sources(point), name)
    }

    @Test
    fun borderPlacesUseBothSources() {
        val places = mapOf(
            "Tijuana" to Point(32.5149, -117.0382),
            "San Ysidro" to Point(32.5544, -117.0444),
            "El Paso" to Point(31.7619, -106.4850),
            "Ciudad Juárez" to Point(31.7380, -106.4870),
            "Mexicali" to Point(32.6245, -115.4523),
        )
        for ((name, point) in places) {
            assertEquals(setOf(AlertRoute.NWS, AlertRoute.SMN), UsAlertRouting.sources(point), name)
        }
    }

    @Test
    fun mexicoAndCanadaPlaces() {
        assertEquals(setOf(AlertRoute.SMN), routes(32.3333, -117.0628)) // Rosarito
        assertEquals(setOf(AlertRoute.SMN), routes(19.4326, -99.1332)) // Mexico City
        assertEquals(emptySet(), routes(42.3149, -83.0364)) // Windsor
        assertEquals(emptySet(), routes(43.0896, -79.0849)) // Niagara Falls, Ontario
        assertEquals(emptySet(), routes(43.6532, -79.3832)) // Toronto
        assertEquals(emptySet(), routes(0.0, 0.0))
        assertEquals(emptySet(), routes(Double.NaN, 0.0))
    }

    @Test
    fun coastalAndCanadianMarginsDiffer() {
        assertEquals(setOf(AlertRoute.NWS), routes(21.3000, -157.8800)) // Honolulu harbor
        assertEquals(setOf(AlertRoute.NWS), routes(48.9966, -110.0)) // Less than 1 km into Canada
        assertEquals(emptySet(), routes(49.0126, -110.0)) // More than 1 km into Canada
        assertEquals(setOf(AlertRoute.NWS), routes(25.76, -80.10)) // Off Miami Beach
        assertEquals(emptySet(), routes(25.76, -79.98)) // Beyond the coastal margin
        assertEquals(emptySet(), routes(42.3149, -83.0364)) // Windsor, over 1 km from border
        assertTrue(UsAlertRouting.isOnUsLand(Point(34.0522, -118.2437)))
        assertFalse(UsAlertRouting.isOnUsLand(Point(32.5149, -117.0382)))
        assertFalse(UsAlertRouting.isOnUsLand(Point(43.6532, -79.3832)))
    }
}
