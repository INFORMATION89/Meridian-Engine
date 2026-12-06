package io.meridian.cli

internal enum class View { CURRENT, HOURLY, DAILY }

internal enum class Units { METRIC, IMPERIAL }

internal sealed interface Place {
    class Coordinates(val latitude: Double, val longitude: Double) : Place
    class Name(val text: String) : Place
}

internal sealed interface Command {
    object Help : Command
    object Version : Command
    data class Forecast(
        val place: Place,
        val views: Set<View>,
        val hours: Int,
        val days: Int,
        val units: Units,
        val json: Boolean,
        val timeoutSeconds: Int,
        /** Built-in sample data, no network. For tests and CI. */
        val fixtures: Boolean,
    ) : Command

    data class Alerts(
        val latitude: Double,
        val longitude: Double,
        val languageTag: String?,
        val timeoutSeconds: Int,
        /** Print only coverage, alert count and problem codes (no alert text). For CI logs. */
        val summary: Boolean,
        /** Built-in synthetic alert feed, no network. For tests and CI. */
        val fixtures: Boolean,
    ) : Command
}

/** A mistake in how the command was typed. [message] is one plain sentence. */
internal class UsageException(message: String) : IllegalArgumentException(message)

internal object Args {
    const val MAX_DAYS = 10
    const val MAX_HOURS = 48
    private const val DEFAULT_HOURS = 24
    private const val DEFAULT_TIMEOUT = 15
    private const val MAX_TIMEOUT = 60
    private const val MAX_PLACE_NAME = 100
    private const val MAX_LATITUDE = 90.0
    private const val MAX_LONGITUDE = 180.0

    private val COMMANDS: Map<String, (List<String>) -> Command> = mapOf(
        "--help" to { _ -> Command.Help },
        "-h" to { _ -> Command.Help },
        "help" to { _ -> Command.Help },
        "--version" to { _ -> Command.Version },
        "forecast" to { rest -> forecast(rest) },
        "alerts" to { rest -> alerts(rest) },
    )

    fun parse(args: List<String>): Command {
        val word = args.firstOrNull()
            ?: throw UsageException("Tell Meridian what to do, for example: meridian forecast 19.43 -99.13")
        val command = COMMANDS[word] ?: throw UsageException("Unknown command \"$word\". Try: meridian --help")
        return command(args.drop(1))
    }

    /** The arguments of one command, read left to right. */
    private class Reader(private val args: List<String>) {
        private var index = 0

        fun hasNext() = index < args.size

        fun next(): String = args[index++]

        /** The value of option [name]: its inline `=value`, else the next argument. */
        fun value(name: String, inline: String?): String {
            if (inline != null) return inline
            if (!hasNext()) throw UsageException("$name needs a value.")
            return next()
        }
    }

    /** What each option of a command does to its settings [S]: flags take no value, valued options take one. */
    private class Options<S>(
        private val flags: Map<String, S.() -> Unit>,
        private val valued: Map<String, S.(String) -> Unit>,
    ) {
        /** Applies the `--name[=value]` option in [token]; true when it is `--help`, which changes nothing. */
        fun apply(settings: S, token: String, reader: Reader): Boolean {
            val (name, inline) = split(token)
            val flag = flags[name]
            val setter = valued[name]
            when {
                name == "--help" -> return true
                flag != null -> flag(settings)
                setter != null -> setter(settings, reader.value(name, inline))
                else -> throw UsageException("Unknown option \"$name\". Try: meridian --help")
            }
            return false
        }
    }

    /** Splits `--name=value` into the name and the inline value (null without `=`). */
    private fun split(token: String): Pair<String, String?> {
        val eq = token.indexOf('=')
        return if (eq >= 0) token.substring(0, eq) to token.substring(eq + 1) else token to null
    }

    private fun looksLikeNumber(token: String): Boolean =
        token.firstOrNull()?.let { it.isDigit() || (it in "-+." && startsDigits(token.drop(1))) } == true

    private fun startsDigits(rest: String) = rest.firstOrNull()?.let { it.isDigit() || it == '.' } == true

    private class ForecastSettings {
        val views = linkedSetOf<View>()
        var hours = DEFAULT_HOURS
        var days = MAX_DAYS
        var units = Units.METRIC
        var json = false
        var timeout = DEFAULT_TIMEOUT
        var fixtures = false

        fun build(place: Place) = Command.Forecast(
            place, if (views.isEmpty()) View.entries.toSet() else views, hours, days, units, json, timeout, fixtures,
        )
    }

    private val FORECAST_OPTIONS = Options<ForecastSettings>(
        flags = mapOf(
            "--current" to { views += View.CURRENT },
            "--hourly" to { views += View.HOURLY },
            "--daily" to { views += View.DAILY },
            "--json" to { json = true },
            "--fixtures" to { fixtures = true },
        ),
        valued = mapOf(
            "--hours" to { hours = intOf("--hours", it, 1..MAX_HOURS) },
            "--days" to { days = intOf("--days", it, 1..MAX_DAYS) },
            "--timeout" to { timeout = intOf("--timeout", it, 1..MAX_TIMEOUT) },
            "--units" to { units = unitsOf(it) },
        ),
    )

    private fun forecast(args: List<String>): Command {
        val reader = Reader(args)
        val settings = ForecastSettings()
        val positional = mutableListOf<String>()
        while (reader.hasNext()) {
            if (consume(reader.next(), reader, settings, positional)) return Command.Help
        }
        return settings.build(placeOf(positional))
    }

    /** Handles one forecast argument: an option, or a value for the place. True when it is `--help`. */
    private fun consume(
        token: String,
        reader: Reader,
        settings: ForecastSettings,
        positional: MutableList<String>,
    ): Boolean {
        if (!token.startsWith("--")) {
            positional += positionalOf(token)
            return false
        }
        return FORECAST_OPTIONS.apply(settings, token, reader)
    }

    /** A value that is not an option: negative numbers are values, other dashes are mistakes. */
    private fun positionalOf(token: String): String {
        if (token.startsWith("-") && !looksLikeNumber(token)) {
            throw UsageException("Unknown option \"$token\". Try: meridian --help")
        }
        return token
    }

    private fun placeOf(positional: List<String>): Place = when (positional.size) {
        0 -> throw UsageException("Give a latitude and longitude, or a place name in quotes.")
        1 -> singlePlace(positional[0])
        2 -> Place.Coordinates(
            coordinate("latitude", positional[0], MAX_LATITUDE),
            coordinate("longitude", positional[1], MAX_LONGITUDE),
        )
        else -> throw UsageException(
            "Too many values. Put a place name in quotes, for example: meridian forecast \"Mexico City\"",
        )
    }

    private fun singlePlace(text: String): Place {
        if (looksLikeNumber(text)) throw UsageException("Give both a latitude and a longitude.")
        val name = text.trim()
        if (name.length !in 2..MAX_PLACE_NAME) throw UsageException("The place name must have 2 to 100 characters.")
        return Place.Name(name)
    }

    private fun intOf(name: String, text: String, range: IntRange): Int =
        text.toIntOrNull()?.takeIf { it in range }
            ?: throw UsageException("$name must be a whole number from ${range.first} to ${range.last}.")

    private fun unitsOf(text: String): Units = when (text.lowercase()) {
        "metric" -> Units.METRIC
        "imperial" -> Units.IMPERIAL
        else -> throw UsageException("--units must be metric or imperial.")
    }

    private class AlertsSettings {
        var lat: Double? = null
        var lon: Double? = null
        var lang: String? = null
        var timeout = DEFAULT_TIMEOUT
        var summary = false
        var fixtures = false

        fun build(): Command {
            val latitude = lat
            val longitude = lon
            if (latitude == null || longitude == null) throw UsageException("Give both --lat and --lon.")
            return Command.Alerts(latitude, longitude, lang, timeout, summary, fixtures)
        }
    }

    private val ALERTS_OPTIONS = Options<AlertsSettings>(
        flags = mapOf(
            "--summary" to { summary = true },
            "--fixtures" to { fixtures = true },
        ),
        valued = mapOf(
            "--lat" to { lat = coordinate("latitude", it, MAX_LATITUDE) },
            "--lon" to { lon = coordinate("longitude", it, MAX_LONGITUDE) },
            "--lang" to { lang = it }, // checked by the engine: a bad tag is a usage error
            "--timeout" to { timeout = intOf("--timeout", it, 1..MAX_TIMEOUT) },
        ),
    )

    private fun alerts(args: List<String>): Command {
        val reader = Reader(args)
        val settings = AlertsSettings()
        while (reader.hasNext()) {
            val token = reader.next()
            if (!token.startsWith("--")) {
                throw UsageException("alerts takes options only, for example: meridian alerts --lat 19.43 --lon -99.13")
            }
            if (ALERTS_OPTIONS.apply(settings, token, reader)) return Command.Help
        }
        return settings.build()
    }

    private fun coordinate(name: String, text: String, limit: Double): Double {
        val v = text.toDoubleOrNull()?.takeIf { it.isFinite() && it in -limit..limit }
            ?: throw UsageException("The $name must be a number from -${limit.toInt()} to ${limit.toInt()}.")
        return if (v == 0.0) 0.0 else v
    }

    val help: String = """
        |Meridian: weather forecasts from Open-Meteo.
        |
        |Usage:
        |  meridian forecast <latitude> <longitude> [options]
        |  meridian forecast "<place name>" [options]
        |  meridian alerts --lat <latitude> --lon <longitude> [--lang <tag>] [--timeout <1-60>] [--summary]
        |  meridian --version | --help
        |
        |Place names must have 2 to 100 characters after trimming.
        |
        |Options:
        |  --current, --hourly, --daily   Show only these views (default: all three)
        |  --hours <1-48>                 Hours in the hourly view (default 24)
        |  --days <1-10>                  Days in the daily view (default 10)
        |  --units metric|imperial        Display units (default metric)
        |  --json                         JSON output (schema meridian-cli/2)
        |  --timeout <1-60>               Request timeout in seconds (default 15)
        |  --fixtures                     Use built-in sample data, no network (for tests)
        |
        |alerts: official Mexico alerts (SMN). Outside Mexico it reports "not covered" and
        |asks the network for nothing. --summary prints only coverage, alert count and problem
        |codes. Exit codes for alerts: 0 ok or not covered, 1 alerts incomplete or saved
        |copy, 4 alerts unknown, 5 rate limited, 2 wrong usage.
        |
        |Exit codes: 0 ok, 1 partial, 2 wrong usage, 3 place not found or ambiguous,
        |4 no data, 5 rate limited, 10 internal error.
        |
        |${Attribution.TEXT_LINE}
    """.trimMargin()
}
