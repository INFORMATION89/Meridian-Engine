package io.meridian.sample

import android.app.Application
import android.content.Context
import io.meridian.contractspike.EngineConfig
import io.meridian.contractspike.MeridianEngine
import io.meridian.contractspike.WeatherContractEngine
import io.meridian.storage.sqlite.SqliteStorage

/** Creates the engine the screen uses. Tests replace it with a fixture engine; the app never does. */
fun interface EngineProvider {
    fun create(context: Context): WeatherContractEngine
}

class SampleApp : Application() {
    companion object {
        /** The real engine: Open-Meteo forecast and search, SMN alerts, last forecast saved on the device. */
        val live = EngineProvider { context ->
            MeridianEngine.create(EngineConfig(storage = SqliteStorage.persistent(context)))
        }

        @Volatile
        var engineProvider: EngineProvider = live
    }
}
