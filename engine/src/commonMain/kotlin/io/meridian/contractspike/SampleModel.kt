@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

/**
 * Sample-level time and provenance (O1 design). Every result type is a plain class with an
 * internal constructor, so consumers read results and never build them, and a property can
 * be added later without breaking them. No public `data class` appears in the contract.
 */

/** Value equality for contract classes, written once instead of per class. */
@ExperimentalWeatherContractSpike
public abstract class ValueObject internal constructor() {
    internal abstract val parts: List<Any?>

    final override fun equals(other: Any?): Boolean =
        this === other || (other is ValueObject && this::class == other::class && parts == other.parts)

    final override fun hashCode(): Int = parts.hashCode()

    final override fun toString(): String = (this::class.simpleName ?: "ValueObject") + parts.toString()
}

/** An open set of measured or forecast quantities, identified by a stable string id. */
@ExperimentalWeatherContractSpike
public class Quantity internal constructor(public val id: String) : ValueObject() {
    override val parts: List<Any?> get() = listOf(id)

    public companion object {
        public val AIR_TEMPERATURE: Quantity = Quantity("air_temperature")
        public val APPARENT_TEMPERATURE: Quantity = Quantity("apparent_temperature")
        public val PRECIPITATION_AMOUNT: Quantity = Quantity("precipitation_amount")
        public val RELATIVE_HUMIDITY: Quantity = Quantity("relative_humidity")
        public val PRECIPITATION_PROBABILITY: Quantity = Quantity("precipitation_probability")
        public val WIND_SPEED: Quantity = Quantity("wind_speed")
        public val WIND_FROM_DIRECTION: Quantity = Quantity("wind_from_direction")
        public val WIND_GUST_SPEED: Quantity = Quantity("wind_gust_speed")
        public val CLOUD_COVER: Quantity = Quantity("cloud_cover")
        public val WEATHER_CODE: Quantity = Quantity("weather_code")
        public val DAYLIGHT: Quantity = Quantity("daylight")
        public val UV_INDEX: Quantity = Quantity("uv_index")
    }
}

@ExperimentalWeatherContractSpike
public class VerticalReference internal constructor(public val id: String) : ValueObject() {
    override val parts: List<Any?> get() = listOf(id)

    public companion object {
        public val ABOVE_GROUND_2M: VerticalReference = VerticalReference("above_ground_2m")
        public val ABOVE_GROUND_10M: VerticalReference = VerticalReference("above_ground_10m")
        public val MEAN_SEA_LEVEL: VerticalReference = VerticalReference("mean_sea_level")
    }
}

@ExperimentalWeatherContractSpike
public class MethodId internal constructor(public val id: String, public val version: String) : ValueObject() {
    init {
        require(id.isNotBlank() && version.isNotBlank()) { "A method needs an id and a version." }
    }

    override val parts: List<Any?> get() = listOf(id, version)
}

@ExperimentalWeatherContractSpike
public enum class WeatherUnit {
    CELSIUS,
    MILLIMETRES,

    /** A ratio from 0 to 1 (humidity, cloud cover, probability). */
    FRACTION,
    METRES_PER_SECOND,

    /** Degrees of a compass bearing, 0 to 360. */
    DEGREES,
    UV_INDEX,

    /** A WMO weather code; see [WmoWeatherCode]. */
    WMO_CODE,

    /** 0 or 1. */
    FLAG,
}

/** What each sample's time means. */
@ExperimentalWeatherContractSpike
public enum class TimeStatistic {
    INSTANTANEOUS,
    MEAN,
    MINIMUM,
    MAXIMUM,
    ACCUMULATION,

    /** The chance that an event happens at some point within the interval. */
    PROBABILITY_WITHIN,
}

@ExperimentalWeatherContractSpike
public enum class MissingReason {
    NOT_PROVIDED,
    INVALID_AT_SOURCE,
    OUT_OF_COVERAGE,
}

/** INVALID is not a state of a present value: an invalid value becomes Missing(INVALID_AT_SOURCE). */
@ExperimentalWeatherContractSpike
public enum class QualityState {
    VALID,
    SUSPECT,
    UNKNOWN,
}

@ExperimentalWeatherContractSpike
public enum class DataNature {
    OBSERVATION,
    FORECAST,
    BLEND,
    CORRECTION,
    ESTIMATE,
}

@ExperimentalWeatherContractSpike
public enum class TransformationKind {
    INTERPOLATED,
    AGGREGATED,
    RESAMPLED,
    DERIVED,
}

@ExperimentalWeatherContractSpike
public class CalendarDate internal constructor(public val year: Int, public val month: Int, public val day: Int) : ValueObject() {
    init {
        require(year in 1..9999 && month in 1..12 && day in 1..31) { "Invalid calendar date." }
    }

    override val parts: List<Any?> get() = listOf(year, month, day)
}

/** An IANA time-zone identifier. Only the form is checked here; resolving it is M1 work. */
@ExperimentalWeatherContractSpike
public class TimeZoneId internal constructor(public val id: String) : ValueObject() {
    init {
        require(id == "UTC" || (id.length <= 64 && id.matches(Regex("[A-Za-z0-9_+\\-]+(/[A-Za-z0-9_+\\-]+)+")))) {
            "Not an IANA time-zone identifier."
        }
    }

    override val parts: List<Any?> get() = listOf(id)
}

@ExperimentalWeatherContractSpike
public sealed interface ValidTime {
    /** The first instant this time covers. For an instant, the instant itself. */
    public val startEpochMillis: Long

    /** An instantaneous value, or an observation's measurement instant. */
    public class At internal constructor(public val epochMillis: Long) : ValueObject(), ValidTime {
        override val startEpochMillis: Long get() = epochMillis
        override val parts: List<Any?> get() = listOf(epochMillis)
    }

    /** [startEpochMillis, endEpochMillis): start inclusive, end exclusive. */
    public class Interval internal constructor(
        override val startEpochMillis: Long,
        public val endEpochMillis: Long,
    ) : ValueObject(), ValidTime {
        init {
            require(endEpochMillis > startEpochMillis) { "An interval must end after it starts." }
        }

        override val parts: List<Any?> get() = listOf(startEpochMillis, endEpochMillis)
    }

    /**
     * A calendar day in [FeatureData.timeZone], with resolved UTC bounds so consumers never
     * compute daylight-saving transitions. A day can be 23, 24 or 25 hours long.
     */
    public class LocalDay internal constructor(
        public val date: CalendarDate,
        override val startEpochMillis: Long,
        public val endEpochMillis: Long,
    ) : ValueObject(), ValidTime {
        init {
            require(endEpochMillis > startEpochMillis) { "A day must end after it starts." }
        }

        override val parts: List<Any?> get() = listOf(date, startEpochMillis, endEpochMillis)
    }
}

@ExperimentalWeatherContractSpike
public sealed interface SampleValue {
    /** A finite number. Zero is a valid present value. */
    public class Present internal constructor(public val value: Double) : ValueObject(), SampleValue {
        init {
            require(value.isFinite()) { "Weather values must be finite." }
        }

        override val parts: List<Any?> get() = listOf(value)
    }

    /** No number at all, with the reason. A missing value is never a sentinel. */
    public class Missing internal constructor(public val reason: MissingReason) : ValueObject(), SampleValue {
        override val parts: List<Any?> get() = listOf(reason)
    }
}

@ExperimentalWeatherContractSpike
public class SourceIdentity internal constructor(
    public val providerId: String,
    public val productId: String?,
    public val productVersion: String?,
    public val stationId: String?,
) : ValueObject() {
    init {
        require(providerId.isNotBlank()) { "A source needs a provider id." }
    }

    override val parts: List<Any?> get() = listOf(providerId, productId, productVersion, stationId)
}

@ExperimentalWeatherContractSpike
public class Retrieval internal constructor(
    public val fetchedAtEpochMillis: Long,
    public val expiresAtEpochMillis: Long,
    public val freshness: DataFreshness,
) : ValueObject() {
    init {
        require(expiresAtEpochMillis > fetchedAtEpochMillis) { "Cache expiry must be later than fetch time." }
    }

    override val parts: List<Any?> get() = listOf(fetchedAtEpochMillis, expiresAtEpochMillis, freshness)
}

@ExperimentalWeatherContractSpike
public class NativeResolution internal constructor(
    public val timeStepMillis: Long?,
    public val gridSpacingMeters: Double?,
    public val gridCell: GridCell? = null,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(timeStepMillis, gridSpacingMeters, gridCell)
}

@ExperimentalWeatherContractSpike
public sealed interface Derivation {
    /** The value as the source supplied it, apart from canonical unit conversion. */
    public object Native : Derivation

    /** A one-input transformation. */
    public class Transformed internal constructor(
        public val kind: TransformationKind,
        public val method: MethodId,
        public val input: Provenance,
    ) : ValueObject(), Derivation {
        override val parts: List<Any?> get() = listOf(kind, method, input)
    }

    /** Several inputs combined. Weights are present only when the method uses them. */
    public class Combined internal constructor(
        public val method: MethodId,
        public val contributions: List<Contribution>,
    ) : ValueObject(), Derivation {
        init {
            require(contributions.isNotEmpty()) { "A combination needs at least one input." }
        }

        override val parts: List<Any?> get() = listOf(method, contributions)
    }
}

@ExperimentalWeatherContractSpike
public class Contribution internal constructor(public val input: Provenance, public val weight: Double?) : ValueObject() {
    init {
        require(weight == null || weight.isFinite()) { "A weight must be finite." }
    }

    override val parts: List<Any?> get() = listOf(input, weight)
}

/** Facts shared by many samples. Equal records are interned, so samples share one instance. */
@ExperimentalWeatherContractSpike
public class Provenance internal constructor(
    public val nature: DataNature,
    public val source: SourceIdentity?,
    public val issuedAtEpochMillis: Long?,
    public val retrieval: Retrieval?,
    public val nativeResolution: NativeResolution?,
    public val derivation: Derivation,
) : ValueObject() {
    init {
        require(nature != DataNature.OBSERVATION || issuedAtEpochMillis == null) {
            "An observation has no issue time."
        }
        require(derivation != Derivation.Native || (source != null && retrieval != null)) {
            "Native data needs a source and a retrieval."
        }
        require(issuedAtEpochMillis == null || retrieval == null || issuedAtEpochMillis <= retrieval.fetchedAtEpochMillis) {
            "Forecast issue time cannot be later than fetch time."
        }
    }

    override val parts: List<Any?> get() = listOf(nature, source, issuedAtEpochMillis, retrieval, nativeResolution, derivation)
}

@ExperimentalWeatherContractSpike
public class Sample internal constructor(
    public val validTime: ValidTime,
    public val value: SampleValue,
    public val quality: QualityState,
    public val provenance: Provenance,
) : ValueObject() {
    /** Forecast lead: issue time to the start of the valid time. Null for observations. */
    public val forecastLeadMillis: Long?
        get() = provenance.issuedAtEpochMillis?.let { validTime.startEpochMillis - it }

    override val parts: List<Any?> get() = listOf(validTime, value, quality, provenance)
}

/** One quantity with one statistic. Samples are ordered by valid start; the index carries no meaning. */
@ExperimentalWeatherContractSpike
public class Series internal constructor(
    public val quantity: Quantity,
    public val unit: WeatherUnit,
    public val statistic: TimeStatistic,
    public val vertical: VerticalReference?,
    public val method: MethodId?,
    public val samples: List<Sample>,
) : ValueObject() {
    init {
        require(quantity != Quantity.APPARENT_TEMPERATURE || method != null) {
            "An apparent-temperature series must name its method."
        }
        for (sample in samples) {
            val time = sample.validTime
            val allowed = if (statistic == TimeStatistic.INSTANTANEOUS) {
                time is ValidTime.At
            } else {
                time is ValidTime.Interval || time is ValidTime.LocalDay
            }
            require(allowed) { "The valid time does not match the series statistic." }
        }
        require(samples.zipWithNext().all { (a, b) -> a.validTime.startEpochMillis <= b.validTime.startEpochMillis }) {
            "Samples must be ordered by valid start."
        }
    }

    override val parts: List<Any?> get() = listOf(quantity, unit, statistic, vertical, method, samples)
}

@ExperimentalWeatherContractSpike
public class FeatureData internal constructor(
    public val feature: WeatherFeature,
    /** IANA zone of the place. Required for LocalDay samples; a source that knows the zone may set it for other features too. */
    public val timeZone: TimeZoneId?,
    public val series: List<Series>,
) : ValueObject() {
    init {
        require(series.isNotEmpty()) { "Feature data must contain at least one series." }
        require(timeZone != null || series.none { s -> s.samples.any { it.validTime is ValidTime.LocalDay } }) {
            "Daily values need a time zone."
        }
    }

    /** The least fresh retrieval behind this data: STALE if any input is stale. */
    public val freshness: DataFreshness
        get() = if (retrievals().any { it.freshness == DataFreshness.STALE }) DataFreshness.STALE else DataFreshness.FRESH

    override val parts: List<Any?> get() = listOf(feature, timeZone, series)

    internal fun retrievals(): List<Retrieval> =
        series.flatMap { s -> s.samples.flatMap { it.provenance.retrievals() } }

    /** When the first input expires; null if no input carries a retrieval. */
    internal val earliestExpiryEpochMillis: Long?
        get() = retrievals().minOfOrNull { it.expiresAtEpochMillis }

    /** Same data with every retrieval marked [freshness]; equal provenance stays one instance. */
    internal fun withFreshness(freshness: DataFreshness): FeatureData {
        val interned = mutableMapOf<Provenance, Provenance>()
        return mapProvenance { it.withFreshness(freshness, interned) }
    }

    /** Stored coordinates use the same precision as the cache key. */
    internal fun withRoundedGridCells(): FeatureData {
        val updated = mutableMapOf<Provenance, Provenance>()
        val interner = ProvenanceInterner()
        return mapProvenance { it.withRoundedGridCells(updated, interner) }
    }

    private fun mapProvenance(transform: (Provenance) -> Provenance): FeatureData {
        val updated = series.map { s ->
            val samples = s.samples.map { sample ->
                val provenance = transform(sample.provenance)
                if (provenance === sample.provenance) sample else Sample(sample.validTime, sample.value, sample.quality, provenance)
            }
            if (samples.indices.all { samples[it] === s.samples[it] }) s
            else Series(s.quantity, s.unit, s.statistic, s.vertical, s.method, samples)
        }
        return if (updated.indices.all { updated[it] === series[it] }) this else FeatureData(feature, timeZone, updated)
    }
}

internal fun Provenance.retrievals(): List<Retrieval> {
    val own = listOfNotNull(retrieval)
    return when (val d = derivation) {
        is Derivation.Native -> own
        is Derivation.Transformed -> own + d.input.retrievals()
        is Derivation.Combined -> own + d.contributions.flatMap { it.input.retrievals() }
    }
}

internal fun Provenance.withFreshness(
    freshness: DataFreshness,
    interned: MutableMap<Provenance, Provenance>,
): Provenance {
    val updated = Provenance(
        nature,
        source,
        issuedAtEpochMillis,
        retrieval?.let { Retrieval(it.fetchedAtEpochMillis, it.expiresAtEpochMillis, freshness) },
        nativeResolution,
        when (val d = derivation) {
            is Derivation.Native -> d
            is Derivation.Transformed -> Derivation.Transformed(d.kind, d.method, d.input.withFreshness(freshness, interned))
            is Derivation.Combined -> Derivation.Combined(
                d.method,
                d.contributions.map { Contribution(it.input.withFreshness(freshness, interned), it.weight) },
            )
        },
    )
    return interned.getOrPut(updated) { updated }
}

private fun Provenance.withRoundedGridCells(
    updated: MutableMap<Provenance, Provenance>,
    interner: ProvenanceInterner,
): Provenance = updated.getOrPut(this) {
    val resolution = nativeResolution
    val cell = resolution?.gridCell
    val normalized = if (cell == null) resolution else NativeResolution(
        resolution.timeStepMillis,
        resolution.gridSpacingMeters,
        GridCell(FeatureCacheKey.normalise(cell.latitude), FeatureCacheKey.normalise(cell.longitude), cell.elevationMeters),
    )
    val origins = when (val d = derivation) {
        is Derivation.Native -> d
        is Derivation.Transformed -> Derivation.Transformed(d.kind, d.method, d.input.withRoundedGridCells(updated, interner))
        is Derivation.Combined -> Derivation.Combined(
            d.method,
            d.contributions.map { Contribution(it.input.withRoundedGridCells(updated, interner), it.weight) },
        )
    }
    if (normalized == resolution && origins == derivation) this
    else interner.intern(Provenance(nature, source, issuedAtEpochMillis, retrieval, normalized, origins))
}

/** Builds shared provenance instances: equal records come back as one instance. */
internal class ProvenanceInterner {
    private val known = mutableMapOf<Provenance, Provenance>()

    fun intern(provenance: Provenance): Provenance = known.getOrPut(provenance) { provenance }
}
