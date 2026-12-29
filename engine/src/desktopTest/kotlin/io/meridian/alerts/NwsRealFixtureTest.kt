package io.meridian.alerts

import io.meridian.AreaPrecision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Instant

/** Recorded NWS features from resources/nws, wrapped as point-query collections. */
class NwsRealFixtureTest {
    private fun page(name: String): NwsAlertPage {
        val feature = (NwsRealFixtureTest::class.java.getResourceAsStream("/nws/$name")
            ?: error("Missing fixture $name")).readBytes().decodeToString()
        return NwsAlertParser.parse("""{"type":"FeatureCollection","features":[$feature]}""")
    }

    @Test
    fun recordedFeaturesMapShapeAndEndIndependently() {
        val polygon = page("polygon.json").alerts.single()
        assertEquals(AreaPrecision.POLYGON, polygon.areaPrecision)
        assertEquals("Flood Warning", polygon.event)
        assertEquals(Instant.parse("2026-12-30T21:00:00Z").toEpochMilliseconds(), polygon.endsAtEpochMillis)
        val zone = page("zone-only.json").alerts.single()
        assertEquals(AreaPrecision.REGION_CODE_ONLY, zone.areaPrecision)
        assertEquals("Fairbanks Metro Area", zone.areaDescription)
        val noEnd = page("no-end.json").alerts.single()
        assertEquals(null, noEnd.endsAtEpochMillis)
        val update = page("update-with-references.json")
        assertNotNull(update.alerts.singleOrNull())
    }
}
