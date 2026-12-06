package io.meridian.sample

import android.app.Activity
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.FixtureScenario
import io.meridian.contractspike.MeridianFixtures
import io.meridian.contractspike.StorageOption
import io.meridian.contractspike.clearStoredDataAsync
import io.meridian.storage.sqlite.SqliteStorage
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Offline: every test reads MeridianFixtures; nothing here touches the network. */
@RunWith(AndroidJUnit4::class)
class SampleAppTest {
    private val clockStart = 1_700_000_000_000L

    @Before
    fun clearSavedForecast() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, FixtureClock(1_000L), SqliteStorage.persistent(context)).use {
            it.clearStoredDataAsync().get(10, TimeUnit.SECONDS)
        }
    }

    @After
    fun restoreProvider() {
        SampleApp.engineProvider = SampleApp.live
    }

    @Test
    fun showsAForecastByCoordinates() {
        useFixtureEngine()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getForecast")
            val text = scenario.awaitText("forecast") { it.startsWith("Forecast (live)") }
            assertTrue(text, text.contains("Now:") && text.contains("Hourly:") && text.contains("Credit:"))
        }
    }

    @Test
    fun searchesAPlaceThenShowsItsForecast() {
        useFixtureEngine()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("search")
            scenario.awaitText("searchStatus") { it.contains("places") && it.contains("Credit:") }
            scenario.click("place0")
            val text = scenario.awaitText("forecast") { it.startsWith("Forecast (live)") }
            assertTrue(text, text.contains("Hourly:"))
        }
    }

    @Test
    fun showsTheLastSavedForecastOffline() {
        // First launch: online engine saves the forecast through meridian-storage-sqlite.
        SampleApp.engineProvider = EngineProvider { ctx ->
            MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, FixtureClock(1_000L), SqliteStorage.persistent(ctx))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getForecast")
            scenario.awaitText("forecast") { it.startsWith("Forecast (live)") }
        }
        // Second launch: every source call fails, so the engine must answer from the saved data.
        SampleApp.engineProvider = EngineProvider { ctx ->
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, FixtureClock(2_500L), SqliteStorage.persistent(ctx))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getForecast")
            val text = scenario.awaitText("forecast") { it.startsWith("Saved forecast (offline)") }
            assertTrue(text, text.contains("STALE_CACHE_USED"))
        }
    }

    @Test
    fun showsMexicoAlerts() {
        useFixtureEngine()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getAlerts")
            val text = scenario.awaitText("alerts") { it.startsWith("Alerts:") && !it.contains("Checking") }
            assertTrue(text, text.startsWith("Alerts: 1 active (SMN)"))
            assertTrue(text, text.contains("Credit:"))
        }
    }

    @Test
    fun saysWhenAPlaceIsOutsideTheCoveredRegion() {
        useFixtureEngine()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.findText("latitude").setText("52.52")
                it.findText("longitude").setText("13.405")
            }
            scenario.click("getAlerts")
            val text = scenario.awaitText("alerts") { it.startsWith("Alerts:") && !it.contains("Checking") }
            assertEquals("Alerts: this place is outside the covered region", text.lineSequence().first())
        }
    }

    private fun useFixtureEngine() {
        SampleApp.engineProvider = EngineProvider { ctx ->
            MeridianFixtures.alertsEngine(FixtureClock(clockStart), StorageOption.none())
        }
    }
}

private fun <T : View> Activity.view(tag: String): T = window.decorView.findViewWithTag<T>(tag)

private fun Activity.findText(tag: String): android.widget.EditText = view(tag)

private fun ActivityScenario<MainActivity>.click(tag: String) {
    onActivity { it.view<View>(tag).performClick() }
}

private fun ActivityScenario<MainActivity>.awaitText(tag: String, timeoutSeconds: Long = 20, done: (String) -> Boolean): String {
    val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
    var last = ""
    while (System.nanoTime() < deadline) {
        onActivity { last = it.view<TextView>(tag).text.toString() }
        if (done(last)) return last
        Thread.sleep(100)
    }
    throw AssertionError("Timed out waiting for $tag; last text: $last")
}
