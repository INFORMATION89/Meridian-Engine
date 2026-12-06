@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

@ExperimentalWeatherContractSpike
class PlaceSearchRequest(
    query: String,
    val languageTag: String? = null,
    val maxResults: Int = 5,
    val timeoutMillis: Long? = null,
) : ValueObject() {
    val query: String = query.trim()

    init {
        require(this.query.length in 2..100) { "A place query must have 2 to 100 characters." }
        require(languageTag == null || isLanguageTag(languageTag)) { "A language tag must be BCP 47." }
        require(maxResults in 1..10) { "Place search must request 1 to 10 results." }
        require(timeoutMillis == null || timeoutMillis > 0) { "A request timeout must be positive." }
    }

    override val parts: List<Any?> get() = listOf(query, languageTag, maxResults, timeoutMillis)

    internal companion object {
        // RFC 5646 language, script, region, variants, extensions, and private use.
        private val tag = Regex(
            "(?:(?:[a-z]{2,3}(?:-[a-z]{3}){0,3}|[a-z]{4,8})(?:-[a-z]{4})?" +
                "(?:-[a-z]{2}|-[0-9]{3})?((?:-(?:[a-z0-9]{5,8}|[0-9][a-z0-9]{3}))*)" +
                "((?:-[0-9a-wy-z](?:-[a-z0-9]{2,8})+)*)(?:-x(?:-[a-z0-9]{1,8})+)?|x(?:-[a-z0-9]{1,8})+)",
        )
        private val grandfathered = setOf(
            "en-gb-oed", "i-ami", "i-bnn", "i-default", "i-enochian", "i-hak", "i-klingon",
            "i-lux", "i-mingo", "i-navajo", "i-pwn", "i-tao", "i-tay", "i-tsu", "sgn-be-fr",
            "sgn-be-nl", "sgn-ch-de", "art-lojban", "cel-gaulish", "no-bok", "no-nyn",
            "zh-guoyu", "zh-hakka", "zh-min", "zh-min-nan", "zh-xiang",
        )

        internal fun isLanguageTag(value: String): Boolean {
            if (value.any { it !in 'A'..'Z' && it !in 'a'..'z' && it !in '0'..'9' && it != '-' }) return false
            val lower = value.lowercase()
            if (lower in grandfathered) return true
            val match = tag.matchEntire(lower) ?: return false
            val variants = match.groupValues[1].split('-').filter { it.isNotEmpty() }
            val singletons = match.groupValues[2].split('-').filter { it.length == 1 }
            return variants.size == variants.toSet().size && singletons.size == singletons.toSet().size
        }
    }
}

@ExperimentalWeatherContractSpike
sealed interface PlaceSearchResult {
    val attributions: List<Attribution>
    val completedAtEpochMillis: Long

    class Found internal constructor(
        val places: List<Place>,
        override val attributions: List<Attribution>,
        override val completedAtEpochMillis: Long,
    ) : ValueObject(), PlaceSearchResult {
        override val parts: List<Any?> get() = listOf(places, attributions, completedAtEpochMillis)
    }

    class Unavailable internal constructor(
        val problems: List<WeatherProblem>,
        override val attributions: List<Attribution>,
        override val completedAtEpochMillis: Long,
    ) : ValueObject(), PlaceSearchResult {
        init {
            require(problems.isNotEmpty()) { "An unavailable search must report at least one problem." }
        }

        override val parts: List<Any?> get() = listOf(problems, attributions, completedAtEpochMillis)
    }
}

@ExperimentalWeatherContractSpike
class Place internal constructor(
    val name: String,
    val admin1: String?,
    val country: String?,
    val countryCode: String?,
    val location: GeoCoordinates,
    val elevationMeters: Double?,
    val timeZone: TimeZoneId?,
    val population: Long?,
) : ValueObject() {
    override val parts: List<Any?>
        get() = listOf(name, admin1, country, countryCode, location, elevationMeters, timeZone, population)
}

@ExperimentalWeatherContractSpike
class Attribution internal constructor(
    val text: String,
    val url: String,
    val licence: String,
    val licenceUrl: String,
    val changes: String? = null,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(text, url, licence, licenceUrl, changes)
}

@ExperimentalWeatherContractSpike
class GridCell internal constructor(
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Double? = null,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(latitude, longitude, elevationMeters)
}

internal val supportedElevationMeters = -500.0..9000.0

internal fun interface PlaceSearcher {
    suspend fun search(request: PlaceSearchRequest): PlaceSearchResult
}
