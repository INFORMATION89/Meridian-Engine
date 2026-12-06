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
        onResult: (Outcome<Forecast>) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): CallHandle = start(onResult, onError, onCancelled) { engine.forecast(location, cache) }

    @Suppress("LongParameterList") // Swift has no default arguments or trailing lambdas through the bridge.
    public fun alerts(
        engine: Meridian,
        location: LatLon,
        language: String?,
        cache: Cache,
        onResult: (Outcome<Alerts>) -> Unit,
        onError: (Throwable) -> Unit,
        onCancelled: () -> Unit,
    ): CallHandle = start(onResult, onError, onCancelled) { engine.alerts(location, language, cache) }

    // One callback per outcome keeps Swift call sites flat; a parameter object would not read better there.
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
            val settled = settle(call)
            // The callbacks run outside the try, so an exception they throw cannot trigger a second one.
            if (settled == null) onCancelled() else settled.fold(onResult, onError)
        }
        return CallHandle(job)
    }

    /** The call's result or failure; null when it was cancelled, so exactly one callback fires. */
    private suspend fun <T : Any> settle(call: suspend () -> T): Result<T>? = try {
        Result.success(call())
    } catch (_: CancellationException) {
        null
    } catch (@Suppress("TooGenericExceptionCaught") error: Throwable) {
        // Every other failure, including an Error, is reported.
        Result.failure(error)
    }
}
