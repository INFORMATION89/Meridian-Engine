@file:UseSerializers(InstantMillisSerializer::class)

package io.meridian

import kotlinx.datetime.LocalDate
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.UseSerializers
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlin.time.Instant

internal object InstantMillisSerializer : KSerializer<Instant> {
    override val descriptor = PrimitiveSerialDescriptor("InstantMillis", PrimitiveKind.LONG)
    override fun serialize(encoder: Encoder, value: Instant) = encoder.encodeLong(value.toEpochMilliseconds())
    override fun deserialize(decoder: Decoder): Instant = Instant.fromEpochMilliseconds(decoder.decodeLong())
}

/**
 * A forecast for one place. Units are in the property names; a missing value is null.
 *
 * Timestamps follow Open-Meteo: instantaneous values (temperature, humidity, wind speed and
 * direction, cloud cover, condition) are valid at `time`; precipitation and gusts cover the
 * period before `time` (`Current.interval`, one hour for [Hour]).
 *
 * An AccuWeather forecast keeps AccuWeather's own periods, and a [Day] combines its day and night.
 */
@Serializable
public data class Forecast(val timeZone: String, val current: Current?, val hourly: List<Hour>, val daily: List<Day>)

@Serializable
public data class Current(
    val time: Instant,
    val temperatureC: Double?,
    val apparentTemperatureC: Double?,
    val humidityPercent: Double?,
    val precipitationMm: Double?,
    val windKmh: Double?,
    val windDirectionDegrees: Double?,
    val gustKmh: Double?,
    val cloudPercent: Double?,
    val condition: WeatherCondition?,
    val isDay: Boolean?,
)

@Serializable
public data class Hour(
    val time: Instant,
    val temperatureC: Double?,
    val apparentTemperatureC: Double?,
    val precipitationProbabilityPercent: Double?,
    val precipitationMm: Double?,
    val windKmh: Double?,
    val windDirectionDegrees: Double?,
    val gustKmh: Double?,
    val cloudPercent: Double?,
    val uvIndex: Double?,
    val condition: WeatherCondition?,
    val isDay: Boolean?,
)

/** One calendar day in the place's time zone. */
@Serializable
public data class Day(
    val date: LocalDate,
    val maxTemperatureC: Double?,
    val minTemperatureC: Double?,
    val precipitationMm: Double?,
    val precipitationProbabilityPercent: Double?,
    /** The day's largest wind speed; in a blend, GFS alone. */
    val maxWindKmh: Double?,
    val maxGustKmh: Double?,
    val uvIndexMax: Double?,
    val condition: WeatherCondition?,
    val sunrise: Instant?,
    val sunset: Instant?,
)

public data class Place(
    val name: String,
    val admin1: String?,
    val country: String?,
    val countryCode: String?,
    val location: LatLon,
    val timeZone: String?,
    val population: Long?,
)

/** A weather condition. Display text belongs to the consumer. */
@Serializable
public enum class WeatherCondition {
    CLEAR, MAINLY_CLEAR, PARTLY_CLOUDY, OVERCAST, FOG, RIME_FOG,
    DRIZZLE_LIGHT, DRIZZLE_MODERATE, DRIZZLE_DENSE, FREEZING_DRIZZLE_LIGHT, FREEZING_DRIZZLE_DENSE,
    RAIN_LIGHT, RAIN_MODERATE, RAIN_HEAVY, FREEZING_RAIN_LIGHT, FREEZING_RAIN_HEAVY,
    SNOW_LIGHT, SNOW_MODERATE, SNOW_HEAVY, SNOW_GRAINS,
    RAIN_SHOWERS_LIGHT, RAIN_SHOWERS_MODERATE, RAIN_SHOWERS_VIOLENT, SNOW_SHOWERS_LIGHT, SNOW_SHOWERS_HEAVY,
    THUNDERSTORM, THUNDERSTORM_HAIL_LIGHT, THUNDERSTORM_HEAVY, THUNDERSTORM_HAIL_HEAVY,
}

// WMO weather codes in the order of the WeatherCondition entries; any other code is unknown.
private val wmoCodes = listOf(
    0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 97, 99,
)

internal fun conditionOf(wmoCode: Double?): WeatherCondition? =
    wmoCodes.indexOf(wmoCode?.toInt() ?: -1).takeIf { it >= 0 && wmoCode == wmoCode?.toInt()?.toDouble() }
        ?.let { WeatherCondition.entries[it] }
