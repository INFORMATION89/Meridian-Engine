package io.meridian.alerts

import io.meridian.AlertMessageType
import io.meridian.AlertSeverity
import io.meridian.AreaPrecision
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class NwsAlertParserTest {
    private fun feature(
        id: String = "one",
        status: String = "Actual",
        scope: String = "Public",
        type: String = "Alert",
        expires: String? = "2026-12-28T18:00:00Z",
        effective: String? = "2026-12-28T12:00:00Z",
        ends: String? = null,
        reference: String? = null,
        polygon: Boolean = false,
        severity: String = "Severe",
    ): JsonObject = buildJsonObject {
        put("type", "Feature")
        put("geometry", if (polygon) Json.parseToJsonElement("""{"type":"Polygon","coordinates":[[[1,2],[2,2],[2,3],[1,2]]]}""") else kotlinx.serialization.json.JsonNull)
        put("properties", buildJsonObject {
            put("id", id)
            put("sender", "nws")
            put("senderName", "NWS")
            put("status", status)
            put("scope", scope)
            put("messageType", type)
            put("event", "  Flood Warning  ")
            put("headline", "Headline\nsecond line")
            put("description", "  Text\nunchanged  ")
            put("instruction", "Take care. ")
            put("areaDesc", " Area; Zone ")
            put("language", "en-US")
            put("category", "Met")
            put("severity", severity)
            put("urgency", "Immediate")
            put("certainty", "Likely")
            put("sent", "2026-12-28T07:00:00-05:00")
            if (effective != null) put("effective", effective)
            if (expires != null) put("expires", expires)
            if (ends != null) put("ends", ends)
            if (reference != null) put("references", JsonArray(listOf(buildJsonObject {
                put("sender", "nws")
                put("identifier", reference)
            })))
            put("parameters", buildJsonObject { put("secret", "ignored") })
        })
    }

    private fun page(vararg features: JsonObject): NwsAlertPage =
        NwsAlertParser.parse("""{"type":"FeatureCollection","features":${JsonArray(features.toList())}}""")

    private fun instant(text: String): Long = Instant.parse(text).toEpochMilliseconds()

    @Test
    fun mapsTextTimesAndShapeWithoutChangingTheSource() {
        val result = page(feature(polygon = true, ends = "2026-12-30T00:00:00Z"))
        val alert = result.alerts.single()
        assertEquals(0, result.invalidCount)
        assertEquals("  Flood Warning  ", alert.event)
        assertEquals("Headline\nsecond line", alert.headline)
        assertEquals("  Text\nunchanged  ", alert.description)
        assertEquals("Take care. ", alert.instruction)
        assertEquals(" Area; Zone ", alert.areaDescription)
        assertEquals("en-US", alert.languageTag)
        assertEquals(AreaPrecision.POLYGON, alert.areaPrecision)
        assertEquals(instant("2026-12-28T12:00:00Z"), alert.sentAtEpochMillis)
        assertEquals(instant("2026-12-30T00:00:00Z"), alert.endsAtEpochMillis)
        assertEquals(listOf("NWS"), alert.routes)
    }

    @Test
    fun cachedSelectionUsesEffectiveAndExpiryNotEventEnd() {
        val page = page(feature(effective = null, ends = "2026-12-28T13:00:00Z"))
        val start = instant("2026-12-28T12:00:00Z")
        val expiry = instant("2026-12-28T18:00:00Z")
        assertTrue(page.activeAt(start - 1).isEmpty())
        assertEquals(AreaPrecision.REGION_CODE_ONLY, page.activeAt(start).single().areaPrecision)
        assertEquals(1, page.activeAt(expiry - 1).size)
        assertTrue(page.activeAt(expiry).isEmpty())
        assertNull(page(feature()).alerts.single().endsAtEpochMillis)
    }

    @Test
    fun updatesAndCancelsWithdrawOnlyTheirReferences() {
        val result = page(
            feature("old"),
            feature("new", type = "Update", reference = "old"),
            feature("cancelled"),
            feature("cancel", type = "Cancel", reference = "cancelled"),
            feature("test", status = "Test", reference = "new", type = "Update"),
            feature("private", scope = "Private"),
            feature("draft", status = "Draft"),
        )
        assertEquals(0, result.invalidCount)
        val alert = result.alerts.single()
        assertEquals("new", alert.id.identifier)
        assertEquals(AlertMessageType.UPDATE, alert.messageType)
    }

    @Test
    fun malformedEntriesAreCountedAndFilteredIndependently() {
        val result = page(
            feature("bad", expires = null),
            feature("bad-time", expires = "not a time"),
            feature("test", status = "Test"),
            feature("exercise", status = "Exercise"),
            feature("other", type = "Ack"),
            feature("good"),
        )
        assertEquals(2, result.invalidCount)
        assertEquals("good", result.alerts.single().id.identifier)
    }

    @Test
    fun badDocumentsFailAndEmptyCollectionsSucceed() {
        for (text in listOf("<html>error</html>", "{}", """{"type":"Feature","features":[]}""", """{"type":"FeatureCollection","features":null}""")) {
            assertFailsWith<NwsFormatException> { NwsAlertParser.parse(text) }
        }
        assertTrue(page().alerts.isEmpty())
        val mixed = NwsAlertParser.parse("""{"type":"FeatureCollection","features":[null,1,{}]}""")
        assertEquals(3, mixed.invalidCount)
    }

    @Test
    fun ordersBySeverityThenUrgencyAndDeduplicatesIds() {
        val result = page(feature("minor", severity = "Minor"), feature("severe"), feature("severe"))
        assertEquals(listOf("severe", "minor"), result.alerts.map { it.id.identifier })
        assertEquals(AlertSeverity.SEVERE, result.alerts.first().severity)
    }
}
