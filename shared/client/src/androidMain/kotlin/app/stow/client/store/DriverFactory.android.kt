package app.stow.client.store

import android.content.Context
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.driver.android.AndroidSqliteDriver
import app.stow.client.store.db.StowDatabase

/** The app's database file in app-private storage; backups are off in the manifest (T-17, AC-44). */
actual class DriverFactory(
    private val context: Context,
) {
    actual fun createDriver(): SqlDriver = AndroidSqliteDriver(StowDatabase.Schema, context, DATABASE_NAME)
}

private const val DATABASE_NAME = "stow.db"
