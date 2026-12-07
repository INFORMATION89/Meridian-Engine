package io.meridian.cli

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class Run(val code: Int, val out: String, val err: String)

internal fun runCli(vararg args: String): Run {
    val o = ByteArrayOutputStream()
    val e = ByteArrayOutputStream()
    val code = Cli.run(args.toList(), PrintStream(o, true, "UTF-8"), PrintStream(e, true, "UTF-8"))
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
        assertTrue(cases.size >= 11)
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
            val root = Json.parseToJsonElement(runCli(*case.drop(2).toTypedArray()).out).jsonObject
            assertEquals(if (case[0].startsWith("blend")) "meridian-cli/3" else "meridian-cli/2", root.getValue("schema").jsonPrimitive.content)
            val attribution = root.getValue("attribution").jsonObject
            assertEquals("https://open-meteo.com/", attribution.getValue("url").jsonPrimitive.content)
            assertEquals("CC BY 4.0", attribution.getValue("licence").jsonPrimitive.content)
            if (case[3].first().isLetter()) {
                assertEquals("Location data based on GeoNames (https://www.geonames.org)", root.getValue("locationAttribution").jsonPrimitive.content)
            }
        }
    }

    @Test
    fun onlyRequestedViewsAreShown() {
        val root = Json.parseToJsonElement(runCli("forecast", "19.43", "-99.13", "--daily", "--json", "--fixtures").out).jsonObject
        assertTrue("daily" in root && "current" !in root && "hourly" !in root)
    }

    @Test
    fun hoursAndDaysLimitRows() {
        val root = Json.parseToJsonElement(runCli("forecast", "19.43", "-99.13", "--hours", "2", "--days", "1", "--json", "--fixtures").out).jsonObject
        assertEquals(2, (root.getValue("hourly") as JsonArray).size)
        assertEquals(1, (root.getValue("daily") as JsonArray).size)
    }
}
