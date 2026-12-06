@file:OptIn(ExperimentalWeatherContractSpike::class, InternalMeridianApi::class)

package io.meridian.storage.sqlite

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.meridian.contractspike.CachePolicy
import io.meridian.contractspike.DataFreshness
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.FeatureOutcome
import io.meridian.contractspike.FixtureClock
import io.meridian.contractspike.FixtureScenario
import io.meridian.contractspike.GeoCoordinates
import io.meridian.contractspike.InternalMeridianApi
import io.meridian.contractspike.MeridianFixtures
import io.meridian.contractspike.MeridianStorageInternals
import io.meridian.contractspike.StorageOption
import io.meridian.contractspike.WeatherFeature
import io.meridian.contractspike.WeatherProblemCode
import io.meridian.contractspike.WeatherRequest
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

class SqliteForecastStoreTest {
    private val feature = WeatherFeature.CURRENT_CONDITIONS
    private val request = WeatherRequest(
        GeoCoordinates(19.4326, -99.1332), setOf(feature), CachePolicy.ALLOW_STALE,
        maxStaleAgeMillis = 10_000,
    )

    @Test
    fun optionalStoreReopensAndServesTheOriginalForecastOfflineUntilCleared() = withDatabase { file ->
        runBlocking {
            val clock = FixtureClock(1_000)
            val option = sqliteStorage { openDesktopCache(file) }
            val original = MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, option).use { engine ->
                assertIs<FeatureOutcome.Available>(engine.fetch(request).outcomes[feature]).data
            }
            clock.advanceBy(1_500)
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, option).use { engine ->
                val outcome = assertIs<FeatureOutcome.Partial>(engine.fetch(request).outcomes[feature])
                assertEquals(DataFreshness.STALE, outcome.data.freshness)
                val oldSample = original.series.first().samples.first()
                val savedSample = outcome.data.series.first().samples.first()
                assertEquals(oldSample.validTime, savedSample.validTime)
                assertEquals(oldSample.value, savedSample.value)
                assertEquals(
                    oldSample.provenance.retrieval?.fetchedAtEpochMillis,
                    savedSample.provenance.retrieval?.fetchedAtEpochMillis,
                )
                assertEquals(
                    listOf(WeatherProblemCode.SOURCE_FAILURE, WeatherProblemCode.STALE_CACHE_USED),
                    outcome.problems.map { it.code },
                )
                val expired = assertIs<FeatureOutcome.Unavailable>(
                    engine.fetch(WeatherRequest(request.location, request.features, CachePolicy.ALLOW_STALE, 100))
                        .outcomes[feature],
                )
                assertEquals(WeatherProblemCode.CACHE_EXPIRED, expired.problem.code)
                engine.clearStoredData()
            }
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, option).use { engine ->
                assertIs<FeatureOutcome.Failed>(engine.fetch(request).outcomes[feature])
            }
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, StorageOption.none()).use {
                it.clearStoredData()
            }
        }
    }

    @Test
    fun openingSweepsPastRetentionAndTheSevenDayCapApplies() = withDatabase { file ->
        runBlocking {
            val clock = FixtureClock(10_000)
            val option = sqliteStorage { openDesktopCache(file) }
            val maxAge = WeatherRequest(request.location, request.features, CachePolicy.ALLOW_STALE, Long.MAX_VALUE)
            MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, option).use {
                assertIs<FeatureOutcome.Available>(it.fetch(maxAge).outcomes[feature])
            }
            clock.advanceBy(7L * 24 * 60 * 60 * 1_000)
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, option).use {
                assertIs<FeatureOutcome.Failed>(it.fetch(maxAge).outcomes[feature])
            }
            openDesktopCache(file).use { driver ->
                assertNull(ForecastCacheDatabase(driver).forecastCacheQueries.readRecord("CURRENT_CONDITIONS:19.43:-99.13:").executeAsOneOrNull())
            }
        }
    }

    @Test
    fun corruptPayloadIsRemovedAndReportedAsAReadProblem() = withDatabase { file ->
        runBlocking {
            val clock = FixtureClock(1_000)
            val option = sqliteStorage { openDesktopCache(file) }
            val key = "CURRENT_CONDITIONS:19.43:-99.13:"
            openDesktopCache(file).use { driver ->
                ForecastCacheDatabase(driver).forecastCacheQueries.replaceRecord(key, 99_000, byteArrayOf(1, 2, 3))
            }
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, clock, option).use { engine ->
                val outcome = assertIs<FeatureOutcome.Failed>(engine.fetch(request).outcomes[feature])
                assertEquals(
                    listOf(WeatherProblemCode.SOURCE_FAILURE, WeatherProblemCode.STORAGE_READ_FAILED),
                    outcome.problems.map { it.code },
                )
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
    fun migratesVersionZeroAndLeavesANewerDatabaseInPlace() = withDatabase { file ->
        runBlocking {
            rawDriver(file).use { driver ->
                driver.execute(null, "CREATE TABLE older_unrelated (value INTEGER NOT NULL)", 0)
                driver.execute(null, "INSERT INTO older_unrelated VALUES (123)", 0)
                assertEquals(0L, schemaVersion(driver))
            }
            openDesktopCache(file).use { driver ->
                assertEquals(2L, schemaVersion(driver))
                ForecastCacheDatabase(driver).forecastCacheQueries.replaceRecord("record", 100, byteArrayOf(1))
            }
            rawDriver(file).use { driver ->
                driver.execute(null, "PRAGMA user_version = 99", 0)
            }
            val option = sqliteStorage { openDesktopCache(file) }
            MeridianFixtures.engine(FixtureScenario.SOURCE_FAILS, FixtureClock(1), option).use { engine ->
                val outcome = assertIs<FeatureOutcome.Failed>(engine.fetch(request).outcomes[feature])
                assertTrue(outcome.problems.any { it.code == WeatherProblemCode.STORAGE_READ_FAILED })
                assertFailsWith<IllegalStateException> { engine.clearStoredData() }
            }
            rawDriver(file).use { driver ->
                assertEquals(99L, schemaVersion(driver))
                assertContentEquals(
                    byteArrayOf(1), ForecastCacheDatabase(driver).forecastCacheQueries.readRecord("record").executeAsOne(),
                )
            }
        }
    }

    @Test
    fun clearByOneEngineStopsAnInFlightWriteOfAnotherEngineOnTheSameFile() = withDatabase { file ->
        runBlocking {
            val clock = FixtureClock(1_000)
            val atWrite = CountDownLatch(1)
            val release = CountDownLatch(1)
            val gatedOption = MeridianStorageInternals.persistent { now ->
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
            val plain = sqliteStorage { openDesktopCache(file) }
            val engineB = MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, gatedOption)
            val engineA = MeridianFixtures.engine(FixtureScenario.ALL_AVAILABLE, clock, plain)
            try {
                val fetching = launch { engineB.fetch(request) }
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
                assertNull(ForecastCacheDatabase(driver).forecastCacheQueries.readRecord("CURRENT_CONDITIONS:19.43:-99.13:").executeAsOneOrNull())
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
    fun migratesAVersionOneDatabaseKeepingRecordsAtGenerationZero() = withDatabase { file ->
        runBlocking {
            rawDriver(file).use { driver ->
                driver.execute(null, "CREATE TABLE forecast_record (cache_key TEXT NOT NULL PRIMARY KEY, retained_until_millis INTEGER NOT NULL, payload BLOB NOT NULL)", 0)
                driver.execute(null, "CREATE INDEX forecast_record_retention ON forecast_record(retained_until_millis)", 0)
                driver.execute(null, "INSERT INTO forecast_record VALUES ('record', 100, x'01')", 0)
                driver.execute(null, "PRAGMA user_version = 1", 0)
            }
            openDesktopCache(file).use { driver ->
                assertEquals(2L, schemaVersion(driver))
                val queries = ForecastCacheDatabase(driver).forecastCacheQueries
                assertContentEquals(byteArrayOf(1), queries.readRecord("record").executeAsOne())
                assertEquals(0L, queries.clearGeneration().executeAsOne())
            }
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
