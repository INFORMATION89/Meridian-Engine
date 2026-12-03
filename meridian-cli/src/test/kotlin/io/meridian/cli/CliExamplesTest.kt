package io.meridian.cli

import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class Run(val code: Int, val out: String, val err: String)

internal fun runCli(vararg args: String, geocoder: Geocoder? = null): Run {
    val o = ByteArrayOutputStream()
    val e = ByteArrayOutputStream()
    val code = Cli.run(args.toList(), PrintStream(o, true, "UTF-8"), PrintStream(e, true, "UTF-8"), geocoder)
    return Run(code, o.toString("UTF-8"), e.toString("UTF-8"))
}

internal fun resource(path: String): String =
    (Run::class.java.getResourceAsStream(path) ?: error("missing resource $path")).readBytes().toString(Charsets.UTF_8)

class CliExamplesTest {
    private val cases = resource("/examples/cases.txt").lines()
        .filter { it.isNotBlank() && !it.startsWith("#") }
        .map { it.split(";") }

    @Test
    fun everyRecordedExampleMatches() {
        assertTrue(cases.size >= 8)
        for (case in cases) {
            val expected = resource("/examples/${case[0]}")
            val run = runCli(*case.drop(2).toTypedArray())
            assertEquals(case[1].toInt(), run.code, "exit code for ${case[0]}: ${run.err}")
            if (case[0].endsWith(".stderr")) {
                assertEquals("", run.out, "stdout for ${case[0]}")
                assertEquals(expected, run.err.replace("\r\n", "\n"), "stderr for ${case[0]}")
            } else {
                assertEquals(expected, run.out, "stdout for ${case[0]}")
            }
        }
    }

    @Test
    fun textOutputEndsWithWeatherCredit() {
        for (case in cases.filter { it[0].endsWith(".txt") }) {
            val out = runCli(*case.drop(2).toTypedArray()).out
            assertTrue(out.trimEnd().lines().last().startsWith("Weather data by Open-Meteo.com (https://open-meteo.com/)"))
            assertTrue("CC BY 4.0" in out && "Units converted by Meridian" in out)
        }
    }

    @Test
    fun jsonOutputCarriesSchemaAndCredit() {
        for (case in cases.filter { it[0].endsWith(".json") }) {
            val root = Json.parse(runCli(*case.drop(2).toTypedArray()).out) as Map<*, *>
            assertEquals("meridian-cli/1", root["schema"])
            val attribution = root["attribution"] as Map<*, *>
            assertEquals("https://open-meteo.com/", attribution["url"])
            assertEquals("CC BY 4.0", attribution["licence"])
            if (case[3].first().isLetter()) {
                assertEquals("Location data based on GeoNames (https://www.geonames.org)", root["locationAttribution"])
            }
        }
    }

    @Test
    fun onlyRequestedViewsAreShown() {
        val root = Json.parse(runCli("forecast", "19.43", "-99.13", "--daily", "--json", "--fixtures").out) as Map<*, *>
        assertTrue("daily" in root && "current" !in root && "hourly" !in root)
    }

    @Test
    fun hoursAndDaysLimitRows() {
        val root = Json.parse(runCli("forecast", "19.43", "-99.13", "--hours", "2", "--days", "1", "--json", "--fixtures").out) as Map<*, *>
        assertEquals(2, (root["hourly"] as List<*>).size)
        assertEquals(1, (root["daily"] as List<*>).size)
    }
}
