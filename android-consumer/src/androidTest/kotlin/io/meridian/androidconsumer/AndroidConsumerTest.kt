package io.meridian.androidconsumer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.meridian.Cache
import io.meridian.FixtureClock
import io.meridian.FixtureObserver
import io.meridian.FixtureScenario
import io.meridian.LatLon
import io.meridian.MeridianFixtures
import io.meridian.Outcome
import io.meridian.Storage
import io.meridian.storage.sqlite.sqlite
import java.io.File
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Duration.Companion.seconds

/** A standalone Kotlin consumer on Android: the public API only, built-in sample data, no network. */
@RunWith(AndroidJUnit4::class)
class AndroidConsumerTest {
    private val mexicoCity = LatLon(19.4326, -99.1332)

    @Test
    fun getsAnOpenMeteoForecastAndPlacesFromFixturesThroughTheFactoryPath() = runBlocking<Unit> {
        MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(1_700_000_000_000)).use { engine ->
            val forecast = engine.forecast(mexicoCity) as Outcome.Ok
            assertEquals(18.0, forecast.value.current?.temperatureC)
            assertEquals(3, forecast.value.hourly.size)
            assertEquals("https://open-meteo.com/", forecast.attributions.single().url)
            val places = engine.searchPlaces("Mexico City") as Outcome.Ok
            assertEquals("Mexico City", places.value.single().name)
        }
    }

    @Test
    fun savesForecastsInTheNoBackupDirectoryAndServesThemOffline() = runBlocking<Unit> {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val storage = Storage.sqlite(context)
        val clock = FixtureClock(1_000)
        val cache = Cache.AllowStale(10.seconds)
        MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, clock, storage).use { engine ->
            engine.clearStoredData()
            assertTrue(engine.forecast(mexicoCity, cache) is Outcome.Ok)
        }
        val databaseName = "meridian-forecast-cache.db"
        assertTrue(File(context.noBackupFilesDir, databaseName).isFile)
        assertTrue(!context.getDatabasePath(databaseName).exists())
        clock.advanceBy(1_500)
        MeridianFixtures.create(FixtureScenario.SOURCE_FAILS, clock, storage).use { engine ->
            try {
                assertTrue((engine.forecast(mexicoCity, cache) as Outcome.Ok).stale)
            } finally {
                engine.clearStoredData()
            }
        }
    }

    @Test
    fun cancellingTheCallCancelsTheSourceCall() = runBlocking<Unit> {
        val observer = FixtureObserver()
        MeridianFixtures.create(FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED, FixtureClock(1_000), observer = observer).use { engine ->
            val call = launch { engine.forecast(mexicoCity) }
            awaitTrue { observer.started }
            call.cancelAndJoin()
            awaitTrue { observer.cancelled }
        }
    }

    private fun awaitTrue(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (!condition()) {
            assertTrue("Timed out waiting for the source call", System.nanoTime() < deadline)
            Thread.sleep(10)
        }
    }
}
