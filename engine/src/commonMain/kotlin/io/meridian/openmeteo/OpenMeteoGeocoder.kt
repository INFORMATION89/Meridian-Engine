@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.http.URLBuilder
import io.meridian.contractspike.Attribution
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.Place
import io.meridian.contractspike.PlaceSearchRequest
import io.meridian.contractspike.PlaceSearchResult
import io.meridian.contractspike.PlaceSearcher
import io.meridian.contractspike.TimeZoneId
import io.meridian.contractspike.WeatherClock
import io.meridian.contractspike.WeatherProblem
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.supportedElevationMeters
import kotlinx.coroutines.delay

private const val CC_BY_4 = "CC BY 4.0"
private const val CC_BY_4_URL = "https://creativecommons.org/licenses/by/4.0/"

internal val OPEN_METEO_ATTRIBUTION = Attribution(
    "Weather data by Open-Meteo.com", "https://open-meteo.com/", CC_BY_4, CC_BY_4_URL, "Units converted by Meridian.",
)
internal val GEONAMES_ATTRIBUTION = Attribution(
    "Location data based on GeoNames", "https://www.geonames.org", CC_BY_4, CC_BY_4_URL,
)

/** Place search uses the same client and budget as forecasts. Names and responses are transient. */
internal class OpenMeteoGeocoder(
    client: HttpClient,
    private val clock: WeatherClock,
    budget: OpenMeteoBudget,
    pause: suspend (Long) -> Unit = { delay(it) },
) : PlaceSearcher {
    private val http = OpenMeteoHttp(client, clock, budget, pause)
    private val attributions = listOf(GEONAMES_ATTRIBUTION)

    override suspend fun search(request: PlaceSearchRequest): PlaceSearchResult {
        val url = URLBuilder("https://$HOST/v1/search").apply {
            parameters.append("name", request.query)
            parameters.append("count", request.maxResults.toString())
            parameters.append("language", request.languageTag?.lowercase() ?: "en")
            parameters.append("format", "json")
        }.buildString()
        return when (val response = http.get(url, 1.0, request.timeoutMillis)) {
            is OpenMeteoResponse.Problem -> unavailable(response.code)
            is OpenMeteoResponse.Parsed -> {
                val results = response.root["results"]
                if (response.root["error"] == true || (response.root.containsKey("results") && results !is List<*>)) {
                    unavailable(WeatherProblemCode.SOURCE_RESPONSE_INVALID)
                } else {
                    val places = (results as? List<*>).orEmpty().asSequence()
                        .mapNotNull { (it as? Map<*, *>)?.toPlace() }
                        .take(request.maxResults)
                        .toList()
                    PlaceSearchResult.Found(places, attributions, clock.nowEpochMillis())
                }
            }
        }
    }

    private fun unavailable(code: WeatherProblemCode) =
        PlaceSearchResult.Unavailable(listOf(WeatherProblem(code)), attributions, clock.nowEpochMillis())

    private fun Map<*, *>.toPlace(): Place? {
        val name = (this["name"] as? String)?.takeIf { it.isNotBlank() } ?: return null
        val latitude = (this["latitude"] as? Double)?.takeIf { it in -90.0..90.0 } ?: return null
        val longitude = (this["longitude"] as? Double)?.takeIf { it in -180.0..180.0 } ?: return null
        return Place(
            name = name,
            admin1 = this["admin1"] as? String,
            country = this["country"] as? String,
            countryCode = this["country_code"] as? String,
            location = GeoCoordinates(latitude, longitude),
            elevationMeters = (this["elevation"] as? Double)?.takeIf { it in supportedElevationMeters },
            timeZone = (this["timezone"] as? String)?.let { runCatching { TimeZoneId(it) }.getOrNull() },
            population = (this["population"] as? Double)
                ?.takeIf { it >= 0 && it < Long.MAX_VALUE.toDouble() && it % 1.0 == 0.0 }?.toLong(),
        )
    }

    companion object {
        const val HOST = "geocoding-api.open-meteo.com"
    }
}
