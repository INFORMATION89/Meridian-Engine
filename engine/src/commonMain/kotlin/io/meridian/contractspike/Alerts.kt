@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

/** Official alerts (S5). Facts only: wording, thresholds and notifications belong to the app. */
@ExperimentalWeatherContractSpike
public class AlertRequest(
    public val location: GeoCoordinates,
    /** Picks the CAP info block; null uses the feed's first block. */
    public val languageTag: String? = null,
    public val cachePolicy: CachePolicy = CachePolicy.NETWORK_ONLY,
    public val maxStaleAgeMillis: Long = 0,
    public val timeoutMillis: Long? = null,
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
public enum class AlertCoverage {
    /** The place is inside a supported region and the alerts are current. An empty list means no alerts. */
    COVERED,

    /** The place is outside every supported alert region. */
    NOT_COVERED,

    /** The place is inside a supported region but the feed failed and nothing usable was saved. */
    UNKNOWN,
}

@ExperimentalWeatherContractSpike
public class AlertResult internal constructor(
    public val coverage: AlertCoverage,
    public val alerts: List<OfficialAlert>,
    public val problems: List<WeatherProblem>,
    public val freshness: DataFreshness,
    public val fetchedAtEpochMillis: Long?,
    public val attributions: List<Attribution>,
    public val completedAtEpochMillis: Long,
) : ValueObject() {
    override val parts: List<Any?>
        get() = listOf(coverage, alerts, problems, freshness, fetchedAtEpochMillis, attributions, completedAtEpochMillis)
}

@ExperimentalWeatherContractSpike
public class AlertId internal constructor(public val sender: String, public val identifier: String) : ValueObject() {
    override val parts: List<Any?> get() = listOf(sender, identifier)
}

@ExperimentalWeatherContractSpike
public enum class AlertSeverity { EXTREME, SEVERE, MODERATE, MINOR, UNKNOWN }

@ExperimentalWeatherContractSpike
public enum class AlertUrgency { IMMEDIATE, EXPECTED, FUTURE, PAST, UNKNOWN }

@ExperimentalWeatherContractSpike
public enum class AlertCertainty { OBSERVED, LIKELY, POSSIBLE, UNLIKELY, UNKNOWN }

@ExperimentalWeatherContractSpike
public enum class AlertCategory { GEO, MET, SAFETY, SECURITY, RESCUE, FIRE, HEALTH, ENV, TRANSPORT, INFRA, CBRNE, OTHER }

@ExperimentalWeatherContractSpike
public enum class AlertMessageType { ALERT, UPDATE }

@ExperimentalWeatherContractSpike
public enum class AreaPrecision { POLYGON, CIRCLE, REGION_CODE_ONLY }

@ExperimentalWeatherContractSpike
public class OfficialAlert internal constructor(
    public val id: AlertId,
    public val senderName: String,
    public val event: String,
    public val headline: String?,
    public val description: String?,
    public val instruction: String?,
    public val web: String?,
    public val languageTag: String?,
    public val severity: AlertSeverity,
    public val urgency: AlertUrgency,
    public val certainty: AlertCertainty,
    public val categories: Set<AlertCategory>,
    public val messageType: AlertMessageType,
    public val sentAtEpochMillis: Long,
    public val effectiveAtEpochMillis: Long,
    public val onsetAtEpochMillis: Long?,
    public val expiresAtEpochMillis: Long,
    /** Always false in this version: a message without an expiry is dropped, never given an estimate. */
    public val expiryEstimated: Boolean,
    public val areaDescription: String,
    public val areaPrecision: AreaPrecision,
    public val routes: List<String>,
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
