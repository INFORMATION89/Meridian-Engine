@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Handle for one running fetch. [cancel] cancels the Kotlin coroutine behind it and is safe
 * to call from any thread, any number of times.
 */
@ExperimentalWeatherContractSpike
public class FetchHandle internal constructor(private val job: Job) {
    public fun cancel() {
        job.cancel()
    }
}

/**
 * Meridian-owned bridge for Swift (O2 design 3.1, option C). Swift cannot cancel a Kotlin
 * suspend function through the generated bridge, so this starts the canonical `fetch` in a
 * Kotlin scope and returns a handle. Exactly one of the three callbacks is called, once.
 * The Swift `async throws` wrapper that uses it ships in the Swift package.
 */
@ExperimentalWeatherContractSpike
public object MeridianSwift {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    public fun fetch(
        engine: WeatherContractEngine,
        request: WeatherRequest,
        onResult: (WeatherResult) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): FetchHandle {
        // UNDISPATCHED runs the body up to its first suspension before this function returns,
        // so a cancel() on the returned handle can never beat the start of the coroutine and
        // swallow every callback.
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var result: WeatherResult? = null
            var failure: Throwable? = null
            try {
                result = engine.fetch(request)
            } catch (cancelled: CancellationException) {
                // Neither result nor failure: reported as cancelled below.
            } catch (error: Throwable) {
                // Every other failure, including an Error, is reported, so exactly one
                // callback always fires.
                failure = error
            }
            // The callbacks run outside the try, so an exception they throw can never
            // trigger a second callback.
            when {
                result != null -> onResult(result)
                failure != null -> onError(failure)
                else -> onCancelled()
            }
        }
        return FetchHandle(job)
    }
}
