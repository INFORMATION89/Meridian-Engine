package io.meridian.consumer

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.WeatherContractDemo
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.FixtureObserver
import io.meridian.contractspike.FixtureScenario
import io.meridian.contractspike.MeridianFixtures
import io.meridian.contractspike.PlaceSearchRequest
import io.meridian.contractspike.PlaceSearchResult
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.StorageOption
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.fetchAsync
import io.meridian.contractspike.searchPlacesAsync
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalWeatherContractSpike::class)
suspend fun main() {
    val publicEngine = WeatherContractDemo.createEngine()
    val publicResult = publicEngine.fetch(WeatherContractDemo.sampleRequest())
    val current = publicResult.outcomes[WeatherFeature.CURRENT_CONDITIONS]
    check(current is FeatureOutcome.Available)
    // Test 9: read one sample's valid time, value and provider id through the public API.
    val sample = current.data.series[0].samples[0]
    check((sample.validTime as ValidTime.At).epochMillis == 950L)
    check((sample.value as SampleValue.Present).value == 18.0)
    check(sample.provenance.source?.providerId == "fixture-local")

    val contractSummary = WeatherContractDemo.verifySampleRequest()
    check(contractSummary == "current=available;hourly=unavailable;air=18.0C;apparent=21.0C")
    check(
        WeatherContractDemo.verifyOfflineCache() ==
            "online=available;offline=stale;fetchedAt=1000;problems=SOURCE_UNAVAILABLE,STALE_CACHE_USED"
    )
    // L15: cancelling the CompletableFuture from fetchAsync cancels the source call.
    val observer = FixtureObserver()
    MeridianFixtures.engine(
        FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED,
        FixtureClock(1_000),
        StorageOption.none(),
        observer,
    ).use { engine ->
        val future = engine.fetchAsync(WeatherContractDemo.sampleRequest())
        awaitTrue("source call started") { observer.started }
        check(future.cancel(true))
        awaitTrue("source call cancelled") { observer.cancelled }
        check(future.isCancelled)
    }
    publicEngine.close()
    // Task 27: an Open-Meteo forecast from fixtures through the public factory path.
    MeridianFixtures.openMeteoEngine(FixtureClock(1_700_000_000_000), StorageOption.none()).use { engine ->
        val forecast = engine.fetch(WeatherContractDemo.sampleRequest())
        val now = forecast.outcomes[WeatherFeature.CURRENT_CONDITIONS]
        check(now is FeatureOutcome.Available)
        check(now.data.series[0].samples[0].provenance.source?.providerId == "open-meteo")
        check(forecast.outcomes[WeatherFeature.HOURLY_FORECAST] is FeatureOutcome.Available)
        val search = engine.searchPlacesAsync(PlaceSearchRequest("Mexico City")).get(5, TimeUnit.SECONDS)
        check(search is PlaceSearchResult.Found && search.places.single().name == "Mexico City")
        check(search.attributions.single().url == "https://www.geonames.org")
    }
    println("MERIDIAN_MER-0_1_OK")
}

private fun awaitTrue(what: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
    val deadline = System.nanoTime() + timeoutMillis * 1_000_000
    while (!condition()) {
        check(System.nanoTime() < deadline) { "Timed out waiting for: $what" }
        Thread.sleep(10)
    }
}
