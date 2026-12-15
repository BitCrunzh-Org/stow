package app.stow.client.store

import app.cash.sqldelight.db.SqlDriver

/**
 * Opens the app's SQLite database with the schema made (plan 003
 * "store/DriverFactory.kt", AC-12). Each platform's `actual` takes what it
 * needs to open the database (Android: a Context; JVM tests: a JDBC URL).
 */
expect class DriverFactory {
    fun createDriver(): SqlDriver
}
