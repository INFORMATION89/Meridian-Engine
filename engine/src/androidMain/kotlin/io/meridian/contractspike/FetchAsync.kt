@file:JvmName("FetchAsync")
@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.future.future

private val asyncScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

/**
 * Java-friendly entry point: `FetchAsync.fetchAsync(engine, request)`. Cancelling the
 * returned future cancels the request and the source call behind it. A request interrupted
 * by `engine.close()` completes the future exceptionally with [EngineClosedException].
 *
 * The same file exists in the desktop and Android source sets because the two JVM targets
 * share no intermediate source set; keep them identical.
 */
@ExperimentalWeatherContractSpike
public fun WeatherContractEngine.fetchAsync(request: WeatherRequest): CompletableFuture<WeatherResult> =
    asyncScope.future { fetch(request) }

/** Java-friendly place search with the same cancellation behaviour as [fetchAsync]. */
@ExperimentalWeatherContractSpike
public fun WeatherContractEngine.searchPlacesAsync(request: PlaceSearchRequest): CompletableFuture<PlaceSearchResult> =
    asyncScope.future { searchPlaces(request) }

/** Java-friendly official alerts with the same cancellation behaviour as [fetchAsync]. */
@ExperimentalWeatherContractSpike
public fun WeatherContractEngine.getAlertsAsync(request: AlertRequest): CompletableFuture<AlertResult> =
    asyncScope.future { getAlerts(request) }

/** Java-friendly cache deletion with the same cancellation behaviour as [fetchAsync]. */
@ExperimentalWeatherContractSpike
public fun WeatherContractEngine.clearStoredDataAsync(): CompletableFuture<Unit> =
    asyncScope.future { clearStoredData() }
