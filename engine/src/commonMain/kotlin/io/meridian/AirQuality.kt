@file:UseSerializers(InstantMillisSerializer::class)

package io.meridian

import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlin.time.Instant

// Every pollutant is in µg/m³, every pollen in grains/m³. A missing value is null, never zero.

/** Modelled air quality for a place: the current values and the coming hours. */
@Serializable
public data class AirQuality(
    val timeZone: String,
    val current: AirNow?,
    val hourly: List<AirHour>,
    /** True when some returned pollen value is above 0. False outside Europe and out of season. */
    val hasPollen: Boolean,
)

@Serializable
public data class AirNow(
    val time: Instant,
    val usAqi: Double?, val europeanAqi: Double?,
    val pm25: Double?, val pm10: Double?, val ozone: Double?,
    val nitrogenDioxide: Double?, val sulphurDioxide: Double?, val carbonMonoxide: Double?,
    val pollen: Pollen?,
)

@Serializable
public data class AirHour(
    val time: Instant,
    val usAqi: Double?, val europeanAqi: Double?,
    val pm25: Double?, val pm10: Double?, val ozone: Double?,
    val nitrogenDioxide: Double?, val sulphurDioxide: Double?, val carbonMonoxide: Double?,
    val pollen: Pollen?,
)

/** Grains per cubic metre. Null for a value the source did not give. */
@Serializable
public data class Pollen(
    val alder: Double?, val birch: Double?, val grass: Double?,
    val mugwort: Double?, val olive: Double?, val ragweed: Double?,
)
