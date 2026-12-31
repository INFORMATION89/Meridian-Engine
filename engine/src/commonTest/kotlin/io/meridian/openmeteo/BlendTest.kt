package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.meridian.FixtureClock
import io.meridian.FixtureScenario
import io.meridian.MeridianFixtures
import io.meridian.Outcome
import io.meridian.ForecastModel
import io.meridian.LatLon
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.WeatherCondition
import io.meridian.blendOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Blend rules on a hand-built two-model response. The `<variable>_<model id>` key format is the
 * documented-by-observation shape of Open-Meteo multi-model answers; it is NOT a recorded response
 * (docs/designs/BLEND_V0_1.md, implementation notes).
 */
class BlendTest {
    private val gfs = "ncep_gfs_global"
    private val ifs = "ecmwf_ifs"
    private val start = 19_700L * 86_400 + 21_600 // 2023-... local midnight in America/Mexico_City (UTC-6)
    private val mexicoCity = LatLon(19.4326, -99.1332)

    @Test
    fun theDailyMaximumWindIsTheLargestGfsHourOnA24Or25HourDay() {
        // Mexico City left summer time on 2022-10-30, a 25-hour day. The last hour of each model's day peaks.
        for ((from, hours, offset) in listOf(Triple(start, 24, -21_600), Triple(1_667_106_000L, 25, -18_000))) {
            val speeds = { peak: Double -> List(hours) { if (it == hours - 1) peak else 1.0 } }
            val body = body(hours, gfs to wind(speeds(10.0), constant(hours, 0.0)), ifs to wind(speeds(4.0), constant(hours, 0.0)), from = from, offset = offset)
            assertEquals(10.0 * 3.6, blend(body, from)!!.forecast.daily.first().maxWindKmh!!, 1e-9)
        }
    }

    @Test
    fun a23HourDayHasNoDailyMaximumWind() {
        val spring = 1_648_965_600L // 2022-04-03 00:00 in Mexico City, when the clock skipped an hour
        val model = wind(constant(23, 5.0), constant(23, 0.0))
        val result = blend(body(23, gfs to model, ifs to model, from = spring), spring)!!
        assertNull(result.forecast.daily.first().maxWindKmh)
        assertEquals(18.0, result.forecast.hourly.last().windKmh)
    }

    @Test
    fun theDailyPeakWindIsGfsWhetherTheOtherModelIsHigherOrLowerAndHoursStayBlended() {
        for (other in listOf(2.0, 20.0)) {
            val body = body(24, gfs to wind(constant(24, 10.0), constant(24, 0.0)), ifs to wind(constant(24, other), constant(24, 0.0)))
            val forecast = blend(body)!!.forecast
            assertEquals(36.0, forecast.daily.first().maxWindKmh!!, 1e-9)
            assertEquals((10.0 + other) / 2 * 3.6, forecast.hourly.first().windKmh!!, 1e-9)
        }
    }

    @Test
    fun theDailyPeakWindIsNullWithoutAFullGfsDay() {
        val full = wind(constant(24, 10.0), constant(24, 0.0))
        val short = full + ("wind_speed_10m" to listOf(null) + constant(23, 10.0))
        assertNull(blend(body(24, gfs to short, ifs to full))!!.forecast.daily.first().maxWindKmh)

        val others = listOf(ForecastModel.BEST_MATCH, ForecastModel.ECMWF_IFS)
        val withoutGfs = blendOf(others.zip(parseModels(body(24, gfs to full, ifs to full), listOf(gfs, ifs))), Instant.fromEpochSeconds(start))
        assertNull(withoutGfs!!.forecast.daily.first().maxWindKmh)
    }

    private fun wind(speeds: List<Double>, directions: List<Double>) = mapOf(
        "temperature_2m" to constant(speeds.size, 10.0), "wind_speed_10m" to speeds, "wind_direction_10m" to directions,
    )

    /** Builds `{time, <variable>_<model>...}` hourly columns plus a daily block with sun times for each model. */
    private fun body(hours: Int, vararg models: Pair<String, Map<String, List<Double?>>>, from: Long = start, offset: Int = -21_600): String {
        val days = (hours + 23) / 24
        fun column(values: List<Double?>) = values.joinToString(",", "[", "]") { it?.toString() ?: "null" }
        val hourly = models.flatMap { (id, columns) -> columns.map { (key, values) -> "\"${key}_$id\":${column(values)}" } }
        val units = models.flatMap { (id, columns) -> columns.keys.map { "\"${it}_$id\":\"${UNITS.getValue(it).first()}\"" } }
        val daily = models.flatMapIndexed { index, (id, _) ->
            listOf("sunrise", "sunset").map { "\"${it}_$id\":${column(List(days) { day -> (from + day * 86_400L + 3_600 * (index + 1)).toDouble() })}" }
        }
        val dailyUnits = models.flatMap { (id, _) -> listOf("sunrise", "sunset").map { "\"${it}_$id\":\"unixtime\"" } }
        fun times(count: Int, step: Long) = (0 until count).joinToString(",", "[", "]") { (from + it * step).toString() }
        return "{\"timezone\":\"America/Mexico_City\",\"utc_offset_seconds\":$offset," +
            "\"hourly_units\":{\"time\":\"unixtime\",${units.joinToString(",")}}," +
            "\"hourly\":{\"time\":${times(hours, 3_600)},${hourly.joinToString(",")}}," +
            "\"daily_units\":{\"time\":\"unixtime\",${dailyUnits.joinToString(",")}}," +
            "\"daily\":{\"time\":${times(days, 86_400)},${daily.joinToString(",")}}}"
    }

    private fun constant(hours: Int, value: Double) = List(hours) { value }

    private fun blend(body: String, nowSeconds: Long = start) =
        blendOf(listOf(ForecastModel.GFS_GLOBAL, ForecastModel.ECMWF_IFS).zip(parseModels(body, listOf(gfs, ifs))), Instant.fromEpochSeconds(nowSeconds))

    @Test
    fun threeHoursBlendByHandWorkedValues() {
        val result = blend(
            body(
                3,
                gfs to mapOf(
                    "temperature_2m" to listOf(10.0, 12.0, 14.0), "precipitation" to listOf(0.0, 0.2, 1.0),
                    "cloud_cover" to listOf(20.0, 20.0, 20.0), "is_day" to listOf(1.0, 1.0, 0.0),
                ),
                ifs to mapOf(
                    "temperature_2m" to listOf(14.0, 12.0, 10.0), "precipitation" to listOf(0.1, 0.0, 5.0),
                    "cloud_cover" to listOf(40.0, 40.0, 40.0),
                ),
            ),
            nowSeconds = start + 3_600 + 1_800,
        )!!
        assertEquals(listOf(ForecastModel.GFS_GLOBAL, ForecastModel.ECMWF_IFS), result.models)
        val hours = result.forecast.hourly
        assertEquals(listOf(12.0, 12.0, 12.0), hours.map { it.temperatureC })
        assertEquals(listOf(0.05, 0.1, 3.0), hours.map { it.precipitationMm!!.let { v -> kotlin.math.round(v * 1e9) / 1e9 } })
        assertEquals(listOf(30.0, 30.0, 30.0), hours.map { it.cloudPercent })
        assertEquals(listOf(true, true, false), hours.map { it.isDay }) // first model that has it
        assertEquals(listOf(null, null, null), hours.map { it.precipitationProbabilityPercent })
        assertEquals(
            listOf(WeatherCondition.CLEAR, WeatherCondition.RAIN_LIGHT, WeatherCondition.RAIN_MODERATE),
            hours.map { it.condition },
        )
        val spread = result.spread
        assertEquals(listOf(10.0, 12.0, 10.0), spread.map { it.temperatureMinC })
        assertEquals(listOf(14.0, 12.0, 14.0), spread.map { it.temperatureMaxC })
        assertEquals(listOf(2.0, 0.0, 2.0), spread.map { it.temperatureStdDevC })
        assertEquals(listOf(0.0, 0.0, 1.0), spread.map { it.precipitationMinMm })
        assertEquals(listOf(0.1, 0.2, 5.0), spread.map { it.precipitationMaxMm })
        assertEquals(listOf(50.0, 50.0, 100.0), spread.map { it.rainAgreementPercent })
        // Current is the blended hour that contains "now" (here 01:30 after midnight).
        assertEquals(Instant.fromEpochSeconds(start + 3_600), result.forecast.current!!.time)
        assertEquals(12.0, result.forecast.current.temperatureC)
    }

    @Test
    fun windBlendsAsVectorsSoNorthWestAndNorthEastGiveNorth() {
        val wind = { direction: Double -> mapOf("temperature_2m" to constant(1, 10.0), "wind_speed_10m" to constant(1, 10.0), "wind_direction_10m" to constant(1, direction), "wind_gusts_10m" to constant(1, 10.0 + direction / 35)) }
        val hour = blend(body(1, gfs to wind(350.0), ifs to wind(10.0)))!!.forecast.hourly.single()
        assertEquals(0.0, hour.windDirectionDegrees!!, 1e-9)
        assertEquals(36.0 * kotlin.math.cos(10 * kotlin.math.PI / 180), hour.windKmh!!, 1e-9)
        assertEquals(((10.0 + 350.0 / 35) + (10.0 + 10.0 / 35)) / 2 * 3.6, hour.gustKmh!!, 1e-9) // gusts: a plain mean
    }

    @Test
    fun aModelMissingFromHour120KeepsTheBlendGoingAndNullsTheSpreadThere() {
        val temps = constant(144, 10.0)
        val gaps = temps.mapIndexed { i, v -> if (i >= 120) null else v + 4.0 }
        val result = blend(body(144, gfs to mapOf("temperature_2m" to temps), ifs to mapOf("temperature_2m" to gaps)))!!
        assertEquals(12.0, result.forecast.hourly[119].temperatureC)
        assertEquals(4.0, result.spread[119].temperatureMaxC!! - result.spread[119].temperatureMinC!!)
        assertEquals(10.0, result.forecast.hourly[120].temperatureC)
        val after = result.spread[120]
        assertEquals(listOf(null, null, null), listOf(after.temperatureMinC, after.temperatureMaxC, after.temperatureStdDevC))
        assertNull(after.rainAgreementPercent)
    }

    @Test
    fun twoOfTwoModelsWithRainGiveFullAgreement() {
        val rain = { mm: Double -> mapOf("temperature_2m" to constant(1, 15.0), "precipitation" to constant(1, mm)) }
        val spread = blend(body(1, gfs to rain(0.1), ifs to rain(2.0)))!!.spread.single()
        assertEquals(100.0, spread.rainAgreementPercent)
        assertEquals(0.1, spread.precipitationMinMm)
        assertEquals(2.0, spread.precipitationMaxMm)
    }

    @Test
    fun identicalModelsHaveZeroSpread() {
        val same = mapOf("temperature_2m" to listOf(8.0, 9.5), "precipitation" to listOf(0.0, 0.0))
        val result = blend(body(2, gfs to same, ifs to same))!!
        assertEquals(listOf(8.0, 9.5), result.forecast.hourly.map { it.temperatureC })
        assertEquals(listOf(0.0, 0.0), result.spread.map { it.temperatureStdDevC })
        assertEquals(listOf(0.0, 0.0), result.spread.map { it.rainAgreementPercent })
        assertTrue(result.spread.all { it.temperatureMinC == it.temperatureMaxC })
    }

    @Test
    fun aDayWithFewerThan24BlendedHoursHasNullDailyValuesButKeepsItsSunTimes() {
        val model = { offset: Double -> mapOf("temperature_2m" to List(30) { 10.0 + offset + it }, "precipitation" to constant(30, 0.5), "uv_index" to constant(30, 6.0)) }
        val days = blend(body(30, gfs to model(0.0), ifs to model(2.0)))!!.forecast.daily
        assertEquals(2, days.size)
        // Blended hour i is 11 + i: day 0 runs from 11 to 34.
        assertEquals(11.0, days[0].minTemperatureC)
        assertEquals(34.0, days[0].maxTemperatureC)
        assertEquals(12.0, days[0].precipitationMm)
        assertEquals(6.0, days[0].uvIndexMax)
        assertNull(days[0].precipitationProbabilityPercent)
        val short = days[1]
        assertEquals(listOf(null, null, null), listOf(short.maxTemperatureC, short.minTemperatureC, short.precipitationMm))
        assertNull(short.maxWindKmh)
        assertNull(short.condition)
        // Sun times are copied from the first model (GFS: +1 h after midnight).
        assertEquals(Instant.fromEpochSeconds(start + 86_400 + 3_600), short.sunrise)
    }

    @Test
    fun aBlendNeedsTwoModelsWithTemperature() {
        assertNull(blend(body(2, gfs to mapOf("temperature_2m" to listOf(1.0, 2.0)))))
        assertNull(blend(body(2, gfs to mapOf("temperature_2m" to listOf(1.0, 2.0)), ifs to mapOf("temperature_2m" to listOf(null, null)))))
    }

    private fun source(handler: (HttpRequestData) -> String, requests: MutableList<HttpRequestData>) = OpenMeteoSource(
        HttpClient(MockEngine { requests += it; respond(handler(it)) }) { followRedirects = false },
        FixtureClock(start * 1_000), OpenMeteoBudget(),
    )

    @Test
    fun theSourceMakesOneRequestForBothModelsWithoutACurrentBlock() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val two = body(2, gfs to mapOf("temperature_2m" to listOf(1.0, 2.0)), ifs to mapOf("temperature_2m" to listOf(3.0, 4.0)))
        val blend = source({ two }, requests).blend(mexicoCity)
        assertEquals(listOf(2.0, 3.0), blend.forecast.hourly.map { it.temperatureC })
        val request = requests.single()
        assertEquals("ncep_gfs_global,ecmwf_ifs", request.url.parameters["models"])
        assertNull(request.url.parameters["current"])
        assertNotNull(request.url.parameters["hourly"])
        assertEquals("19.43", request.url.parameters["latitude"])
    }

    @Test
    fun aSingleModelAnswerFailsAsBadResponseInsteadOfDegrading() {
        val requests = mutableListOf<HttpRequestData>()
        val one = body(2, gfs to mapOf("temperature_2m" to listOf(1.0, 2.0)))
        val failure = assertFailsWith<SourceException> { runBlocking { source({ one }, requests).blend(mexicoCity) } }
        assertEquals(Problem.BAD_RESPONSE, failure.problem)
    }

    @Test
    fun aSelectedModelAddsOnlyTheModelsParameterToTheForecastRequest() = runBlocking {
        val requests = mutableListOf<HttpRequestData>()
        val sample = OpenMeteoFixtureBody.forNow(1_700_000_000_000)
        source({ sample }, requests).apply {
            forecast(mexicoCity, ForecastModel.BEST_MATCH)
            forecast(mexicoCity, ForecastModel.ECMWF_IFS)
            forecast(mexicoCity, ForecastModel.GFS_GLOBAL)
        }
        assertEquals(listOf(null, "ecmwf_ifs", "ncep_gfs_global"), requests.map { it.url.parameters["models"] })
        assertEquals(requests[0].url.toString() + "&models=ecmwf_ifs", requests[1].url.toString())
    }

    @Test
    fun theFixtureEngineAnswersABlendTheSwiftTestReads() = runBlocking {
        val engine = MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(1_700_000_000_000))
        val ok = assertIs<Outcome.Ok<io.meridian.Blend>>(engine.blend(mexicoCity))
        engine.close()
        assertEquals(listOf(ForecastModel.GFS_GLOBAL, ForecastModel.ECMWF_IFS), ok.value.models)
        assertEquals(3, ok.value.forecast.hourly.size)
        assertEquals(19.0, ok.value.forecast.hourly.first().temperatureC)
        assertEquals(18.0, ok.value.spread.first().temperatureMinC)
        assertEquals(20.0, ok.value.spread.first().temperatureMaxC)
    }
}
