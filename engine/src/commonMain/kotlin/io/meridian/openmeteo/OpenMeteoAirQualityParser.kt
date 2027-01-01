package io.meridian.openmeteo

import io.meridian.AirHour
import io.meridian.AirNow
import io.meridian.AirQuality
import io.meridian.Pollen
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

// The exact strings in the recorded responses: the first letter of the mass unit is U+03BC, not U+00B5.
private const val MICROGRAMS = "\u03bcg/m³"
private const val GRAINS = "grains/m³"
private val US_AQI = 0.0..500.0

@Serializable
private data class AirResponse(
    val timezone: String,
    val current: JsonObject? = null,
    @SerialName("current_units") val currentUnits: Map<String, String>? = null,
    val hourly: JsonObject,
    @SerialName("hourly_units") val hourlyUnits: Map<String, String>? = null,
)

/** One response section as columns. A variable that is absent or in another unit reads as all missing. */
private class Columns(private val data: Map<String, JsonElement>, private val units: Map<String, String>?) {
    val times: List<Instant> = ((data["time"] as? JsonArray)?.takeIf { it.isNotEmpty() } ?: bad())
        .map { Instant.fromEpochSeconds(unixSeconds(it) ?: bad()) }

    fun column(key: String, unit: String, range: ClosedFloatingPointRange<Double> = NON_NEGATIVE): List<Double?> {
        val array = data[key]?.let { it as? JsonArray ?: bad() } ?: return List(times.size) { null }
        if (array.size != times.size) bad()
        val values = array.map { number(it)?.takeIf { value -> value in range } }
        return if (units?.get(key) == unit) values else List(times.size) { null }
    }
}

private typealias Reading<T> = (
    Instant, Double?, Double?, Double?, Double?, Double?, Double?, Double?, Double?, Pollen?,
) -> T

private fun <T> Columns.readings(make: Reading<T>): List<T> {
    val usAqi = column("us_aqi", "USAQI", US_AQI)
    val europeanAqi = column("european_aqi", "EAQI")
    val pm25 = column("pm2_5", MICROGRAMS)
    val pm10 = column("pm10", MICROGRAMS)
    val ozone = column("ozone", MICROGRAMS)
    val nitrogenDioxide = column("nitrogen_dioxide", MICROGRAMS)
    val sulphurDioxide = column("sulphur_dioxide", MICROGRAMS)
    val carbonMonoxide = column("carbon_monoxide", MICROGRAMS)
    val alder = column("alder_pollen", GRAINS)
    val birch = column("birch_pollen", GRAINS)
    val grass = column("grass_pollen", GRAINS)
    val mugwort = column("mugwort_pollen", GRAINS)
    val olive = column("olive_pollen", GRAINS)
    val ragweed = column("ragweed_pollen", GRAINS)
    return List(times.size) { i ->
        val pollen = listOf(alder[i], birch[i], grass[i], mugwort[i], olive[i], ragweed[i])
        make(
            times[i], usAqi[i], europeanAqi[i], pm25[i], pm10[i], ozone[i],
            nitrogenDioxide[i], sulphurDioxide[i], carbonMonoxide[i],
            if (pollen.all { it == null }) null else Pollen(alder[i], birch[i], grass[i], mugwort[i], olive[i], ragweed[i]),
        )
    }
}

/** True when some pollen value is above zero. Out of season Europe's model sends zeros, which stay as read. */
private fun hasPollen(current: AirNow?, hourly: List<AirHour>): Boolean =
    (hourly.map { it.pollen } + current?.pollen).filterNotNull().any { p ->
        listOf(p.alder, p.birch, p.grass, p.mugwort, p.olive, p.ragweed).any { it != null && it > 0 }
    }

internal fun parseAirQuality(body: String): AirQuality {
    val response = try {
        openMeteoJson.decodeFromString<AirResponse>(body)
    } catch (_: SerializationException) {
        bad()
    }
    val zone = zoneOf(response.timezone)
    val current = response.current?.let { flat ->
        Columns(flat.mapValues { JsonArray(listOf(it.value)) }, response.currentUnits).readings(::AirNow).single()
    }
    val hourly = Columns(response.hourly, response.hourlyUnits).readings(::AirHour)
    return AirQuality(zone.id, current, hourly, hasPollen(current, hourly))
}

/** Drops the hours that ended before [now], so the list starts with the current hour. */
internal fun AirQuality.fromCurrentHour(now: Instant): AirQuality {
    val kept = hourly.filter { it.time + 1.hours > now }
    return copy(hourly = kept, hasPollen = hasPollen(current, kept))
}
