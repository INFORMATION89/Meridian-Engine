# M0.2 design: sample-level time and provenance (O1)

**Status:** approved design for M0.2, 2026-11-28 (decisions in section 11). The public API is still pre-1.0 and becomes final only at M0.2 approval.  
**Date:** 2026-11-28  
**Inputs:** `PLAN.md` sections 7, 8 and 10; `docs/specs/M0_2_PUBLIC_API_STORAGE.md` sections 3–5 (as on PR #20's branch); `AI_IMPLEMENTATION_PLAN.md` section 6; `docs/research/WEATHER_DATA_MODEL.md` (research context only); the PR #20 prototype `WeatherContractSpike.kt` at `ffae2e6`.  
**Implemented by:** `continue.md` task 8, following section 11. Lifecycle, cancellation and freshness rules are in the companion O2 design (`docs/design/M0_2_LIFECYCLE_CANCELLATION.md`).

## 1. Problem

In the PR #20 prototype, `WeatherFeatureData` has one `validAtEpochMillis`, one `issuedAtEpochMillis`, one `observedAtEpochMillis` and one `SourceProvenance` for the whole feature payload, plus a flat `List<WeatherValue>`. That shape cannot represent:

- an hourly or 10-day forecast, where every sample has its own valid time;
- interval quantities (precipitation over an hour, a daily maximum), where a single instant is the wrong kind of time;
- daily values, which are calendar days in the place's IANA time zone, not fixed 24-hour UTC blocks;
- observations, where measurement time and the station identity matter rather than issue time;
- a later blend, where contributors can differ from one hour to the next;
- missing values, which today can only be shown by leaving a value out of the list.

The spec (section 3, "Temporal series and per-value provenance") already requires sample-level time and provenance. This note proposes the shape.

## 2. Design principles

1. **Times live on the sample. Shared facts live in a shared record that the sample references.** Each sample says when it is valid. Facts that are shared by many samples (source, run, fetch, expiry, transformation) sit in one provenance record, which every sample references. The reference resolves without ambiguity for every sample.
2. **Interval semantics are resolved, never implied.** Adapters turn provider conventions ("value at hour H covers the preceding hour") into an explicit start and end. The public type has no "preceding/following" flag that consumers would have to interpret.
3. **The statistic belongs to the series, and it is checked against the time.** A series declares what each sample is (instantaneous, mean, minimum, maximum, accumulation). Construction rejects mismatches, such as an accumulation with an instant valid time.
4. **Missing is a state, not an absence or a sentinel.** A value is `Present` or `Missing(reason)`. Zero is a valid present value.
5. **Results are read-only for consumers.** Consumers never construct result types, so their constructors are `internal`. That makes adding fields later a compatible change (section 8).
6. **No new public dependency.** The public shape uses Kotlin stdlib types and Meridian-owned value types only.

## 3. Proposed types (Kotlin sketch)

Names describe responsibilities. Final names are settled when task 8 implements them. Constructors are `internal` unless stated. Types are plain `class`, not `data class` (section 8). Equality is by value, written explicitly.

```kotlin
// ---- Feature result -------------------------------------------------------

class FeatureData internal constructor(
    val feature: WeatherFeature,
    /** IANA zone used for any LocalDay samples in this result; null if none are present. */
    val timeZone: TimeZoneId?,
    val series: List<Series>,
)

// ---- Series: one quantity with one statistic ------------------------------

class Series internal constructor(
    val quantity: Quantity,          // what is measured or forecast
    val unit: WeatherUnit,           // canonical unit for this quantity
    val statistic: TimeStatistic,    // what each sample's time means
    val vertical: VerticalReference?,// e.g. 2 m above ground, 10 m, mean sea level
    val method: MethodId?,           // required for APPARENT_TEMPERATURE; see 3.4
    val samples: List<Sample>,       // ordered by valid start; may be irregular
)

enum class TimeStatistic {
    INSTANTANEOUS,   // value at an instant (temperature at 14:00Z)
    MEAN,            // mean over the interval
    MINIMUM,         // minimum over the interval
    MAXIMUM,         // maximum over the interval (gust, daily max)
    ACCUMULATION,    // total over the interval (precipitation)
}

// ---- Sample ---------------------------------------------------------------

class Sample internal constructor(
    val validTime: ValidTime,
    val value: SampleValue,
    val quality: QualityState,
    val provenance: Provenance,      // shared instance; see section 5
)

sealed interface SampleValue {
    class Present internal constructor(val value: Double) : SampleValue   // finite only
    class Missing internal constructor(val reason: MissingReason) : SampleValue
}

enum class MissingReason {
    NOT_PROVIDED,        // the source has no value for this time step
    INVALID_AT_SOURCE,   // the source flagged the value as invalid; the number is withheld
    OUT_OF_COVERAGE,     // the source does not cover this place or time
}

enum class QualityState { VALID, SUSPECT, UNKNOWN }
// INVALID is not a quality state for a present value: an invalid value becomes
// Missing(INVALID_AT_SOURCE), so it can never be read as a normal-looking number.

// ---- Valid time ------------------------------------------------------------

sealed interface ValidTime {
    /** Instantaneous value, or an observation's measurement instant. */
    class At internal constructor(val epochMillis: Long) : ValidTime

    /** Interval [startEpochMillis, endEpochMillis): start inclusive, end exclusive. */
    class Interval internal constructor(
        val startEpochMillis: Long,
        val endEpochMillis: Long,
    ) : ValidTime

    /**
     * A calendar day in [FeatureData.timeZone]. The resolved UTC bounds are included,
     * so consumers never compute DST transitions themselves. A day can be 23, 24 or 25 hours.
     */
    class LocalDay internal constructor(
        val date: CalendarDate,
        val startEpochMillis: Long,
        val endEpochMillis: Long,
    ) : ValidTime
}

class CalendarDate internal constructor(val year: Int, val month: Int, val day: Int)   // ISO 8601 calendar
class TimeZoneId internal constructor(val id: String)  // IANA tz database identifier, validated

// ---- Provenance: shared by many samples ------------------------------------

class Provenance internal constructor(
    val nature: DataNature,
    val source: SourceIdentity?,         // null only for engine-derived records with inputs
    val issuedAtEpochMillis: Long?,      // forecast run or issue time; null for observations
    val retrieval: Retrieval?,           // null for engine-derived records; see Derivation
    val nativeResolution: NativeResolution?,
    val derivation: Derivation,
)

enum class DataNature { OBSERVATION, FORECAST, BLEND, CORRECTION, ESTIMATE }

class SourceIdentity internal constructor(
    val providerId: String,     // stable Meridian id for the operator, e.g. "fixture-local"
    val productId: String?,     // model, product or station network
    val productVersion: String?,
    val stationId: String?,     // observations only
)

class Retrieval internal constructor(
    val fetchedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val freshness: DataFreshness,   // see the O2 design; computed by the engine at result time
)

class NativeResolution internal constructor(
    val timeStepMillis: Long?,         // native cadence, e.g. 3_600_000 for hourly
    val gridSpacingMeters: Double?,    // native horizontal resolution, if gridded
)

sealed interface Derivation {
    /** Value as the source supplied it, apart from canonical unit conversion. */
    object Native : Derivation

    /** One-input transformation: interpolated, aggregated, resampled or derived. */
    class Transformed internal constructor(
        val kind: TransformationKind,
        val method: MethodId,
        val input: Provenance,
    ) : Derivation

    /** Several inputs combined. Weights are present only when the method uses them. */
    class Combined internal constructor(
        val method: MethodId,
        val contributions: List<Contribution>,
    ) : Derivation
}

enum class TransformationKind { INTERPOLATED, AGGREGATED, RESAMPLED, DERIVED }

class Contribution internal constructor(val input: Provenance, val weight: Double?)

class MethodId internal constructor(val id: String, val version: String)

// ---- Quantity: an open, extensible set --------------------------------------

class Quantity private constructor(val id: String) {
    companion object {
        val AIR_TEMPERATURE = Quantity("air_temperature")
        val APPARENT_TEMPERATURE = Quantity("apparent_temperature")
        val PRECIPITATION_AMOUNT = Quantity("precipitation_amount")
        // more added in later milestones without breaking consumers
    }
}
```

### 3.1 Where each time lives

| Time | Field | Notes |
|---|---|---|
| Valid instant or interval | `Sample.validTime` | Always per sample |
| Observation (measurement) time | `Sample.validTime` when `Provenance.nature == OBSERVATION` | See below |
| Issue or run time | `Provenance.issuedAtEpochMillis` | Shared by every sample of one run |
| Fetch time | `Provenance.retrieval.fetchedAtEpochMillis` | Shared by every sample of one response |
| Expiry | `Provenance.retrieval.expiresAtEpochMillis` | Shared by every sample of one response |
| Forecast lead | Derived: `validTime.start − issuedAt` | A function, not a stored field, so it cannot disagree |

**Observation time is the observation sample's valid time.** A measurement describes the instant it was taken (or, for a one-hour rain gauge total, the interval it covers). The prototype's separate `observedAtEpochMillis` next to `validAtEpochMillis` lets the two disagree, and nothing defines what that would mean. For an observation, `issuedAtEpochMillis` is null and there is no lead time. Observation and forecast samples are still told apart by `DataNature`, not by which time field happens to be filled.

### 3.2 Interval and statistic rules (validated at construction)

| Statistic | Allowed `ValidTime` |
|---|---|
| `INSTANTANEOUS` | `At` |
| `MEAN`, `MINIMUM`, `MAXIMUM`, `ACCUMULATION` | `Interval` or `LocalDay` |

- Intervals are start-inclusive and end-exclusive, with `end > start`. This is the convention proposed in the research note (section 4), written here as a contract rule. Adapters must map each provider's labelling ("hour ending", "hour beginning") to explicit bounds, using that provider's documentation and a fixture test per mapping.
- Samples in a series are ordered by valid start time. The index of a sample carries no meaning: a consumer that wants hour H looks at `validTime`, not at position H.
- A series never implies a regular grid. If the source gives an explicit null for a time step, the engine emits `Missing(NOT_PROVIDED)`. If the source simply has no row, there is no sample, and the gap stays a gap. The engine never fills a gap silently.

### 3.3 Daily values

`LocalDay` carries both the calendar date and the resolved UTC bounds for the zone in `FeatureData.timeZone`. On a daylight-saving transition day the bounds span 23 or 25 hours. Consumers can group, label and display days without a time-zone library. A daily value derived from hourly samples by Meridian (not supplied by the source) has `Derivation.Transformed(AGGREGATED, method, input)`. The research note warns that this is only valid where the hourly semantics support it; that check belongs to the M1 aggregation spec, not to this type.

### 3.4 Air and apparent temperature

`AIR_TEMPERATURE` and `APPARENT_TEMPERATURE` are different quantities, so they are always different series. They are never two values inside one sample. For an `APPARENT_TEMPERATURE` series, `Series.method` is required:

- provider-supplied: `MethodId("provider:<providerId>", <documented method or "undocumented">)`;
- Meridian-derived: a versioned Meridian formula id. The provenance is `Transformed(DERIVED, method, input)`, whose input is the air temperature (and the other inputs) provenance.

Construction rejects an apparent-temperature series without a method. Heat index and wind chill, when added, are separate quantities.

### 3.5 Quality, uncertainty and freshness are separate

- **Quality** is per sample (`QualityState`), because a source can flag one hour as suspect.
- **Freshness** is per retrieval, so it resolves per sample through `sample.provenance.retrieval`. One sample can be fresh while another sample in the same feature, from a different response, is stale.
- **Uncertainty** is left out of M0.2 on purpose. No fixture or method defines it yet, and a placeholder type would be a public promise with no semantics. Because constructors are internal, an `uncertainty` property can be added to `Sample` later without breaking consumers (section 8). When it is added, it must keep provider probability, ensemble spread, model agreement and calibrated probability as distinct kinds (`PLAN.md` section 8, "Probability and confidence").

## 4. Worked examples

Times are UTC. `h` means 3 600 000 ms. The fixture source is `fixture-local`.

### 4.1 Hourly forecast (instantaneous temperature)

```text
run    = Provenance(FORECAST, Source("fixture-local", "fixture-model", "1"),
                    issuedAt = 2026-11-28T00:00Z,
                    Retrieval(fetchedAt = 01:05Z, expiresAt = 02:00Z, FRESH),
                    NativeResolution(timeStep = 1h, grid = 9000.0), Native)

Series(AIR_TEMPERATURE, CELSIUS, INSTANTANEOUS, 2 m above ground, method = null, samples = [
  Sample(At(03:00Z), Present(17.5), VALID, run),     // lead = 3 h
  Sample(At(04:00Z), Present(16.9), VALID, run),     // lead = 4 h
  Sample(At(05:00Z), Missing(NOT_PROVIDED), UNKNOWN, run),
  Sample(At(06:00Z), Present(15.8), SUSPECT, run),
])
```

All four samples share one `Provenance` instance. The missing 05:00 value is explicit, and the suspect 06:00 value keeps its number but carries its flag.

### 4.2 Daily minimum and maximum

```text
FeatureData(DAILY_FORECAST, timeZone = TimeZoneId("America/New_York"), series = [
  Series(AIR_TEMPERATURE, CELSIUS, MAXIMUM, 2 m, null, [
    Sample(LocalDay(2026-11-01, start = 2026-11-01T04:00Z, end = 2026-11-02T05:00Z),
           Present(14.0), VALID, run)    // 25-hour day: DST ends on 2026-11-01
  ]),
  Series(AIR_TEMPERATURE, CELSIUS, MINIMUM, 2 m, null, [
    Sample(LocalDay(2026-11-01, same bounds), Present(6.0), VALID, run)
  ]),
])
```

The maximum and minimum are different series because the statistic is part of the series identity. The 25-hour day comes from the time-zone rules, not from adding 24 hours.

### 4.3 Accumulated precipitation over an interval

Provider documentation says "the value at hour H is the total for the hour ending at H". The adapter resolves that to explicit bounds:

```text
Series(PRECIPITATION_AMOUNT, MILLIMETRE, ACCUMULATION, null, null, [
  Sample(Interval(02:00Z, 03:00Z), Present(0.0), VALID, run),  // zero is a real value
  Sample(Interval(03:00Z, 04:00Z), Present(1.2), VALID, run),
])
```

A consumer cannot mistake 1.2 mm for an instantaneous rate, or for a total ending at a different time.

### 4.4 Observation

```text
obs = Provenance(OBSERVATION, Source("fixture-local", "fixture-network", null, stationId = "FX001"),
                 issuedAt = null,
                 Retrieval(fetchedAt = 10:02Z, expiresAt = 10:30Z, FRESH),
                 NativeResolution(timeStep = 600_000, grid = null), Native)

Series(AIR_TEMPERATURE, CELSIUS, INSTANTANEOUS, 2 m, null, [
  Sample(At(09:50Z), Present(18.0), VALID, obs),    // measured at 09:50, fetched at 10:02
])
```

There is no issue time and no lead time. The measurement instant is the valid time.

### 4.5 Hypothetical two-source blend (shape only; no blending algorithm)

Model A covers both hours. Model B is missing for 04:00.

```text
a = Provenance(FORECAST, Source("fixture-local", "model-a", "7"), issuedAt = 00:00Z, ...)
b = Provenance(FORECAST, Source("fixture-local", "model-b", "3"), issuedAt = 00:00Z, ...)

blendAB = Provenance(BLEND, source = null, issuedAt = null, retrieval = null, null,
                     Combined(MethodId("meridian.blend.fixture", "0"),
                              [Contribution(a, 0.5), Contribution(b, 0.5)]))
blendA  = Provenance(BLEND, null, null, null, null,
                     Combined(MethodId("meridian.blend.fixture", "0"),
                              [Contribution(a, 1.0)]))

Series(AIR_TEMPERATURE, CELSIUS, INSTANTANEOUS, 2 m, null, [
  Sample(At(03:00Z), Present(17.2), VALID, blendAB),
  Sample(At(04:00Z), Present(16.9), VALID, blendA),    // the actual contributors only
])
```

Each hour names the contributors it really used, as `PLAN.md` section 10 and the research note require. A blended record's freshness is resolved through its inputs. The engine reports the least fresh contributor, and that rule is fixed in the O2 design.

## 5. Payload size: shared records versus a copy per sample

Scale: a 10-day hourly forecast is 240 time steps. Ten variables give 2 400 samples per source. Three sources plus a blend give about 9 600 samples.

| Option | Description | Trade-off |
|---|---|---|
| **A. Shared reference (recommended)** | `Sample.provenance` is an object reference. The engine interns equal records, so all samples of one run share one instance | In memory, a sample costs one reference. A blend costs one record per distinct contributor set (usually 1–3), not one per sample. Every sample still resolves its provenance directly. Kotlin, Swift and Java all see an ordinary object property |
| B. Copy per sample | Each sample holds its own full provenance | Simple, but about 9 600 copies of the same facts. Equality and caching do needless work |
| C. Index into a table | `FeatureData.provenance: List<Provenance>` with `Sample.provenanceIndex: Int` | Compact on the wire, but every consumer must resolve indices, and a wrong index silently gives the wrong source. It is hard to validate across Swift and Java |

Option A gives option C's compactness in memory without making consumers resolve anything. Option C's table form belongs only in storage serialization (section 7), where it stays internal.

## 6. Time representation: epoch millis versus a time library

| Option | Kotlin | Swift (ObjC export) | Java | Dependency |
|---|---|---|---|---|
| **`Long` epoch millis plus Meridian-owned `CalendarDate`/`TimeZoneId` (recommended for M0.2)** | Plain, with names ending in `EpochMillis` | `Int64`, easy to turn into a `Date` in a facade | `long` | None |
| `kotlin.time.Instant` (stdlib since Kotlin 2.3) | Typed | An opaque Kotlin class; needs conversion helpers | A Kotlin class | None |
| kotlinx-datetime `Instant`, `LocalDate`, `TimeZone` in the public API | Richest | Opaque classes | Kotlin classes | A new dependency, still pre-1.0 (0.x) |
| A Meridian `value class UtcInstant(Long)` | Typed | Inline classes are unsupported in ObjC export and map to the underlying type or `id` | Functions using it are name-mangled on the JVM unless every one has `@JvmName` | None |

**Recommendation:**
- Public API: `Long` epoch milliseconds, named with an `EpochMillis` suffix, plus the Meridian-owned `CalendarDate` and `TimeZoneId` types. Millisecond precision is plenty for weather data. This matches the prototype, adds no dependency, and is the easiest form for Swift and Java.
- Internal: computing `LocalDay` bounds needs the IANA time-zone database. kotlinx-datetime is the natural multiplatform choice (Apache-2.0, maintained by JetBrains). Its README shows 0.8.0 and says the library is experimental and its API may change. Keeping it internal means that API never becomes part of Meridian's public compatibility promise. It is approved for internal use from M1 (section 11). M0.2 fixtures carry precomputed bounds, so task 8 does not need it.
- `kotlin.time.Instant` is in the standard library since Kotlin 2.3, and its current API page shows no opt-in marker, so it is available on Meridian's 2.4.21 baseline at no dependency cost. Its cost is Swift ergonomics (an opaque class instead of `Int64`). It is the main alternative for the owner to weigh. Switching a public time type is a breaking change, so decide before 1.0.

## 7. Consequences for cache and history records (spec section 4)

- **Response cache** stores one record per retrieval: the `Provenance` (with `Retrieval`) plus the series it produced. On disk it uses a provenance table with sample rows that reference it by id (option C, internal). A cache round-trip must give back the same valid times, intervals, statistics, missing states and provenance as before. Task 8 must test that.
- **Freshness is not stored.** The engine computes it from `expiresAt` at result time (see O2). Storing it would let a cached `FRESH` outlive its expiry.
- **Forecast archive** keys records by (source identity, product, `issuedAt`), with per-sample valid times. Re-fetching the same run is idempotent: it does not duplicate the run. This is the "forecast snapshot history" of spec section 4.
- **Observation history** keys records by (source, station, measurement valid time). Fetch time is kept, but it is not part of the identity.
- **Derived and blended records** are not cached as source data. They are recomputed from their cached inputs, together with the method version. If they are ever stored, the method id and version are part of the record identity.
- **Record schema version** is separate from the public API version (proposal section 7). Adding `uncertainty` later is a schema migration, not a public API break.

## 8. Swift, Objective-C and Java ergonomics, and binary compatibility

- **No public `data class`.** A data class's generated `copy`, `componentN` and public constructor change their signatures when a property is added, which breaks binary compatibility (Kotlin's backward-compatibility guidelines for library authors). Use plain classes with explicit `equals`, `hashCode` and `toString`.
- **Internal constructors** on every result type. Consumers read results and never build them. Adding a property later is then source- and binary-compatible for Kotlin, Java and Swift.
- **Closed sets that should stay closed** (`TimeStatistic`, `SampleValue`, `ValidTime`, `Derivation`) are enums or sealed interfaces, so Kotlin consumers can switch on them exhaustively. Adding a member is a breaking change before 1.0, and the changelog must say so. Kotlin enums export to Swift as classes, not Swift enums, so Swift `switch` statements need a `default:` case anyway (Kotlin's ObjC interop guide advises this).
- **Open sets that will grow** (`Quantity`, and later `WeatherFeature`) are classes with stable string ids and predefined companion constants, not enums. Adding a quantity then never breaks a consumer's `when`. In Swift they read as `Quantity.companion.AIR_TEMPERATURE`; the Swift facade can add nicer static members.
- **Sealed interfaces** become an ObjC protocol plus classes in Swift. Consumers use `if let x = v as? SampleValuePresent`. That works, but it is verbose. The Swift facade (O2) may add small Swift enums that wrap them, as source shipped with the facade, not as generated API.
- **No default arguments or overloads that matter in the public API**, because ObjC export and Java do not see Kotlin default values.
- **`Double` values only in `Present`**, validated as finite. There is no `NaN` sentinel.

## 9. Alternatives considered

| Alternative | Why not chosen |
|---|---|
| Keep one feature-level `validAt` and add a list of times beside the values | Parallel lists can drift apart, and an index would carry meaning |
| A sample holding a map from variable to value (a "row per time step") | Variables have different statistics and intervals (instantaneous temperature next to hourly precipitation), so a row has no single correct time. It also hides that each variable can have different provenance |
| Provenance only at series level | A blend's contributors change per sample (section 4.5), so a series-level record cannot be correct |
| Separate `observedAt` and `validAt` fields | Two fields for one fact, with no defined meaning when they differ. `DataNature` tells observations and forecasts apart |
| A "preceding" or "following" flag on interval samples | Moves provider conventions into every consumer. Explicit bounds are unambiguous |
| A public `Uncertainty` placeholder now | A promise without semantics. It can be added compatibly later (section 3.5) |
| `Instant`/`LocalDate` from kotlinx-datetime in the public API | Ties the public compatibility promise to a pre-1.0 dependency (section 6) |

## 10. Tests for `continue.md` task 8

Deterministic contract tests, one per behaviour:

1. Hourly forecast fixture: per-sample valid times survive result assembly. Lead time derives per sample, and all samples share one provenance instance.
2. Accumulation fixture: interval bounds survive, and an accumulation with an `At` valid time is rejected at construction.
3. Daily fixture across a DST transition: `LocalDay` bounds span 25 hours, and the calendar date is preserved.
4. Observation fixture: no issue time and no lead time; the measurement instant is the valid time; the station id is preserved.
5. Blend-shaped fixture (no algorithm): each sample's contributors are exactly the inputs used for that sample.
6. Missing value: `Missing(NOT_PROVIDED)` is preserved, and an invalid source value becomes `Missing(INVALID_AT_SOURCE)` with no number.
7. Apparent temperature without a method is rejected, and air and apparent temperature are separate series.
8. Cache round-trip through the internal in-memory store keeps everything in tests 1–6 unchanged.
9. JVM, Android and Swift consumers each read one sample's valid time, value and provider id through the public API.

## 11. Decisions (2026-11-28)

The owner asked Claude to make the technical decisions and to bring only product choices to them. All items below are technical, so they are decided here, with the reason for each.

1. **Shape: approved.** Feature, then series (one quantity and one statistic), then sample with its own valid time, with samples referencing shared provenance records. It is the only option that keeps a blend's per-hour contributors correct without copying data (sections 4.5 and 5).
2. **Observation time: approved.** For observations, the sample's valid time is the measurement time. One field for one fact means the two can never disagree.
3. **Time representation: `Long` epoch millis in the public API.** It is the easiest form for Swift and Java and adds no dependency. Revisit `kotlin.time.Instant` before 1.0.
4. **kotlinx-datetime: approved for internal use, but not added in M0.2.** M0.2 fixtures carry precomputed day bounds, so nothing needs it yet. M1 adds it when daily values are first computed, and that PR records its version and licence (Apache-2.0).
5. **Plain classes with internal constructors: approved** for all result types. This keeps later additions compatible for consumers (section 8).
6. **`Quantity` as an open, id-based set: approved.** New quantities can then be added without breaking apps.
7. **Uncertainty: deferred** to the milestone that defines a method for it.

## 12. Sources consulted

- Meridian: `PLAN.md` sections 7, 8 and 10; `docs/specs/M0_2_PUBLIC_API_STORAGE.md` and `docs/recommendations/M0_2_PUBLIC_API_STORAGE_PROPOSAL.md` (PR #20 branch at `ffae2e6`); `AI_IMPLEMENTATION_PLAN.md` section 6; `docs/research/WEATHER_DATA_MODEL.md` (research context); `WeatherContractSpike.kt` (PR #20 prototype).
- Read on 2026-11-28: Kotlin API guidelines, backward compatibility (https://kotlinlang.org/docs/api-guidelines-backward-compatibility.html); Kotlin/Native interoperability with Swift/Objective-C (https://kotlinlang.org/docs/native-objc-interop.html); Kotlin inline value classes (https://kotlinlang.org/docs/inline-classes.html); `kotlin.time.Instant` API reference (https://kotlinlang.org/api/core/kotlin-stdlib/kotlin.time/-instant/); kotlinx-datetime project README (https://github.com/Kotlin/kotlinx-datetime).
- Not read: the CF Conventions page could not be fetched from this environment (DNS failure), so no claim here relies on it. ISO 8601 and the IANA time zone database are named as general standards only.
- No third-party implementation code was consulted.
