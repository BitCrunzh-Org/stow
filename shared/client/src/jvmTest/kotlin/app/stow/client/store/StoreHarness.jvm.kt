package app.stow.client.store

import app.cash.sqldelight.db.SqlDriver
import java.nio.file.Files

/**
 * A database file in a temporary directory, so closing the driver and opening
 * a new one on the same file is an app restart (AC-12). Drivers come from the
 * JVM [DriverFactory] with a JDBC SQLite URL.
 */
actual fun newStoreHarness(): StoreHarness? = FileStoreHarness()

private class FileStoreHarness : StoreHarness {
    private val directory = Files.createTempDirectory("stow-store-test").toFile()
    private val url = "jdbc:sqlite:" + directory.resolve("stow.db").absolutePath
    private val drivers = mutableListOf<SqlDriver>()

    override fun openDriver(): SqlDriver = DriverFactory(url).createDriver().also { drivers += it }

    override fun dispose() {
        drivers.forEach { runCatching { it.close() } }
        directory.deleteRecursively()
    }
}
