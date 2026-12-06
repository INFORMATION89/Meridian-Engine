@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.storage.sqlite

import android.content.Context
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.StorageOption
import io.meridian.storage.sqlite.db.ForecastCacheDatabase

/** Official optional Android storage. Forecasts stay in the app's no-backup directory. */
@ExperimentalWeatherContractSpike
public object SqliteStorage {
    @JvmStatic
    public fun persistent(context: Context): StorageOption {
        val application = context.applicationContext ?: context
        return sqliteStorage {
            AndroidSqliteDriver(
                ForecastCacheDatabase.Schema, application, DATABASE_NAME, useNoBackupDirectory = true,
            )
        }
    }
}
