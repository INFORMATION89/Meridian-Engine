package io.meridian.accuweather

import io.ktor.client.HttpClient
import io.meridian.Attribution
import io.meridian.Forecast
import io.meridian.LatLon
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.SourceHttp
import io.meridian.openmeteo.MAX_BODY_BYTES
import io.meridian.openmeteo.fixed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val ACCUWEATHER_ATTRIBUTION = Attribution(
    "Weather data by AccuWeather",
    "https://www.accuweather.com/",
    "AccuWeather Developer Terms of Use",
    "https://developer.accuweather.com/documentation/terms-of-use",
)

private const val BASE_URL = "https://dataservice.accuweather.com"
private val REFUSALS = mapOf(
    401 to Problem.KEY_REJECTED, 403 to Problem.KEY_REJECTED,
    429 to Problem.RATE_LIMITED, 503 to Problem.RATE_LIMITED,
)

/**
 * AccuWeather with the user's own key: one location lookup per rounded coordinate, then current
 * conditions, 12 hours and 5 days. The key only ever goes into the Authorization header.
 * Refused calls are not retried, because every call counts against the user's allowance.
 */
internal class AccuWeatherSource(client: HttpClient, key: String, pause: suspend (Long) -> Unit = { delay(it) }) {
    private val http = SourceHttp(client, pause, authorization = "Bearer $key", refusal = REFUSALS::get)
    private val lock = Mutex()
    private val places = mutableMapOf<String, AccuPlace>()

    suspend fun forecast(location: LatLon): Forecast {
        val place = place(location)
        val current = get("/currentconditions/v1/${place.key}?details=true&metric=true")
        val hourly = get("/forecasts/v1/hourly/12hour/${place.key}?details=true&metric=true")
        val daily = get("/forecasts/v1/daily/5day/${place.key}?details=true&metric=true")
        return withContext(Dispatchers.Default) { parseAccuForecast(place, current, hourly, daily) }
    }

    private suspend fun place(location: LatLon): AccuPlace {
        val coordinates = "${fixed(location.latitude, 2)},${fixed(location.longitude, 2)}"
        lock.withLock { places[coordinates] }?.let { return it }
        val place = parseAccuPlace(get("/locations/v1/cities/geoposition/search?q=$coordinates"))
        lock.withLock { places[coordinates] = place }
        return place
    }

    private suspend fun get(path: String): String = http.get(BASE_URL + path, MAX_BODY_BYTES, "application/json")
}
