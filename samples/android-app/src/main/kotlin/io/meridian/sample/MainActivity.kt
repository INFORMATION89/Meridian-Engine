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
import io.meridian.contractspike.AlertRequest
import io.meridian.contractspike.CachePolicy
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.PlaceSearchRequest
import io.meridian.contractspike.PlaceSearchResult
import io.meridian.contractspike.WeatherContractEngine
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherRequest
import io.meridian.contractspike.getAlertsAsync
import io.meridian.contractspike.fetchAsync
import io.meridian.contractspike.searchPlacesAsync
import java.util.concurrent.CompletableFuture

/**
 * One screen: forecast by coordinates, place search, saved forecast offline, alerts for Mexico.
 * Coordinates come from the text fields (a real app passes its own location here; Meridian never
 * reads the GPS). Results are rendered as plain text.
 */
class MainActivity : Activity() {
    private lateinit var engine: WeatherContractEngine
    private lateinit var latitude: EditText
    private lateinit var longitude: EditText
    private lateinit var query: EditText
    private lateinit var places: LinearLayout
    private lateinit var forecastText: TextView
    private lateinit var alertsText: TextView
    private lateinit var searchText: TextView
    private var pending: CompletableFuture<*>? = null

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
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 32)
            addView(label("Coordinates (your app supplies these)"))
            addView(latitude)
            addView(longitude)
            addView(button("getForecast", "Get forecast") { loadForecast() })
            addView(forecastText)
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
        pending?.cancel(true)
        engine.close()
        super.onDestroy()
    }

    private fun coordinates(): GeoCoordinates? =
        runCatching { GeoCoordinates(latitude.text.toString().toDouble(), longitude.text.toString().toDouble()) }.getOrNull()

    private fun loadForecast() {
        val at = coordinates() ?: return run { forecastText.text = "Enter valid coordinates." }
        forecastText.text = "Loading forecast…"
        // ALLOW_STALE lets the engine answer from the last saved forecast when the network fails.
        val request = WeatherRequest(
            at,
            WeatherFeature.entries.toSet(),
            CachePolicy.ALLOW_STALE,
            maxStaleAgeMillis = 7L * 24 * 60 * 60 * 1000,
        )
        track(engine.fetchAsync(request)) { result, error ->
            forecastText.text = if (result != null) Formatting.forecast(result) else "Forecast failed: ${error?.javaClass?.simpleName}"
        }
    }

    private fun loadAlerts() {
        val at = coordinates() ?: return run { alertsText.text = "Enter valid coordinates." }
        alertsText.text = "Checking alerts…"
        track(engine.getAlertsAsync(AlertRequest(at, languageTag = "es"))) { result, error ->
            alertsText.text = if (result != null) Formatting.alerts(result) else "Alerts failed: ${error?.javaClass?.simpleName}"
        }
    }

    private fun search() {
        val request = runCatching { PlaceSearchRequest(query.text.toString(), maxResults = 5) }
            .getOrElse { return run { searchText.text = "Type at least 2 characters." } }
        searchText.text = "Searching…"
        places.removeAllViews()
        track(engine.searchPlacesAsync(request)) { result, error ->
            when (result) {
                is PlaceSearchResult.Found -> {
                    searchText.text = "${result.places.size} places. Credit: ${result.attributions.joinToString("; ") { it.text }}"
                    result.places.forEachIndexed { index, place ->
                        places.addView(button("place$index", Formatting.place(place)) {
                            // Choosing a place fills the coordinates and loads its forecast.
                            latitude.setText(place.location.latitude.toString())
                            longitude.setText(place.location.longitude.toString())
                            loadForecast()
                        })
                    }
                }
                is PlaceSearchResult.Unavailable -> searchText.text = "Search unavailable (problems: ${Formatting.problems(result.problems)})"
                null -> searchText.text = "Search failed: ${error?.javaClass?.simpleName}"
            }
        }
    }

    /** Runs [show] on the UI thread with the result or the failure. Futures are cancelled with the screen. */
    private fun <T> track(future: CompletableFuture<T>, show: (T?, Throwable?) -> Unit) {
        pending = future
        future.whenComplete { value, error -> runOnUiThread { if (!isDestroyed) show(value, error) } }
    }

    private fun field(tag: String, initial: String, type: Int) =
        EditText(this).apply { this.tag = tag; setText(initial); inputType = type; setSingleLine() }

    private fun text(tag: String) = TextView(this).apply { this.tag = tag; setPadding(0, 16, 0, 16) }

    private fun label(value: String) = TextView(this).apply { text = value; setPadding(0, 24, 0, 8) }

    private fun button(tag: String, title: String, action: () -> Unit) =
        Button(this).apply { this.tag = tag; text = title; setOnClickListener { action() } }
}
