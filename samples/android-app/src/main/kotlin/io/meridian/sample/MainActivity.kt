package io.meridian.sample

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import io.meridian.Cache
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.Outcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.days

/**
 * One screen: forecast by coordinates, place search, saved forecast offline, air quality, alerts for Mexico.
 * Coordinates come from the text fields (a real app passes its own location here; Meridian never
 * reads the GPS). Results are rendered as plain text.
 */
class MainActivity : Activity() {
    private lateinit var engine: Meridian
    private lateinit var latitude: EditText
    private lateinit var longitude: EditText
    private lateinit var query: EditText
    private lateinit var places: LinearLayout
    private lateinit var forecastText: TextView
    private lateinit var alertsText: TextView
    private lateinit var airText: TextView
    private lateinit var searchText: TextView
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pending: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        engine = SampleApp.engineProvider.create(this)
        latitude = field("latitude", "19.4326", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED)
        longitude = field("longitude", "-99.1332", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED)
        query = field("query", "Mexico City", InputType.TYPE_CLASS_TEXT)
        places = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        searchText = text("searchStatus")
        forecastText = text("forecast")
        alertsText = text("alerts")
        airText = text("air")
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(label("Coordinates (your app supplies these)"))
            addView(latitude)
            addView(longitude)
            addView(button("getForecast", "Get forecast") { loadForecast() })
            addView(forecastText)
            addView(button("getAir", "Air quality") { loadAirQuality() })
            addView(airText)
            addView(button("getAlerts", "Mexico alerts") { loadAlerts() })
            addView(alertsText)
            addView(label("Place search"))
            addView(query)
            addView(button("search", "Search") { search() })
            addView(searchText)
            addView(places)
        }
        setContentView(ScrollView(this).apply { addView(column, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT) })
    }

    override fun onDestroy() {
        scope.cancel()
        engine.close()
        super.onDestroy()
    }

    private fun coordinates(): LatLon? =
        runCatching { LatLon(latitude.text.toString().toDouble(), longitude.text.toString().toDouble()) }.getOrNull()

    private fun loadForecast() {
        val at = coordinates() ?: return run { forecastText.text = "Enter valid coordinates." }
        forecastText.text = "Loading forecast…"
        // AllowStale lets the engine answer from the last saved forecast when the network fails.
        track({ engine.forecast(at, Cache.AllowStale(7.days)) }) { forecastText.text = Formatting.forecast(it) }
    }

    private fun loadAirQuality() {
        val at = coordinates() ?: return run { airText.text = "Enter valid coordinates." }
        airText.text = "Loading air quality…"
        track({ engine.airQuality(at, Cache.AllowStale(1.days)) }) { airText.text = Formatting.airQuality(it) }
    }

    private fun loadAlerts() {
        val at = coordinates() ?: return run { alertsText.text = "Enter valid coordinates." }
        alertsText.text = "Checking alerts…"
        track({ engine.alerts(at, "es") }) { alertsText.text = Formatting.alerts(it) }
    }

    private fun search() {
        val text = query.text.toString()
        if (text.trim().length < 2) return run { searchText.text = "Type at least 2 characters." }
        searchText.text = "Searching…"
        places.removeAllViews()
        track({ engine.searchPlaces(text, limit = 5) }) { outcome ->
            when (outcome) {
                is Outcome.Ok -> {
                    searchText.text = "${outcome.value.size} places. " + Formatting.credit(outcome.attributions)
                    outcome.value.forEachIndexed { index, place ->
                        places.addView(button("place$index", Formatting.place(place)) {
                            // Choosing a place fills the coordinates and loads its forecast.
                            latitude.setText(place.location.latitude.toString())
                            longitude.setText(place.location.longitude.toString())
                            loadForecast()
                        })
                    }
                }
                is Outcome.Failed -> searchText.text = "Search unavailable (problem: ${outcome.problem})"
            }
        }
    }

    /** Runs [call] off the UI thread and shows its outcome on it. The call is cancelled with the screen. */
    private fun <T> track(call: suspend () -> T, show: (T) -> Unit) {
        pending = scope.launch {
            try {
                val outcome = call()
                runOnUiThread { if (!isDestroyed) show(outcome) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: IllegalStateException) {
                runOnUiThread { if (!isDestroyed) forecastText.text = "Failed: ${failure.javaClass.simpleName}" }
            }
        }
    }

    private fun field(tag: String, initial: String, type: Int) =
        EditText(this).apply { this.tag = tag; setText(initial); inputType = type; setSingleLine() }

    private fun text(tag: String) = TextView(this).apply { this.tag = tag; setPadding(0, 16, 0, 16) }

    private fun label(value: String) = TextView(this).apply { text = value; setPadding(0, 24, 0, 8) }

    private fun button(tag: String, title: String, action: () -> Unit) =
        Button(this).apply { this.tag = tag; text = title; setOnClickListener { action() } }
}
