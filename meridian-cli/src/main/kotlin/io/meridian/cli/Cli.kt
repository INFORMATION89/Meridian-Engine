package io.meridian.cli

import io.meridian.Alerts
import io.meridian.FixtureClock
import io.meridian.FixtureScenario
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.MeridianFixtures
import io.meridian.Outcome
import io.meridian.Place as FoundPlace
import io.meridian.Problem
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.PrintStream
import java.time.Instant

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

private const val FIXTURE_NOW_MILLIS = 1_700_000_000_000L

/** Where the forecast is for: typed coordinates, or a place found by name. */
private class Target(val label: String, val latitude: Double, val longitude: Double, val place: FoundPlace?, val credit: String?)

private sealed interface Resolution {
    class Found(val target: Target) : Resolution
    class Stop(val exitCode: Int) : Resolution
}

internal object Cli {
    const val VERSION = "0.1.0"

    fun run(args: List<String>, out: PrintStream, err: PrintStream): Int =
        try {
            when (val command = Args.parse(args)) {
                Command.Help -> { out.println(Args.help); Exit.OK }
                Command.Version -> { out.println("meridian $VERSION"); out.println(Attribution.TEXT_LINE); Exit.OK }
                is Command.Alerts -> runBlocking { engine(command.fixtures).use { alerts(command, it, out, err) } }
                is Command.Forecast -> runBlocking { engine(command.fixtures).use { forecast(command, it, out, err) } }
            }
        } catch (e: UsageException) {
            err.println(e.message)
            Exit.USAGE
        } catch (e: IllegalArgumentException) {
            // The engine refused an argument (for example a malformed language tag).
            err.println(e.message)
            Exit.USAGE
        } catch (e: Exception) {
            err.println("Meridian hit an unexpected problem and stopped.")
            Exit.INTERNAL
        }

    private fun engine(fixtures: Boolean): Meridian =
        if (fixtures) MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(FIXTURE_NOW_MILLIS)) else Meridian.create()

    private suspend fun <T> within(seconds: Int, call: suspend () -> Outcome<T>): Outcome<T> =
        withTimeoutOrNull(seconds * 1000L) { call() } ?: Outcome.Failed(Problem.TIMEOUT, emptyList())

    private fun exitFor(problem: Problem) = if (problem == Problem.RATE_LIMITED) Exit.RATE_LIMITED else Exit.NO_DATA

    private suspend fun alerts(c: Command.Alerts, engine: Meridian, out: PrintStream, err: PrintStream): Int {
        val outcome: Outcome<Alerts> = within(c.timeoutSeconds) { engine.alerts(LatLon(c.latitude, c.longitude), c.languageTag) }
        out.print(AlertsRenderer.render(outcome, c.summary))
        return when {
            outcome is Outcome.Failed -> { err.println(outcome.problem.sentence()); exitFor(outcome.problem) }
            (outcome as Outcome.Ok).stale -> {
                err.println("Some alert data is missing or saved, so this list may be incomplete.")
                Exit.PARTIAL
            }
            else -> Exit.OK
        }
    }

    private suspend fun forecast(c: Command.Forecast, engine: Meridian, out: PrintStream, err: PrintStream): Int {
        val target = when (val resolution = resolve(c, engine, out, err)) {
            is Resolution.Stop -> return resolution.exitCode
            is Resolution.Found -> resolution.target
        }
        return when (val outcome = within(c.timeoutSeconds) { engine.forecast(LatLon(target.latitude, target.longitude)) }) {
            is Outcome.Failed -> {
                err.println(outcome.problem.sentence())
                if (c.json) out.print(JsonRenderer.error(outcome.problem.name.lowercase(), emptyMap(), target.credit))
                exitFor(outcome.problem)
            }
            is Outcome.Ok -> {
                val report = Report(
                    target.label, target.latitude, target.longitude, target.place, outcome.attributions.single(), target.credit,
                    c.fixtures, c.units, Instant.ofEpochMilli(outcome.fetchedAt.toEpochMilliseconds()), outcome.value, c.views, c.hours, c.days,
                )
                out.print(if (c.json) JsonRenderer.render(report) else TextRenderer.render(report))
                if (report.shown() < c.views.size || outcome.stale) {
                    err.println("Some of the data is missing, so this forecast is incomplete.")
                    Exit.PARTIAL
                } else {
                    Exit.OK
                }
            }
        }
    }

    private suspend fun resolve(c: Command.Forecast, engine: Meridian, out: PrintStream, err: PrintStream): Resolution {
        val place = c.place
        if (place is Place.Coordinates) return Resolution.Found(Target("Location", place.latitude, place.longitude, null, null))
        place as Place.Name
        val outcome = within(c.timeoutSeconds) { engine.searchPlaces(place.text) }
        val credit = (outcome as? Outcome.Ok)?.attributions?.firstOrNull()?.linkedText() ?: Attribution.LOCATION_LINE
        return when (val found = GeoLookup.of(place.text, outcome)) {
            is GeoLookup.Found -> Resolution.Found(
                Target(found.place.label(), found.place.location.latitude, found.place.location.longitude, found.place, credit),
            )
            GeoLookup.NotFound -> {
                err.println("No place found called \"${place.text}\". Check the spelling or give a latitude and longitude.")
                if (c.json) out.print(JsonRenderer.error("not_found", JsonRenderer.candidates(place.text, emptyList()), credit))
                Resolution.Stop(Exit.PLACE)
            }
            is GeoLookup.Ambiguous -> {
                err.println("\"${place.text}\" matches several places. Add the country or give a latitude and longitude:")
                for (p in found.candidates) err.println("  ${p.label()}: ${Fmt.two(p.location.latitude)} ${Fmt.two(p.location.longitude)}")
                err.println(credit)
                if (c.json) out.print(JsonRenderer.error("ambiguous", JsonRenderer.candidates(place.text, found.candidates), credit))
                Resolution.Stop(Exit.PLACE)
            }
            GeoLookup.RateLimited -> {
                err.println("The place search reached its free request limit. Try again in a few minutes.")
                Resolution.Stop(Exit.RATE_LIMITED)
            }
            GeoLookup.Unavailable -> {
                err.println("Could not look up the place name. Check your internet connection or give a latitude and longitude.")
                Resolution.Stop(Exit.NO_DATA)
            }
        }
    }
}
