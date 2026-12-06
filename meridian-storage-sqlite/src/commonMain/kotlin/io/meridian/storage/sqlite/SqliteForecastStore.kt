@file:OptIn(ExperimentalWeatherContractSpike::class, InternalMeridianApi::class)

package io.meridian.storage.sqlite

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.InternalMeridianApi
import io.meridian.contractspike.MeridianStorageInternals
import io.meridian.contractspike.StorageOption
import io.meridian.storage.sqlite.db.ForecastCacheDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal const val DATABASE_NAME = "meridian-forecast-cache.db"

internal fun sqliteStorage(driver: () -> SqlDriver): StorageOption =
    MeridianStorageInternals.persistent { now -> SqliteForecastStore(now, driver) }

/** Connections are bounded to a single operation, so closing the engine never waits for SQLite. */
internal class SqliteForecastStore(
    private val nowEpochMillis: () -> Long,
    private val openDriver: () -> SqlDriver,
    /** Tests can interrupt the operation at the last point before commit. */
    private val beforeCommit: () -> Unit = {},
) : MeridianStorageInternals.Backend {
    override suspend fun read(key: String): ByteArray? = transact {
        forecastCacheQueries.readRecord(key).executeAsOneOrNull()
    }

    override suspend fun clearGeneration(): Long = transact {
        forecastCacheQueries.clearGeneration().executeAsOne()
    }

    override suspend fun write(
        key: String,
        payload: ByteArray,
        retainUntilMillis: Long,
        expectedClearGeneration: Long,
    ) {
        transact {
            // The check and the write share this IMMEDIATE transaction, so a clear by another
            // engine or process either happens before it (and the write is dropped) or after it.
            if (forecastCacheQueries.clearGeneration().executeAsOne() == expectedClearGeneration &&
                retainUntilMillis > nowEpochMillis()
            ) {
                forecastCacheQueries.replaceRecord(key, retainUntilMillis, payload)
                beforeCommit()
                forecastCacheQueries.sweep(nowEpochMillis())
            }
        }
    }

    override suspend fun discard(key: String, payload: ByteArray) {
        transact { forecastCacheQueries.discardRecord(key, payload) }
    }

    override suspend fun clear() {
        transact {
            forecastCacheQueries.clearRecords()
            forecastCacheQueries.bumpClearGeneration()
        }
    }

    private suspend fun <T> transact(block: ForecastCacheDatabase.() -> T): T = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        context.ensureActive()
        openDriver().use { driver ->
            val database = ForecastCacheDatabase(driver)
            context.ensureActive()
            database.transactionWithResult {
                // The assignment returns a row. Android's non-query statement API may
                // reject row-producing SQLite statements.
                driver.executeQuery(null, "PRAGMA secure_delete = ON", { cursor ->
                    check(cursor.next().value && cursor.getLong(0) == 1L)
                    QueryResult.Unit
                }, 0)
                database.forecastCacheQueries.sweep(nowEpochMillis())
                val result = database.block()
                context.ensureActive()
                result
            }
        }
    }
}
