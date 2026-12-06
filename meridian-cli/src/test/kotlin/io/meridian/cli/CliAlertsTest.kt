package io.meridian.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class CliAlertsTest {
    @Test
    fun parsesOptions() {
        val c = Args.parse(listOf("alerts", "--lat", "19.43", "--lon=-99.13", "--lang", "es-MX", "--summary")) as Command.Alerts
        assertEquals(19.43, c.latitude)
        assertEquals(-99.13, c.longitude)
        assertEquals("es-MX", c.languageTag)
        assertTrue(c.summary)
        assertEquals(15, c.timeoutSeconds)
    }

    @Test
    fun usageErrorsExitTwoWithOneLine() {
        val bad = listOf(
            arrayOf("alerts"), arrayOf("alerts", "--lat", "19"), arrayOf("alerts", "--lon", "-99"),
            arrayOf("alerts", "--lat", "91", "--lon", "0"), arrayOf("alerts", "--lat", "x", "--lon", "0"),
            arrayOf("alerts", "--lat", "1", "--lon", "2", "--lang", "not a tag"),
            arrayOf("alerts", "--lat", "1", "--lon", "2", "--timeout", "0"),
            arrayOf("alerts", "--lat", "1", "--lon", "2", "--bogus"), arrayOf("alerts", "19.43", "-99.13"),
            arrayOf("alerts", "--lat"),
        )
        for (args in bad) {
            val run = runCli(*args)
            assertEquals(2, run.code, args.joinToString(" "))
            assertEquals("", run.out)
            assertEquals(1, run.err.trim().lines().size, run.err)
        }
        assertFailsWith<UsageException> { Args.parse(listOf("alerts", "--lat", "1")) }
        assertIs<Command.Help>(Args.parse(listOf("alerts", "--help")))
    }

    @Test
    fun mexicoCityFixtureListsTheAlertAndCredit() {
        val run = runCli("alerts", "--lat", "19.43", "--lon", "-99.13", "--fixtures")
        assertEquals(0, run.code, run.err)
        for (part in listOf(
            "Coverage: covered", "Alerts: 1", "Aviso de lluvias (muestra)", "Severity: moderate", "Urgency: expected",
            "Area: Zona de muestra", "Effective: 2023-11-14T21:00:00Z", "Expires: 2023-11-15T06:00:00Z",
            "Headline: Lluvias de muestra", "Servicio Meteorológico Nacional", "CC BY 4.0",
        )) assertTrue(part in run.out, "missing \"$part\" in:\n${run.out}")
        assertEquals("", run.err)
    }

    @Test
    fun sanDiegoIsNotCoveredAndExitsZero() {
        val run = runCli("alerts", "--lat", "32.72", "--lon", "-117.16", "--fixtures")
        assertEquals(0, run.code, run.err)
        assertTrue("Coverage: not_covered" in run.out && "Alerts:" !in run.out)
        assertTrue("Servicio Meteorológico Nacional" in run.out)
    }

    @Test
    fun summaryHasNoAlertText() {
        val run = runCli("alerts", "--lat", "19.43", "--lon", "-99.13", "--fixtures", "--summary")
        assertEquals(0, run.code, run.err)
        assertEquals("coverage=covered alerts=1 problems=none\n", run.out)
    }
}
