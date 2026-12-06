@file:OptIn(InternalMeridianApi::class)

package io.meridian.storage.sqlite

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.meridian.Cache
import io.meridian.FixtureClock
import io.meridian.FixtureScenario
import io.meridian.InternalMeridianApi
import io.meridian.LatLon
import io.meridian.MeridianFixtures
import io.meridian.MeridianStorageInternals
import io.meridian.Outcome
import io.meridian.Problem
import io.meridian.Storage
import io.meridian.Forecast
import io.meridian.storage.sqlite.db.ForecastCacheDatabase
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SqliteForecastStoreTest {
    private val here = LatLon(19.4326, -99.1332)
    private val key = "forecast:19.43:-99.13"
    private val allowStale = Cache.AllowStale(10.seconds)

    private fun MeridianFixtures.engine(scenario: FixtureScenario, clock: FixtureClock, storage: Storage) = create(scenario, clock, storage)

    @Test
    fun storeReopensAndServesTheOriginalForecastOfflineUntilCleared() = withDatabase { file ->
        runBlocking {
            val clock = FixtureClock(1_700_000_000_000)
            val storage = sqliteStorage { openDesktopCache(file) }
            val original = MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, storage).use { engine ->
                assertIs<Outcome.Ok<Forecast>>(engine.forecast(here)).value
            }
            clock.advanceBy(1_500)
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, storage).use { engine ->
                val saved = assertIs<Outcome.Ok<Forecast>>(engine.forecast(here, allowStale))
                assertTrue(saved.stale)
                assertEquals(original, saved.value)
                assertEquals(1_700_000_000_000, saved.fetchedAt.toEpochMilliseconds())
                // Past the limit the saved copy is not used.
                assertEquals(Problem.SOURCE_ERROR, assertIs<Outcome.Failed>(engine.forecast(here, Cache.AllowStale(100.milliseconds))).problem)
                engine.clearStoredData()
            }
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, storage).use { engine ->
                assertIs<Outcome.Failed>(engine.forecast(here, allowStale))
            }
        }
    }

    @Test
    fun openingSweepsPastRetentionAndTheSevenDayCapApplies() = withDatabase { file ->
        runBlocking {
            val clock = FixtureClock(10_000)
            val storage = sqliteStorage { openDesktopCache(file) }
            val forever = Cache.AllowStale(Duration.INFINITE)
            MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, storage).use { assertIs<Outcome.Ok<Forecast>>(it.forecast(here)) }
            clock.advanceBy(7L * 24 * 60 * 60 * 1_000)
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, storage).use {
                assertIs<Outcome.Failed>(it.forecast(here, forever))
            }
            openDesktopCache(file).use { driver ->
                assertNull(ForecastCacheDatabase(driver).forecastCacheQueries.readRecord(key).executeAsOneOrNull())
            }
        }
    }

    @Test
    fun corruptPayloadIsRemovedAndReportedAsAStorageError() = withDatabase { file ->
        runBlocking {
            val storage = sqliteStorage { openDesktopCache(file) }
            openDesktopCache(file).use { driver ->
                ForecastCacheDatabase(driver).forecastCacheQueries.replaceRecord(key, 99_000, byteArrayOf(1, 2, 3))
            }
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, FixtureClock(1_000), storage).use { engine ->
                assertEquals(Problem.STORAGE_ERROR, assertIs<Outcome.Failed>(engine.forecast(here, allowStale)).problem)
            }
            openDesktopCache(file).use { driver ->
                assertNull(ForecastCacheDatabase(driver).forecastCacheQueries.readRecord(key).executeAsOneOrNull())
            }
        }
    }

    @Test
    fun cancellationBeforeCommitLeavesThePreviousRecordVisible() = withDatabase { file ->
        runBlocking {
            val normal = SqliteForecastStore({ 0 }, { openDesktopCache(file) })
            val before = byteArrayOf(1)
            val after = byteArrayOf(2)
            normal.write("record", before, 100, 0)
            val writing = CountDownLatch(1)
            val released = CountDownLatch(1)
            val gated = SqliteForecastStore({ 0 }, { openDesktopCache(file) }) {
                writing.countDown()
                check(released.await(10, TimeUnit.SECONDS))
            }
            val update = launch { gated.write("record", after, 100, 0) }
            try {
                withContext(Dispatchers.IO) { assertTrue(writing.await(10, TimeUnit.SECONDS)) }
                rawDriver(file).use { reader ->
                    assertContentEquals(
                        before, ForecastCacheDatabase(reader).forecastCacheQueries.readRecord("record").executeAsOne(),
                    )
                }
                update.cancel()
            } finally {
                released.countDown()
                update.cancelAndJoin()
            }
            assertContentEquals(before, normal.read("record"))
            normal.write("record", after, 100, 0)
            assertContentEquals(after, normal.read("record"))
        }
    }

    @Test
    fun migratesOlderDatabasesDroppingTheirRecordsAndLeavesANewerOneInPlace() = withDatabase { file ->
        runBlocking {
            rawDriver(file).use { driver ->
                driver.execute(null, "CREATE TABLE forecast_record (cache_key TEXT NOT NULL PRIMARY KEY, retained_until_millis INTEGER NOT NULL, payload BLOB NOT NULL)", 0)
                driver.execute(null, "CREATE INDEX forecast_record_retention ON forecast_record(retained_until_millis)", 0)
                driver.execute(null, "INSERT INTO forecast_record VALUES ('record', 100, x'01')", 0)
                driver.execute(null, "PRAGMA user_version = 1", 0)
            }
            openDesktopCache(file).use { driver ->
                assertEquals(3L, schemaVersion(driver))
                val queries = ForecastCacheDatabase(driver).forecastCacheQueries
                assertNull(queries.readRecord("record").executeAsOneOrNull())
                assertEquals(0L, queries.clearGeneration().executeAsOne())
                queries.replaceRecord("record", 100, byteArrayOf(1))
            }
            rawDriver(file).use { it.execute(null, "PRAGMA user_version = 99", 0) }
            val storage = sqliteStorage { openDesktopCache(file) }
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, FixtureClock(1), storage).use { engine ->
                assertEquals(Problem.STORAGE_ERROR, assertIs<Outcome.Failed>(engine.forecast(here, allowStale)).problem)
                assertFailsWith<IllegalStateException> { engine.clearStoredData() }
            }
            rawDriver(file).use { driver ->
                assertEquals(99L, schemaVersion(driver))
                assertContentEquals(byteArrayOf(1), ForecastCacheDatabase(driver).forecastCacheQueries.readRecord("record").executeAsOne())
            }
        }
    }

    @Test
    fun clearByOneEngineStopsAnInFlightWriteOfAnotherEngineOnTheSameFile() = withDatabase { file ->
        runBlocking {
            val clock = FixtureClock(1_000)
            val atWrite = CountDownLatch(1)
            val release = CountDownLatch(1)
            val gated = MeridianStorageInternals.persistent { now ->
                val real = SqliteForecastStore(now, { openDesktopCache(file) })
                object : MeridianStorageInternals.Backend by real {
                    override suspend fun write(
                        key: String, payload: ByteArray, retainUntilMillis: Long, expectedClearGeneration: Long,
                    ) {
                        atWrite.countDown()
                        check(release.await(10, TimeUnit.SECONDS))
                        real.write(key, payload, retainUntilMillis, expectedClearGeneration)
                    }
                }
            }
            val engineB = MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, gated)
            val engineA = MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, sqliteStorage { openDesktopCache(file) })
            try {
                val fetching = launch { engineB.forecast(here) }
                try {
                    withContext(Dispatchers.IO) { assertTrue(atWrite.await(10, TimeUnit.SECONDS)) }
                    engineA.clearStoredData()
                } finally {
                    release.countDown()
                }
                fetching.join()
            } finally {
                engineA.close()
                engineB.close()
            }
            openDesktopCache(file).use { driver ->
                assertNull(ForecastCacheDatabase(driver).forecastCacheQueries.readRecord(key).executeAsOneOrNull())
            }
        }
    }

    @Test
    fun staleClearGenerationDropsTheWriteAndClearBumpsIt() = withDatabase { file ->
        runBlocking {
            val store = SqliteForecastStore({ 0 }, { openDesktopCache(file) })
            val token = store.clearGeneration()
            assertEquals(0L, token)
            store.clear()
            assertEquals(1L, store.clearGeneration())
            store.write("record", byteArrayOf(1), 100, token)
            assertNull(store.read("record"))
            store.write("record", byteArrayOf(1), 100, store.clearGeneration())
            assertContentEquals(byteArrayOf(1), store.read("record"))
        }
    }

    @Test
    fun desktopUsesPlatformDataDirectoriesAndRejectsTraversal() {
        val base = Path.of(System.getProperty("java.io.tmpdir")).toAbsolutePath()
        val home = base.resolve("home")
        val root = base.resolve("data")
        val id = "org.example.weather"
        assertEquals(root.resolve(id).resolve("Meridian"), desktopStorageDirectory(id, "Windows 11", home) { root.toString() })
        assertEquals(home.resolve("Library/Application Support").resolve(id).resolve("Meridian"), desktopStorageDirectory(id, "Mac OS X", home) { null })
        assertEquals(root.resolve(id).resolve("meridian"), desktopStorageDirectory(id, "Linux", home) { root.toString() })
        assertEquals(home.resolve(".local/share").resolve(id).resolve("meridian"), desktopStorageDirectory(id, "Linux", home) { "relative" })
        assertFailsWith<IllegalArgumentException> { desktopStorageDirectory("org.example/../../escape", "Linux", home) { null } }
    }

    private fun rawDriver(file: Path): SqlDriver = JdbcSqliteDriver("jdbc:sqlite:${file.toUri()}")

    private fun schemaVersion(driver: SqlDriver): Long =
        driver.executeQuery(null, "PRAGMA user_version", { cursor ->
            check(cursor.next().value)
            QueryResult.Value(requireNotNull(cursor.getLong(0)))
        }, 0).value

    private fun withDatabase(test: (Path) -> Unit) {
        val directory = createTempDirectory("meridian-sqlite-test-")
        try {
            test(directory.resolve(DATABASE_NAME))
        } finally {
            check(directory.toFile().deleteRecursively())
        }
    }
}
