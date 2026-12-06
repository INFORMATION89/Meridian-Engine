@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import io.ktor.client.HttpClient
import io.meridian.alerts.AlertHttp
import io.meridian.alerts.SmnAlertService
import io.meridian.openmeteo.OpenMeteoBudget
import io.meridian.openmeteo.OpenMeteoGeocoder
import io.meridian.openmeteo.OpenMeteoSource
import io.meridian.openmeteo.createOpenMeteoHttpClient
import kotlin.time.Clock

/**
 * A weather source an engine can use. Sources are chosen from this list; consumers cannot
 * supply their own (ADR-0004 and the M0.2 changelog). Today the only source is Open-Meteo.
 */
@ExperimentalWeatherContractSpike
public class EngineSource internal constructor(internal val kind: Kind) {
    internal enum class Kind { OPEN_METEO }

    public companion object {
        /** Open-Meteo's free forecast API (non-commercial use; the source credit is required). */
        public fun openMeteo(): EngineSource = EngineSource(Kind.OPEN_METEO)
    }
}

/**
 * Immutable engine settings. [storage] defaults to [StorageOption.none], so nothing is kept
 * unless the app turns it on. v0.1 engines use exactly one source.
 */
@ExperimentalWeatherContractSpike
public class EngineConfig(
    public val sources: List<EngineSource> = listOf(EngineSource.openMeteo()),
    public val storage: StorageOption = StorageOption.none(),
) {
    init {
        require(sources.size == 1) { "An engine uses exactly one source in this version." }
    }
}

/** The real way to create an engine. Creating one does no network or disk work. */
@ExperimentalWeatherContractSpike
public object MeridianEngine {
    public fun create(config: EngineConfig = EngineConfig()): WeatherContractEngine =
        create(config, createOpenMeteoHttpClient(), SystemWeatherClock)

    /** Same wiring with a given HTTP client and clock, for fixtures and same-module tests. */
    internal fun create(
        config: EngineConfig,
        client: HttpClient,
        clock: WeatherClock,
        budget: OpenMeteoBudget = OpenMeteoBudget(),
    ): WeatherContractEngine = WeatherContractEngine(
        OpenMeteoSource(client, clock, budget = budget),
        clock,
        config.storage,
        OpenMeteoGeocoder(client, clock, budget),
        SmnAlertService(AlertHttp(client) { kotlinx.coroutines.delay(it) }, clock),
    )
}

internal object SystemWeatherClock : WeatherClock {
    override fun nowEpochMillis(): Long = Clock.System.now().toEpochMilliseconds()
}
