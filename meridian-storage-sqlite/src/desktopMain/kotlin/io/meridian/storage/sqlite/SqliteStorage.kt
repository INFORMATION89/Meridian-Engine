@file:OptIn(ExperimentalWeatherContractSpike::class)

package io.meridian.storage.sqlite

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.meridian.contractspike.ExperimentalWeatherContractSpike
import io.meridian.contractspike.StorageOption
import io.meridian.storage.sqlite.db.ForecastCacheDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** Official optional desktop storage. The application ID selects an OS-standard data directory. */
@ExperimentalWeatherContractSpike
public object SqliteStorage {
    @JvmStatic
    public fun persistent(appId: String): StorageOption {
        val file = desktopStorageDirectory(appId).resolve(DATABASE_NAME)
        return sqliteStorage { openDesktopCache(file) }
    }
}

internal fun desktopStorageDirectory(
    appId: String,
    os: String = System.getProperty("os.name"),
    home: Path = Path.of(System.getProperty("user.home")),
    env: (String) -> String? = System::getenv,
): Path {
    require(appId.length <= 253 && appId.matches(Regex("[A-Za-z][A-Za-z0-9_-]*(?:[.][A-Za-z][A-Za-z0-9_-]*)+"))) {
        "The application ID must be a reverse-domain name."
    }
    fun root(variable: String): Path? = env(variable)?.takeIf { it.isNotBlank() }
        ?.let { Path.of(it).takeIf(Path::isAbsolute) }
    return when {
        os.startsWith("Windows", ignoreCase = true) ->
            (root("LOCALAPPDATA") ?: home.resolve("AppData").resolve("Local")).resolve(appId).resolve("Meridian")
        os.startsWith("Mac", ignoreCase = true) ->
            home.resolve("Library").resolve("Application Support").resolve(appId).resolve("Meridian")
        os.startsWith("Linux", ignoreCase = true) ->
            (root("XDG_DATA_HOME") ?: home.resolve(".local").resolve("share")).resolve(appId).resolve("meridian")
        else -> error("SQLite forecast storage is unavailable on this desktop platform.")
    }
}

internal fun openDesktopCache(file: Path): SqlDriver {
    Files.createDirectories(file.parent)
    val properties = Properties().apply {
        setProperty("busy_timeout", "5000")
        setProperty("transaction_mode", "IMMEDIATE")
    }
    val driver = JdbcSqliteDriver("jdbc:sqlite:${file.toUri()}", properties)
    try {
        val schema = ForecastCacheDatabase.Schema
        ForecastCacheDatabase(driver).transaction {
            val version = driver.executeQuery(null, "PRAGMA user_version", { cursor ->
                check(cursor.next().value)
                QueryResult.Value(requireNotNull(cursor.getLong(0)))
            }, 0).value
            check(version in 0..schema.version) { "Unsupported forecast cache schema." }
            if (version < schema.version) {
                schema.migrate(driver, version, schema.version)
                driver.execute(null, "PRAGMA user_version = ${schema.version}", 0)
            }
        }
        return driver
    } catch (failure: Exception) {
        driver.close()
        throw failure
    }
}
