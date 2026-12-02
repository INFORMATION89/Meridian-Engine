package io.meridian.openmeteo

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MiniJsonAndBudgetTest {
    @Test
    fun parsesObjectsArraysNumbersAndStrings() {
        val root = MiniJson.parse("""{"a":[1,2.5,null,true],"b":{"c":"x°y\n"}}""") as Map<*, *>
        assertEquals(listOf(1.0, 2.5, null, true), root["a"])
        assertEquals("x°y\n", (root["b"] as Map<*, *>)["c"])
    }

    @Test
    fun rejectsMalformedAndTooDeepInputWithoutEchoingIt() {
        for (bad in listOf("", "{", "[1,]", """{"a":}""", "{} x", "[[[[[[[[[[1]]]]]]]]]]")) {
            val e = assertFailsWith<JsonFormatException>(bad) { MiniJson.parse(bad) }
            assertFalse(e.message.orEmpty().contains("[1,]"))
        }
        assertNull(MiniJson.parse("null"))
    }

    @Test
    fun budgetRefusesAboveItsWindowsAndRecovers() = runBlocking {
        val budget = OpenMeteoBudget(perMinute = 2.0, perHour = 3.0, perDay = 1000.0)
        assertTrue(budget.tryAcquire(0, 1.0))
        assertTrue(budget.tryAcquire(1_000, 1.0))
        assertFalse(budget.tryAcquire(2_000, 1.0)) // minute window full
        assertTrue(budget.tryAcquire(61_000, 1.0)) // minute window slid, hour has room
        assertFalse(budget.tryAcquire(122_000, 1.0)) // hour window full
    }

    @Test
    fun budgetCannotExceedFreeLimits() {
        assertFailsWith<IllegalArgumentException> { OpenMeteoBudget(perMinute = 601.0, perHour = 100.0, perDay = 1000.0) }
    }
}
