package io.meridian.alerts

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MexicoBoundaryTest {
    private fun inside(lat: Double, lon: Double) = MexicoBoundary.contains(LatLon(lat, lon))

    @Test
    fun mexicanPlacesAreInside() {
        assertTrue(inside(19.4326, -99.1332)) // Mexico City
        assertTrue(inside(21.1619, -86.8515)) // Cancun
        assertTrue(inside(32.5149, -117.0382)) // Tijuana
        assertTrue(inside(20.4230, -86.9223)) // Cozumel, an island
        assertTrue(inside(23.2494, -106.4111)) // Mazatlan, coastal
        assertTrue(inside(22.8905, -109.9167)) // Cabo San Lucas
    }

    @Test
    fun neighbouringPlacesAreOutside() {
        assertFalse(inside(32.7157, -117.1611)) // San Diego
        assertFalse(inside(14.6349, -90.5069)) // Guatemala City
        assertFalse(inside(23.1136, -82.3666)) // Havana
        assertFalse(inside(29.4241, -98.4936)) // San Antonio
        assertFalse(inside(0.0, 0.0))
    }

    @Test
    fun aPointJustOffTheCoastIsStillCountedInside() {
        assertTrue(inside(20.64, -105.30)) // in the sea, about 3 km off Puerto Vallarta's shore
    }
}
