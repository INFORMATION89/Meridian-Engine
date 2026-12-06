@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.contractspike

import kotlinx.coroutines.runBlocking

/**
 * JVM entry point used by the standalone Android instrumentation consumer.
 * This belongs to the M0.2 design spike, not the stable engine API.
 */
public object AndroidContractSpike {
    @JvmStatic
    public fun verifySampleRequest(): String = runBlocking {
        WeatherContractDemo.verifySampleRequest()
    }

    /** F8: offline behaviour through the public API, run by the Android consumer. */
    @JvmStatic
    public fun verifyOfflineCache(): String = runBlocking {
        WeatherContractDemo.verifyOfflineCache()
    }
}
