package io.meridian.sample

import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.meridian.AlertCoverage
import io.meridian.Cache
import io.meridian.EngineClosedException
import io.meridian.FixtureClock
import io.meridian.FixtureObserver
import io.meridian.FixtureScenario
import io.meridian.Forecast
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.MeridianFixtures
import io.meridian.Outcome
import io.meridian.Problem
import io.meridian.Storage
import io.meridian.storage.sqlite.sqlite
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * What an app can rely on from Meridian's public API, on a device, against whichever build of
 * Meridian the sample was built with (projects or the distributed AARs). Offline: fixtures only.
 */
@RunWith(AndroidJUnit4::class)
class EngineContractTest {
    private val start = 1_700_000_000_000L
    private val mexicoCity = LatLon(19.4326, -99.1332)
    private val berlin = LatLon(52.52, 13.405)
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun engine(
        scenario: FixtureScenario = FixtureScenario.ALL_AVAILABLE,
        clock: FixtureClock = FixtureClock(start),
        storage: Storage = Storage.None,
        observer: FixtureObserver? = null,
    ): Meridian = MeridianFixtures.create(scenario, clock, storage, observer)

    @Before
    fun clearSavedData() = runBlocking {
        engine(storage = Storage.sqlite(context)).use { it.clearStoredData() }
    }

    @Test
    fun forecastHasCurrentHourlyDailyApparentTemperatureAndCredit() = runBlocking<Unit> {
        engine().use { meridian ->
            val ok = meridian.forecast(mexicoCity).ok()
            val forecast = ok.value
            assertEquals("America/Mexico_City", forecast.timeZone)
            assertEquals(18.0, forecast.current?.temperatureC)
            assertEquals(18.0, forecast.current?.apparentTemperatureC)
            assertEquals(3, forecast.hourly.size)
            assertEquals(18.0, forecast.hourly.first().apparentTemperatureC)
            assertEquals(2, forecast.daily.size)
            assertEquals(24.0, forecast.daily.first().maxTemperatureC)
            assertEquals(11.0, forecast.daily.first().minTemperatureC)
            assertEquals(Instant.fromEpochMilliseconds(start), ok.fetchedAt)
            assertFalse(ok.stale)
            val credit = ok.attributions.single()
            assertEquals("Weather data by Open-Meteo.com", credit.text)
            assertEquals("CC BY 4.0", credit.licence)
            assertTrue(credit.url.startsWith("https://") && credit.licenceUrl.startsWith("https://"))
        }
    }

    @Test
    fun airQualityHasReadingsAndBothCredits() = runBlocking<Unit> {
        engine().use { meridian ->
            val ok = meridian.airQuality(mexicoCity).ok()
            assertEquals(60.0, ok.value.current?.usAqi)
            assertEquals(3, ok.value.hourly.size)
            assertFalse(ok.value.hasPollen)
            assertEquals(2, ok.attributions.size)
            assertTrue(ok.attributions.last().text.startsWith("Contains modified Copernicus"))
        }
        engine(FixtureScenario.SOURCE_FAILS).use { meridian ->
            val failed = meridian.airQuality(mexicoCity) as Outcome.Failed
            assertEquals(2, failed.attributions.size)
        }
    }

    @Test
    fun placeSearchReturnsPlacesOrAnEmptyListWithCredit() = runBlocking<Unit> {
        engine().use { meridian ->
            val found = meridian.searchPlaces("Mexico City").ok()
            assertEquals("MX", found.value.single().countryCode)
            assertEquals("Location data based on GeoNames", found.attributions.single().text)
            assertEquals(3, meridian.searchPlaces("Springfield").ok().value.size)
            assertTrue(meridian.searchPlaces("Nowhereville").ok().value.isEmpty())
        }
    }

    @Test
    fun officialAlertsSayWhetherThePlaceIsCovered() = runBlocking<Unit> {
        engine().use { meridian ->
            val covered = meridian.alerts(mexicoCity, "es").ok()
            assertEquals(AlertCoverage.COVERED, covered.value.coverage)
            assertEquals("Aviso de lluvias (muestra)", covered.value.alerts.single().event)
            assertTrue(covered.attributions.single().text.contains("SMN"))

            val outside = meridian.alerts(berlin, "es").ok()
            assertEquals(AlertCoverage.NOT_COVERED, outside.value.coverage)
            assertTrue(outside.value.alerts.isEmpty())
        }
    }

    @Test
    fun savedForecastSurvivesANewEngineAndKeepsItsTimestampOffline() = runBlocking<Unit> {
        val clock = FixtureClock(start)
        engine(clock = clock, storage = Storage.sqlite(context)).use { it.forecast(mexicoCity).ok() }
        clock.advanceBy(60.minutes.inWholeMilliseconds)

        engine(FixtureScenario.SOURCE_FAILS, clock, Storage.sqlite(context)).use { meridian ->
            val saved = meridian.forecast(mexicoCity, Cache.AllowStale(1.days)).ok()
            assertTrue(saved.stale)
            assertEquals(Instant.fromEpochMilliseconds(start), saved.fetchedAt)
            assertEquals(18.0, saved.value.current?.temperatureC)
            assertEquals("Weather data by Open-Meteo.com", saved.attributions.single().text)

            // Older than the caller accepts, or not asked for: the source's problem, not old data.
            assertEquals(Problem.SOURCE_ERROR, meridian.forecast(mexicoCity, Cache.AllowStale(30.minutes)).problem())
            assertEquals(Problem.SOURCE_ERROR, meridian.forecast(mexicoCity, Cache.NetworkOnly).problem())
        }
    }

    @Test
    fun clearStoredDataRemovesTheSavedForecast() = runBlocking<Unit> {
        engine(storage = Storage.sqlite(context)).use {
            it.forecast(mexicoCity).ok()
            it.clearStoredData()
        }
        engine(FixtureScenario.SOURCE_FAILS, storage = Storage.sqlite(context)).use {
            assertEquals(Problem.SOURCE_ERROR, it.forecast(mexicoCity, Cache.AllowStale(7.days)).problem())
        }
    }

    @Test
    fun providerFailuresAreProblemCodesThatKeepTheCredit() = runBlocking<Unit> {
        engine(FixtureScenario.SOURCE_FAILS).use { meridian ->
            val failed = meridian.forecast(mexicoCity) as Outcome.Failed
            assertEquals(Problem.SOURCE_ERROR, failed.problem)
            assertEquals("Weather data by Open-Meteo.com", failed.attributions.single().text)
        }
        engine(FixtureScenario.AVAILABLE_THEN_FAILS).use { meridian ->
            meridian.forecast(mexicoCity).ok()
            assertEquals(Problem.OFFLINE, meridian.forecast(mexicoCity).problem())
        }
    }

    @Test
    fun missingValuesAreShownAsUnavailable() {
        val empty = Forecast("America/Mexico_City", current = null, hourly = emptyList(), daily = emptyList())
        val text = Formatting.forecast(Outcome.Ok(empty, Instant.fromEpochMilliseconds(start), false, emptyList()))
        assertTrue(text, text.contains("Now: unavailable") && text.contains("Feels like: unavailable"))
        assertTrue(text, text.contains("first missing"))
    }

    @Test
    fun cancellingTheCallerCancelsTheSourceCall() = runBlocking<Unit> {
        val observer = FixtureObserver()
        engine(FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED, observer = observer).use { meridian ->
            val call = async(Dispatchers.Default) { meridian.forecast(mexicoCity) }
            await { observer.started }
            call.cancelAndJoin()
            await { observer.cancelled }
            assertTrue(call.isCancelled)
        }
    }

    @Test
    fun closeCancelsTheCallInFlightAndRejectsLaterCalls() = runBlocking<Unit> {
        val observer = FixtureObserver()
        val meridian = engine(FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED, storage = Storage.sqlite(context), observer = observer)
        val call = async(Dispatchers.Default) { runCatching { meridian.forecast(mexicoCity) } }
        await { observer.started }
        meridian.close()
        assertTrue(withTimeout(TIMEOUT_MILLIS) { call.await() }.exceptionOrNull() is EngineClosedException)
        await { observer.cancelled }
        meridian.close()
        assertTrue(runCatching { meridian.forecast(mexicoCity) }.exceptionOrNull() is EngineClosedException)
        assertTrue(runCatching { meridian.searchPlaces("Mexico City") }.exceptionOrNull() is EngineClosedException)
    }

    @Test
    fun enginesSharingStorageCanBeOpenedAndClosedRepeatedly() = runBlocking<Unit> {
        repeat(25) { engine(storage = Storage.sqlite(context)).use { it.forecast(mexicoCity).ok() } }
        engine(FixtureScenario.SOURCE_FAILS, storage = Storage.sqlite(context)).use {
            assertTrue(it.forecast(mexicoCity, Cache.AllowStale(1.days)).ok().stale)
        }
    }

    @Test
    fun answersCallsMadeFromTheMainThread() = runBlocking<Unit> {
        engine(storage = Storage.sqlite(context)).use { meridian ->
            withContext(MainThread) {
                assertTrue(Looper.getMainLooper().isCurrentThread)
                assertEquals(18.0, meridian.forecast(mexicoCity).ok().value.current?.temperatureC)
                assertEquals("MX", meridian.searchPlaces("Mexico City").ok().value.single().countryCode)
                val startedAt = System.nanoTime()
                val alerts = meridian.alerts(mexicoCity, "es").ok().value
                Log.i("MeridianTiming", "first alerts() on the SMN fixture: ${(System.nanoTime() - startedAt) / 1_000_000} ms")
                assertEquals(1, alerts.alerts.size)
                assertTrue(Looper.getMainLooper().isCurrentThread)
            }
        }
    }

    @Test
    fun theLibraryBringsTheInternetPermission() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue(info.requestedPermissions.orEmpty().contains(Manifest.permission.INTERNET))
    }

    /** The UI thread as a coroutine dispatcher, without adding kotlinx-coroutines-android. */
    private object MainThread : CoroutineDispatcher() {
        private val handler = Handler(Looper.getMainLooper())

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            handler.post(block)
        }
    }

    private fun <T : Any> Outcome<T>.ok(): Outcome.Ok<T> =
        this as? Outcome.Ok<T> ?: throw AssertionError("Expected a result, got $this")

    private fun Outcome<*>.problem(): Problem = (this as Outcome.Failed).problem

    private suspend fun await(condition: () -> Boolean) = withTimeout(TIMEOUT_MILLIS) {
        while (!condition()) delay(10)
    }

    private companion object {
        const val TIMEOUT_MILLIS = 10_000L
    }
}
