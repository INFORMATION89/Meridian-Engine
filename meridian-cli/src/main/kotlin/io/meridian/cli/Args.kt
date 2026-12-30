package io.meridian.cli

import io.meridian.ForecastModel

internal enum class View { CURRENT, HOURLY, DAILY }

internal enum class Units { METRIC, IMPERIAL }

internal sealed interface Place {
    class Coordinates(val latitude: Double, val longitude: Double) : Place
    class Name(val text: String) : Place

    /** A place in the CLI's saved list, by 1-based index. */
    class Saved(val index: Int) : Place
}

/** What `meridian places` does. */
internal sealed interface PlacesAction {
    object List : PlacesAction
    data class Add(val place: Place, val label: String?) : PlacesAction
    data class Remove(val selector: String) : PlacesAction
    object Clear : PlacesAction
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
        /** Which model `forecast` asks for; ignored by `blend`. */
        val model: ForecastModel = ForecastModel.BEST_MATCH,
        /** `meridian blend`: the equal-weight blend of the two models, hourly only. */
        val blend: Boolean = false,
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

    /** `meridian places`: the CLI-owned saved-place list. */
    data class Places(
        val action: PlacesAction,
        val json: Boolean,
        val timeoutSeconds: Int,
        val fixtures: Boolean,
    ) : Command
}

/** A mistake in how the command was typed. [message] is one plain sentence. */
internal class UsageException(message: String) : IllegalArgumentException(message)

internal object Args {
    const val MAX_DAYS = 10
    const val MAX_HOURS = 48

    @Suppress("ReturnCount", "CyclomaticComplexMethod") // One return per command word reads clearest.
    fun parse(args: List<String>): Command {
        if (args.isEmpty()) throw UsageException("Tell Meridian what to do, for example: meridian forecast 19.43 -99.13")
        when (args[0]) {
            "--help", "-h", "help" -> return Command.Help
            "--version" -> return Command.Version
            "forecast" -> return forecast(args.drop(1))
            "blend" -> return forecast(args.drop(1), blend = true)
            "alerts" -> return alerts(args.drop(1))
            "places" -> return places(args.drop(1))
            else -> throw UsageException("Unknown command \"${args[0]}\". Try: meridian --help")
        }
    }

    @Suppress("CyclomaticComplexMethod") // A flat character test.
    private fun looksLikeNumber(token: String) =
        token.isNotEmpty() &&
            (token[0].isDigit() || ((token[0] == '-' || token[0] == '+' || token[0] == '.') && token.length > 1 && (token[1].isDigit() || token[1] == '.')))

    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "ThrowsCount", "MagicNumber") // Option loop.
    private fun forecast(args: List<String>, blend: Boolean = false): Command {
        val positional = mutableListOf<String>()
        val views = linkedSetOf<View>()
        var hours = 24
        var days = MAX_DAYS
        var units = Units.METRIC
        var json = false
        var timeout = 15
        var fixtures = false
        var model = ForecastModel.BEST_MATCH
        var saved: Int? = null

        var i = 0
        fun valueOf(name: String, inline: String?): String {
            if (inline != null) return inline
            i++
            if (i >= args.size) throw UsageException("$name needs a value.")
            return args[i]
        }

        fun intOf(name: String, text: String, range: IntRange): Int {
            val n = text.toIntOrNull()
            if (n == null || n !in range) throw UsageException("$name must be a whole number from ${range.first} to ${range.last}.")
            return n
        }

        while (i < args.size) {
            val token = args[i]
            if (token.startsWith("--")) {
                val eq = token.indexOf('=')
                val name = if (eq >= 0) token.substring(0, eq) else token
                val inline = if (eq >= 0) token.substring(eq + 1) else null
                when (name) {
                    "--current" -> views += View.CURRENT
                    "--hourly" -> views += View.HOURLY
                    "--daily" -> views += View.DAILY
                    "--json" -> json = true
                    "--fixtures" -> fixtures = true
                    "--hours" -> hours = intOf(name, valueOf(name, inline), 1..MAX_HOURS)
                    "--days" -> days = intOf(name, valueOf(name, inline), 1..MAX_DAYS)
                    "--timeout" -> timeout = intOf(name, valueOf(name, inline), 1..60)
                    "--units" -> units = when (valueOf(name, inline).lowercase()) {
                        "metric" -> Units.METRIC
                        "imperial" -> Units.IMPERIAL
                        else -> throw UsageException("--units must be metric or imperial.")
                    }
                    "--model" -> model = when (valueOf(name, inline).lowercase()) {
                        "best" -> ForecastModel.BEST_MATCH
                        "gfs" -> ForecastModel.GFS_GLOBAL
                        "ifs" -> ForecastModel.ECMWF_IFS
                        "accuweather" -> ForecastModel.ACCUWEATHER
                        else -> throw UsageException("--model must be gfs, ifs, accuweather or best.")
                    }
                    "--saved" -> {
                        val n = intOf(name, valueOf(name, inline), 1..PlaceStore.LIMIT)
                        saved = n
                    }
                    "--help" -> return Command.Help
                    else -> throw UsageException("Unknown option \"$name\". Try: meridian --help")
                }
            } else if (token.startsWith("-") && !looksLikeNumber(token)) {
                throw UsageException("Unknown option \"$token\". Try: meridian --help")
            } else {
                positional += token
            }
            i++
        }

        val onlyForForecast = views.any { it != View.HOURLY } || model != ForecastModel.BEST_MATCH
        if (blend && onlyForForecast) {
            throw UsageException("blend shows the hourly view of both models; it takes no --current, --daily or --model.")
        }
        if (model == ForecastModel.ACCUWEATHER) {
            // AccuWeather's terms forbid changing its data, and there is no AccuWeather sample data.
            if (units != Units.METRIC) throw UsageException("--model accuweather shows metric units only.")
            if (fixtures) throw UsageException("--model accuweather has no sample data, so it takes no --fixtures.")
        }
        val place = if (saved != null) {
            if (positional.isNotEmpty()) throw UsageException("Give either a place or --saved, not both.")
            Place.Saved(saved)
        } else when {
            positional.isEmpty() -> throw UsageException("Give a latitude and longitude, or a place name in quotes.")
            positional.size == 1 && looksLikeNumber(positional[0]) ->
                throw UsageException("Give both a latitude and a longitude.")
            positional.size == 1 -> {
                val name = positional[0].trim()
                if (name.length !in 2..100) throw UsageException("The place name must have 2 to 100 characters.")
                Place.Name(name)
            }
            positional.size == 2 -> Place.Coordinates(
                coordinate("latitude", positional[0], 90.0),
                coordinate("longitude", positional[1], 180.0),
            )
            else -> throw UsageException("Too many values. Put a place name in quotes, for example: meridian forecast \"Mexico City\"")
        }
        return Command.Forecast(
            place = place,
            views = if (blend) setOf(View.HOURLY) else if (views.isEmpty()) View.entries.toSet() else views,
            hours = hours,
            days = days,
            units = units,
            json = json,
            timeoutSeconds = timeout,
            fixtures = fixtures,
            model = model,
            blend = blend,
        )
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "ThrowsCount", "MagicNumber") // Option loop.
    private fun alerts(args: List<String>): Command {
        var lat: Double? = null
        var lon: Double? = null
        var lang: String? = null
        var timeout = 15
        var summary = false
        var fixtures = false
        var i = 0
        while (i < args.size) {
            val token = args[i]
            if (!token.startsWith("--")) throw UsageException("alerts takes options only, for example: meridian alerts --lat 19.43 --lon -99.13")
            val eq = token.indexOf('=')
            val name = if (eq >= 0) token.substring(0, eq) else token
            fun value(): String {
                if (eq >= 0) return token.substring(eq + 1)
                i++
                if (i >= args.size) throw UsageException("$name needs a value.")
                return args[i]
            }
            when (name) {
                "--lat" -> lat = coordinate("latitude", value(), 90.0)
                "--lon" -> lon = coordinate("longitude", value(), 180.0)
                "--lang" -> lang = value() // checked by the engine: a bad tag is a usage error

                "--timeout" -> {
                    val n = value().toIntOrNull()
                    if (n == null || n !in 1..60) throw UsageException("--timeout must be a whole number from 1 to 60.")
                    timeout = n
                }
                "--summary" -> summary = true
                "--fixtures" -> fixtures = true
                "--help" -> return Command.Help
                else -> throw UsageException("Unknown option \"$name\". Try: meridian --help")
            }
            i++
        }
        if (lat == null || lon == null) throw UsageException("Give both --lat and --lon.")
        return Command.Alerts(lat, lon, lang, timeout, summary, fixtures)
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod", "NestedBlockDepth", "ThrowsCount", "MagicNumber") // Option loop.
    private fun places(args: List<String>): Command {
        var json = false
        var timeout = 15
        var fixtures = false
        var label: String? = null
        val positional = mutableListOf<String>()
        var i = 0
        fun valueOf(name: String, inline: String?): String {
            if (inline != null) return inline
            i++
            if (i >= args.size) throw UsageException("$name needs a value.")
            return args[i]
        }
        while (i < args.size) {
            val token = args[i]
            if (token.startsWith("--")) {
                val eq = token.indexOf('=')
                val name = if (eq >= 0) token.substring(0, eq) else token
                val inline = if (eq >= 0) token.substring(eq + 1) else null
                when (name) {
                    "--json" -> json = true
                    "--fixtures" -> fixtures = true
                    "--label" -> label = valueOf(name, inline).trim().also {
                        if (it.isEmpty()) throw UsageException("--label needs a name.")
                    }
                    "--timeout" -> {
                        val n = valueOf(name, inline).toIntOrNull()
                        if (n == null || n !in 1..60) throw UsageException("--timeout must be a whole number from 1 to 60.")
                        timeout = n
                    }
                    "--help" -> return Command.Help
                    else -> throw UsageException("Unknown option \"$name\". Try: meridian --help")
                }
            } else if (token.startsWith("-") && !looksLikeNumber(token)) {
                throw UsageException("Unknown option \"$token\". Try: meridian --help")
            } else {
                positional += token
            }
            i++
        }
        val action = when (positional.firstOrNull()) {
            null, "list" -> {
                if (positional.size > 1) throw UsageException("places list takes no values.")
                if (label != null) throw UsageException("--label is only for places add.")
                PlacesAction.List
            }
            "add" -> {
                val rest = positional.drop(1)
                val place = when {
                    rest.isEmpty() -> throw UsageException("Give a place name, or a latitude and longitude, to save.")
                    rest.size == 1 && looksLikeNumber(rest[0]) -> throw UsageException("Give both a latitude and a longitude.")
                    rest.size == 1 -> {
                        val name = rest[0].trim()
                        if (name.length !in 2..100) throw UsageException("The place name must have 2 to 100 characters.")
                        Place.Name(name)
                    }
                    rest.size == 2 -> Place.Coordinates(
                        coordinate("latitude", rest[0], 90.0),
                        coordinate("longitude", rest[1], 180.0),
                    )
                    else -> throw UsageException("Too many values. For example: meridian places add \"Mexico City\"")
                }
                PlacesAction.Add(place, label)
            }
            "remove" -> {
                if (positional.size != 2) throw UsageException("Give one saved place index or name to remove.")
                if (label != null) throw UsageException("--label is only for places add.")
                PlacesAction.Remove(positional[1])
            }
            "clear" -> {
                if (positional.size > 1) throw UsageException("places clear takes no values.")
                if (label != null) throw UsageException("--label is only for places add.")
                PlacesAction.Clear
            }
            else -> throw UsageException("Unknown places command \"${positional[0]}\". Try: meridian places list")
        }
        return Command.Places(action, json, timeout, fixtures)
    }

    @Suppress("ComplexCondition") // One range test.
    private fun coordinate(name: String, text: String, limit: Double): Double {
        val v = text.toDoubleOrNull()
        if (v == null || !v.isFinite() || v < -limit || v > limit) {
            throw UsageException("The $name must be a number from -${limit.toInt()} to ${limit.toInt()}.")
        }
        return if (v == 0.0) 0.0 else v
    }

    val help: String = """
        |Meridian: weather forecasts from Open-Meteo.
        |
        |Usage:
        |  meridian forecast <latitude> <longitude> [options]
        |  meridian forecast "<place name>" [options]
        |  meridian blend <latitude> <longitude> | "<place name>" [--hours <1-48>] [--units ...] [--json]
        |  meridian alerts --lat <latitude> --lon <longitude> [--lang <tag>] [--timeout <1-60>] [--summary]
        |  meridian places [list] [--json]
        |  meridian places add <place name> | <latitude> <longitude> [--label <name>] [--json]
        |  meridian places remove <index|name> [--json]
        |  meridian places clear [--json]
        |  meridian --version | --help
        |
        |Place names must have 2 to 100 characters after trimming.
        |
        |Options:
        |  --current, --hourly, --daily   Show only these views (default: all three)
        |  --hours <1-48>                 Hours in the hourly view (default 24)
        |  --days <1-10>                  Days in the daily view (default 10)
        |  --units metric|imperial        Display units (default metric)
        |  --model gfs|ifs|best           Forecast model: NOAA GFS, ECMWF IFS or Open-Meteo's best match (default best)
        |  --model accuweather            AccuWeather with your own API key from ${'$'}MERIDIAN_ACCUWEATHER_KEY
        |                                 (metric only, up to 12 hours and 5 days)
        |  --saved <1-20>                 Use a place from the saved list (see: meridian places)
        |  --json                         JSON output (schema meridian-cli/2; blend uses meridian-cli/3)
        |  --timeout <1-60>               Request timeout in seconds (default 15)
        |  --fixtures                     Use built-in sample data, no network (for tests)
        |
        |blend: hourly values as an equal-weight blend of NOAA GFS and ECMWF IFS, with the min-max
        |temperature range and model agreement (the share of models that expect rain; not a probability).
        |
        |places: a short named list kept in ${'$'}MERIDIAN_HOME/places.json (default
        |~/.config/meridian/places.json). Use --saved <index> with forecast or blend.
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
