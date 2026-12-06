package io.meridian.storage.sqlite

import android.content.Context
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import io.meridian.Storage
import io.meridian.storage.sqlite.db.ForecastCacheDatabase

/** Official optional Android storage. Saved data stays in the app's no-backup directory. */
public fun Storage.Companion.sqlite(context: Context): Storage {
    val application = context.applicationContext ?: context
    return sqliteStorage {
        AndroidSqliteDriver(ForecastCacheDatabase.Schema, application, DATABASE_NAME, useNoBackupDirectory = true)
    }
}
