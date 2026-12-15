package app.stow.client.store

import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.native.NativeSqliteDriver
import app.stow.client.store.db.StowDatabase

/** The app's database file on iOS. Excluding it from backup (AC-44) is done by the iOS shell (T-18). */
actual class DriverFactory {
    actual fun createDriver(): SqlDriver = NativeSqliteDriver(StowDatabase.Schema, DATABASE_NAME)
}

private const val DATABASE_NAME = "stow.db"
