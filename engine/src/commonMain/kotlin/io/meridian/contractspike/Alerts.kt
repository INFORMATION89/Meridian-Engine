@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

/** Official alerts (S5). Facts only: wording, thresholds and notifications belong to the app. */
@ExperimentalWeatherContractSpike
class AlertRequest(
    val location: GeoCoordinates,
    /** Picks the CAP info block; null uses the feed's first block. */
    val languageTag: String? = null,
    val cachePolicy: CachePolicy = CachePolicy.NETWORK_ONLY,
    val maxStaleAgeMillis: Long = 0,
    val timeoutMillis: Long? = null,
) : ValueObject() {
    init {
        require(languageTag == null || PlaceSearchRequest.isLanguageTag(languageTag)) {
            "A language tag must be BCP 47."
        }
        require(maxStaleAgeMillis >= 0) { "Maximum stale age cannot be negative." }
        require(cachePolicy == CachePolicy.ALLOW_STALE || maxStaleAgeMillis == 0L) {
            "A stale-age limit is only valid with ALLOW_STALE."
        }
        require(timeoutMillis == null || timeoutMillis > 0) { "A request timeout must be positive." }
    }

    override val parts: List<Any?> get() = listOf(location, languageTag, cachePolicy, maxStaleAgeMillis, timeoutMillis)
}

@ExperimentalWeatherContractSpike
enum class AlertCoverage {
    /** The place is inside a supported region and the alerts are current. An empty list means no alerts. */
    COVERED,

    /** The place is outside every supported alert region. */
    NOT_COVERED,

    /** The place is inside a supported region but the feed failed and nothing usable was saved. */
    UNKNOWN,
}

@ExperimentalWeatherContractSpike
class AlertResult internal constructor(
    val coverage: AlertCoverage,
    val alerts: List<OfficialAlert>,
    val problems: List<WeatherProblem>,
    val freshness: DataFreshness,
    val fetchedAtEpochMillis: Long?,
    val attributions: List<Attribution>,
    val completedAtEpochMillis: Long,
) : ValueObject() {
    override val parts: List<Any?>
        get() = listOf(coverage, alerts, problems, freshness, fetchedAtEpochMillis, attributions, completedAtEpochMillis)
}

@ExperimentalWeatherContractSpike
class AlertId internal constructor(val sender: String, val identifier: String) : ValueObject() {
    override val parts: List<Any?> get() = listOf(sender, identifier)
}

@ExperimentalWeatherContractSpike
enum class AlertSeverity { EXTREME, SEVERE, MODERATE, MINOR, UNKNOWN }

@ExperimentalWeatherContractSpike
enum class AlertUrgency { IMMEDIATE, EXPECTED, FUTURE, PAST, UNKNOWN }

@ExperimentalWeatherContractSpike
enum class AlertCertainty { OBSERVED, LIKELY, POSSIBLE, UNLIKELY, UNKNOWN }

@ExperimentalWeatherContractSpike
enum class AlertCategory { GEO, MET, SAFETY, SECURITY, RESCUE, FIRE, HEALTH, ENV, TRANSPORT, INFRA, CBRNE, OTHER }

@ExperimentalWeatherContractSpike
enum class AlertMessageType { ALERT, UPDATE }

@ExperimentalWeatherContractSpike
enum class AreaPrecision { POLYGON, CIRCLE, REGION_CODE_ONLY }

@ExperimentalWeatherContractSpike
class OfficialAlert internal constructor(
    val id: AlertId,
    val senderName: String,
    val event: String,
    val headline: String?,
    val description: String?,
    val instruction: String?,
    val web: String?,
    val languageTag: String?,
    val severity: AlertSeverity,
    val urgency: AlertUrgency,
    val certainty: AlertCertainty,
    val categories: Set<AlertCategory>,
    val messageType: AlertMessageType,
    val sentAtEpochMillis: Long,
    val effectiveAtEpochMillis: Long,
    val onsetAtEpochMillis: Long?,
    val expiresAtEpochMillis: Long,
    /** Always false in this version: a message without an expiry is dropped, never given an estimate. */
    val expiryEstimated: Boolean,
    val areaDescription: String,
    val areaPrecision: AreaPrecision,
    val routes: List<String>,
) : ValueObject() {
    override val parts: List<Any?>
        get() = listOf(
            id, senderName, event, headline, description, instruction, web, languageTag, severity, urgency,
            certainty, categories, messageType, sentAtEpochMillis, effectiveAtEpochMillis, onsetAtEpochMillis,
            expiresAtEpochMillis, expiryEstimated, areaDescription, areaPrecision, routes,
        )
}

internal fun interface AlertProvider {
    suspend fun alerts(request: AlertRequest): AlertResult
}
