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
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val mexicoCity = LatLon(19.4326, -99.1332)

/**
 * A standalone Kotlin consumer: the public API only, built-in sample data, no network.
 * The one exception is the manual `live-air` argument, which calls the real air quality service.
 */
suspend fun main(args: Array<String>) {
    if (args.singleOrNull() == "live-air") return liveAirQuality()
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
            awaitTrue { observer.started }
            call.cancelAndJoin()
            awaitTrue { observer.cancelled }
        }
    }
}

private suspend fun awaitTrue(condition: () -> Boolean) = withTimeout(5.seconds) {
    while (!condition()) delay(10)
}
