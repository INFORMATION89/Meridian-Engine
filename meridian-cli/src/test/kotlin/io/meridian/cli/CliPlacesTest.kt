package io.meridian.cli

import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CliPlacesTest {
    private lateinit var home: Path

    @BeforeTest
    fun useTemporaryHome() {
        home = Files.createTempDirectory("meridian-places")
        System.setProperty("meridian.home", home.toString())
    }

    @AfterTest
    fun restoreHome() {
        System.clearProperty("meridian.home")
        home.toFile().deleteRecursively()
    }

    private val file: Path get() = home.resolve("places.json")

    @Test
    fun emptyListInTextAndJson() {
        val text = runCli("places", "list")
        assertEquals(0, text.code)
        assertEquals("No saved places.\n", text.out)
        assertEquals("", text.err)

        val json = runCli("places", "--json")
        assertEquals(0, json.code)
        assertEquals("{\"schema\":\"meridian-places/1\",\"places\":[]}\n", json.out)
    }

    @Test
    fun addCoordinatesThenList() {
        val add = runCli("places", "add", "19.43", "-99.13", "--label", "Mexico City")
        assertEquals(0, add.code, add.err)
        assertEquals("Saved Mexico City (19.43, -99.13).\n1. Mexico City (19.43, -99.13)\n", add.out)

        val list = runCli("places", "list")
        assertEquals("1. Mexico City (19.43, -99.13)\n", list.out)
        assertTrue(file.readText().contains("\"schema\": \"meridian-places/1\""))
    }

    @Test
    fun addByNameResolvesWithFixtures() {
        val add = runCli("places", "add", "Mexico City", "--fixtures")
        assertEquals(0, add.code, add.err)
        assertTrue(add.out.startsWith("Saved Mexico City, Mexico (19.43, -99.13)."), add.out)
    }

    @Test
    fun ambiguousNamePrintsCandidates() {
        val add = runCli("places", "add", "Springfield", "--fixtures")
        assertEquals(3, add.code)
        assertEquals("", add.out)
        assertTrue("matches several places" in add.err && "Springfield, Illinois" in add.err, add.err)
    }

    @Test
    fun duplicateCoordinatesMoveToFrontAndRename() {
        runCli("places", "add", "19.43", "-99.13", "--label", "First")
        runCli("places", "add", "20.00", "-100.00", "--label", "Second")
        val again = runCli("places", "add", "19.43001", "-99.13001", "--label", "Renamed")
        assertEquals(0, again.code, again.err)
        assertEquals("1. Renamed (19.43, -99.13)\n2. Second (20.00, -100.00)\n", runCli("places", "list").out)
    }

    @Test
    fun removeByIndexAndByUniqueName() {
        runCli("places", "add", "19.43", "-99.13", "--label", "Mexico City")
        runCli("places", "add", "20.00", "-100.00", "--label", "Toluca")
        val byIndex = runCli("places", "remove", "1")
        assertEquals(0, byIndex.code, byIndex.err)
        assertEquals("Removed saved place 1.\n1. Mexico City (19.43, -99.13)\n", byIndex.out)
        assertEquals(0, runCli("places", "remove", "mexico city").code)
        assertEquals("No saved places.\n", runCli("places", "list").out)
    }

    @Test
    fun removalRefusesAnUnknownIndexOrName() {
        runCli("places", "add", "19.43", "-99.13", "--label", "Mexico City")
        val index = runCli("places", "remove", "4")
        assertEquals(2, index.code)
        assertTrue("no saved place 4" in index.err, index.err)
        val name = runCli("places", "remove", "Nowhere")
        assertEquals(2, name.code)
        assertTrue("No saved place is called" in name.err, name.err)
    }

    @Test
    fun removalRefusesADuplicateName() {
        runCli("places", "add", "19.43", "-99.13", "--label", "Same")
        runCli("places", "add", "20.00", "-100.00", "--label", "Same")
        val remove = runCli("places", "remove", "Same")
        assertEquals(2, remove.code)
        assertTrue("More than one saved place" in remove.err, remove.err)
    }

    @Test
    fun clearEmptiesTheList() {
        runCli("places", "add", "19.43", "-99.13", "--label", "Mexico City")
        val clear = runCli("places", "clear")
        assertEquals(0, clear.code)
        assertTrue("Cleared saved places." in clear.out)
        assertEquals("No saved places.\n", runCli("places", "list").out)
    }

    @Test
    fun theListIsCapped() {
        repeat(PlaceStore.LIMIT) { index ->
            assertEquals(0, runCli("places", "add", "${index + 1}.0", "0.0").code)
        }
        val full = runCli("places", "add", "50.0", "0.0")
        assertEquals(2, full.code)
        assertTrue("full" in full.err, full.err)
    }

    @Test
    fun anUnreadableFileIsRefusedAndKept() {
        file.writeText("not json")
        val run = runCli("places", "list")
        assertEquals(4, run.code)
        assertTrue(file.toString() in run.err, run.err)
        assertEquals("not json", file.readText())
    }

    @Test
    fun jsonAfterMutationIsTheSameSchema() {
        val run = runCli("places", "add", "19.43", "-99.13", "--label", "Mexico City", "--json")
        assertEquals(0, run.code, run.err)
        assertTrue(run.out.startsWith("{\"schema\":\"meridian-places/1\",\"places\":[{\"name\":\"Mexico City\""), run.out)
    }

    @Test
    fun forecastCanUseASavedPlace() {
        runCli("places", "add", "19.43", "-99.13", "--label", "Mexico City")
        val run = runCli("forecast", "--saved", "1", "--fixtures")
        assertEquals(0, run.code, run.err)
        assertTrue(run.out.startsWith("Mexico City (19.43, -99.13)"), run.out)
    }

    @Test
    fun blendCanUseASavedPlace() {
        runCli("places", "add", "19.43", "-99.13", "--label", "Mexico City")
        val run = runCli("blend", "--saved", "1", "--fixtures")
        assertEquals(0, run.code, run.err)
        assertTrue(run.out.startsWith("Mexico City (19.43, -99.13)"), run.out)
    }

    @Test
    fun savedIndexMustExist() {
        val none = runCli("forecast", "--saved", "1", "--fixtures")
        assertEquals(2, none.code)
        assertTrue("There is no saved place 1" in none.err, none.err)
        runCli("places", "add", "19.43", "-99.13")
        val missing = runCli("forecast", "--saved", "2", "--fixtures")
        assertEquals(2, missing.code)
        assertTrue("There is no saved place 2; there are 1." in missing.err, missing.err)
    }

    @Test
    fun savedCannotBeCombinedWithAPositionalPlace() {
        val run = runCli("forecast", "--saved", "1", "Mexico City", "--fixtures")
        assertEquals(2, run.code)
        assertTrue("not both" in run.err, run.err)
    }
}
