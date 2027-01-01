package io.meridian

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.milliseconds

/**
 * Handle for one running call. [cancel] cancels the Kotlin coroutine behind it and is safe
 * to call from any thread, any number of times.
 */
public class CallHandle internal constructor(private val job: Job) {
    public fun cancel() {
        job.cancel()
    }
}

/**
 * Meridian-owned bridge for Swift. Swift cannot cancel a Kotlin suspend function through the
 * generated bridge, so this starts the canonical call in a Kotlin scope and returns a handle.
 * Exactly one of the three callbacks is called, once. The Swift `async throws` wrappers that
 * use it ship in the Swift package.
 */
public object MeridianSwift {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** [Cache.AllowStale] takes a Kotlin `Duration`, which Swift cannot construct; this takes milliseconds. */
    public fun allowStale(maxAgeMillis: Long): Cache = Cache.AllowStale(maxAgeMillis.milliseconds)

    @Suppress("LongParameterList") // Swift has no default arguments or trailing lambdas through the bridge.
    public fun forecast(
        engine: Meridian,
        location: LatLon,
        cache: Cache,
        model: ForecastModel,
        onResult: (Outcome<Forecast>) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): CallHandle = start(onResult, onError, onCancelled) { engine.forecast(location, cache, model) }

    @Suppress("LongParameterList")
    public fun blend(
        engine: Meridian,
        location: LatLon,
        cache: Cache,
        onResult: (Outcome<Blend>) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): CallHandle = start(onResult, onError, onCancelled) { engine.blend(location, cache) }

    @Suppress("LongParameterList")
    public fun airQuality(
        engine: Meridian,
        location: LatLon,
        cache: Cache,
        onResult: (Outcome<AirQuality>) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): CallHandle = start(onResult, onError, onCancelled) { engine.airQuality(location, cache) }

    @Suppress("LongParameterList")
    public fun alerts(
        engine: Meridian,
        location: LatLon,
        language: String?,
        cache: Cache,
        onResult: (Outcome<Alerts>) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): CallHandle = start(onResult, onError, onCancelled) { engine.alerts(location, language, cache) }

    @Suppress("LongParameterList")
    public fun searchPlaces(
        engine: Meridian,
        query: String,
        language: String?,
        limit: Int,
        onResult: (Outcome<List<Place>>) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): CallHandle = start(onResult, onError, onCancelled) { engine.searchPlaces(query, language, limit) }

    // UNDISPATCHED runs the body up to its first suspension before this returns, so a cancel()
    // on the handle can never beat the start of the coroutine and swallow every callback.
    private fun <T : Any> start(
        onResult: (T) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
        call: suspend () -> T,
    ): CallHandle {
        val job = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var result: T? = null
            var failure: Throwable? = null
            try {
                result = call()
            } catch (_: CancellationException) {
                // Neither result nor failure: reported as cancelled below.
            } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
                // Every other failure, including an Error, is reported, so exactly one callback fires.
                failure = error
            }
            // The callbacks run outside the try, so an exception they throw cannot trigger a second one.
            val failed = failure
            when {
                failed != null -> onError(failed)
                result != null -> onResult(result)
                else -> onCancelled()
            }
        }
        return CallHandle(job)
    }
}
