package io.meridian

import kotlinx.serialization.Serializable

/** Official alerts for a place. Facts only: wording, thresholds and notifications belong to the app. */
@Serializable
public data class Alerts(val coverage: AlertCoverage, val alerts: List<OfficialAlert>)

@Serializable
public enum class AlertCoverage {
    /** The place is inside a supported region and the alerts are current. An empty list means no alerts. */
    COVERED,

    /** The place is outside every supported alert region; nothing was requested. */
    NOT_COVERED,

    /** Only one of the two alert sources for this place answered. More alerts may exist. */
    PARTIAL,
}

@Serializable
public data class AlertId(val sender: String, val identifier: String)

@Serializable public enum class AlertSeverity { EXTREME, SEVERE, MODERATE, MINOR, UNKNOWN }

@Serializable public enum class AlertUrgency { IMMEDIATE, EXPECTED, FUTURE, PAST, UNKNOWN }

@Serializable public enum class AlertCertainty { OBSERVED, LIKELY, POSSIBLE, UNLIKELY, UNKNOWN }

@Serializable
public enum class AlertCategory { GEO, MET, SAFETY, SECURITY, RESCUE, FIRE, HEALTH, ENV, TRANSPORT, INFRA, CBRNE, OTHER }

@Serializable public enum class AlertMessageType { ALERT, UPDATE }

@Serializable public enum class AreaPrecision { POLYGON, CIRCLE, REGION_CODE_ONLY }

@Serializable
@ConsistentCopyVisibility
public data class OfficialAlert internal constructor(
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
    /** When the hazard itself is expected to end, if supplied. Message expiry is a separate time. */
    val endsAtEpochMillis: Long? = null,
)
