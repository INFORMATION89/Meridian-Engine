package io.meridian.cli

import io.meridian.Alerts
import io.meridian.Blend
import io.meridian.Forecast
import io.meridian.FixtureClock
import io.meridian.FixtureScenario
import io.meridian.LatLon
import io.meridian.Meridian
import io.meridian.MeridianFixtures
import io.meridian.Outcome
import io.meridian.Place as FoundPlace
import io.meridian.Problem
import io.meridian.Storage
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

private const val MILLIS_PER_SECOND = 1_000L

/** Where a run writes: results to [out], one-line explanations to [err]. */
private class Console(val out: PrintStream, val err: PrintStream)

internal object Cli {
    const val VERSION = "0.1.0"

    /** Runs one command. A usage mistake (or an argument the engine refuses) is one sentence and exit 2; nothing else leaks. */
    fun run(args: List<String>, out: PrintStream, err: PrintStream, style: Style = Style.PLAIN): Int =
        try {
            execute(Args.parse(args), Console(out, err), style)
        } catch (e: IllegalArgumentException) {
            err.println(e.message)
            Exit.USAGE
        } catch (_: Exception) {
            err.println("Meridian hit an unexpected problem and stopped.")
            Exit.INTERNAL
        }

    @Suppress("CyclomaticComplexMethod") // One flat branch per command.
    private fun execute(command: Command, console: Console, style: Style): Int = when (command) {
        Command.Help -> Exit.OK.also { console.out.println(Args.help) }
        Command.Version -> Exit.OK.also { console.out.println("meridian $VERSION\n${Attribution.TEXT_LINE}") }
        is Command.Alerts -> withEngine(command.fixtures) { alerts(command, it, console) }
        is Command.Forecast -> withEngine(command.fixtures) { forecast(command, it, console, style) }
        is Command.Places -> places(command, console)
    }

    private fun <T> withEngine(fixtures: Boolean, block: suspend (Meridian) -> T): T = runBlocking {
        val engine = if (fixtures) MeridianFixtures.create(FixtureScenario.ALL_AVAILABLE, FixtureClock(FIXTURE_NOW_MILLIS)) else {
            // The key comes from the environment only, so it stays out of shell history.
            Meridian.create(Storage.None, System.getenv("MERIDIAN_ACCUWEATHER_KEY").orEmpty())
        }
        engine.use { block(it) }
    }

    private suspend fun <T : Any> within(seconds: Int, call: suspend () -> Outcome<T>): Outcome<T> =
        withTimeoutOrNull(seconds * MILLIS_PER_SECOND) { call() } ?: Outcome.Failed(Problem.TIMEOUT, emptyList())

    private fun exitFor(problem: Problem) = if (problem == Problem.RATE_LIMITED) Exit.RATE_LIMITED else Exit.NO_DATA

    private suspend fun alerts(c: Command.Alerts, engine: Meridian, console: Console): Int {
        val outcome: Outcome<Alerts> = within(c.timeoutSeconds) { engine.alerts(LatLon(c.latitude, c.longitude), c.languageTag) }
        console.out.print(AlertsRenderer.render(outcome, c.summary))
        return when {
            outcome is Outcome.Failed -> { console.err.println(outcome.problem.sentence()); exitFor(outcome.problem) }
            (outcome as Outcome.Ok).stale -> {
                console.err.println("Some alert data is missing or saved, so this list may be incomplete.")
                Exit.PARTIAL
            }
            else -> Exit.OK
        }
    }

    private suspend fun forecast(c: Command.Forecast, engine: Meridian, console: Console, style: Style): Int {
        val target = when (val resolution = resolve(c, engine, console)) {
            is Resolution.Stop -> return resolution.exitCode
            is Resolution.Found -> resolution.target
        }
        val where = LatLon(target.latitude, target.longitude)
        val request: suspend () -> Outcome<Any> = { if (c.blend) engine.blend(where) else engine.forecast(where, model = c.model) }
        return when (val outcome = within(c.timeoutSeconds, request)) {
            is Outcome.Failed -> {
                console.err.println(outcome.problem.sentence(c.model))
                if (c.json) {
                    val code = outcome.problem.name.lowercase()
                    val weather = outcome.attributions.singleOrNull()
                    console.out.print(JsonRenderer.error(code, emptyMap(), target.credit, schema(c), FailedSource(c.model, weather)))
                }
                exitFor(outcome.problem)
            }
            is Outcome.Ok -> show(c, target, outcome, console, style)
        }
    }

    private fun schema(c: Command.Forecast) = if (c.blend) JsonRenderer.BLEND_SCHEMA else JsonRenderer.SCHEMA

    private fun show(c: Command.Forecast, target: Target, outcome: Outcome.Ok<Any>, console: Console, style: Style): Int {
        val blend = outcome.value as? Blend
        val fetchedAt = Instant.ofEpochMilli(outcome.fetchedAt.toEpochMilliseconds())
        val report = Report(
            target.label, target.latitude, target.longitude, target.place, outcome.attributions.single(), target.credit,
            c.fixtures, c.units, fetchedAt, blend?.forecast ?: outcome.value as Forecast, c.views, c.hours, c.days, c.model, blend,
        )
        console.out.print(if (c.json) JsonRenderer.render(report) else TextRenderer.render(report, style))
        val complete = report.shown() == c.views.size && !outcome.stale
        if (!complete) console.err.println("Some of the data is missing, so this forecast is incomplete.")
        return if (complete) Exit.OK else Exit.PARTIAL
    }

    private suspend fun resolve(c: Command.Forecast, engine: Meridian, console: Console): Resolution =
        when (val place = c.place) {
            is Place.Coordinates -> Resolution.Found(Target("Location", place.latitude, place.longitude, null, null))
            is Place.Name -> byName(place.text, c, engine, console)
            is Place.Saved -> saved(place.index, console)
        }

    private fun saved(index: Int, console: Console): Resolution = try {
        val places = PlaceStore.default().load()
        val place = places.getOrNull(index - 1)
        if (place == null) {
            console.err.println("There is no saved place $index; there are ${places.size}.")
            Resolution.Stop(Exit.USAGE)
        } else {
            Resolution.Found(Target(place.name, place.latitude, place.longitude, null, null))
        }
    } catch (e: PlacesException) {
        console.err.println(e.message)
        Resolution.Stop(e.exitCode)
    }

    private suspend fun byName(query: String, c: Command.Forecast, engine: Meridian, console: Console): Resolution {
        val outcome = within(c.timeoutSeconds) { engine.searchPlaces(query) }
        val credit = (outcome as? Outcome.Ok)?.attributions?.firstOrNull()?.linkedText() ?: Attribution.LOCATION_LINE
        return when (val found = GeoLookup.of(query, outcome)) {
            is GeoLookup.Found -> {
                val place = found.place
                Resolution.Found(Target(place.label(), place.location.latitude, place.location.longitude, place, credit))
            }
            is GeoLookup.Refused -> Resolution.Stop(refuse(found, query, credit, c, console))
        }
    }

    private suspend fun lookup(name: String, timeoutSeconds: Int, fixtures: Boolean): Pair<GeoLookup, String> =
        withEngine(fixtures) { engine ->
            val outcome = within(timeoutSeconds) { engine.searchPlaces(name) }
            val credit = (outcome as? Outcome.Ok)?.attributions?.firstOrNull()?.linkedText() ?: Attribution.LOCATION_LINE
            GeoLookup.of(name, outcome) to credit
        }

    private fun showPlaces(places: List<SavedPlace>, json: Boolean, console: Console, message: String? = null) {
        if (json) {
            console.out.println(PlaceStore.json(places))
        } else {
            message?.let { console.out.println(it) }
            console.out.println(PlaceStore.text(places))
        }
    }

    /** The CLI-owned saved-place list; no engine call except to resolve a typed name. */
    private fun places(c: Command.Places, console: Console): Int = try {
        when (val action = c.action) {
            PlacesAction.List -> {
                showPlaces(PlaceStore.default().load(), c.json, console)
                Exit.OK
            }
            is PlacesAction.Add -> addPlace(action, c, console)
            is PlacesAction.Remove -> {
                val updated = PlaceStore.removed(PlaceStore.default().load(), action.selector)
                PlaceStore.default().save(updated)
                showPlaces(updated, c.json, console, "Removed saved place ${action.selector}.")
                Exit.OK
            }
            PlacesAction.Clear -> {
                PlaceStore.default().save(emptyList())
                showPlaces(emptyList(), c.json, console, "Cleared saved places.")
                Exit.OK
            }
        }
    } catch (e: PlacesException) {
        console.err.println(e.message)
        e.exitCode
    }

    private sealed interface Named {
        class Found(val place: SavedPlace) : Named
        class Refused(val exitCode: Int) : Named
    }

    private fun namedPlace(text: String, label: String?, c: Command.Places, console: Console): Named {
        val (result, credit) = runBlocking { lookup(text, c.timeoutSeconds, c.fixtures) }
        return when (result) {
            is GeoLookup.Found -> Named.Found(
                SavedPlace(label ?: result.place.label(), result.place.location.latitude, result.place.location.longitude),
            )
            is GeoLookup.Refused -> {
                console.err.println(explanation(result, text))
                for (p in (result as? GeoLookup.Ambiguous)?.candidates.orEmpty()) {
                    console.err.println("  ${p.label()}: ${Fmt.two(p.location.latitude)} ${Fmt.two(p.location.longitude)}")
                }
                if ((result as? GeoLookup.Ambiguous)?.candidates?.isNotEmpty() == true) console.err.println(credit)
                Named.Refused(result.exitCode)
            }
        }
    }

    private fun addPlace(action: PlacesAction.Add, c: Command.Places, console: Console): Int {
        val place = when (val target = action.place) {
            is Place.Coordinates -> SavedPlace(
                action.label ?: "${Fmt.two(target.latitude)}, ${Fmt.two(target.longitude)}",
                target.latitude,
                target.longitude,
            )
            is Place.Name -> when (val named = namedPlace(target.text, action.label, c, console)) {
                is Named.Found -> named.place
                is Named.Refused -> return named.exitCode
            }
            is Place.Saved -> throw UsageException("--saved is not a place to save.")
        }
        val updated = PlaceStore.added(PlaceStore.default().load(), place)
        PlaceStore.default().save(updated)
        showPlaces(updated, c.json, console, "Saved ${place.name} (${Fmt.two(place.latitude)}, ${Fmt.two(place.longitude)}).")
        return Exit.OK
    }

    private fun explanation(lookup: GeoLookup.Refused, query: String): String = when (lookup) {
        is GeoLookup.Ambiguous -> "\"$query\" matches several places. Add the country or give a latitude and longitude:"
        GeoLookup.NotFound -> "No place found called \"$query\". Check the spelling or give a latitude and longitude."
        GeoLookup.RateLimited -> "The place search reached its free request limit. Try again in a few minutes."
        GeoLookup.Unavailable -> "Could not look up the place name. Check your internet connection or give a latitude and longitude."
    }

    /** Says why no single place was found and returns the exit code. */
    private fun refuse(lookup: GeoLookup.Refused, query: String, credit: String, c: Command.Forecast, console: Console): Int {
        val candidates = (lookup as? GeoLookup.Ambiguous)?.candidates.orEmpty()
        console.err.println(explanation(lookup, query))
        for (p in candidates) console.err.println("  ${p.label()}: ${Fmt.two(p.location.latitude)} ${Fmt.two(p.location.longitude)}")
        if (candidates.isNotEmpty()) console.err.println(credit)
        lookup.jsonCode?.takeIf { c.json }?.let { console.out.print(JsonRenderer.error(it, JsonRenderer.candidates(query, candidates), credit, schema(c))) }
        return lookup.exitCode
    }
}
