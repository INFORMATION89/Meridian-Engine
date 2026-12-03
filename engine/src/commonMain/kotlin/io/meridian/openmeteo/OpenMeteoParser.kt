@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.openmeteo

import io.meridian.contractspike.CalendarDate
import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.DataNature
import io.meridian.contractspike.Derivation
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureData
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.GridCell
import io.meridian.contractspike.MissingReason
import io.meridian.contractspike.NativeResolution
import io.meridian.contractspike.Provenance
import io.meridian.contractspike.QualityState
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.Retrieval
import io.meridian.contractspike.Sample
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.Series
import io.meridian.contractspike.SourceIdentity
import io.meridian.contractspike.TimeZoneId
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblem
import io.meridian.contractspike.WeatherProblemCode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/** Maps one decoded Open-Meteo response section to a feature outcome (M1 spec sections 5 and 6). */
internal object OpenMeteoParser {
    private const val HOUR_MILLIS = 3_600_000L
    private const val CURRENT_EXPIRY_MILLIS = 15 * 60_000L
    private const val FORECAST_EXPIRY_MILLIS = 60 * 60_000L

    private val invalid = WeatherProblem(WeatherProblemCode.SOURCE_RESPONSE_INVALID)

    private class DropFeature : Exception()

    fun parse(
        root: Map<*, *>,
        feature: WeatherFeature,
        fetchedAtMillis: Long,
        model: OpenMeteoModel = OpenMeteoModel.BEST_MATCH,
    ): FeatureOutcome =
        try {
            parseOrDrop(root, feature, fetchedAtMillis, model)
        } catch (drop: DropFeature) {
            FeatureOutcome.Failed(invalid)
        } catch (bad: IllegalArgumentException) {
            // A model rule rejected the data (for example samples out of order).
            FeatureOutcome.Failed(invalid)
        }

    private fun parseOrDrop(
        root: Map<*, *>, feature: WeatherFeature, fetchedAt: Long, model: OpenMeteoModel,
    ): FeatureOutcome {
        val section = root[OpenMeteoSpecs.sectionOf(feature)] as? Map<*, *> ?: throw DropFeature()
        val units = root[OpenMeteoSpecs.sectionOf(feature) + "_units"] as? Map<*, *>
        val zoneName = (root["timezone"] as? String)?.let { if (it == "GMT") "UTC" else it }
        val zone = zoneName?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        val zoneId = zoneName?.let { runCatching { TimeZoneId(it) }.getOrNull() }
        if (feature == WeatherFeature.DAILY_FORECAST && (zone == null || zoneId == null)) throw DropFeature()

        val expiry = if (feature == WeatherFeature.CURRENT_CONDITIONS) CURRENT_EXPIRY_MILLIS else FORECAST_EXPIRY_MILLIS
        val isBestMatch = model == OpenMeteoModel.BEST_MATCH
        val retrieval = Retrieval(fetchedAt, fetchedAt + expiry, DataFreshness.FRESH)
        val latitude = (root["latitude"] as? Double)?.takeIf { it in -90.0..90.0 }
        val longitude = (root["longitude"] as? Double)?.takeIf { it in -180.0..180.0 }
        val cell = if (latitude != null && longitude != null) {
            GridCell(latitude, longitude, (root["elevation"] as? Double)?.takeIf { it.isFinite() })
        } else null
        val resolution = if (isBestMatch || cell != null) {
            NativeResolution(if (isBestMatch) HOUR_MILLIS else null, null, cell)
        } else null
        fun provenance(productId: String?) = Provenance(
            DataNature.FORECAST,
            SourceIdentity("open-meteo", productId, null, null),
            null,
            retrieval,
            resolution,
            Derivation.Native,
        )
        val modelProvenance = provenance(model.productId)
        // The probability can come from an ensemble, and the response does not name it.
        val probabilityProvenance = if (isBestMatch) modelProvenance else provenance(null)

        val times: List<Instant>
        val windowMillis: Long
        if (feature == WeatherFeature.CURRENT_CONDITIONS) {
            times = listOf(instantOf(section["time"]))
            val interval = (section["interval"] as? Double)
            windowMillis = if (interval != null && interval > 0 && interval == kotlin.math.floor(interval)) {
                (interval * 1000).toLong()
            } else {
                throw DropFeature()
            }
        } else {
            val list = section["time"] as? List<*> ?: throw DropFeature()
            if (list.isEmpty()) throw DropFeature()
            times = list.map { instantOf(it) }
            windowMillis = HOUR_MILLIS
        }

        // Open-Meteo stamps every daily value with the response's one UTC offset, even across a
        // clock change, so the date is read with that offset and the day's bounds with the zone.
        val offsetSeconds = (root["utc_offset_seconds"] as? Double)
            ?.takeIf { it == kotlin.math.floor(it) && kotlin.math.abs(it) <= 18 * 3600 }?.toInt()
        val dayBounds: List<ValidTime.LocalDay>? =
            if (feature == WeatherFeature.DAILY_FORECAST) times.map { dayOf(it, zone!!, offsetSeconds) } else null

        var problem = false
        val series = OpenMeteoSpecs.specsOf(feature).map { spec ->
            val sampleProvenance = if (spec.quantity == Quantity.PRECIPITATION_PROBABILITY) {
                probabilityProvenance
            } else {
                modelProvenance
            }
            val raw: List<Any?> = if (feature == WeatherFeature.CURRENT_CONDITIONS) {
                if (!section.containsKey(spec.key)) throw DropFeature()
                listOf(section[spec.key])
            } else {
                val list = section[spec.key] as? List<*> ?: throw DropFeature()
                if (list.size != times.size) throw DropFeature()
                list
            }
            val unit = units?.get(spec.key) as? String
            // Open-Meteo uses "undefined" as the unit when a named model omits a field.
            val unavailable = !isBestMatch && unit == "undefined" && raw.all { it == null }
            val unitOk = unavailable || unit in spec.units
            val samples = raw.mapIndexed { i, value ->
                val validTime = when (spec.timeKind) {
                    TimeKind.INSTANT -> ValidTime.At(times[i].toEpochMilliseconds())
                    TimeKind.PRECEDING_WINDOW -> {
                        val end = times[i].toEpochMilliseconds()
                        ValidTime.Interval(end - windowMillis, end)
                    }
                    TimeKind.DAY -> dayBounds!![i]
                }
                val (sampleValue, quality) = when {
                    !unitOk -> SampleValue.Missing(MissingReason.INVALID_AT_SOURCE) to QualityState.UNKNOWN
                    value == null -> SampleValue.Missing(MissingReason.NOT_PROVIDED) to QualityState.UNKNOWN
                    else -> {
                        val converted = (value as? Double)?.let { it / spec.divisor }
                        if (converted == null || !acceptable(spec, converted, value as Double)) {
                            SampleValue.Missing(MissingReason.INVALID_AT_SOURCE) to QualityState.UNKNOWN
                        } else {
                            SampleValue.Present(converted) to QualityState.VALID
                        }
                    }
                }
                if (sampleValue is SampleValue.Missing && sampleValue.reason == MissingReason.INVALID_AT_SOURCE) problem = true
                Sample(validTime, sampleValue, quality, sampleProvenance)
            }
            Series(spec.quantity, spec.unit, spec.statistic, spec.vertical, spec.method, samples)
        }
        val data = FeatureData(feature, zoneId, series)
        return if (problem) FeatureOutcome.Partial(data, listOf(invalid)) else FeatureOutcome.Available(data)
    }

    private fun acceptable(spec: VariableSpec, converted: Double, raw: Double): Boolean =
        converted.isFinite() &&
            (spec.min == null || converted >= spec.min) &&
            (spec.max == null || converted <= spec.max) &&
            spec.isAllowed(raw)

    private fun instantOf(value: Any?): Instant {
        val seconds = value as? Double ?: throw DropFeature()
        if (!seconds.isFinite() || seconds != kotlin.math.floor(seconds) || kotlin.math.abs(seconds) > 253_402_300_799.0) {
            throw DropFeature()
        }
        return Instant.fromEpochSeconds(seconds.toLong())
    }

    /** A daily timestamp must be local midnight (at the response offset if given, else in [zone]); the day ends at the next local midnight in [zone]. */
    private fun dayOf(instant: Instant, zone: TimeZone, offsetSeconds: Int?): ValidTime.LocalDay {
        val local = if (offsetSeconds == null) {
            instant.toLocalDateTime(zone)
        } else {
            (instant + offsetSeconds.seconds).toLocalDateTime(TimeZone.UTC)
        }
        val date: LocalDate = local.date
        val start = date.atStartOfDayIn(zone)
        if (local.time != LocalTime(0, 0) || (offsetSeconds == null && start != instant)) throw DropFeature()
        val end = date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
        return ValidTime.LocalDay(
            CalendarDate(date.year, date.month.ordinal + 1, date.day),
            start.toEpochMilliseconds(),
            end.toEpochMilliseconds(),
        )
    }
}
