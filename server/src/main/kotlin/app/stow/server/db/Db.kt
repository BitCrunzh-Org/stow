package app.stow.server.db

import app.stow.server.config.ServerConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import org.jetbrains.exposed.v1.jdbc.Database
import java.io.Closeable
import javax.sql.DataSource

/**
 * The MariaDB connection pool (HikariCP, ADR-0005). Creating the pool does not
 * need the database to be up, and every wait is short, so a request never
 * hangs on an unreachable database. (The server itself still needs the
 * database at start-up to run the migrations; see `Application.module`.)
 */
class Db(
    config: ServerConfig,
) : Closeable {
    val dataSource: DataSource get() = pool

    private val pool =
        HikariDataSource(
            HikariConfig().apply {
                poolName = "stow"
                jdbcUrl = config.databaseUrl
                username = config.databaseUser
                password = config.databasePassword
                // Do not fail start-up when the database is not reachable yet.
                initializationFailTimeout = -1
                connectionTimeout = CONNECTION_TIMEOUT_MS
                validationTimeout = VALIDATION_TIMEOUT_MS
                addDataSourceProperty("connectTimeout", CONNECTION_TIMEOUT_MS.toString())
            },
        )

    /** The Exposed database on this pool (ADR-0005); tables are in [Tables]. */
    val database: Database by lazy { Database.connect(pool) }

    /**
     * Whether a working connection to the database can be had right now. Any
     * failure counts as not reachable, also a pool closed during shutdown, so
     * `/health` never fails (AC-4).
     */
    @Suppress("TooGenericExceptionCaught") // Every failure means "not reachable".
    fun isReachable(): Boolean =
        try {
            pool.connection.use { it.isValid(VALIDATION_TIMEOUT_SECONDS) }
        } catch (ignored: Exception) {
            false
        }

    override fun close() = pool.close()

    private companion object {
        const val CONNECTION_TIMEOUT_MS = 2_000L
        const val VALIDATION_TIMEOUT_MS = 1_000L
        const val VALIDATION_TIMEOUT_SECONDS = 1
    }
}
