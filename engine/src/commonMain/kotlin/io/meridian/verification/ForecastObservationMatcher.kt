@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.verification

import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.Quantity
import io.meridian.contractspike.SampleValue
import io.meridian.contractspike.ValidTime
import io.meridian.contractspike.ValueObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/*
 * M0.3 forecast-observation matching (spec section 4.2). Deterministic and versioned: the same
 * snapshot, station, observations and rules give the same decisions, whatever the input order.
 * Every forecast value ends in a decision that says why it was matched or left unmatched, and every
 * candidate observation says why it was selected or rejected.
 *
 * A match is a verification association, not a claim that the station is the exact truth for the
 * whole model grid cell: the station's distance and elevation difference are checked and reported.
 */

internal const val MATCHING_RULE_VERSION = "match-v1"

/** Named, unit-bearing tolerances. Each one is justified for its variable; there is no global threshold. */
internal class MatchingRules(
    /**
     * How far an instantaneous observation may be from the forecast valid time. ISD hourly reports
     * come about once an hour (the sample's reports fall at minutes 40 to 55), so 30 minutes accepts
     * the report nearest to the hour and cannot reach a neighbouring hour's report.
     */
    val temperatureTimeToleranceMillis: Long = 30 * MINUTE_MILLIS,
    /**
     * How far the end of an observed accumulation window may be from the end of a forecast hour.
     * The same 30 minutes as above, so a report at hh:51 belongs to the hour that ends at (hh+1):00.
     */
    val precipitationWindowEndToleranceMillis: Long = 30 * MINUTE_MILLIS,
    /**
     * The largest distance between the station and the forecast grid point the source used.
     * 10 km is about the 9 km grid spacing of ECMWF IFS HRES: one grid cell, so the station lies
     * inside the cell that the forecast represents.
     */
    val maxStationToGridDistanceMeters: Double = 10_000.0,
    /**
     * The largest elevation difference between the station and the forecast grid point. 100 m is
     * about 0.65 K of temperature at the standard lapse rate, a bias the report can name.
     */
    val maxElevationDifferenceMeters: Double = 100.0,
    /** Whether observations flagged by the source or by the rules (state FLAGGED) may be matched. */
    val includeFlagged: Boolean = true,
    val version: String = MATCHING_RULE_VERSION,
) : ValueObject() {
    init {
        require(temperatureTimeToleranceMillis >= 0 && precipitationWindowEndToleranceMillis >= 0) { "Tolerances cannot be negative." }
        require(maxStationToGridDistanceMeters > 0 && maxElevationDifferenceMeters >= 0) { "Representativeness limits must be sensible." }
    }

    override val parts: List<Any?> get() = listOf(
        temperatureTimeToleranceMillis, precipitationWindowEndToleranceMillis,
        maxStationToGridDistanceMeters, maxElevationDifferenceMeters, includeFlagged, version,
    )

    private companion object {
        const val MINUTE_MILLIS = 60_000L
    }
}

internal enum class MatchStatus { MATCHED, UNMATCHED }

internal enum class UnmatchedReason {
    FORECAST_VALUE_MISSING,
    STATION_TOO_FAR_FROM_FORECAST_POINT,
    STATION_ELEVATION_TOO_DIFFERENT,
    ELEVATION_UNKNOWN,
    NO_ELIGIBLE_OBSERVATION,
    INCOMPATIBLE_FORECAST_WINDOW,
}

internal enum class CandidateOutcome {
    SELECTED,
    REJECTED_BY_QC,
    REJECTED_FLAGGED_EXCLUDED,
    REJECTED_NOT_NEAREST,
    REJECTED_TIE_LATER_OBSERVATION,
}

internal class CandidateDecision(
    val observation: ObservationRecord,
    val outcome: CandidateOutcome,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(observation, outcome)
}

/** The decision for one forecast value (or one observed accumulation window). */
internal class MatchDecision(
    val quantity: Quantity,
    val forecastWindowStartEpochMillis: Long,
    val forecastWindowEndEpochMillis: Long,
    /** Issue time to the start of the compared forecast time. */
    val leadMillis: Long,
    val status: MatchStatus,
    val forecastValue: Double?,
    val observation: ObservationRecord?,
    val timeDifferenceMillis: Long?,
    val unmatchedReason: UnmatchedReason?,
    val candidates: List<CandidateDecision>,
    /** Hourly forecast intervals summed to build the compared window; 1 for instants and 1-hour windows. */
    val aggregatedForecastHours: Int,
    val ruleVersion: String,
) : ValueObject() {
    init {
        require((status == MatchStatus.MATCHED) == (unmatchedReason == null)) { "A decision is matched or has an unmatched reason." }
        require(status != MatchStatus.MATCHED || (observation != null && forecastValue != null)) { "A match names both values." }
    }

    override val parts: List<Any?> get() = listOf(
        quantity, forecastWindowStartEpochMillis, forecastWindowEndEpochMillis, leadMillis, status, forecastValue,
        observation, timeDifferenceMillis, unmatchedReason, candidates, aggregatedForecastHours, ruleVersion,
    )
}

internal class ForecastObservationMatcher(private val rules: MatchingRules = MatchingRules()) {
    fun match(
        snapshot: IssuedForecastSnapshot,
        station: StationReference,
        observations: List<ObservationRecord>,
    ): List<MatchDecision> {
        val issued = snapshot.key.issuedAtEpochMillis
        val mine = observations.filter { it.stationId == station.stationId }
        val series = snapshot.data.series
        val temperature = series.firstOrNull { it.quantity == Quantity.AIR_TEMPERATURE }
        val precipitation = series.firstOrNull { it.quantity == Quantity.PRECIPITATION_AMOUNT }
        val notRepresentative = representativenessProblem(snapshot.point, station)
        val decisions = mutableListOf<MatchDecision>()
        if (temperature != null) {
            for (sample in temperature.samples) {
                val at = sample.validTime.startEpochMillis
                val value = (sample.value as? SampleValue.Present)?.value
                decisions += when {
                    notRepresentative != null -> unmatched(Quantity.AIR_TEMPERATURE, at, at, at - issued, value, notRepresentative, emptyList(), 1)
                    value == null -> unmatched(Quantity.AIR_TEMPERATURE, at, at, at - issued, null, UnmatchedReason.FORECAST_VALUE_MISSING, emptyList(), 1)
                    else -> matchInstant(Quantity.AIR_TEMPERATURE, at, issued, value, mine)
                }
            }
        }
        if (precipitation != null) {
            decisions += matchAccumulations(precipitation, issued, mine, notRepresentative)
        }
        return decisions.sortedWith(compareBy<MatchDecision>({ it.quantity.id }, { it.forecastWindowStartEpochMillis }, { it.forecastWindowEndEpochMillis }))
    }

    private fun representativenessProblem(point: ForecastPoint, station: StationReference): UnmatchedReason? {
        val reference = point.grid ?: point.requested
        if (distanceMeters(station.location, reference) > rules.maxStationToGridDistanceMeters) {
            return UnmatchedReason.STATION_TOO_FAR_FROM_FORECAST_POINT
        }
        val elevation = point.elevationMeters ?: return UnmatchedReason.ELEVATION_UNKNOWN
        if (abs(station.elevationMeters - elevation) > rules.maxElevationDifferenceMeters) {
            return UnmatchedReason.STATION_ELEVATION_TOO_DIFFERENT
        }
        return null
    }

    private fun usable(observation: ObservationRecord): CandidateOutcome? = when (observation.state) {
        ObservationState.VALID -> null
        ObservationState.FLAGGED -> if (rules.includeFlagged) null else CandidateOutcome.REJECTED_FLAGGED_EXCLUDED
        else -> CandidateOutcome.REJECTED_BY_QC
    }

    private fun matchInstant(
        quantity: Quantity,
        at: Long,
        issued: Long,
        forecastValue: Double,
        observations: List<ObservationRecord>,
    ): MatchDecision {
        val near = observations
            .filter { it.quantity == quantity && it.validTime is ValidTime.At }
            .filter { abs(it.validTime.startEpochMillis - at) <= rules.temperatureTimeToleranceMillis }
        val candidates = chooseNearest(near) { abs(it.validTime.startEpochMillis - at) }
        return decide(quantity, at, at, at - issued, forecastValue, candidates, 1) { abs(it.validTime.startEpochMillis - at) }
    }

    private fun matchAccumulations(
        precipitation: io.meridian.contractspike.Series,
        issued: Long,
        observations: List<ObservationRecord>,
        notRepresentative: UnmatchedReason?,
    ): List<MatchDecision> {
        val quantity = Quantity.PRECIPITATION_AMOUNT
        val hourly = precipitation.samples.mapNotNull { sample ->
            val window = sample.validTime as? ValidTime.Interval ?: return@mapNotNull null
            if (window.endEpochMillis - window.startEpochMillis != HOUR_MILLIS) return@mapNotNull null
            window.endEpochMillis to (sample.value as? SampleValue.Present)?.value
        }.toMap()
        val ends = hourly.keys.sorted()
        val observed = observations.filter { it.quantity == quantity && it.validTime is ValidTime.Interval }
        // Group each observed window by the forecast hour end it belongs to and its length in hours.
        val groups = linkedMapOf<Pair<Long, Int>, MutableList<ObservationRecord>>()
        for (observation in observed) {
            val window = observation.validTime as ValidTime.Interval
            val hours = ((window.endEpochMillis - window.startEpochMillis) / HOUR_MILLIS).toInt()
            val end = ends.minByOrNull { abs(it - window.endEpochMillis) }
            val fits = (window.endEpochMillis - window.startEpochMillis) % HOUR_MILLIS == 0L &&
                end != null && abs(end - window.endEpochMillis) <= rules.precipitationWindowEndToleranceMillis
            if (fits && end != null) {
                groups.getOrPut(end to hours) { mutableListOf() }.add(observation)
            }
        }
        val decisions = mutableListOf<MatchDecision>()
        val coveredOneHourEnds = groups.keys.filter { it.second == 1 }.map { it.first }.toSet()
        for ((key, group) in groups) {
            val (end, hours) = key
            val start = end - hours * HOUR_MILLIS
            val parts = (0 until hours).map { hourly[end - it * HOUR_MILLIS] }
            val candidates = chooseNearest(group) { abs(it.validTime.startEpochMillis + hours * HOUR_MILLIS - end) }
            val problem = when {
                notRepresentative != null -> notRepresentative
                parts.any { it == null } && hourly[end] == null && ends.contains(end) -> UnmatchedReason.FORECAST_VALUE_MISSING
                parts.any { it == null } -> UnmatchedReason.INCOMPATIBLE_FORECAST_WINDOW
                else -> null
            }
            decisions += if (problem != null) {
                unmatched(quantity, start, end, start - issued, null, problem, candidates, hours)
            } else {
                decide(quantity, start, end, start - issued, parts.sumOf { it!! }, candidates, hours) {
                    abs(it.validTime.startEpochMillis + hours * HOUR_MILLIS - end)
                }
            }
        }
        // A forecast hour with no observation at all stays visible as unmatched. Missing is never zero.
        for (end in ends) {
            if (end in coveredOneHourEnds) continue
            val value = hourly[end]
            val reason = when {
                notRepresentative != null -> notRepresentative
                value == null -> UnmatchedReason.FORECAST_VALUE_MISSING
                else -> UnmatchedReason.NO_ELIGIBLE_OBSERVATION
            }
            decisions += unmatched(quantity, end - HOUR_MILLIS, end, end - HOUR_MILLIS - issued, value, reason, emptyList(), 1)
        }
        return decisions
    }

    /** Ranks usable candidates by distance (smaller first, then the earlier observation) and marks every candidate. */
    private fun chooseNearest(candidates: List<ObservationRecord>, distance: (ObservationRecord) -> Long): List<CandidateDecision> {
        val usable = candidates.filter { usable(it) == null }
            .sortedWith(compareBy<ObservationRecord>({ distance(it) }, { it.validTime.startEpochMillis }, { it.rawValue }))
        val best = usable.firstOrNull()
        return candidates.sortedWith(compareBy<ObservationRecord>({ it.validTime.startEpochMillis }, { it.rawValue })).map { observation ->
            val outcome = usable(observation) ?: when {
                observation == best -> CandidateOutcome.SELECTED
                best != null && distance(observation) == distance(best) -> CandidateOutcome.REJECTED_TIE_LATER_OBSERVATION
                else -> CandidateOutcome.REJECTED_NOT_NEAREST
            }
            CandidateDecision(observation, outcome)
        }
    }

    private fun decide(
        quantity: Quantity,
        start: Long,
        end: Long,
        lead: Long,
        forecastValue: Double,
        candidates: List<CandidateDecision>,
        hours: Int,
        distance: (ObservationRecord) -> Long,
    ): MatchDecision {
        val selected = candidates.firstOrNull { it.outcome == CandidateOutcome.SELECTED }?.observation
        return if (selected == null) {
            unmatched(quantity, start, end, lead, forecastValue, UnmatchedReason.NO_ELIGIBLE_OBSERVATION, candidates, hours)
        } else {
            MatchDecision(
                quantity, start, end, lead, MatchStatus.MATCHED, forecastValue, selected, distance(selected), null,
                candidates, hours, rules.version,
            )
        }
    }

    private fun unmatched(
        quantity: Quantity,
        start: Long,
        end: Long,
        lead: Long,
        forecastValue: Double?,
        reason: UnmatchedReason,
        candidates: List<CandidateDecision>,
        hours: Int,
    ) = MatchDecision(quantity, start, end, lead, MatchStatus.UNMATCHED, forecastValue, null, null, reason, candidates, hours, rules.version)

    private companion object {
        const val HOUR_MILLIS = 3_600_000L
    }
}

/** Great-circle distance in metres (haversine, mean Earth radius 6 371 km). */
internal fun distanceMeters(a: GeoCoordinates, b: GeoCoordinates): Double {
    val radius = 6_371_000.0
    fun radians(degrees: Double) = degrees * PI / 180.0
    val dLat = radians(b.latitude - a.latitude)
    val dLon = radians(b.longitude - a.longitude)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(radians(a.latitude)) * cos(radians(b.latitude)) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * radius * atan2(sqrt(h), sqrt(1 - h))
}
