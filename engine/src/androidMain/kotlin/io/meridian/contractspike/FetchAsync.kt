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
fun WeatherContractEngine.fetchAsync(request: WeatherRequest): CompletableFuture<WeatherResult> =
    asyncScope.future { fetch(request) }
