@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.alerts

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import kotlin.test.Test
import io.meridian.contractspike.AlertSeverity
import io.meridian.contractspike.AlertUrgency
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Parser tests on a real, redacted SMN feed and message (see resources/smn/PROVENANCE.md). Offline. */
class SmnRealFixtureTest {
    private fun resource(name: String): String =
        (SmnRealFixtureTest::class.java.getResourceAsStream("/smn/$name") ?: error("missing $name")).readBytes().decodeToString()

    @Test
    fun realFeedParses() {
        val root = MiniXml.parse(resource("cap.php.xml"))
        assertEquals("feed", root.name)
        val entries = root.all("entry")
        assertEquals(5, entries.size)
        for (entry in entries) {
            val link = entry.all("link").single { it.attributes["type"] == "application/cap+xml" }
            assertTrue(link.attributes.getValue("href").startsWith("https://smn.conagua.gob.mx/tools/PHP/feedsmn/FILES/xml_cap/"))
            assertNotNull(CapParser.time(entry.textOf("updated")!!))
        }
        assertEquals("Avisos del SMN", root.textOf("title"))
    }

    @Test
    fun realMessageParses() {
        val m = CapParser.parse(resource("newest_cap.xml"))
        assertEquals("avisossmn-lluvias--507", m.identifier)
        assertEquals("smn.conagua.gob.mx", m.sender)
        val info = m.infos.single()
        assertEquals("es-MX", info.language)
        assertEquals("Aviso de Lluvias", info.event)
        assertEquals(AlertSeverity.MODERATE, info.severity)
        assertEquals(AlertUrgency.FUTURE, info.urgency)
        assertEquals(CapParser.time("2026-12-03T07:30:00-06:00"), info.expiresMillis)
        assertEquals("SON", info.areas.single().description)
        assertEquals(1, info.areas.single().polygons.size)
    }

    @Test
    fun realMessageBecomesAnOfficialAlertInsideItsAreaOnly() {
        val m = CapParser.parse(resource("newest_cap.xml"))
        val now = CapParser.time("2026-12-02T12:00:00-06:00")!!
        val inSonora = AlertAssembler.assemble(listOf(m), LatLon(29.5, -110.8), null, now)
        val mexicoCity = AlertAssembler.assemble(listOf(m), LatLon(19.43, -99.13), null, now)
        assertEquals(1, inSonora.alerts.size)
        assertEquals(0, mexicoCity.alerts.size)
        assertEquals("Aviso de Lluvias", inSonora.alerts.single().event)
    }
}
