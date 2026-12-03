@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.cli

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.Place as SearchPlace

/** "Name, Admin, Country" with missing parts left out. */
internal fun SearchPlace.label(): String = listOfNotNull(name, admin1?.takeIf { it != name }, country).joinToString(", ")

internal sealed interface GeoLookup {
    class Found(val place: SearchPlace) : GeoLookup
    object NotFound : GeoLookup
    class Ambiguous(val candidates: List<SearchPlace>) : GeoLookup
    object RateLimited : GeoLookup
    object Unavailable : GeoLookup
}

internal fun interface Geocoder {
    suspend fun lookup(name: String, timeoutSeconds: Int): GeoLookup
}

internal object GeoParsing {
    /**
     * One result is used as is. With several, the first is used only when its name matches
     * the query exactly (ignoring case) and it is clearly the larger place: at least twice the
     * population of the next one. Otherwise the answer is ambiguous.
     */
    fun choose(query: String, places: List<SearchPlace>): GeoLookup {
        if (places.isEmpty()) return GeoLookup.NotFound
        if (places.size == 1) return GeoLookup.Found(places[0])
        val wanted = query.substringBefore(',').trim()
        val first = places[0]
        val second = places[1]
        val firstPopulation = first.population
        val secondPopulation = second.population
        val clear = first.name.equals(wanted, ignoreCase = true) &&
            firstPopulation != null && (secondPopulation == null || firstPopulation / 2 >= secondPopulation)
        return if (clear) GeoLookup.Found(first) else GeoLookup.Ambiguous(places)
    }
}
