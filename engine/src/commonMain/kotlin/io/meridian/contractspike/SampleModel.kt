package io.meridian.contractspike

/**
 * Sample-level time and provenance (O1 design). Every result type is a plain class with an
 * internal constructor, so consumers read results and never build them, and a property can
 * be added later without breaking them. No public `data class` appears in the contract.
 */

/** Value equality for contract classes, written once instead of per class. */
@ExperimentalWeatherContractSpike
abstract class ValueObject internal constructor() {
    internal abstract val parts: List<Any?>

    final override fun equals(other: Any?): Boolean =
        this === other || (other is ValueObject && this::class == other::class && parts == other.parts)

    final override fun hashCode(): Int = parts.hashCode()

    final override fun toString(): String = (this::class.simpleName ?: "ValueObject") + parts.toString()
}

/** An open set of measured or forecast quantities, identified by a stable string id. */
@ExperimentalWeatherContractSpike
class Quantity internal constructor(val id: String) : ValueObject() {
    override val parts: List<Any?> get() = listOf(id)

    companion object {
        val AIR_TEMPERATURE = Quantity("air_temperature")
        val APPARENT_TEMPERATURE = Quantity("apparent_temperature")
        val PRECIPITATION_AMOUNT = Quantity("precipitation_amount")
        val RELATIVE_HUMIDITY = Quantity("relative_humidity")
        val PRECIPITATION_PROBABILITY = Quantity("precipitation_probability")
        val WIND_SPEED = Quantity("wind_speed")
        val WIND_FROM_DIRECTION = Quantity("wind_from_direction")
        val WIND_GUST_SPEED = Quantity("wind_gust_speed")
        val CLOUD_COVER = Quantity("cloud_cover")
        val WEATHER_CODE = Quantity("weather_code")
        val DAYLIGHT = Quantity("daylight")
        val UV_INDEX = Quantity("uv_index")
    }
}

@ExperimentalWeatherContractSpike
class VerticalReference internal constructor(val id: String) : ValueObject() {
    override val parts: List<Any?> get() = listOf(id)

    companion object {
        val ABOVE_GROUND_2M = VerticalReference("above_ground_2m")
        val ABOVE_GROUND_10M = VerticalReference("above_ground_10m")
        val MEAN_SEA_LEVEL = VerticalReference("mean_sea_level")
    }
}

@ExperimentalWeatherContractSpike
class MethodId internal constructor(val id: String, val version: String) : ValueObject() {
    init {
        require(id.isNotBlank() && version.isNotBlank()) { "A method needs an id and a version." }
    }

    override val parts: List<Any?> get() = listOf(id, version)
}

@ExperimentalWeatherContractSpike
enum class WeatherUnit {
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
enum class TimeStatistic {
    INSTANTANEOUS,
    MEAN,
    MINIMUM,
    MAXIMUM,
    ACCUMULATION,

    /** The chance that an event happens at some point within the interval. */
    PROBABILITY_WITHIN,
}

@ExperimentalWeatherContractSpike
enum class MissingReason {
    NOT_PROVIDED,
    INVALID_AT_SOURCE,
    OUT_OF_COVERAGE,
}

/** INVALID is not a state of a present value: an invalid value becomes Missing(INVALID_AT_SOURCE). */
@ExperimentalWeatherContractSpike
enum class QualityState {
    VALID,
    SUSPECT,
    UNKNOWN,
}

@ExperimentalWeatherContractSpike
enum class DataNature {
    OBSERVATION,
    FORECAST,
    BLEND,
    CORRECTION,
    ESTIMATE,
}

@ExperimentalWeatherContractSpike
enum class TransformationKind {
    INTERPOLATED,
    AGGREGATED,
    RESAMPLED,
    DERIVED,
}

@ExperimentalWeatherContractSpike
class CalendarDate internal constructor(val year: Int, val month: Int, val day: Int) : ValueObject() {
    init {
        require(year in 1..9999 && month in 1..12 && day in 1..31) { "Invalid calendar date." }
    }

    override val parts: List<Any?> get() = listOf(year, month, day)
}

/** An IANA time-zone identifier. Only the form is checked here; resolving it is M1 work. */
@ExperimentalWeatherContractSpike
class TimeZoneId internal constructor(val id: String) : ValueObject() {
    init {
        require(id == "UTC" || (id.length <= 64 && id.matches(Regex("[A-Za-z0-9_+\\-]+(/[A-Za-z0-9_+\\-]+)+")))) {
            "Not an IANA time-zone identifier."
        }
    }

    override val parts: List<Any?> get() = listOf(id)
}

@ExperimentalWeatherContractSpike
sealed interface ValidTime {
    /** The first instant this time covers. For an instant, the instant itself. */
    val startEpochMillis: Long

    /** An instantaneous value, or an observation's measurement instant. */
    class At internal constructor(val epochMillis: Long) : ValueObject(), ValidTime {
        override val startEpochMillis: Long get() = epochMillis
        override val parts: List<Any?> get() = listOf(epochMillis)
    }

    /** [startEpochMillis, endEpochMillis): start inclusive, end exclusive. */
    class Interval internal constructor(
        override val startEpochMillis: Long,
        val endEpochMillis: Long,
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
    class LocalDay internal constructor(
        val date: CalendarDate,
        override val startEpochMillis: Long,
        val endEpochMillis: Long,
    ) : ValueObject(), ValidTime {
        init {
            require(endEpochMillis > startEpochMillis) { "A day must end after it starts." }
        }

        override val parts: List<Any?> get() = listOf(date, startEpochMillis, endEpochMillis)
    }
}

@ExperimentalWeatherContractSpike
sealed interface SampleValue {
    /** A finite number. Zero is a valid present value. */
    class Present internal constructor(val value: Double) : ValueObject(), SampleValue {
        init {
            require(value.isFinite()) { "Weather values must be finite." }
        }

        override val parts: List<Any?> get() = listOf(value)
    }

    /** No number at all, with the reason. A missing value is never a sentinel. */
    class Missing internal constructor(val reason: MissingReason) : ValueObject(), SampleValue {
        override val parts: List<Any?> get() = listOf(reason)
    }
}

@ExperimentalWeatherContractSpike
class SourceIdentity internal constructor(
    val providerId: String,
    val productId: String?,
    val productVersion: String?,
    val stationId: String?,
) : ValueObject() {
    init {
        require(providerId.isNotBlank()) { "A source needs a provider id." }
    }

    override val parts: List<Any?> get() = listOf(providerId, productId, productVersion, stationId)
}

@ExperimentalWeatherContractSpike
class Retrieval internal constructor(
    val fetchedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val freshness: DataFreshness,
) : ValueObject() {
    init {
        require(expiresAtEpochMillis > fetchedAtEpochMillis) { "Cache expiry must be later than fetch time." }
    }

    override val parts: List<Any?> get() = listOf(fetchedAtEpochMillis, expiresAtEpochMillis, freshness)
}

@ExperimentalWeatherContractSpike
class NativeResolution internal constructor(
    val timeStepMillis: Long?,
    val gridSpacingMeters: Double?,
    val gridCell: GridCell? = null,
) : ValueObject() {
    override val parts: List<Any?> get() = listOf(timeStepMillis, gridSpacingMeters, gridCell)
}

@ExperimentalWeatherContractSpike
sealed interface Derivation {
    /** The value as the source supplied it, apart from canonical unit conversion. */
    object Native : Derivation

    /** A one-input transformation. */
    class Transformed internal constructor(
        val kind: TransformationKind,
        val method: MethodId,
        val input: Provenance,
    ) : ValueObject(), Derivation {
        override val parts: List<Any?> get() = listOf(kind, method, input)
    }

    /** Several inputs combined. Weights are present only when the method uses them. */
    class Combined internal constructor(
        val method: MethodId,
        val contributions: List<Contribution>,
    ) : ValueObject(), Derivation {
        init {
            require(contributions.isNotEmpty()) { "A combination needs at least one input." }
        }

        override val parts: List<Any?> get() = listOf(method, contributions)
    }
}

@ExperimentalWeatherContractSpike
class Contribution internal constructor(val input: Provenance, val weight: Double?) : ValueObject() {
    init {
        require(weight == null || weight.isFinite()) { "A weight must be finite." }
    }

    override val parts: List<Any?> get() = listOf(input, weight)
}

/** Facts shared by many samples. Equal records are interned, so samples share one instance. */
@ExperimentalWeatherContractSpike
class Provenance internal constructor(
    val nature: DataNature,
    val source: SourceIdentity?,
    val issuedAtEpochMillis: Long?,
    val retrieval: Retrieval?,
    val nativeResolution: NativeResolution?,
    val derivation: Derivation,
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
class Sample internal constructor(
    val validTime: ValidTime,
    val value: SampleValue,
    val quality: QualityState,
    val provenance: Provenance,
) : ValueObject() {
    /** Forecast lead: issue time to the start of the valid time. Null for observations. */
    val forecastLeadMillis: Long?
        get() = provenance.issuedAtEpochMillis?.let { validTime.startEpochMillis - it }

    override val parts: List<Any?> get() = listOf(validTime, value, quality, provenance)
}

/** One quantity with one statistic. Samples are ordered by valid start; the index carries no meaning. */
@ExperimentalWeatherContractSpike
class Series internal constructor(
    val quantity: Quantity,
    val unit: WeatherUnit,
    val statistic: TimeStatistic,
    val vertical: VerticalReference?,
    val method: MethodId?,
    val samples: List<Sample>,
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
class FeatureData internal constructor(
    val feature: WeatherFeature,
    /** IANA zone of the place. Required for LocalDay samples; a source that knows the zone may set it for other features too. */
    val timeZone: TimeZoneId?,
    val series: List<Series>,
) : ValueObject() {
    init {
        require(series.isNotEmpty()) { "Feature data must contain at least one series." }
        require(timeZone != null || series.none { s -> s.samples.any { it.validTime is ValidTime.LocalDay } }) {
            "Daily values need a time zone."
        }
    }

    /** The least fresh retrieval behind this data: STALE if any input is stale. */
    val freshness: DataFreshness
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
