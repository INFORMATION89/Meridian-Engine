package io.meridian.cli

import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.MeridianFixtures
import io.meridian.contractspike.PlaceSearchRequest
import io.meridian.contractspike.PlaceSearchResult
import io.meridian.contractspike.StorageOption
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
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
            arrayOf("forecast", "1", "2", "3"), arrayOf("forecast", "A"), arrayOf("forecast", "A".repeat(101)),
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
    fun placeSelectionStaysInTheCli() = runBlocking {
        MeridianFixtures.openMeteoEngine(FixtureClock(1_000), StorageOption.none()).use { engine ->
            val city = assertIs<PlaceSearchResult.Found>(engine.searchPlaces(PlaceSearchRequest("Mexico City"))).places.single()
            val springfields = assertIs<PlaceSearchResult.Found>(engine.searchPlaces(PlaceSearchRequest("Springfield"))).places
            assertIs<GeoLookup.Found>(GeoParsing.choose("Mexico City", listOf(city, springfields.first())))
            assertIs<GeoLookup.Ambiguous>(GeoParsing.choose("Springfield", springfields))
            assertIs<GeoLookup.NotFound>(GeoParsing.choose("Nowhere", emptyList()))
        }
        Unit
    }

    @Test
    fun jsonRoundTrip() {
        val text = Json.write(linkedMapOf("a" to listOf(Json.Raw("1.0"), "x\"y", null, true)))
        assertEquals("""{"a":[1.0,"x\"y",null,true]}""", text)
        assertEquals(mapOf("a" to listOf(1.0, "x\"y", null, true)), Json.parse(text))
    }
}
