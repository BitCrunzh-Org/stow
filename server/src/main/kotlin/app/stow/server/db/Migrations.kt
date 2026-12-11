package app.stow.server.db

import org.flywaydb.core.Flyway
import javax.sql.DataSource

/**
 * Runs the Flyway migrations in `src/main/resources/db/migration` (AC-3,
 * ADR-0005). Flyway keeps its history in its default table,
 * `flyway_schema_history`, and never cleans the database.
 */
object Migrations {
    private const val LOCATION = "classpath:db/migration"

    /**
     * Brings the schema on [dataSource] up to date and returns how many
     * migrations were applied (0 when it already was). [dataSource] is left
     * open; it belongs to the caller.
     */
    fun migrate(dataSource: DataSource): Int =
        Flyway
            .configure()
            .dataSource(dataSource)
            .locations(LOCATION)
            .cleanDisabled(true)
            .load()
            .migrate()
            .migrationsExecuted
}
