package io.meridian.cli

import io.meridian.FixtureClock
import io.meridian.ForecastModel
import io.meridian.FixtureScenario
import io.meridian.MeridianFixtures
import io.meridian.Outcome
import io.meridian.Place as FoundPlace
import io.meridian.Problem
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
            arrayOf("forecast", "1", "2", "--model", "x"), arrayOf("blend", "1", "2", "--model", "gfs"), arrayOf("blend", "1", "2", "--daily"),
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
    fun modelOptionDefaultsToBestMatch() {
        assertEquals(ForecastModel.BEST_MATCH, (Args.parse(listOf("forecast", "1", "2")) as Command.Forecast).model)
        assertEquals(ForecastModel.ECMWF_IFS, (Args.parse(listOf("forecast", "1", "2", "--model=IFS")) as Command.Forecast).model)
    }

    @Test
    fun blendShowsRangeAgreementAndCredit() {
        val text = runCli("blend", "19.43", "-99.13", "--fixtures").out
        assertTrue("equal-weight blend of NOAA GFS and ECMWF IFS" in text && "Model agreement %" in text && "Range °C" in text)
        assertTrue("not a probability or chance of rain" in text && "chance" !in text.replace("or chance of rain", ""))
        assertTrue(text.trimEnd().lines().last().startsWith("Weather data by Open-Meteo.com"))
        val json = Json.parseToJsonElement(runCli("blend", "19.43", "-99.13", "--json", "--fixtures").out).jsonObject
        assertEquals(listOf("gfs", "ifs"), json.getValue("blend").jsonObject.getValue("models").jsonArray.map { it.jsonPrimitive.content })
        assertEquals(json.getValue("hourly").jsonArray.size, json.getValue("blend").jsonObject.getValue("spread").jsonArray.size)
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
    fun geocodingFailuresMapToLookupResults() {
        assertIs<GeoLookup.RateLimited>(GeoLookup.of("Paris", Outcome.Failed(Problem.RATE_LIMITED, emptyList())))
        assertIs<GeoLookup.Unavailable>(GeoLookup.of("Paris", Outcome.Failed(Problem.OFFLINE, emptyList())))
    }

    @Test
    fun aBadLanguageTagIsAUsageErrorFromTheEngine() {
        val run = runCli("alerts", "--lat", "1", "--lon", "2", "--lang", "not a tag")
        assertEquals(2, run.code)
        assertEquals("", run.out)
    }

    @Test
    fun conversions() {
        assertEquals(64.4, Conversions.convert(Kind.TEMPERATURE, 18.0, Units.IMPERIAL), 1e-9)
        assertEquals(5.59234073, Conversions.convert(Kind.SPEED, 9.0, Units.IMPERIAL), 1e-6)
        assertEquals(9.0, Conversions.convert(Kind.SPEED, 9.0, Units.METRIC), 1e-9)
        assertEquals("0.0", Conversions.format(-0.04, 1))
        assertEquals("-0.5", Conversions.format(-0.5, 1))
    }

    @Test
    fun placeSelectionStaysInTheCli() = runBlocking<Unit> {
        MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(1_000)).use { engine ->
            val city = assertIs<Outcome.Ok<List<FoundPlace>>>(engine.searchPlaces("Mexico City")).value.single()
            val springfields = assertIs<Outcome.Ok<List<FoundPlace>>>(engine.searchPlaces("Springfield")).value
            assertIs<GeoLookup.Found>(GeoLookup.choose("Mexico City", listOf(city, springfields.first())))
            assertIs<GeoLookup.Ambiguous>(GeoLookup.choose("Springfield", springfields))
            assertIs<GeoLookup.NotFound>(GeoLookup.choose("Nowhere", emptyList()))
        }
    }

    @Test
    fun styleOnlyDecoratesATerminalWithoutNoColor() {
        assertEquals(Style.ANSI, Style.of(tty = true, noColor = null, term = "xterm-256color"))
        assertEquals(Style.PLAIN, Style.of(tty = false, noColor = null, term = "xterm-256color"))
        assertEquals(Style.ANSI, Style.of(tty = true, noColor = "", term = "xterm-256color")) // an empty NO_COLOR does nothing
        assertEquals(Style.PLAIN, Style.of(tty = true, noColor = "1", term = "xterm-256color"))
        assertEquals(Style.PLAIN, Style.of(tty = true, noColor = null, term = "dumb"))
        assertEquals("\u001B[1mHourly\u001B[0m", Style.ANSI.bold("Hourly"))
        assertEquals("Hourly", Style.PLAIN.bold("Hourly"))
        assertEquals("Hourly", Style.PLAIN.dim("Hourly"))
    }
}
