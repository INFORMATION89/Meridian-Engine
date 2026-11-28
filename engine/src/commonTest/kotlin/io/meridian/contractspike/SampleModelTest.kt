@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame

/** Contract tests for sample-level time and provenance (O1 design section 10, tests 1 to 8). */
class SampleModelTest {
    private val hour = FixtureData.HOUR_MILLIS

    private fun clock(now: Long) = object : WeatherClock {
        override fun nowEpochMillis(): Long = now
    }

    /** Fetches `data` from a fake source, then reads it back from the in-memory cache. */
    private suspend fun cacheRoundTrip(data: FeatureData): FeatureData {
        var sourceCalls = 0
        val engine = WeatherContractEngine(
            source = object : WeatherSource {
                override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome {
                    sourceCalls += 1
                    return FeatureOutcome.Available(data)
                }
            },
            clock = clock(1_500),
            storage = StorageOption.inMemory(),
        )
        val request = WeatherRequest(GeoCoordinates(19.0, -99.0), setOf(data.feature), CachePolicy.PREFER_FRESH)
        engine.fetch(request)
        val cached = engine.fetch(request).outcomes.getValue(data.feature)
        assertEquals(1, sourceCalls)
        return assertIs<FeatureOutcome.Available>(cached).data
    }

    private fun provenance(provider: String, issuedAt: Long?, nature: DataNature, expiresAt: Long = 7_200, station: String? = null) =
        FixtureData.provenance(provider, "test", nature, issuedAt, 1_100, expiresAt, station)

    @Test
    fun hourlyForecastKeepsPerSampleTimesAndOneSharedProvenance() = runBlocking {
        // Test 1
        val data = FixtureData.hourlyForecast("fixture-a", "v1", 1_000, 1_100, 7_200, 4_600, listOf(18.0, 19.0, 20.0))
        val samples = cacheRoundTrip(data).series.single().samples

        assertEquals(listOf(4_600L, 4_600L + hour, 4_600L + 2 * hour), samples.map { it.validTime.startEpochMillis })
        assertEquals(listOf(3_600L, 3_600L + hour, 3_600L + 2 * hour), samples.map { it.forecastLeadMillis })
        assertSame(samples[0].provenance, samples[2].provenance)
        assertEquals(data, cacheRoundTrip(data))
    }

    @Test
    fun accumulationKeepsItsIntervalAndRejectsAnInstant() = runBlocking {
        // Test 2
        val prov = provenance("fixture-a", 1_000, DataNature.FORECAST)
        val hourly = Sample(ValidTime.Interval(4_000, 4_000 + hour), SampleValue.Present(2.5), QualityState.VALID, prov)
        val data = FeatureData(
            WeatherFeature.HOURLY_FORECAST,
            null,
            listOf(Series(Quantity.PRECIPITATION_AMOUNT, WeatherUnit.MILLIMETRES, TimeStatistic.ACCUMULATION, null, null, listOf(hourly))),
        )

        val back = cacheRoundTrip(data).series.single().samples.single().validTime
        assertEquals(ValidTime.Interval(4_000, 4_000 + hour), back)
        assertFailsWith<IllegalArgumentException> {
            Series(
                Quantity.PRECIPITATION_AMOUNT,
                WeatherUnit.MILLIMETRES,
                TimeStatistic.ACCUMULATION,
                null,
                null,
                listOf(Sample(ValidTime.At(4_000), SampleValue.Present(2.5), QualityState.VALID, prov)),
            )
        }
        assertFailsWith<IllegalArgumentException> { ValidTime.Interval(5_000, 5_000) }
        Unit
    }

    @Test
    fun dailyValueAcrossADaylightSavingChangeSpansTwentyFiveHours() = runBlocking {
        // Test 3: Europe/Berlin, 2026-10-25 (clocks go back): 2026-10-24T22:00Z to 2026-10-25T23:00Z.
        val start = 1_792_879_200_000L
        val end = 1_792_969_200_000L
        val prov = provenance("fixture-a", 1_000, DataNature.FORECAST)
        val day = Sample(
            ValidTime.LocalDay(CalendarDate(2026, 10, 25), start, end),
            SampleValue.Present(21.0),
            QualityState.VALID,
            prov,
        )
        val data = FeatureData(
            WeatherFeature.HOURLY_FORECAST,
            TimeZoneId("Europe/Berlin"),
            listOf(Series(Quantity.AIR_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.MAXIMUM, null, null, listOf(day))),
        )

        val back = cacheRoundTrip(data)
        val localDay = assertIs<ValidTime.LocalDay>(back.series.single().samples.single().validTime)
        assertEquals(25 * hour, localDay.endEpochMillis - localDay.startEpochMillis)
        assertEquals(CalendarDate(2026, 10, 25), localDay.date)
        assertEquals("Europe/Berlin", back.timeZone?.id)
        assertFailsWith<IllegalArgumentException> { FeatureData(WeatherFeature.HOURLY_FORECAST, null, data.series) }
        assertFailsWith<IllegalArgumentException> { TimeZoneId("not a zone") }
        Unit
    }

    @Test
    fun observationHasNoIssueTimeNoLeadAndKeepsItsStation() = runBlocking {
        // Test 4
        val data = FixtureData.currentConditions("fixture-a", "v1", 950, 1_000, 2_000, 18.0, null)
        val sample = cacheRoundTrip(data).series.single().samples.single()

        assertNull(sample.provenance.issuedAtEpochMillis)
        assertNull(sample.forecastLeadMillis)
        assertEquals(ValidTime.At(950), sample.validTime)
        assertEquals("fixture-station", sample.provenance.source?.stationId)
        assertFailsWith<IllegalArgumentException> { provenance("fixture-a", 900, DataNature.OBSERVATION) }
        Unit
    }

    @Test
    fun blendSamplesKeepExactlyTheInputsUsedForEachSample() = runBlocking {
        // Test 5: shape only, no blending algorithm.
        val inputA = provenance("fixture-a", 1_000, DataNature.FORECAST, expiresAt = 7_200)
        val inputB = provenance("fixture-b", 1_050, DataNature.FORECAST, expiresAt = 5_000)
        val method = MethodId("fixture-blend", "1")
        fun blend(vararg inputs: Pair<Provenance, Double?>) = Provenance(
            DataNature.BLEND, null, null, null, null,
            Derivation.Combined(method, inputs.map { Contribution(it.first, it.second) }),
        )
        val first = Sample(ValidTime.At(4_600), SampleValue.Present(19.0), QualityState.VALID, blend(inputA to 0.6, inputB to 0.4))
        val second = Sample(ValidTime.At(4_600 + hour), SampleValue.Present(20.0), QualityState.VALID, blend(inputA to null))
        val data = FeatureData(
            WeatherFeature.HOURLY_FORECAST,
            null,
            listOf(FixtureData.airTemperature(listOf(first, second))),
        )

        val back = cacheRoundTrip(data).series.single().samples
        fun providers(sample: Sample): List<String?> =
            (sample.provenance.derivation as Derivation.Combined).contributions.map { it.input.source?.providerId }

        assertEquals(listOf<String?>("fixture-a", "fixture-b"), providers(back[0]))
        assertEquals(listOf<String?>("fixture-a"), providers(back[1]))
        assertEquals(data, cacheRoundTrip(data))
        // The blend expires with its earliest input.
        assertEquals(5_000L, data.earliestExpiryEpochMillis)
    }

    @Test
    fun missingValuesKeepTheirReasonAndCarryNoNumber() = runBlocking {
        // Test 6
        val prov = provenance("fixture-a", 1_000, DataNature.FORECAST)
        fun at(offset: Int, value: SampleValue) =
            Sample(ValidTime.At(4_600 + offset * hour), value, QualityState.VALID, prov)
        val data = FeatureData(
            WeatherFeature.HOURLY_FORECAST,
            null,
            listOf(
                FixtureData.airTemperature(
                    listOf(
                        at(0, SampleValue.Present(0.0)),
                        at(1, SampleValue.Missing(MissingReason.NOT_PROVIDED)),
                        at(2, SampleValue.Missing(MissingReason.INVALID_AT_SOURCE)),
                    ),
                ),
            ),
        )

        val values = cacheRoundTrip(data).series.single().samples.map { it.value }

        assertEquals(0.0, assertIs<SampleValue.Present>(values[0]).value)
        assertEquals(MissingReason.NOT_PROVIDED, assertIs<SampleValue.Missing>(values[1]).reason)
        assertEquals(MissingReason.INVALID_AT_SOURCE, assertIs<SampleValue.Missing>(values[2]).reason)
        assertFailsWith<IllegalArgumentException> { SampleValue.Present(Double.NaN) }
        Unit
    }

    @Test
    fun apparentTemperatureNeedsAMethodAndStaysASeparateSeries() {
        // Test 7
        assertFailsWith<IllegalArgumentException> {
            Series(Quantity.APPARENT_TEMPERATURE, WeatherUnit.CELSIUS, TimeStatistic.INSTANTANEOUS, null, null, emptyList())
        }
        val data = FixtureData.currentConditions("fixture-a", "v1", 950, 1_000, 2_000, 18.0, 21.0)
        assertEquals(listOf(Quantity.AIR_TEMPERATURE, Quantity.APPARENT_TEMPERATURE), data.series.map { it.quantity })
        assertEquals("provider:fixture-a", data.series[1].method?.id)
    }

    @Test
    fun samplesMustBeOrderedByValidStart() {
        val prov = provenance("fixture-a", 1_000, DataNature.FORECAST)
        val late = FixtureData.sample(ValidTime.At(5_000), 18.0, prov)
        val early = FixtureData.sample(ValidTime.At(4_000), 18.0, prov)
        assertFailsWith<IllegalArgumentException> { FixtureData.airTemperature(listOf(late, early)) }
    }
}
