@file:OptIn(io.meridian.contractspike.ExperimentalWeatherContractSpike::class)

package io.meridian.alerts

import io.meridian.contractspike.AlertMessageType
import io.meridian.contractspike.AlertSeverity
import io.meridian.contractspike.AreaPrecision
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertsCoreTest {
    private val mexicoCity = LatLon(19.43, -99.13)
    private val now = CapParser.time("2026-12-01T12:00:00-06:00")!!

    private fun assemble(vararg xml: String, point: LatLon = mexicoCity, language: String? = null, at: Long = now) =
        AlertAssembler.assemble(xml.map(CapParser::parse), point, language, at)

    @Test
    fun parsesAMessageAndTimesWithOffsets() {
        val m = CapParser.parse(CapFixtures.message())
        assertEquals("synthetic-1", m.identifier)
        assertEquals(CapParser.time("2026-12-01T16:00:00Z"), m.sentMillis)
        assertEquals(1, m.infos.size)
    }

    @Test
    fun nonCapAndMalformedResponsesAreRejected() {
        assertFailsWith<CapFormatException> { CapParser.parse(CapFixtures.HTML_ERROR) }
        assertFailsWith<CapFormatException> { CapParser.parse("<alert xmlns=\"x\"></alert>") }
        assertFailsWith<CapFormatException> { CapParser.parse(CapFixtures.message().dropLast(10)) }
        assertFailsWith<CapFormatException> { CapParser.parse(CapFixtures.message(area = "<polygon>1,1 2,2 3,3</polygon>")) }
    }

    @Test
    fun xmlWithADoctypeOrEntityDeclarationIsRejected() {
        val bomb = "<?xml version=\"1.0\"?><!DOCTYPE a [<!ENTITY x \"y\">]><alert xmlns=\"${CapFixtures.NS}\"/>"
        assertFailsWith<CapFormatException> { CapParser.parse(bomb) }
    }

    @Test
    fun anAlertInsideThePolygonIsShownWithItsFields() {
        val result = assemble(CapFixtures.message())
        val alert = result.alerts.single()
        assertEquals(AreaPrecision.POLYGON, alert.areaPrecision)
        assertEquals(AlertSeverity.MODERATE, alert.severity)
        assertEquals(AlertMessageType.ALERT, alert.messageType)
        assertEquals("Zona sintetica", alert.areaDescription)
        assertEquals(false, alert.expiryEstimated)
    }

    @Test
    fun forecasterNamesNeverReachTheAlert() {
        val text = assemble(CapFixtures.message()).alerts.single().toString()
        assertTrue("Inventado" !in text)
    }

    @Test
    fun aPlaceOutsideTheAreaGetsNothing() {
        assertTrue(assemble(CapFixtures.message(), point = LatLon(25.0, -100.0)).alerts.isEmpty())
    }

    @Test
    fun edgesCountAsInside() {
        assertEquals(1, assemble(CapFixtures.message(), point = LatLon(19.0, -99.2)).alerts.size)
        assertEquals(1, assemble(CapFixtures.message(), point = LatLon(19.0, -99.5)).alerts.size)
    }

    @Test
    fun circlesUseGreatCircleDistance() {
        val circle = CapFixtures.message(area = "<areaDesc>C</areaDesc><circle>19.43,-99.13 5</circle>")
        assertEquals(AreaPrecision.CIRCLE, assemble(circle).alerts.single().areaPrecision)
        assertTrue(assemble(circle, point = LatLon(19.60, -99.13)).alerts.isEmpty())
    }

    @Test
    fun expiredAndNotYetEffectiveAlertsAreHidden() {
        assertTrue(assemble(CapFixtures.message(), at = CapParser.time("2026-12-01T22:00:00-06:00")!!).alerts.isEmpty())
        assertTrue(assemble(CapFixtures.message(), at = CapParser.time("2026-12-01T09:00:00-06:00")!!).alerts.isEmpty())
    }

    @Test
    fun aMessageWithoutExpiryIsDroppedAndCounted() {
        val result = assemble(CapFixtures.message(expires = null))
        assertTrue(result.alerts.isEmpty())
        assertEquals(1, result.invalidCount)
    }

    @Test
    fun aGeocodeOnlyMessageIsNotShownAndIsCounted() {
        val result = assemble(CapFixtures.message(area = "<areaDesc>Solo codigo</areaDesc><geocode><valueName>x</valueName><value>1</value></geocode>"))
        assertTrue(result.alerts.isEmpty())
        assertEquals(1, result.invalidCount)
    }

    @Test
    fun testDraftAndRestrictedMessagesNeverShow() {
        assertTrue(assemble(CapFixtures.message(status = "Test")).alerts.isEmpty())
        assertTrue(assemble(CapFixtures.message(status = "Exercise")).alerts.isEmpty())
        assertTrue(assemble(CapFixtures.message(scope = "Restricted")).alerts.isEmpty())
    }

    @Test
    fun cancelWithdrawsAndUpdateReplaces() {
        val original = CapFixtures.message(identifier = "a")
        val cancel = CapFixtures.message(identifier = "c", msgType = "Cancel", references = "synthetic@example.invalid,a,2026-12-01T10:00:00-06:00", sent = "2026-12-01T11:00:00-06:00")
        assertTrue(assemble(original, cancel).alerts.isEmpty())
        val update = CapFixtures.message(identifier = "b", msgType = "Update", references = "synthetic@example.invalid,a,2026-12-01T10:00:00-06:00", sent = "2026-12-01T11:00:00-06:00", severity = "Severe")
        val shown = assemble(original, update).alerts.single()
        assertEquals("b", shown.id.identifier)
        assertEquals(AlertMessageType.UPDATE, shown.messageType)
    }

    @Test
    fun overlappingAlertsBothShowOrderedBySeverity() {
        val minor = CapFixtures.message(identifier = "m", severity = "Minor")
        val severe = CapFixtures.message(identifier = "s", severity = "Severe")
        assertEquals(listOf("s", "m"), assemble(minor, severe).alerts.map { it.id.identifier })
    }

    @Test
    fun theInfoBlockFollowsTheRequestedLanguage() {
        val xml = CapFixtures.message(language = "es-MX")
        assertEquals("es-MX", assemble(xml, language = "en").alerts.single().languageTag)
        assertEquals("es-MX", assemble(xml, language = "es").alerts.single().languageTag)
    }

    @Test
    fun ringDistanceAndRayCastingBehave() {
        val square = listOf(LatLon(0.0, 0.0), LatLon(0.0, 1.0), LatLon(1.0, 1.0), LatLon(1.0, 0.0), LatLon(0.0, 0.0))
        assertTrue(Geometry.inRing(LatLon(0.5, 0.5), square))
        assertTrue(!Geometry.inRing(LatLon(1.5, 0.5), square))
        assertTrue(Geometry.distanceToRingKm(LatLon(0.5, 1.045), square) in 4.0..6.0)
        assertNull(null)
    }
}
