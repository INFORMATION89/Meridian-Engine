package io.meridian.cli

import io.meridian.Outcome
import io.meridian.Place
import io.meridian.Problem

/** "Name, Admin, Country" with missing parts left out. */
internal fun Place.label(): String = listOfNotNull(name, admin1?.takeIf { it != name }, country).joinToString(", ")

internal sealed interface GeoLookup {
    class Found(val place: Place) : GeoLookup

    /** No single place: [exitCode] is the CLI's, [jsonCode] names the JSON error (null: text only). */
    sealed class Refused(val exitCode: Int, val jsonCode: String?) : GeoLookup

    object NotFound : Refused(Exit.PLACE, "not_found")
    class Ambiguous(val candidates: List<Place>) : Refused(Exit.PLACE, "ambiguous")
    object RateLimited : Refused(Exit.RATE_LIMITED, null)
    object Unavailable : Refused(Exit.NO_DATA, null)

    companion object {
        fun of(query: String, outcome: Outcome<List<Place>>): GeoLookup = when (outcome) {
            is Outcome.Ok -> choose(query, outcome.value)
            is Outcome.Failed -> if (outcome.problem == Problem.RATE_LIMITED) RateLimited else Unavailable
        }

        /**
         * One result is used as is. With several, the first is used only when its name matches
         * the query exactly (ignoring case) and it is clearly the larger place: at least twice the
         * population of the next one. Otherwise the answer is ambiguous.
         */
        fun choose(query: String, places: List<Place>): GeoLookup {
            val first = places.firstOrNull() ?: return NotFound
            return if (places.size == 1 || isClear(query, first, places[1])) Found(first) else Ambiguous(places)
        }

        private fun isClear(query: String, first: Place, second: Place): Boolean {
            val firstPopulation = first.population
            val secondPopulation = second.population
            return first.name.equals(query.substringBefore(',').trim(), ignoreCase = true) &&
                firstPopulation != null && (secondPopulation == null || firstPopulation / 2 >= secondPopulation)
        }
    }
}
