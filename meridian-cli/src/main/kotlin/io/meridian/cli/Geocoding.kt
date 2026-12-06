package io.meridian.cli

import io.meridian.Outcome
import io.meridian.Place
import io.meridian.Problem

/** "Name, Admin, Country" with missing parts left out. */
internal fun Place.label(): String = listOfNotNull(name, admin1?.takeIf { it != name }, country).joinToString(", ")

internal sealed interface GeoLookup {
    class Found(val place: Place) : GeoLookup
    object NotFound : GeoLookup
    class Ambiguous(val candidates: List<Place>) : GeoLookup
    object RateLimited : GeoLookup
    object Unavailable : GeoLookup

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
            if (places.size == 1) return Found(first)
            val firstPopulation = first.population
            val secondPopulation = places[1].population
            val clear = first.name.equals(query.substringBefore(',').trim(), ignoreCase = true) &&
                firstPopulation != null && (secondPopulation == null || firstPopulation / 2 >= secondPopulation)
            return if (clear) Found(first) else Ambiguous(places)
        }
    }
}
