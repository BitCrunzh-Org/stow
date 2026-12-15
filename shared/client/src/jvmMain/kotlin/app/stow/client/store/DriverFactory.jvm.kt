package app.stow.client.store

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.stow.client.store.db.StowDatabase
import java.util.Properties

/**
 * The JVM target is for tests only (ADR-0014). The default [url] is a new
 * in-memory database; a `jdbc:sqlite:<file>` URL lets a test reopen the same
 * database. The schema is made once per database (tracked in `user_version`).
 */
actual class DriverFactory(
    private val url: String = JdbcSqliteDriver.IN_MEMORY,
) {
    actual fun createDriver(): SqlDriver = JdbcSqliteDriver(url, Properties(), StowDatabase.Schema)
}
