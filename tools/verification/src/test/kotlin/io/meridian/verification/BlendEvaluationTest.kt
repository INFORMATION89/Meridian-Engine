package io.meridian.verification

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private val RUN_DATE = LocalDate(2026, 6, 1)
private const val RUN_EPOCH = 1_780_272_000L // 2026-06-01T00:00Z
private const val OFFSET = -21_600

private fun sample(run: Int, observed: Double, gfs: Double, ifs: Double, blend: Double) =
    Sample("t", "S", LocalDate(2026, 6, run), 1, observed, doubleArrayOf(gfs, ifs, blend))

/** A two-model Single Runs response of [hours] hours in Mexico City time: GFS 20 °C, IFS 24 °C, opposite-ish winds. */
private fun response(hours: Int): String {
    fun column(value: Double) = List(hours) { value }.joinToString(",", "[", "]")
    val times = List(hours) { RUN_EPOCH + it * 3600 }.joinToString(",", "[", "]")
    val columns = listOf("gfs_global" to (20.0 to 350.0), "ecmwf_ifs" to (24.0 to 10.0)).joinToString(",") { (id, v) ->
        "\"temperature_2m_$id\":${column(v.first)},\"wind_speed_10m_$id\":${column(5.0)},\"wind_direction_10m_$id\":${column(v.second)}"
    }
    val units = listOf("gfs_global", "ecmwf_ifs").joinToString(",") {
        "\"temperature_2m_$it\":\"°C\",\"wind_speed_10m_$it\":\"m/s\",\"wind_direction_10m_$it\":\"°\""
    }
    return """{"timezone":"America/Mexico_City","utc_offset_seconds":$OFFSET,"hourly":{"time":$times,$columns},"hourly_units":{$units}}"""
}

private const val HEADER = "DATE|temperature|temperature_Source_Code|temperature_Quality_Code|wind_speed|wind_speed_Source_Code|wind_speed_Quality_Code|altimeter|altimeter_Source_Code|altimeter_Quality_Code"

class BlendEvaluationTest {
    @Test
    fun observationsTakeTheNearestPassingMetarReport() {
        val observed = parseObservations(
            sequenceOf(
                HEADER,
                "2026-06-01T00:40:00|10.0|413||1.0|413||||",
                "2026-06-01T01:10:00|11.0|413||2.0|413|3|||", // wind flagged erroneous
                "2026-06-01T00:55:00|99.0|412||9.0|412||||", // not METAR
                "2026-06-01T02:45:00|12.0|413|1|3.0|413||||",
                "2026-06-01T03:15:00|13.0|413||4.0|413||||",
            )
        )
        fun hour(h: Int) = Instant.fromEpochSeconds(RUN_EPOCH + h * 3600L)
        assertEquals(11.0, observed[Variable.TEMPERATURE, hour(1)])
        assertEquals(1.0, observed[Variable.WIND, hour(1)])
        assertEquals(12.0, observed[Variable.TEMPERATURE, hour(3)]) // equally near: the earlier one
        assertNull(observed[Variable.TEMPERATURE, hour(2)])
    }

    @Test
    fun theScreenRemovesAltimeterOutliersAndTemperatureSteps() {
        fun row(time: String, temperature: Double, altimeter: Double) = "2026-06-01T$time|$temperature|413||1.0|413||$altimeter|413|"
        val observed = parseObservations(
            sequenceOf(
                HEADER,
                row("00:00:00", 20.0, 1015.0),
                row("01:00:00", 21.0, 1031.0), // altimeter 16 hPa off the median
                row("02:00:00", 20.0, 1016.0),
                row("03:00:00", 29.0, 1015.0), // a 9 degree step: both reports go
                row("08:00:00", 15.0, 1014.0), // five hours later: not a step
            )
        )
        fun temperature(h: Int) = observed[Variable.TEMPERATURE, Instant.fromEpochSeconds(RUN_EPOCH + h * 3600L)]
        assertEquals(listOf(20.0, null, null, null, 15.0), listOf(0, 1, 2, 3, 8).map(::temperature))
        assertEquals(1, observed.removedByAltimeter)
        assertEquals(2, observed.removedByStep)
    }

    @Test
    fun theEngineBlendsTheRunAndSamplesPairOnIdenticalHours() {
        val run = parseRun(response(264))!!
        assertEquals(22.0, run.blend.hourly.first().temperatureC)
        val hour = { h: Int -> Instant.fromEpochSeconds(RUN_EPOCH + h * 3600L) }
        val rows = (1..264).map { "${hour(it).toString().removeSuffix("Z")}|21.0|413||4.0|413||||" }
        val observed = parseObservations((listOf(HEADER) + rows.drop(1)).asSequence()) // hour 1 unobserved
        val excluded = mutableMapOf<String, Int>()
        val hourly = hourlySamples("S", RUN_DATE, run, observed, excluded)
        assertEquals(71 * 2, hourly.size)
        assertEquals(1, excluded["2 m temperature, hourly: observation missing"])
        val temperature = hourly.first { it.quantity == Variable.TEMPERATURE.label }
        assertEquals(listOf(-1.0, 3.0, 1.0), METHODS.indices.map { temperature.error(it) })
        val wind = hourly.first { it.quantity == Variable.WIND.label }
        assertEquals(5.0, wind.forecasts[0], 1e-9)
        assertEquals(5.0, wind.forecasts[2], 1e-9) // speeds are averaged, so direction does not lower them
        val daily = dailySamples("S", RUN_DATE, run, observed, excluded)
        assertEquals(DAILY_LEAD_DAYS * Daily.entries.size, daily.size)
        assertEquals(22.0, daily.first().forecasts[2])
        assertEquals(1, daily.first().leadDay)
    }

    @Test
    fun aRunWithoutOneModelIsNotBlended() {
        assertNull(parseRun(response(24).replace("\"temperature_2m_gfs_global\"", "\"unused\"")))
    }

    @Test
    fun aShortForecastGivesNoDailySample() {
        val excluded = mutableMapOf<String, Int>()
        val none = dailySamples("S", RUN_DATE, parseRun(response(20))!!, parseObservations(sequenceOf(HEADER)), excluded)
        assertTrue(none.isEmpty())
        assertEquals(DAILY_LEAD_DAYS, excluded["daily maximum temperature: forecast missing"])
    }

    @Test
    fun scoresAndTheBlockInterval() {
        val samples = (1..20).map { sample(it, 0.0, gfs = 3.0, ifs = if (it % 2 == 0) 1.0 else -3.0, blend = 2.0) }
        val score = score(samples)!!
        assertEquals(20, score.days)
        assertEquals(listOf(3.0, 2.0, 2.0), score.mae.toList())
        assertEquals(listOf(3.0, -1.0, 2.0), score.bias.toList())
        assertEquals("blend better", verdict(score.interval[0]))
        assertEquals("no detectable difference", verdict(score.interval[1]))
        assertEquals(score.interval[1].lower, score(samples)!!.interval[1].lower)
        assertNull(score(emptyList()))
        // The difference alternates by date, so blocks of two dates always average it out; single dates do not.
        val alternating = (1..20).map { sample(it, 0.0, gfs = 2.0, ifs = 2.0, blend = if (it % 2 == 0) 3.0 else 1.0) }
        assertEquals(0.0, score(alternating, block = 2)!!.interval[0].upper)
        assertTrue(score(alternating, block = 1)!!.interval[0].upper > 0.0)
    }
}
