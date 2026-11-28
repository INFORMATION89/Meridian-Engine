package io.meridian.contractspike

/** Builders for deterministic fixture results. Internal: consumers get results from the engine. */
@ExperimentalWeatherContractSpike
internal object FixtureData {
    const val HOUR_MILLIS = 3_600_000L

    /** One air-temperature series with one sample. The general-purpose building block. */
    fun singleSeries(
        feature: WeatherFeature,
        providerId: String,
        productVersion: String?,
        nature: DataNature,
        issuedAt: Long?,
        fetchedAt: Long,
        expiresAt: Long,
        validAt: Long,
        value: Double,
        stationId: String? = null,
        freshness: DataFreshness = DataFreshness.FRESH,
    ): FeatureData {
        val provenance = provenance(providerId, productVersion, nature, issuedAt, fetchedAt, expiresAt, stationId, freshness)
        return FeatureData(
            feature,
            null,
            listOf(airTemperature(listOf(sample(ValidTime.At(validAt), value, provenance)))),
        )
    }

    /** Current conditions as one observation: air temperature and, optionally, apparent temperature. */
    fun currentConditions(
        providerId: String,
        productVersion: String?,
        validAt: Long,
        fetchedAt: Long,
        expiresAt: Long,
        air: Double,
        apparent: Double?,
        freshness: DataFreshness = DataFreshness.FRESH,
    ): FeatureData {
        val provenance = provenance(
            providerId, productVersion, DataNature.OBSERVATION, null, fetchedAt, expiresAt, "fixture-station", freshness,
        )
        val series = mutableListOf(airTemperature(listOf(sample(ValidTime.At(validAt), air, provenance))))
        if (apparent != null) {
            series += Series(
                Quantity.APPARENT_TEMPERATURE,
                WeatherUnit.CELSIUS,
                TimeStatistic.INSTANTANEOUS,
                VerticalReference.ABOVE_GROUND_2M,
                MethodId("provider:$providerId", "undocumented"),
                listOf(sample(ValidTime.At(validAt), apparent, provenance)),
            )
        }
        return FeatureData(WeatherFeature.CURRENT_CONDITIONS, null, series)
    }

    /** Hourly forecast: one instantaneous air-temperature sample per hour, all sharing one provenance. */
    fun hourlyForecast(
        providerId: String,
        productVersion: String?,
        issuedAt: Long,
        fetchedAt: Long,
        expiresAt: Long,
        firstValidAt: Long,
        temperatures: List<Double>,
    ): FeatureData {
        val provenance = provenance(
            providerId, productVersion, DataNature.FORECAST, issuedAt, fetchedAt, expiresAt, null, DataFreshness.FRESH,
        )
        val samples = temperatures.mapIndexed { hour, value ->
            sample(ValidTime.At(firstValidAt + hour * HOUR_MILLIS), value, provenance)
        }
        return FeatureData(WeatherFeature.HOURLY_FORECAST, null, listOf(airTemperature(samples)))
    }

    fun provenance(
        providerId: String,
        productVersion: String?,
        nature: DataNature,
        issuedAt: Long?,
        fetchedAt: Long,
        expiresAt: Long,
        stationId: String? = null,
        freshness: DataFreshness = DataFreshness.FRESH,
    ): Provenance = Provenance(
        nature,
        SourceIdentity(providerId, null, productVersion, stationId),
        issuedAt,
        Retrieval(fetchedAt, expiresAt, freshness),
        null,
        Derivation.Native,
    )

    fun sample(validTime: ValidTime, value: Double, provenance: Provenance): Sample =
        Sample(validTime, SampleValue.Present(value), QualityState.VALID, provenance)

    fun airTemperature(samples: List<Sample>): Series = Series(
        Quantity.AIR_TEMPERATURE,
        WeatherUnit.CELSIUS,
        TimeStatistic.INSTANTANEOUS,
        VerticalReference.ABOVE_GROUND_2M,
        null,
        samples,
    )
}
