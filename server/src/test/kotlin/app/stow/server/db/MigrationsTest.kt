package app.stow.server.db

import app.stow.server.config.ServerConfig
import app.stow.server.module
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.ints.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import java.sql.Connection
import java.sql.ResultSet
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-2 (AC-3, ADR-0005): Flyway migrations create the full schema in an empty
 * database. Running them again changes nothing. Tables are InnoDB with
 * `utf8mb4`; timestamps are stored as UTC `DATETIME(6)`.
 *
 * Entry point under test (for the implementer):
 * `app.stow.server.db.Migrations.migrate(dataSource: javax.sql.DataSource): Int`,
 * which runs the Flyway migrations on [dataSource] and returns how many
 * migrations it applied (0 when the schema is already up to date).
 * `Application.module(config, clock)` runs it at start-up, so a deployed
 * server creates its own schema.
 *
 * Table names are fixed here (snake_case, plural); column design is left to
 * the tasks that use the tables. Flyway's history table keeps its default name.
 *
 * Every test starts from an empty test database ([TestDatabase.dropAllTables]).
 */
class MigrationsTest {
    companion object {
        val STOW_TABLES =
            setOf(
                "accounts",
                "sessions",
                "sign_in_tokens",
                "tasks",
                "occurrences",
                "plan_settings",
                "moves",
                "signals",
                "applied_actions",
                "change_log",
                // T-36 (spec 003 AC-49): one row of view settings per account.
                "view_settings",
                // Slice 004 T-2 (spec 004 AC-3): one row of reminder settings per account.
                "reminder_settings",
                // Slice 004 T-3 (spec 004 AC-17 to AC-20): check-in answers and dismissals.
                "check_ins",
                // Slice 006 T-2 (spec 006 AC-1 to AC-6): subtasks, their done marks and history.
                "subtasks",
                "subtask_done",
                "subtask_history",
                // Slice 005 T-3 (spec 005 AC-6 to AC-9): invitations, connections and requests for permissions.
                "helper_connections",
                "helper_invitations",
                "helper_requests",
                // Slice 005 T-7 (spec 005 AC-16): "Your connection with ... has ended", until it is shown.
                "helper_end_notes",
                // Slice 005 T-11 (spec 005 AC-40): what the helper has changed, for the user.
                "helper_activity",
                // Slice 005 T-20 (spec 005 AC-35, AC-36): the alerts made for the helper.
                "helper_alerts",
                // Slice 005 T-21 (spec 005 AC-23): waiting and sliding tasks the helper marked Handled.
                "helper_handled",
                // Slice 005 T-16 (spec 005 AC-13): tasks the helper wants to add, until the user has answered.
                "helper_proposals",
            )

        const val FLYWAY_HISTORY_TABLE = "flyway_schema_history"
    }

    private val clock = Clock.fixed(Instant.parse("2026-12-15T08:00:00Z"), ZoneOffset.UTC)

    @BeforeTest
    fun emptyTheTestDatabase() {
        TestDatabase.dropAllTables()
    }

    private fun migrate(): Int = Migrations.migrate(TestDatabase.dataSource())

    @Test
    fun `AC-3 the test database is empty before migrations run`() {
        tableNames().shouldBeEmpty()
    }

    @Test
    fun `AC-3 migrations create every Stow table in an empty database`() {
        migrate()

        tableNames() shouldContainAll STOW_TABLES + FLYWAY_HISTORY_TABLE
    }

    @Test
    fun `AC-3 migrating an empty database applies at least one migration`() {
        migrate() shouldBeGreaterThan 0
    }

    @Test
    fun `AC-3 running the migrations again applies nothing`() {
        migrate() shouldBeGreaterThan 0

        migrate() shouldBe 0
    }

    @Test
    fun `AC-3 running the migrations again leaves the schema identical`() {
        migrate()
        val before = schemaSnapshot()

        migrate()

        schemaSnapshot() shouldBe before
    }

    @Test
    fun `AC-3 every Stow table uses the InnoDB engine`() {
        migrate()

        val engines = stowTables().associate { it.name to it.engine }
        engines.keys shouldContainAll STOW_TABLES
        engines.forEach { (table, engine) ->
            withClue("engine of $table") { engine shouldBe "InnoDB" }
        }
    }

    @Test
    fun `AC-3 every Stow table has a utf8mb4 collation`() {
        migrate()

        val collations = stowTables().associate { it.name to it.collation }
        collations.keys shouldContainAll STOW_TABLES
        collations.forEach { (table, collation) ->
            withClue("collation of $table") { collation.orEmpty() shouldStartWith "utf8mb4_" }
        }
    }

    @Test
    fun `AC-3 every text column in a Stow table is utf8mb4`() {
        migrate()

        val textColumns = stowColumns().filter { it.characterSet != null }
        textColumns.shouldNotBeEmpty()
        textColumns.forEach { column ->
            withClue("character set of ${column.table}.${column.name}") { column.characterSet shouldBe "utf8mb4" }
            withClue("collation of ${column.table}.${column.name}") {
                column.collation.orEmpty() shouldStartWith "utf8mb4_"
            }
        }
    }

    @Test
    fun `AC-3 no Stow table stores time as a TIMESTAMP column`() {
        migrate()

        val timestampColumns = stowColumns().filter { it.dataType == "timestamp" }.map { "${it.table}.${it.name}" }
        timestampColumns.shouldBeEmpty()
    }

    @Test
    fun `AC-3 every timestamp in a Stow table is a DATETIME with microsecond precision`() {
        migrate()

        val datetimeColumns = stowColumns().filter { it.dataType == "datetime" }
        datetimeColumns.shouldNotBeEmpty()
        datetimeColumns.forEach { column ->
            withClue("${column.table}.${column.name} is ${column.columnType}") {
                column.datetimePrecision shouldBe 6
                column.columnType shouldBe "datetime(6)"
            }
        }
    }

    @Test
    fun `AC-3 the server creates the schema at start-up in an empty database`() {
        testApplication {
            environment { config = MapApplicationConfig() }
            application { module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock) }
            startApplication()

            tableNames() shouldContainAll STOW_TABLES + FLYWAY_HISTORY_TABLE
        }
    }

    @Test
    fun `AC-3 starting the server on an up-to-date schema changes nothing`() {
        migrate()
        val before = schemaSnapshot()

        testApplication {
            environment { config = MapApplicationConfig() }
            application { module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock) }
            startApplication()

            schemaSnapshot() shouldBe before
        }
    }

    @Test
    fun `AC-49 migration V5 creates the view settings table`() {
        migrate()

        val scripts =
            query("SELECT version, script FROM `$FLYWAY_HISTORY_TABLE` WHERE success = 1") {
                it.getString(1) to it.getString(2)
            }
        scripts shouldContain ("5" to "V5__view_settings.sql")
        tableNames() shouldContain "view_settings"
    }

    @Test
    fun `AC-4a migration V9 brings reminders for tasks without a time to the reminder settings table`() {
        migrate()

        val scripts =
            query("SELECT version, script FROM `$FLYWAY_HISTORY_TABLE` WHERE success = 1") {
                it.getString(1) to it.getString(2)
            }
        scripts shouldContain ("9" to "V9__open_task_reminders.sql")
        tableNames() shouldContain "reminder_settings"
    }

    @Test
    fun `AC-6 migration V12 creates the helper tables and none of them has room for an email`() {
        migrate()

        val scripts = query("SELECT script FROM `$FLYWAY_HISTORY_TABLE` WHERE version = '12'") { it.getString(1) }
        scripts.single() shouldStartWith "V12__helper"
        listOf("helper_connections", "helper_invitations", "helper_requests").forEach { table ->
            val columns = SessionTestSupport.columnsOf(table)
            withClue("$table $columns") {
                columns.shouldNotBeEmpty()
                columns.filter { "email" in it.lowercase() }.shouldBeEmpty()
            }
        }
    }

    // --- Reading the schema from information_schema --------------------------------------------

    private data class TableInfo(
        val name: String,
        val engine: String?,
        val collation: String?,
    )

    private data class ColumnInfo(
        val table: String,
        val name: String,
        val dataType: String,
        val columnType: String,
        val datetimePrecision: Int?,
        val characterSet: String?,
        val collation: String?,
    )

    private fun <T> query(
        sql: String,
        read: (ResultSet) -> T,
    ): List<T> =
        TestDatabase.connect().use { connection ->
            connection.prepareStatement(sql).use { statement ->
                statement.executeQuery().use { rows ->
                    buildList { while (rows.next()) add(read(rows)) }
                }
            }
        }

    private fun tableNames(): Set<String> =
        query("SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE()") {
            it.getString(1)
        }.toSet()

    /** Every table in the schema except Flyway's own history table. */
    private fun stowTables(): List<TableInfo> =
        query(
            "SELECT TABLE_NAME, ENGINE, TABLE_COLLATION FROM information_schema.TABLES " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'",
        ) { TableInfo(it.getString(1), it.getString(2), it.getString(3)) }
            .filter { it.name != FLYWAY_HISTORY_TABLE }

    /** Every column of every table except Flyway's own history table. */
    private fun stowColumns(): List<ColumnInfo> =
        query(
            "SELECT TABLE_NAME, COLUMN_NAME, DATA_TYPE, COLUMN_TYPE, DATETIME_PRECISION, " +
                "CHARACTER_SET_NAME, COLLATION_NAME FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = DATABASE()",
        ) {
            ColumnInfo(
                table = it.getString(1),
                name = it.getString(2),
                dataType = it.getString(3).lowercase(),
                columnType = it.getString(4).lowercase(),
                datetimePrecision = it.getObject(5)?.let { precision -> (precision as Number).toInt() },
                characterSet = it.getString(6),
                collation = it.getString(7),
            )
        }.filter { it.table != FLYWAY_HISTORY_TABLE }

    /**
     * Everything that defines the schema: each table's `SHOW CREATE TABLE`
     * (columns, types, defaults, indexes, keys, engine, collation) and the
     * migrations Flyway has recorded.
     */
    private fun schemaSnapshot(): Map<String, String> =
        TestDatabase.connect().use { connection ->
            val tables = tableNames().sorted()
            val definitions = tables.associateWith { showCreateTable(connection, it) }
            definitions + ("<flyway history>" to flywayHistory(connection))
        }

    private fun showCreateTable(
        connection: Connection,
        table: String,
    ): String =
        connection.createStatement().use { statement ->
            statement.executeQuery("SHOW CREATE TABLE `$table`").use { rows ->
                rows.next() shouldBe true
                rows.getString(2)
            }
        }

    private fun flywayHistory(connection: Connection): String =
        connection.createStatement().use { statement ->
            statement
                .executeQuery(
                    "SELECT installed_rank, version, description, script, checksum, success " +
                        "FROM `$FLYWAY_HISTORY_TABLE` ORDER BY installed_rank",
                ).use { rows ->
                    buildList {
                        while (rows.next()) {
                            add((1..6).joinToString("|") { rows.getString(it).orEmpty() })
                        }
                    }.joinToString("\n")
                }
        }
}
