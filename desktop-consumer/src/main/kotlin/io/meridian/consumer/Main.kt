package io.meridian.consumer

import io.meridian.AlertCoverage
import io.meridian.Cache
import io.meridian.FixtureClock
import io.meridian.FixtureObserver
import io.meridian.FixtureScenario
import io.meridian.LatLon
import io.meridian.MeridianFixtures
import io.meridian.Outcome
import io.meridian.Storage
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.minutes

private val mexicoCity = LatLon(19.4326, -99.1332)

/** A standalone Kotlin consumer: the public API only, built-in sample data, no network. */
suspend fun main() {
    val clock = FixtureClock(1_700_000_000_000)
    MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, clock).use { engine ->
        val forecast = engine.forecast(mexicoCity)
        check(forecast is Outcome.Ok)
        check(forecast.value.timeZone == "America/Mexico_City" && forecast.value.current?.temperatureC == 18.0)
        check(forecast.value.hourly.size == 3 && forecast.attributions.single().url == "https://open-meteo.com/")
        val places = engine.searchPlaces("Mexico City")
        check(places is Outcome.Ok && places.value.single().name == "Mexico City")
        check(places.attributions.single().url == "https://www.geonames.org")
        val alerts = engine.alerts(mexicoCity)
        check(alerts is Outcome.Ok && alerts.value.coverage == AlertCoverage.COVERED && alerts.value.alerts.size == 1)
    }
    offlineSavedForecast()
    cancellingTheCallCancelsTheSourceCall()
    println("MERIDIAN_MER-0_1_OK")
}

/** One call while online saves the forecast; when the source then fails the saved copy is returned as stale. */
private suspend fun offlineSavedForecast() {
    val clock = FixtureClock(1_700_000_000_000)
    MeridianFixtures.create(FixtureScenario.AVAILABLE_THEN_FAILS, clock, Storage.InMemory).use { engine ->
        val cache = Cache.AllowStale(1.minutes)
        val online = engine.forecast(mexicoCity, cache)
        check(online is Outcome.Ok && !online.stale)
        clock.advanceBy(1_500)
        val offline = engine.forecast(mexicoCity, cache)
        check(offline is Outcome.Ok && offline.stale && offline.fetchedAt == online.fetchedAt && offline.value == online.value)
    }
}

private suspend fun cancellingTheCallCancelsTheSourceCall() {
    val observer = FixtureObserver()
    MeridianFixtures.create(FixtureScenario.SOURCE_WAITS_UNTIL_CANCELLED, FixtureClock(1_000), observer = observer).use { engine ->
        coroutineScope {
            val call = launch { engine.forecast(mexicoCity) }
            awaitTrue("source call started") { observer.started }
            call.cancelAndJoin()
            awaitTrue("source call cancelled") { observer.cancelled }
        }
    }
}

private fun awaitTrue(what: String, timeoutMillis: Long = 5_000, condition: () -> Boolean) {
    val deadline = System.nanoTime() + timeoutMillis * 1_000_000
    while (!condition()) {
        check(System.nanoTime() < deadline) { "Timed out waiting for: $what" }
        Thread.sleep(10)
    }
}
