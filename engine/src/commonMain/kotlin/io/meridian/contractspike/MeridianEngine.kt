@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import io.meridian.openmeteo.OpenMeteoSource
import io.meridian.openmeteo.createOpenMeteoHttpClient
import kotlin.time.Clock

/**
 * A weather source an engine can use. Sources are chosen from this list; consumers cannot
 * supply their own (ADR-0004 and the M0.2 changelog). Today the only source is Open-Meteo.
 */
@ExperimentalWeatherContractSpike
class EngineSource internal constructor(internal val kind: Kind) {
    internal enum class Kind { OPEN_METEO }

    companion object {
        /** Open-Meteo's free forecast API (non-commercial use; the source credit is required). */
        fun openMeteo(): EngineSource = EngineSource(Kind.OPEN_METEO)
    }
}

/**
 * Immutable engine settings. [storage] defaults to [StorageOption.none], so nothing is kept
 * unless the app turns it on. v0.1 engines use exactly one source.
 */
@ExperimentalWeatherContractSpike
class EngineConfig(
    val sources: List<EngineSource> = listOf(EngineSource.openMeteo()),
    val storage: StorageOption = StorageOption.none(),
) {
    init {
        require(sources.size == 1) { "An engine uses exactly one source in this version." }
    }
}

/** The real way to create an engine. Creating one does no network or disk work. */
@ExperimentalWeatherContractSpike
object MeridianEngine {
    fun create(config: EngineConfig = EngineConfig()): WeatherContractEngine =
        WeatherContractEngine(
            OpenMeteoSource(createOpenMeteoHttpClient(), SystemWeatherClock),
            SystemWeatherClock,
            config.storage,
        )

    /** Same wiring with a given HTTP client and clock, for fixtures and same-module tests. */
    internal fun create(
        config: EngineConfig,
        client: io.ktor.client.HttpClient,
        clock: WeatherClock,
    ): WeatherContractEngine =
        WeatherContractEngine(OpenMeteoSource(client, clock), clock, config.storage)
}

internal object SystemWeatherClock : WeatherClock {
    override fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()
}
