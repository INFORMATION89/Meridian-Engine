package io.meridian.sample

import android.app.Activity
import android.view.View
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.meridian.FixtureClock
import io.meridian.FixtureScenario
import io.meridian.MeridianFixtures
import io.meridian.Storage
import io.meridian.storage.sqlite.sqlite
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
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
        MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(1_000L), Storage.sqlite(context)).use {
            runBlocking { it.clearStoredData() }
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
            assertTrue(text, text.contains("Now: 18.0") && text.contains("Hourly:") && text.contains("Credit:"))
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
            MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(1_000L), Storage.sqlite(ctx))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getForecast")
            scenario.awaitText("forecast") { it.startsWith("Forecast (live)") }
        }
        // Second launch: every source call fails, so the engine must answer from the saved data.
        SampleApp.engineProvider = EngineProvider { ctx ->
            MeridianFixtures.create(FixtureScenario.SOURCE_FAILS, FixtureClock(2_500L), Storage.sqlite(ctx))
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getForecast")
            val text = scenario.awaitText("forecast") { it.startsWith("Saved forecast (offline)") }
            assertTrue(text, text.contains("Credit:"))
        }
    }

    @Test
    fun showsAirQualityWithBothCredits() {
        useFixtureEngine()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getAir")
            val text = scenario.awaitText("air") { it.startsWith("Air quality (modelled)") }
            assertTrue(text, text.contains("US AQI: 60.0") && text.contains("Open-Meteo.com"))
            assertTrue(text, text.contains("Copernicus Atmosphere Monitoring Service"))
        }
    }

    @Test
    fun showsMexicoAlerts() {
        useFixtureEngine()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.click("getAlerts")
            val text = scenario.awaitText("alerts") { it.startsWith("Alerts:") && !it.contains("Checking") }
            assertEquals("Alerts: 1 active", text.lineSequence().first())
            assertTrue(text, text.contains("Aviso de lluvias (muestra)"))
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
            MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(clockStart))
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
