package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.http.URLBuilder
import io.meridian.Geocoder
import io.meridian.LatLon
import io.meridian.Place
import io.meridian.Problem
import io.meridian.SourceException
import io.meridian.SourceHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlin.time.Clock

internal const val GEOCODING_HOST = "geocoding-api.open-meteo.com"
private const val MAX_LATITUDE = 90.0
private const val MAX_LONGITUDE = 180.0

@Serializable
private class GeocodingResponse(val error: Boolean = false, val results: List<Hit>? = null) {
    @Serializable
    data class Hit(
        val name: String? = null,
        val latitude: Double? = null,
        val longitude: Double? = null,
        val admin1: String? = null,
        val country: String? = null,
        @SerialName("country_code") val countryCode: String? = null,
        val timezone: String? = null,
        val population: Double? = null,
    )
}

private val json = Json { ignoreUnknownKeys = true }

/** Place search uses the same client and budget as forecasts. Names and responses are transient. */
internal class OpenMeteoGeocoder(
    client: HttpClient,
    clock: Clock,
    budget: OpenMeteoBudget,
    pause: suspend (Long) -> Unit = { delay(it) },
) : Geocoder {
    private val http = SourceHttp(client, pause) { budget.tryAcquire(clock.now().toEpochMilliseconds(), it) }

    override suspend fun search(query: String, language: String?, limit: Int): List<Place> {
        val url = URLBuilder("https://$GEOCODING_HOST/v1/search").apply {
            parameters.append("name", query)
            parameters.append("count", limit.toString())
            parameters.append("language", language?.lowercase() ?: "en")
            parameters.append("format", "json")
        }.buildString()
        val body = http.get(url, MAX_BODY_BYTES, "application/json", 1.0)
        val response = try {
            withContext(Dispatchers.Default) { json.decodeFromString<GeocodingResponse>(body) }
        } catch (_: SerializationException) {
            throw SourceException(Problem.BAD_RESPONSE)
        }
        if (response.error) throw SourceException(Problem.BAD_RESPONSE)
        return response.results.orEmpty().mapNotNull { it.toPlace() }.take(limit)
    }

    private fun GeocodingResponse.Hit.toPlace(): Place? {
        val name = name?.takeIf { it.isNotBlank() } ?: return null
        val latitude = latitude?.takeIf { it in -MAX_LATITUDE..MAX_LATITUDE } ?: return null
        val longitude = longitude?.takeIf { it in -MAX_LONGITUDE..MAX_LONGITUDE } ?: return null
        return Place(
            name, admin1, country, countryCode, LatLon(latitude, longitude), timezone?.takeIf { it.isNotBlank() },
            population?.takeIf { it >= 0 && it < Long.MAX_VALUE.toDouble() && it % 1.0 == 0.0 }?.toLong(),
        )
    }
}
