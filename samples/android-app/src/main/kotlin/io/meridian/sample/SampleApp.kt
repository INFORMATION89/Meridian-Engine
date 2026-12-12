package io.meridian.sample

import android.app.Application
import android.content.Context
import io.meridian.Meridian
import io.meridian.Storage
import io.meridian.storage.sqlite.sqlite

/** Creates the engine the screen uses. Tests replace it with a fixture engine; the app never does. */
fun interface EngineProvider {
    fun create(context: Context): Meridian
}

class SampleApp : Application() {
    companion object {
        /** The real engine: Open-Meteo forecast and search, SMN alerts, last forecast saved on the device. */
        val live = EngineProvider { context -> Meridian.create(Storage.sqlite(context)) }

        @Volatile
        var engineProvider: EngineProvider = live
    }
}
