package io.meridian.cli

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CliBehaviourTest {
    private fun usage(vararg args: String) = assertFailsWith<UsageException> { Args.parse(args.toList()) }

    @Test
    fun helpAndVersionExitZeroWithCredit() {
        val help = runCli("--help")
        assertEquals(0, help.code)
        assertTrue("Exit codes" in help.out && "Open-Meteo.com" in help.out)
        val version = runCli("--version")
        assertEquals(0, version.code)
        assertTrue(version.out.startsWith("meridian ") && "Open-Meteo.com" in version.out)
    }

    @Test
    fun usageErrorsExitTwoWithOneLineOnStderr() {
        val bad = listOf(
            arrayOf<String>(), arrayOf("nonsense"), arrayOf("forecast"), arrayOf("forecast", "19.43"),
            arrayOf("forecast", "91", "0"), arrayOf("forecast", "0", "181"),
            arrayOf("forecast", "1", "2", "--hours", "49"), arrayOf("forecast", "1", "2", "--hours", "0"),
            arrayOf("forecast", "1", "2", "--days", "11"), arrayOf("forecast", "1", "2", "--timeout", "61"),
            arrayOf("forecast", "1", "2", "--units", "kelvin"), arrayOf("forecast", "1", "2", "--bogus"),
            arrayOf("forecast", "1", "2", "3"),
        )
        for (args in bad) {
            val run = runCli(*args)
            assertEquals(2, run.code, args.joinToString(" "))
            assertEquals("", run.out)
            assertEquals(1, run.err.trim().lines().size, run.err)
        }
    }

    @Test
    fun parsesOptionsAndNegativeCoordinates() {
        val c = Args.parse(listOf("forecast", "-33.87", "151.21", "--hours=12", "--units", "imperial", "--hourly", "--json")) as Command.Forecast
        val p = c.place as Place.Coordinates
        assertEquals(-33.87, p.latitude)
        assertEquals(151.21, p.longitude)
        assertEquals(12, c.hours)
        assertEquals(Units.IMPERIAL, c.units)
        assertEquals(setOf(View.HOURLY), c.views)
        assertTrue(c.json)
        assertEquals(10, c.days)
        assertEquals(15, c.timeoutSeconds)
        usage("forecast", "1")
    }

    @Test
    fun placeNotFoundExitsThree() {
        val run = runCli("forecast", "Nowhereville", "--fixtures")
        assertEquals(3, run.code)
        assertEquals("", run.out)
        assertTrue("No place found" in run.err)
    }

    @Test
    fun ambiguousPlaceExitsThreeAndListsCandidates() {
        val run = runCli("forecast", "Springfield", "--fixtures")
        assertEquals(3, run.code)
        assertTrue("Illinois" in run.err && "Missouri" in run.err)
    }

    @Test
    fun geocodingFailuresMapToExitCodes() {
        assertEquals(5, runCli("forecast", "Paris", "--fixtures", geocoder = Geocoder { _, _ -> GeoLookup.RateLimited }).code)
        assertEquals(4, runCli("forecast", "Paris", "--fixtures", geocoder = Geocoder { _, _ -> GeoLookup.Unavailable }).code)
    }

    @Test
    fun conversions() {
        assertEquals(64.4, Conversions.convert(Kind.TEMPERATURE, 18.0, Units.IMPERIAL), 1e-9)
        assertEquals(9.0, Conversions.convert(Kind.SPEED, 2.5, Units.METRIC), 1e-9)
        assertEquals(40.0, Conversions.convert(Kind.PERCENT, 0.4, Units.METRIC), 1e-9)
        assertEquals("0.0", Conversions.format(-0.04, 1))
        assertEquals("-0.5", Conversions.format(-0.5, 1))
    }

    @Test
    fun geocodingResponseParsing() {
        val body = """{"results":[{"name":"Paris","latitude":48.85,"longitude":2.35,"country":"France","admin1":"Ile-de-France","population":2138551},{"name":"Paris","latitude":33.66,"longitude":-95.55,"country":"United States","admin1":"Texas","population":24782}]}"""
        val places = GeoParsing.parse(body)
        assertEquals(2, places.size)
        assertTrue(GeoParsing.choose("Paris", places) is GeoLookup.Found)
        assertTrue(GeoParsing.choose("Paris", places.reversed()) is GeoLookup.Ambiguous)
        assertEquals(0, GeoParsing.parse("""{"generationtime_ms":0.2}""").size)
        assertTrue(GeoParsing.choose("x", emptyList()) is GeoLookup.NotFound)
        assertNull(GeoParsing.parse(body)[0].timezone)
    }

    @Test
    fun jsonRoundTrip() {
        val text = Json.write(linkedMapOf("a" to listOf(Json.Raw("1.0"), "x\"y", null, true)))
        assertEquals("""{"a":[1.0,"x\"y",null,true]}""", text)
        assertEquals(mapOf("a" to listOf(1.0, "x\"y", null, true)), Json.parse(text))
    }
}
