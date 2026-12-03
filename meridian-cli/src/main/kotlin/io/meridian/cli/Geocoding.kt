package io.meridian.cli

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class GeoPlace(
    val name: String,
    val country: String?,
    val admin1: String?,
    val latitude: Double,
    val longitude: Double,
    val population: Double?,
    val timezone: String?,
) {
    /** "Name, Admin, Country" with missing parts left out. */
    fun label(): String = listOfNotNull(name, admin1?.takeIf { it != name }, country).joinToString(", ")
}

internal sealed interface GeoLookup {
    class Found(val place: GeoPlace) : GeoLookup
    object NotFound : GeoLookup
    class Ambiguous(val candidates: List<GeoPlace>) : GeoLookup
    object RateLimited : GeoLookup
    object Unavailable : GeoLookup
}

internal fun interface Geocoder {
    suspend fun lookup(name: String, timeoutSeconds: Int): GeoLookup
}

internal object GeoParsing {
    /** Reads an Open-Meteo geocoding answer. A missing or empty `results` means nothing was found. */
    fun parse(body: String): List<GeoPlace> {
        val root = Json.parse(body) as? Map<*, *> ?: throw IllegalArgumentException("Not an object.")
        val results = root["results"] as? List<*> ?: return emptyList()
        return results.mapNotNull { item ->
            val m = item as? Map<*, *> ?: return@mapNotNull null
            val name = m["name"] as? String ?: return@mapNotNull null
            val lat = (m["latitude"] as? Double)?.takeIf { it in -90.0..90.0 } ?: return@mapNotNull null
            val lon = (m["longitude"] as? Double)?.takeIf { it in -180.0..180.0 } ?: return@mapNotNull null
            GeoPlace(name, m["country"] as? String, m["admin1"] as? String, lat, lon, m["population"] as? Double, m["timezone"] as? String)
        }.take(5)
    }

    /**
     * One result is used as is. With several, the first is used only when its name matches
     * the query exactly (ignoring case) and it is clearly the larger place: at least twice the
     * population of the next one. Otherwise the answer is ambiguous.
     */
    fun choose(query: String, places: List<GeoPlace>): GeoLookup {
        if (places.isEmpty()) return GeoLookup.NotFound
        if (places.size == 1) return GeoLookup.Found(places[0])
        val wanted = query.substringBefore(',').trim()
        val first = places[0]
        val second = places[1]
        val clear = first.name.equals(wanted, ignoreCase = true) &&
            first.population != null && (second.population == null || first.population >= 2 * second.population)
        return if (clear) GeoLookup.Found(first) else GeoLookup.Ambiguous(places)
    }
}

/** The real lookup against Open-Meteo's geocoding API. Never logs the name or the answer. */
internal class OpenMeteoGeocoder : Geocoder {
    override suspend fun lookup(name: String, timeoutSeconds: Int): GeoLookup = withContext(Dispatchers.IO) {
        val url = "https://geocoding-api.open-meteo.com/v1/search?name=" +
            URLEncoder.encode(name, Charsets.UTF_8) + "&count=5&language=en&format=json"
        val request = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(timeoutSeconds.toLong()))
            .header("Accept", "application/json")
            .header("User-Agent", "meridian-cli")
            .GET()
            .build()
        val response = try {
            HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(timeoutSeconds.toLong())).build().use { client ->
                client.send(request, HttpResponse.BodyHandlers.ofString(Charsets.UTF_8))
            }
        } catch (e: java.io.IOException) {
            return@withContext GeoLookup.Unavailable
        }
        when {
            response.statusCode() == 429 -> GeoLookup.RateLimited
            response.statusCode() != 200 -> GeoLookup.Unavailable
            else -> try {
                GeoParsing.choose(name, GeoParsing.parse(response.body()))
            } catch (e: IllegalArgumentException) {
                GeoLookup.Unavailable
            }
        }
    }
}

/**
 * Hand-built answers for `--fixtures` (not recorded from the live service). The real request
 * would be GET https://geocoding-api.open-meteo.com/v1/search?name=...&count=5&language=en&format=json
 * and the data credit is GeoNames (CC BY 4.0). Names are matched ignoring case.
 */
internal object FixtureGeocoder : Geocoder {
    private const val MEXICO_CITY = """{"results":[{"id":3530597,"name":"Mexico City","latitude":19.42847,"longitude":-99.12766,"elevation":2240.0,"feature_code":"PPLC","country_code":"MX","timezone":"America/Mexico_City","population":12294193,"country":"Mexico","admin1":"Mexico City"}],"generationtime_ms":0.5}"""
    private const val EMPTY = """{"generationtime_ms":0.3}"""
    private const val SPRINGFIELD = """{"results":[{"id":1,"name":"Springfield","latitude":39.80172,"longitude":-89.64371,"elevation":177.0,"feature_code":"PPLA","country_code":"US","timezone":"America/Chicago","population":114394,"country":"United States","admin1":"Illinois"},{"id":2,"name":"Springfield","latitude":42.10148,"longitude":-72.58981,"elevation":21.0,"feature_code":"PPLA2","country_code":"US","timezone":"America/New_York","population":153060,"country":"United States","admin1":"Massachusetts"},{"id":3,"name":"Springfield","latitude":37.21533,"longitude":-93.29824,"elevation":397.0,"feature_code":"PPLA2","country_code":"US","timezone":"America/Chicago","population":169176,"country":"United States","admin1":"Missouri"}],"generationtime_ms":0.6}"""

    override suspend fun lookup(name: String, timeoutSeconds: Int): GeoLookup {
        val body = when (name.substringBefore(',').trim().lowercase()) {
            "mexico city" -> MEXICO_CITY
            "springfield" -> SPRINGFIELD
            else -> EMPTY
        }
        return GeoParsing.choose(name, GeoParsing.parse(body))
    }
}
