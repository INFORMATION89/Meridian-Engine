package io.meridian.cli

import io.meridian.contractspike.AlertCoverage
import io.meridian.contractspike.AlertRequest
import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.EngineConfig
import io.meridian.contractspike.EngineSource
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.MeridianEngine
import io.meridian.contractspike.MeridianFixtures
import io.meridian.contractspike.PlaceSearchRequest
import io.meridian.contractspike.PlaceSearchResult
import io.meridian.contractspike.WeatherContractEngine
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.StorageOption
import io.meridian.contractspike.WeatherRequest
import kotlinx.coroutines.runBlocking
import java.io.PrintStream

/** Exit codes, documented in `--help` and the M1 spec. */
internal object Exit {
    const val OK = 0
    const val PARTIAL = 1
    const val USAGE = 2
    const val PLACE = 3
    const val NO_DATA = 4
    const val RATE_LIMITED = 5
    const val INTERNAL = 10
}

internal object Cli {
    const val VERSION = "0.1.0"
    const val FIXTURE_NOW_MILLIS = 1_700_000_000_000L

    fun run(args: List<String>, out: PrintStream, err: PrintStream, geocoder: Geocoder? = null): Int =
        try {
            when (val command = Args.parse(args)) {
                Command.Help -> { out.println(Args.help); Exit.OK }
                Command.Version -> { out.println("meridian $VERSION"); out.println(Attribution.TEXT_LINE); Exit.OK }
                is Command.Alerts -> runBlocking { alerts(command, out, err) }
                is Command.Forecast -> runBlocking { forecast(command, out, err, geocoder) }
            }
        } catch (e: UsageException) {
            err.println(e.message)
            Exit.USAGE
        } catch (e: Exception) {
            err.println("Meridian hit an unexpected problem and stopped.")
            Exit.INTERNAL
        }

    private suspend fun alerts(c: Command.Alerts, out: PrintStream, err: PrintStream): Int {
        val engine = if (c.fixtures) {
            MeridianFixtures.alertsEngine(FixtureClock(FIXTURE_NOW_MILLIS), StorageOption.none())
        } else {
            MeridianEngine.create(EngineConfig(listOf(EngineSource.openMeteo()), StorageOption.none()))
        }
        val result = engine.use {
            it.getAlerts(AlertRequest(GeoCoordinates(c.latitude, c.longitude), c.languageTag, timeoutMillis = c.timeoutSeconds * 1000L))
        }
        out.print(AlertsRenderer.render(result, c.summary))
        val codes = result.problems.map { it.code.name }
        return when {
            result.coverage == AlertCoverage.UNKNOWN -> {
                err.println(ProblemText.of(if ("RATE_LIMITED" in codes) "RATE_LIMITED" else codes.firstOrNull() ?: "INTERNAL_ERROR"))
                if ("RATE_LIMITED" in codes) Exit.RATE_LIMITED else Exit.NO_DATA
            }
            codes.isNotEmpty() || result.freshness != DataFreshness.FRESH -> {
                err.println("Some alert data is missing or saved, so this list may be incomplete.")
                Exit.PARTIAL
            }
            else -> Exit.OK
        }
    }

    private suspend fun forecast(c: Command.Forecast, out: PrintStream, err: PrintStream, injected: Geocoder?): Int {
        val engine = if (c.fixtures) {
            MeridianFixtures.openMeteoEngine(FixtureClock(FIXTURE_NOW_MILLIS), StorageOption.none())
        } else {
            MeridianEngine.create(EngineConfig(listOf(EngineSource.openMeteo()), StorageOption.none()))
        }
        return engine.use { forecast(c, out, err, injected, it) }
    }

    private suspend fun forecast(
        c: Command.Forecast,
        out: PrintStream,
        err: PrintStream,
        injected: Geocoder?,
        engine: WeatherContractEngine,
    ): Int {
        var label: String
        var latitude: Double
        var longitude: Double
        var country: String? = null
        var admin: String? = null
        var elevationMeters: Double? = null
        var locationCredit: String? = null
        when (val place = c.place) {
            is Place.Coordinates -> {
                latitude = place.latitude
                longitude = place.longitude
                label = "Location"
            }
            is Place.Name -> {
                val lookup = if (injected != null) {
                    injected.lookup(place.text, c.timeoutSeconds)
                } else {
                    val result = engine.searchPlaces(PlaceSearchRequest(place.text, timeoutMillis = c.timeoutSeconds * 1000L))
                    locationCredit = result.attributions.firstOrNull()?.linkedText()
                    when (result) {
                        is PlaceSearchResult.Found -> GeoParsing.choose(place.text, result.places)
                        is PlaceSearchResult.Unavailable ->
                            if (result.problems.any { it.code == WeatherProblemCode.RATE_LIMITED }) GeoLookup.RateLimited
                            else GeoLookup.Unavailable
                    }
                }
                val credit = locationCredit ?: Attribution.LOCATION_LINE
                locationCredit = credit
                when (val found = lookup) {
                    is GeoLookup.Found -> {
                        label = found.place.label()
                        latitude = found.place.location.latitude
                        longitude = found.place.location.longitude
                        country = found.place.country
                        admin = found.place.admin1
                        elevationMeters = found.place.elevationMeters
                    }
                    GeoLookup.NotFound -> {
                        err.println("No place found called \"${place.text}\". Check the spelling or give a latitude and longitude.")
                        if (c.json) out.print(JsonRenderer.placeError("not_found", place.text, emptyList(), credit))
                        return Exit.PLACE
                    }
                    is GeoLookup.Ambiguous -> {
                        err.println("\"${place.text}\" matches several places. Add the country or give a latitude and longitude:")
                        for (p in found.candidates) {
                            err.println("  ${p.label()}: ${Fmt.two(p.location.latitude)} ${Fmt.two(p.location.longitude)}")
                        }
                        err.println(credit)
                        if (c.json) out.print(JsonRenderer.placeError("ambiguous", place.text, found.candidates, credit))
                        return Exit.PLACE
                    }
                    GeoLookup.RateLimited -> {
                        err.println("The place search reached its free request limit. Try again in a few minutes.")
                        return Exit.RATE_LIMITED
                    }
                    GeoLookup.Unavailable -> {
                        err.println("Could not look up the place name. Check your internet connection or give a latitude and longitude.")
                        return Exit.NO_DATA
                    }
                }
            }
        }

        val features = c.views.map { it.feature() }.toSet()
        val request = WeatherRequest(
            GeoCoordinates(latitude, longitude), features,
            timeoutMillis = c.timeoutSeconds * 1000L,
            elevationMeters = elevationMeters,
        )
        val result = engine.fetch(request)

        val order = View.entries.filter { it in c.views }
        val views = linkedMapOf<View, ViewData?>()
        val problems = mutableListOf<Pair<View, String>>()
        var partial = false
        for (view in order) {
            val outcome = result.outcomes[view.feature()]
            val data = when (outcome) {
                is FeatureOutcome.Available -> outcome.data
                is FeatureOutcome.Partial -> outcome.data
                else -> null
            }
            outcome?.problemCodes()?.forEach { problems += view to it }
            if (outcome == null) problems += view to "INTERNAL_ERROR"
            if (outcome is FeatureOutcome.Partial) partial = true
            val limit = if (view == View.HOURLY) c.hours else c.days
            val built = data?.let { Rows.build(view, it, c.units, result.completedAtEpochMillis, limit) }
            views[view] = built?.takeIf { it.rows.isNotEmpty() }
            if (built != null && built.rows.isEmpty()) problems += view to "SOURCE_RESPONSE_INVALID"
        }

        val report = Report(
            label = label, latitude = latitude, longitude = longitude, country = country, admin = admin,
            weatherAttribution = result.attributions.single(),
            locationCredit = locationCredit,
            fixtures = c.fixtures, units = c.units, fetchedAtMillis = result.completedAtEpochMillis,
            views = views, problems = problems,
        )
        out.print(if (c.json) JsonRenderer.render(report) else TextRenderer.render(report))

        val shown = views.values.count { it != null }
        return when {
            shown == 0 -> {
                val codes = problems.map { it.second }
                val first = codes.firstOrNull() ?: "INTERNAL_ERROR"
                err.println(ProblemText.of(if ("RATE_LIMITED" in codes) "RATE_LIMITED" else first))
                if ("RATE_LIMITED" in codes) Exit.RATE_LIMITED else Exit.NO_DATA
            }
            shown < views.size || partial -> {
                err.println("Some of the data is missing, so this forecast is incomplete.")
                Exit.PARTIAL
            }
            else -> Exit.OK
        }
    }
}
