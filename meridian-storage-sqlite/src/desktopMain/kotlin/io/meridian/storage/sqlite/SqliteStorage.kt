package io.meridian.storage.sqlite

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.meridian.Storage
import io.meridian.storage.sqlite.db.ForecastCacheDatabase
import java.nio.file.Files
import java.nio.file.Path
import java.util.Properties

/** Official optional desktop storage. The application ID selects an OS-standard data directory. */
public fun Storage.Companion.sqlite(appId: String): Storage {
    val file = desktopStorageDirectory(appId).resolve(DATABASE_NAME)
    return sqliteStorage { openDesktopCache(file) }
}

private const val MAX_APP_ID_LENGTH = 253
private val REVERSE_DOMAIN = Regex("[A-Za-z][A-Za-z0-9_-]*(?:[.][A-Za-z][A-Za-z0-9_-]*)+")

internal fun desktopStorageDirectory(
    appId: String,
    os: String = System.getProperty("os.name"),
    home: Path = Path.of(System.getProperty("user.home")),
    env: (String) -> String? = System::getenv,
): Path {
    requireReverseDomain(appId)
    return when {
        os.startsWith("Windows", ignoreCase = true) ->
            dataRoot(env, "LOCALAPPDATA", home.resolve("AppData").resolve("Local")).resolve(appId).resolve("Meridian")
        os.startsWith("Mac", ignoreCase = true) ->
            home.resolve("Library").resolve("Application Support").resolve(appId).resolve("Meridian")
        os.startsWith("Linux", ignoreCase = true) ->
            dataRoot(env, "XDG_DATA_HOME", home.resolve(".local").resolve("share")).resolve(appId).resolve("meridian")
        else -> error("SQLite forecast storage is unavailable on this desktop platform.")
    }
}

private fun requireReverseDomain(appId: String) =
    require(appId.length <= MAX_APP_ID_LENGTH && REVERSE_DOMAIN.matches(appId)) {
        "The application ID must be a reverse-domain name."
    }

/** The directory the variable names if it is an absolute path, else [fallback]. */
private fun dataRoot(env: (String) -> String?, variable: String, fallback: Path): Path =
    env(variable)?.takeIf { it.isNotBlank() }?.let { Path.of(it).takeIf(Path::isAbsolute) } ?: fallback

internal fun openDesktopCache(file: Path): SqlDriver {
    Files.createDirectories(file.parent)
    val properties = Properties().apply {
        setProperty("busy_timeout", "5000")
        setProperty("transaction_mode", "IMMEDIATE")
    }
    val driver = JdbcSqliteDriver("jdbc:sqlite:${file.toUri()}", properties)
    try {
        ForecastCacheDatabase(driver).transaction { upgrade(driver) }
        return driver
    } catch (@Suppress("TooGenericExceptionCaught") failure: Exception) {
        // Close the driver, then rethrow unchanged.
        driver.close()
        throw failure
    }
}

private fun upgrade(driver: SqlDriver) {
    val schema = ForecastCacheDatabase.Schema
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
