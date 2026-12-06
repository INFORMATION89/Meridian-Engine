@file:OptIn(InternalMeridianApi::class)

package io.meridian

import io.meridian.openmeteo.GEONAMES_ATTRIBUTION
import io.meridian.openmeteo.OPEN_METEO_ATTRIBUTION
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class MeridianTest {
    private val clock = FixtureClock(1_700_000_000_000)
    private val here = LatLon(19.4326, -99.1332)

    private class Source : ForecastSource {
        var calls = 0
        var behaviour: suspend () -> Forecast = { forecast(calls) }
        var models = mutableListOf<ForecastModel>()
        override suspend fun forecast(location: LatLon, model: ForecastModel): Forecast {
            calls++
            models += model
            return behaviour()
        }

        var blended = Blend(forecast(0), emptyList(), listOf(ForecastModel.GFS_GLOBAL, ForecastModel.ECMWF_IFS))
        override suspend fun blend(location: LatLon): Blend {
            calls++
            return blended
        }
    }

    private fun engine(source: Source, storage: Storage = Storage.InMemory, timeout: kotlin.time.Duration = 15_000.milliseconds) =
        testEngine(clock, storage, forecast = source, timeout = timeout)

    private companion object {
        fun forecast(n: Int) = Forecast("Zone$n", null, emptyList(), emptyList())
    }

    private fun Outcome<Forecast>.ok() = assertIs<Outcome.Ok<Forecast>>(this)

    private fun Outcome<Forecast>.problem() = assertIs<Outcome.Failed>(this).problem

    @Test
    fun forecastReturnsTheValueWhenItWasFetchedAndTheSourceCredit() = runBlocking {
        val result = engine(Source()).forecast(here).ok()
        assertEquals("Zone1", result.value.timeZone)
        assertEquals(clock.now(), result.fetchedAt)
        assertFalse(result.stale)
        assertEquals(listOf(OPEN_METEO_ATTRIBUTION), result.attributions)
    }

    @Test
    fun forecastPassesTheModelAndKeepsEachModelsSavedDataApart() = runBlocking {
        val source = Source()
        val e = engine(source)
        e.forecast(here)
        e.forecast(here, Cache.NetworkOnly, ForecastModel.ECMWF_IFS)
        assertEquals(listOf(ForecastModel.BEST_MATCH, ForecastModel.ECMWF_IFS), source.models)
        assertEquals("Zone1", e.forecast(here, Cache.PreferFresh).ok().value.timeZone)
        assertEquals("Zone2", e.forecast(here, Cache.PreferFresh, ForecastModel.ECMWF_IFS).ok().value.timeZone)
        assertEquals(2, source.calls)
    }

    @Test
    fun blendRoundTripsThroughTheCacheAndCarriesTheSourceCredit() = runBlocking {
        val source = Source()
        val spread = HourSpread(Instant.fromEpochMilliseconds(3_600_000), 18.0, 20.0, 1.0, null, null, 50.0)
        source.blended = source.blended.copy(spread = listOf(spread))
        val e = engine(source)
        val fresh = assertIs<Outcome.Ok<Blend>>(e.blend(here))
        assertEquals(listOf(OPEN_METEO_ATTRIBUTION), fresh.attributions)
        val saved = assertIs<Outcome.Ok<Blend>>(e.blend(here, Cache.PreferFresh))
        assertEquals(fresh.value, saved.value)
        assertEquals(listOf(spread), saved.value.spread)
        assertEquals(1, source.calls)
        // The blend and the forecast of the same place are different records.
        e.forecast(here, Cache.PreferFresh)
        assertEquals(2, source.calls)
    }

    @Test
    fun networkOnlyAlwaysAsksTheSourceAndPreferFreshServesSavedDataForFifteenMinutes() = runBlocking {
        val source = Source()
        engine(source).use { e ->
            e.forecast(here)
            e.forecast(here)
            assertEquals(2, source.calls)
            clock.advanceBy(14 * 60_000)
            val saved = e.forecast(here, Cache.PreferFresh).ok()
            assertEquals(2, source.calls)
            assertEquals("Zone2", saved.value.timeZone)
            assertEquals(Instant.fromEpochMilliseconds(1_700_000_000_000), saved.fetchedAt)
            assertFalse(saved.stale)
            clock.advanceBy(2 * 60_000)
            assertEquals("Zone3", e.forecast(here, Cache.PreferFresh).ok().value.timeZone)
        }
    }

    @Test
    fun allowStaleServesSavedDataMarkedStaleOnlyWithinTheMaxAge() = runBlocking {
        val source = Source()
        engine(source).use { e ->
            e.forecast(here)
            source.behaviour = { throw SourceException(Problem.OFFLINE) }
            clock.advanceBy(30 * 60_000)
            val saved = e.forecast(here, Cache.AllowStale(1.hours)).ok()
            assertTrue(saved.stale)
            assertEquals(Instant.fromEpochMilliseconds(1_700_000_000_000), saved.fetchedAt)
            assertEquals(Problem.OFFLINE, e.forecast(here, Cache.AllowStale(10.minutes)).problem())
            assertEquals(Problem.OFFLINE, e.forecast(here, Cache.PreferFresh).problem())
            assertEquals(Problem.OFFLINE, e.forecast(here).problem())
        }
    }

    @Test
    fun withoutStorageNothingIsSaved() = runBlocking {
        val source = Source()
        engine(source, Storage.None).use { e ->
            e.forecast(here)
            source.behaviour = { throw SourceException(Problem.OFFLINE) }
            assertEquals(Problem.OFFLINE, e.forecast(here, Cache.AllowStale(1.hours)).problem())
            assertEquals(2, source.calls)
        }
    }

    @Test
    fun sourceFailuresBecomeTypedProblemsWithTheSourceCredit() = runBlocking {
        val source = Source()
        engine(source, timeout = 50.milliseconds).use { e ->
            source.behaviour = { throw SourceException(Problem.RATE_LIMITED) }
            assertEquals(Problem.RATE_LIMITED, e.forecast(here).problem())
            source.behaviour = { error("bug with a secret in the message") }
            val bug = assertIs<Outcome.Failed>(e.forecast(here))
            assertEquals(Problem.SOURCE_ERROR, bug.problem)
            assertEquals(listOf(OPEN_METEO_ATTRIBUTION), bug.attributions)
            source.behaviour = { awaitCancellation() }
            assertEquals(Problem.TIMEOUT, e.forecast(here).problem())
        }
    }

    @Test
    fun cancellingTheCallerCancelsTheSourceCallAndWritesNothing() = runBlocking {
        val source = Source()
        val store = SpyStore(clock)
        val started = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Unit>()
        source.behaviour = {
            started.complete(Unit)
            try { awaitCancellation() } finally { cancelled.complete(Unit) }
        }
        testEngine(clock, forecast = source, store = store).use { e ->
            val call = async(start = CoroutineStart.UNDISPATCHED) { e.forecast(here) }
            started.await()
            call.cancel()
            cancelled.await()
            assertTrue(call.isCancelled)
            assertTrue(store.writes.isEmpty())
        }
    }

    @Test
    fun closeStopsLaterCallsAndInterruptsInFlightOnesWithEngineClosed() = runBlocking<Unit> {
        val source = Source()
        val started = CompletableDeferred<Unit>()
        source.behaviour = { started.complete(Unit); awaitCancellation() }
        val e = engine(source)
        val call = async { runCatching { e.forecast(here) } }
        started.await()
        e.close()
        e.close()
        assertIs<EngineClosedException>(call.await().exceptionOrNull())
        assertFailsWith<EngineClosedException> { e.forecast(here) }
        assertFailsWith<EngineClosedException> { e.clearStoredData() }
    }

    @Test
    fun clearStoredDataDeletesSavedDataAndStopsWritesThatWereInFlight() = runBlocking {
        val source = Source()
        val store = SpyStore(clock)
        testEngine(clock, forecast = source, store = store).use { e ->
            e.forecast(here)
            e.clearStoredData()
            source.behaviour = { throw SourceException(Problem.OFFLINE) }
            assertEquals(Problem.OFFLINE, e.forecast(here, Cache.AllowStale(1.hours)).problem())
            // A write that started before the clear must not bring the data back.
            source.behaviour = { forecast(9) }
            store.gate = CompletableDeferred()
            val inFlight = async { e.forecast(here) }
            while (source.calls < 3) delay(1)
            e.clearStoredData()
            store.gate!!.complete(Unit)
            inFlight.await().ok()
            source.behaviour = { throw SourceException(Problem.OFFLINE) }
            assertEquals(Problem.OFFLINE, e.forecast(here, Cache.AllowStale(1.hours)).problem())
        }
    }

    @Test
    fun aStorageFailureNeverHidesFetchedDataAndIsReportedOnlyWhenItWasTheFallback() = runBlocking {
        val source = Source()
        val store = SpyStore(clock)
        testEngine(clock, forecast = source, store = store).use { e ->
            store.failWrites = true
            e.forecast(here).ok()
            store.failWrites = false
            e.forecast(here)
            store.failReads = true
            e.forecast(here, Cache.AllowStale(1.hours)).ok()
            source.behaviour = { throw SourceException(Problem.OFFLINE) }
            assertEquals(Problem.STORAGE_ERROR, e.forecast(here, Cache.AllowStale(1.hours)).problem())
            assertEquals(Problem.OFFLINE, e.forecast(here).problem())
        }
    }

    @Test
    fun aRecordThatFailsItsIntegrityCheckIsDiscarded() = runBlocking {
        val source = Source()
        val store = SpyStore(clock)
        source.behaviour = { throw SourceException(Problem.OFFLINE) }
        store.write("forecast:19.43:-99.13", "{broken".encodeToByteArray(), Long.MAX_VALUE, 0)
        testEngine(clock, forecast = source, store = store).use { e ->
            assertEquals(Problem.STORAGE_ERROR, e.forecast(here, Cache.AllowStale(1.hours)).problem())
            assertEquals(Problem.OFFLINE, e.forecast(here, Cache.AllowStale(1.hours)).problem())
        }
    }

    @Test
    fun savedDataIsKeyedByTheTwoDecimalPlaceAndKeptAtMostSevenDays() = runBlocking {
        val source = Source()
        val store = SpyStore(clock)
        testEngine(clock, forecast = source, store = store).use { e ->
            e.forecast(here)
            e.forecast(LatLon(-0.0001, 0.0))
            assertEquals(listOf("forecast:19.43:-99.13", "forecast:0.00:0.00"), store.writes.map { it.key })
            assertEquals(clock.now().toEpochMilliseconds() + 7.days.inWholeMilliseconds, store.writes[0].retainUntilMillis)
            // A different spot that rounds to the same cell shares the record; the record never holds more than that.
            assertEquals("Zone1", e.forecast(LatLon(19.4349, -99.1301), Cache.PreferFresh).ok().value.timeZone)
            assertTrue(store.writes.none { "19.4326" in it.payload || "99.1332" in it.payload })
            clock.advanceBy(8.days.inWholeMilliseconds)
            source.behaviour = { throw SourceException(Problem.OFFLINE) }
            assertEquals(Problem.OFFLINE, e.forecast(here, Cache.AllowStale(30.days)).problem())
        }
    }

    @Test
    fun searchPlacesValidatesItsInputAndCreditsGeoNamesEvenOnFailure() = runBlocking<Unit> {
        var fail = false
        val places = listOf(Place("Mexico City", null, "Mexico", "MX", here, null, null))
        val e = testEngine(clock, geocoder = Geocoder { query, language, limit ->
            if (fail) throw SourceException(Problem.OFFLINE)
            assertEquals(Triple("Mexico City", "es", 3), Triple(query, language, limit))
            places
        })
        val found = assertIs<Outcome.Ok<List<Place>>>(e.searchPlaces("  Mexico City ", "es", 3))
        assertEquals(places, found.value)
        assertEquals(listOf(GEONAMES_ATTRIBUTION), found.attributions)
        fail = true
        assertEquals(listOf(GEONAMES_ATTRIBUTION), assertIs<Outcome.Failed>(e.searchPlaces("Mexico City", "es", 3)).attributions)
        for (call in listOf<suspend () -> Unit>(
            { e.searchPlaces("a") }, { e.searchPlaces("x".repeat(101)) }, { e.searchPlaces("ok", limit = 0) },
            { e.searchPlaces("ok", limit = 11) }, { e.searchPlaces("ok", "not a tag") },
        )) assertFailsWith<IllegalArgumentException> { call() }
        assertFailsWith<IllegalArgumentException> { LatLon(91.0, 0.0) }
        assertFailsWith<IllegalArgumentException> { LatLon(0.0, Double.NaN) }
    }
}
