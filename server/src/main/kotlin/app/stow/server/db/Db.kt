package app.stow.server.db

import app.stow.server.config.ServerConfig
import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import java.io.Closeable
import java.sql.SQLException
import javax.sql.DataSource

/**
 * The MariaDB connection pool (HikariCP, ADR-0005). The pool starts even when
 * the database is down, so `/health` can report it (AC-4), and every wait is
 * short, so a request never hangs on an unreachable database.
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

    /** Whether a working connection to the database can be had right now. */
    fun isReachable(): Boolean =
        try {
            pool.connection.use { it.isValid(VALIDATION_TIMEOUT_SECONDS) }
        } catch (ignored: SQLException) {
            false
        }

    override fun close() = pool.close()

    private companion object {
        const val CONNECTION_TIMEOUT_MS = 2_000L
        const val VALIDATION_TIMEOUT_MS = 1_000L
        const val VALIDATION_TIMEOUT_SECONDS = 1
    }
}
