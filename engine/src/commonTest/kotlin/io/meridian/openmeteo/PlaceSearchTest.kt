@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import io.meridian.contractspike.CachePolicy
import io.meridian.contractspike.EngineClosedException
import io.meridian.contractspike.EngineConfig
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureCacheKey
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.GridCell
import io.meridian.contractspike.MeridianEngine
import io.meridian.contractspike.PlaceSearchRequest
import io.meridian.contractspike.PlaceSearchResult
import io.meridian.contractspike.PlaceSearcher
import io.meridian.contractspike.WeatherContractEngine
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.WeatherRequest
import io.meridian.contractspike.WeatherSource
import io.meridian.contractspike.WeatherStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull

class PlaceSearchTest {
    private val clock = FixtureClock(1_000).asWeatherClock()
    private val current = WeatherFeature.CURRENT_CONDITIONS
    private val forecast = WeatherRequest(GeoCoordinates(19.43, -99.13), setOf(current))
    private val search = PlaceSearchRequest("Mexico City")

    @Test
    fun recordedHitAndNoMatchesUseTheSharedEngine() = runBlocking {
        val client = HttpClient(MockEngine {
            assertEquals(OpenMeteoGeocoder.HOST, it.url.host)
            val parameters = it.url.parameters
            assertEquals("en", parameters["language"])
            assertEquals("5", parameters["count"])
            assertEquals("json", parameters["format"])
            respond(
                when (parameters["name"]) {
                    "Mexico City" -> RecordedFixtures.GEOCODING_HIT_MEXICO_CITY
                    "Missing" -> RecordedFixtures.GEOCODING_EMPTY
                    else -> error("Unexpected fixture request")
                },
            )
        }) { followRedirects = false }
        MeridianEngine.create(EngineConfig(), client, clock).use { engine ->
            val result = assertIs<PlaceSearchResult.Found>(engine.searchPlaces(search))
            val place = result.places.single()
            assertEquals("Mexico City", place.name)
            assertEquals("MX", place.countryCode)
            assertEquals("America/Mexico_City", place.timeZone?.id)
            assertEquals(GeoCoordinates(19.42847, -99.12766), place.location)
            assertEquals(1_000L, result.completedAtEpochMillis)
            assertEquals("Location data based on GeoNames", result.attributions.single().text)
            val empty = assertIs<PlaceSearchResult.Found>(engine.searchPlaces(PlaceSearchRequest("Missing")))
            assertEquals(emptyList(), empty.places)
            assertEquals(result.attributions, empty.attributions)
        }
    }

    @Test
    fun resultsKeepProviderOrderWithTheRequestedLimit() = runBlocking {
        val recording = RecordedFixtures.GEOCODING_AMBIGUOUS_SPRINGFIELD
        val client = HttpClient(MockEngine {
            assertEquals("Springfield", it.url.parameters["name"])
            assertEquals("es-mx", it.url.parameters["language"])
            assertEquals("2", it.url.parameters["count"])
            respond(recording)
        }) { followRedirects = false }
        MeridianEngine.create(EngineConfig(), client, clock).use { engine ->
            val result = assertIs<PlaceSearchResult.Found>(
                engine.searchPlaces(PlaceSearchRequest("  Springfield ", "es-MX", maxResults = 2)),
            )
            val expected = ((MiniJson.parse(recording) as Map<*, *>)["results"] as List<*>).take(2)
                .map { (it as Map<*, *>)["admin1"] }
            assertEquals(expected, result.places.map { it.admin1 })
        }
    }

    @Test
    fun invalidCoordinatesAreDroppedAndOutOfRangeElevationIsOmitted() = runBlocking {
        val hit = RecordedFixtures.GEOCODING_HIT_MEXICO_CITY
        val row = hit.substringAfter('[').substringBeforeLast(']')
        val invalidElevation = Regex("""("elevation"\s*:\s*)[-0-9.]+""").replace(row) {
            it.groupValues[1] + "9001"
        }
        val invalidLatitude = Regex("""("latitude"\s*:\s*)[-0-9.]+""").replace(row) {
            it.groupValues[1] + "91"
        }
        val client = HttpClient(MockEngine {
            respond("""{"results":[$invalidLatitude,$invalidElevation]}""")
        }) { followRedirects = false }
        MeridianEngine.create(EngineConfig(), client, clock).use { engine ->
            val found = assertIs<PlaceSearchResult.Found>(engine.searchPlaces(search))
            assertEquals("Mexico City", found.places.single().name)
            assertNull(found.places.single().elevationMeters)
        }
    }

    @Test
    fun rateLimitStopsAfterTwoRetriesAndMalformedRecordingStaysTyped() = runBlocking {
        val waits = mutableListOf<Long>()
        var calls = 0
        val client = HttpClient(MockEngine {
            if (++calls <= 3) {
                respond(RecordedFixtures.HTTP_429_LIMIT, HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "2"))
            } else {
                respond(RecordedFixtures.GEOCODING_HIT_MEXICO_CITY.dropLast(1))
            }
        }) { followRedirects = false }
        client.use {
            val geocoder = OpenMeteoGeocoder(client, clock, OpenMeteoBudget()) { waits += it }
            val limited = assertIs<PlaceSearchResult.Unavailable>(geocoder.search(search))
            assertEquals(3, calls)
            assertEquals(listOf(2_000L, 2_000L), waits)
            assertEquals(WeatherProblemCode.RATE_LIMITED, limited.problems.single().code)
            val invalid = assertIs<PlaceSearchResult.Unavailable>(geocoder.search(search))
            assertEquals(WeatherProblemCode.SOURCE_RESPONSE_INVALID, invalid.problems.single().code)
            assertEquals(listOf(GEONAMES_ATTRIBUTION), limited.attributions)
            assertEquals(limited.attributions, invalid.attributions)
        }
    }

    @Test
    fun factorySharesBudgetBetweenForecastAndSearchAndCreditsFailures() = runBlocking {
        for (searchFirst in listOf(false, true)) {
            val hosts = mutableListOf<String>()
            val client = HttpClient(MockEngine {
                hosts += it.url.host
                respond(if (searchFirst) RecordedFixtures.GEOCODING_HIT_MEXICO_CITY else RecordedFixtures.MEXICO_CITY)
            }) { followRedirects = false }
            MeridianEngine.create(EngineConfig(), client, clock, OpenMeteoBudget(perMinute = 1.0)).use { engine ->
                if (searchFirst) {
                    assertIs<PlaceSearchResult.Found>(engine.searchPlaces(search))
                    val weather = engine.fetch(forecast)
                    val unavailable = assertIs<FeatureOutcome.Unavailable>(weather.outcomes[current])
                    assertEquals(WeatherProblemCode.RATE_LIMITED, unavailable.problem.code)
                    assertEquals(listOf(OPEN_METEO_ATTRIBUTION), weather.attributions)
                    assertEquals(listOf(OpenMeteoGeocoder.HOST), hosts)
                } else {
                    val weather = engine.fetch(forecast)
                    assertIs<FeatureOutcome.Available>(weather.outcomes[current])
                    assertEquals(listOf(OPEN_METEO_ATTRIBUTION), weather.attributions)
                    val unavailable = assertIs<PlaceSearchResult.Unavailable>(engine.searchPlaces(search))
                    assertEquals(WeatherProblemCode.RATE_LIMITED, unavailable.problems.single().code)
                    assertEquals(listOf(GEONAMES_ATTRIBUTION), unavailable.attributions)
                    assertEquals(listOf("api.open-meteo.com"), hosts)
                }
            }
        }
    }

    @Test
    fun searchNeverAccessesStoreAndCloseInterruptsIt() = runBlocking {
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey): FeatureData? = error("Unexpected read")
            override suspend fun write(key: FeatureCacheKey, data: FeatureData) = error("Unexpected write")
            override suspend fun clear() = error("Unexpected clear")
        }
        val unusedForecast = object : WeatherSource {
            override suspend fun fetchFeature(request: WeatherRequest, feature: WeatherFeature): FeatureOutcome =
                error("Unexpected forecast")
        }
        val started = CompletableDeferred<Unit>()
        val interrupted = CompletableDeferred<Unit>()
        val searcher = PlaceSearcher { request ->
            if (request == search) PlaceSearchResult.Found(emptyList(), listOf(GEONAMES_ATTRIBUTION), clock.nowEpochMillis())
            else {
                started.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    interrupted.complete(Unit)
                }
            }
        }
        WeatherContractEngine(unusedForecast, clock, store, searcher).use { engine ->
            assertIs<PlaceSearchResult.Found>(engine.searchPlaces(search))
            val pending = async {
                assertFailsWith<EngineClosedException> { engine.searchPlaces(PlaceSearchRequest("Berlin")) }
            }
            started.await()
            engine.close()
            pending.await()
            interrupted.await()
            assertFailsWith<EngineClosedException> { engine.searchPlaces(search) }
        }
        WeatherContractEngine(unusedForecast, clock).use { engine ->
            val unavailable = assertIs<PlaceSearchResult.Unavailable>(engine.searchPlaces(search))
            assertEquals(WeatherProblemCode.SOURCE_UNAVAILABLE, unavailable.problems.single().code)
            assertEquals(listOf(GEONAMES_ATTRIBUTION), unavailable.attributions)
        }
    }

    @Test
    fun requestValidationAndElevationEquality() {
        assertEquals(search, PlaceSearchRequest(" Mexico City "))
        for (bad in listOf("", " x ", "x".repeat(101))) {
            assertFailsWith<IllegalArgumentException> { PlaceSearchRequest(bad) }
        }
        for (bad in listOf("en_US", "x", "fr-", "en-a-ab-a-cd", "en-1901-1901")) {
            assertFailsWith<IllegalArgumentException> { PlaceSearchRequest("Berlin", bad) }
        }
        for (valid in listOf("de", "es-MX", "zh-Hant-TW", "de-CH-1901", "en-u-ca-gregory", "i-klingon", "x-example")) {
            assertEquals(valid, PlaceSearchRequest("Berlin", valid).languageTag)
        }
        assertFailsWith<IllegalArgumentException> { PlaceSearchRequest("Berlin", maxResults = 11) }
        assertFailsWith<IllegalArgumentException> { PlaceSearchRequest("Berlin", timeoutMillis = 0) }
        for (bad in listOf(-501.0, 9_001.0, Double.NaN, Double.POSITIVE_INFINITY)) {
            assertFailsWith<IllegalArgumentException> { forecast.copy(elevationMeters = bad) }
        }
        assertEquals(2_244.5, forecast.copy(elevationMeters = 2_244.5).copy().elevationMeters)
    }

    @Test
    fun forecastUsesWholeMetresAndCachesRoundedElevationAndGridCell() = runBlocking {
        val requests = mutableListOf<Url>()
        val client = HttpClient(MockEngine {
            requests += it.url
            respond(RecordedFixtures.MEXICO_CITY)
        }) { followRedirects = false }
        val records = mutableMapOf<FeatureCacheKey, FeatureData>()
        val store = object : WeatherStore {
            override suspend fun read(key: FeatureCacheKey) = records[key]
            override suspend fun write(key: FeatureCacheKey, data: FeatureData) { records[key] = data }
            override suspend fun clear() = records.clear()
        }
        val source = OpenMeteoSource(client, clock)
        WeatherContractEngine(source, clock, store).use { engine ->
            val low = engine.fetch(forecast.copy(elevationMeters = 2_243.5))
            val live = assertIs<FeatureOutcome.Available>(low.outcomes[current]).data.series.first().samples.first()
            val raw = (MiniJson.parse(RecordedFixtures.MEXICO_CITY) as Map<*, *>)
            assertEquals(
                GridCell(raw["latitude"] as Double, raw["longitude"] as Double, raw["elevation"] as Double),
                live.provenance.nativeResolution?.gridCell,
            )
            val near = forecast.copy(cachePolicy = CachePolicy.PREFER_FRESH, elevationMeters = 2_241.0)
            val cached = assertIs<FeatureOutcome.Available>(engine.fetch(near).outcomes[current]).data.series.first().samples.first()
            val cell = requireNotNull(live.provenance.nativeResolution?.gridCell)
            assertEquals(
                GridCell(FeatureCacheKey.normalise(cell.latitude), FeatureCacheKey.normalise(cell.longitude), cell.elevationMeters),
                cached.provenance.nativeResolution?.gridCell,
            )
            engine.fetch(near.copy(elevationMeters = 2_256.5))
            engine.fetch(near.copy(elevationMeters = null))
            assertEquals(listOf("2244", "2257", null), requests.map { it.parameters["elevation"] })
            assertEquals(setOf(2_240, 2_260, null), records.keys.map { it.elevationMeters }.toSet())
            assertNull(forecast.elevationMeters)
        }
    }
}
