package app.stow.server.db

import app.stow.server.testing.ActionTestSupport
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import java.sql.Connection
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-38 (spec 003 AC-52 "is kept on the server"; ADR-0016; tasks T-38 "server
 * column in a new Flyway migration"): migration V10 (script name starting
 * `V10__`) adds one nullable column to `tasks` for the pictogram, with no
 * default but NULL. It changes no other table. Tasks stored before it read
 * as having no pictogram.
 *
 * The column name is left to the implementer; `ExposedTablesTest` already
 * checks that the Exposed tables map every column with the right type and
 * nullability, and `MigrationsTest` the table rules.
 *
 * Every test starts from an empty test database. "Before" is Flyway at
 * target 9, "after" is target 10. Rows stored at V9 are read through the
 * current store only after migrating to the latest version, as the store
 * selects every current column.
 */
class TaskPictogramMigrationTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val LOCATION = "classpath:db/migration"
        private const val EMAIL = "v9@example.test"
    }

    @BeforeTest
    fun emptyTheTestDatabase() {
        TestDatabase.dropAllTables()
    }

    private fun migrateTo(version: String) {
        Flyway
            .configure()
            .dataSource(TestDatabase.dataSource())
            .locations(LOCATION)
            .target(version)
            .load()
            .migrate()
    }

    /** Migrates to the latest version, so the current store can read the rows stored at an older one. */
    private fun migrateToLatest() {
        Flyway
            .configure()
            .dataSource(TestDatabase.dataSource())
            .locations(LOCATION)
            .load()
            .migrate()
    }

    private data class Column(
        val name: String,
        val nullable: Boolean,
        val default: String?,
        val dataType: String,
    )

    private fun columnsOf(table: String): Map<String, Column> =
        SessionTestSupport
            .query(
                "SELECT COLUMN_NAME, IS_NULLABLE, COLUMN_DEFAULT, DATA_TYPE FROM information_schema.COLUMNS " +
                    "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                table,
            ) { Column(it.getString(1), it.getString(2) == "YES", it.getString(3), it.getString(4)) }
            .associateBy { it.name }

    private fun tableNames(): List<String> =
        SessionTestSupport.query(
            "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'flyway_schema_history'",
        ) { it.getString(1) }

    private fun otherTables(): Map<String, String> =
        TestDatabase.connect().use { connection ->
            tableNames()
                .filter { it != "tasks" }
                .sorted()
                .associateWith { showCreateTable(connection, it) }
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

    private fun isNullDefault(column: Column): Boolean = (column.default ?: "NULL").equals("NULL", ignoreCase = true)

    @Test
    fun `AC-52 migration V10 is the task pictogram migration`() {
        migrateTo("10")

        val scripts =
            SessionTestSupport.query(
                "SELECT script FROM flyway_schema_history WHERE success = 1 AND version = '10'",
            ) { it.getString(1) }
        scripts shouldHaveSize 1
        scripts.single() shouldStartWith "V10__"
    }

    @Test
    fun `AC-52 migration V10 adds one nullable text column to tasks for the pictogram`() {
        migrateTo("9")
        val before = columnsOf("tasks")

        migrateTo("10")
        val after = columnsOf("tasks")

        withClue("V10 keeps every task column V9 had") { (before.keys - after.keys).shouldBeEmpty() }
        val added = after.values.filter { it.name !in before.keys }
        withClue("V10 adds one task column: $added") { added shouldHaveSize 1 }
        val column = added.single()
        withClue("tasks.${column.name} is nullable with no default but NULL") {
            column.nullable shouldBe true
            isNullDefault(column) shouldBe true
        }
        withClue("tasks.${column.name} holds text") { column.dataType.lowercase() shouldBe "varchar" }
    }

    @Test
    fun `AC-52 the pictogram column holds a name of 64 characters`() {
        migrateTo("9")
        val before = columnsOf("tasks").keys
        migrateTo("10")
        val column = columnsOf("tasks").values.single { it.name !in before }

        val length =
            SessionTestSupport
                .query(
                    "SELECT CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS " +
                        "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'tasks' AND COLUMN_NAME = ?",
                    column.name,
                ) { it.getLong(1) }
                .single()
        withClue("tasks.${column.name} length") { (length >= 64) shouldBe true }
    }

    @Test
    fun `AC-52 migration V10 changes no table other than tasks`() {
        migrateTo("9")
        val before = otherTables()

        migrateTo("10")

        otherTables() shouldBe before
    }

    @Test
    fun `AC-52 a task stored before V10 has no pictogram after it`() {
        migrateTo("9")
        val accountId = storeOneTaskAtV9()

        migrateToLatest()

        val task = ActionTestSupport.tasks.get(accountId, "w").shouldNotBeNull()
        task.title shouldBe "Vande blomster"
        task.pictogram.shouldBeNull()
    }

    /** Inserts an account and a weekly open task with plain SQL on the V9 schema. */
    private fun storeOneTaskAtV9(): Long {
        val now = "2026-12-15 08:00:00.000000"
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate(
                    "INSERT INTO accounts (email, nickname, created_at) VALUES ('$EMAIL', 'V9', '$now')",
                )
            }
        }
        val accountId =
            SessionTestSupport
                .query("SELECT id FROM accounts WHERE email = '$EMAIL'") { it.getLong(1) }
                .single()
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate(
                    "INSERT INTO tasks (account_id, id, title, note, start_date, task_type, time_mode, fixed_time, " +
                        "preferred_time, duration_minutes, anchored, priority, energy, rest_after_minutes, " +
                        "repeat_kind, repeat_n, repeat_weekdays, cancel_near_kind, cancel_near_days, done_by, " +
                        "auto_move_off, alert_helper_after_minutes, if_not_done, is_private, created_at, updated_at) " +
                        "VALUES ($accountId, 'w', 'Vande blomster', NULL, '2026-12-15', 'HOUSEHOLD', " +
                        "'OPEN_FOR_DAY', NULL, 'ANY', 30, FALSE, 'NORMAL', 1, 0, 'WEEKDAYS', NULL, 'TUESDAY', " +
                        "'FOLLOW_USER', NULL, NULL, FALSE, NULL, 'NOTHING', FALSE, '$now', '$now')",
                )
            }
        }
        withClue("precondition: stored at V9") {
            SessionTestSupport.count("tasks", "account_id = ?", accountId) shouldBe 1
        }
        return accountId
    }
}
