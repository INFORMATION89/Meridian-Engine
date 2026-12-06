@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.alerts

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import kotlin.test.Test
import kotlin.test.assertEquals

/** Parser tests on a real, redacted SMN feed and message (see resources/smn/PROVENANCE.md). Offline. */
class SmnRealFixtureTest {
    private fun resource(name: String): String =
        (SmnRealFixtureTest::class.java.getResourceAsStream("/smn/$name") ?: error("missing $name")).readBytes().decodeToString()

    @Test
    fun realFeedParses() {
        val root = MiniXml.parse(resource("cap.php.xml"))
        assertEquals("feed", root.name)
        assertEquals(5, root.all("entry").size)
    }

    @Test
    fun realMessageParses() {
        val m = CapParser.parse(resource("newest_cap.xml"))
        assertEquals("avisossmn-lluvias--507", m.identifier)
    }
}
