package app.stow.server.db

import app.stow.domain.RemindBefore
import app.stow.server.testing.ActionTestSupport
import app.stow.server.testing.PlanTestSupport
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import java.sql.Connection
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 004 T-1 (spec 004 AC-1; plan 004 "Server": `V6__task_reminders.sql`
 * adds "two task columns, one override column"): migration V6 adds to
 * `tasks` a column for "Remind" and one for the own reminder time, and to
 * `occurrences` one nullable column for the own reminder changed for one
 * time (AC-2). It changes no other table. Tasks stored before it remind at
 * the time and have no own reminder; occurrences stored before it have no
 * changed values.
 *
 * Column names are left to the implementer; `ExposedTablesTest` already
 * checks that the Exposed tables map every column with the right type and
 * nullability.
 *
 * Every test starts from an empty test database. "Before" is Flyway at
 * target 5, "after" is target 6, so later migrations (V7 …) do not change
 * what is checked here. Rows stored at V5 are read through the current
 * stores only after migrating to the latest version, as the stores select
 * every current column.
 */
class TaskRemindersMigrationTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val LOCATION = "classpath:db/migration"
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

    /** Migrates to the latest version, so the current stores can read the rows stored at an older one. */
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
    )

    private fun columnsOf(table: String): Map<String, Column> =
        SessionTestSupport
            .query(
                "SELECT COLUMN_NAME, IS_NULLABLE, COLUMN_DEFAULT FROM information_schema.COLUMNS " +
                    "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                table,
            ) { Column(it.getString(1), it.getString(2) == "YES", it.getString(3)) }
            .associateBy { it.name }

    private fun tableNames(): List<String> =
        SessionTestSupport.query(
            "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'flyway_schema_history'",
        ) { it.getString(1) }

    private fun otherTables(): Map<String, String> =
        TestDatabase.connect().use { connection ->
            tableNames()
                .filter { it != "tasks" && it != "occurrences" }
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
    fun `AC-1 migration V6 is the task reminders migration`() {
        migrateTo("6")

        val scripts =
            SessionTestSupport.query(
                "SELECT version, script FROM flyway_schema_history WHERE success = 1",
            ) { "${it.getString(1)} ${it.getString(2)}" }
        scripts shouldContain "6 V6__task_reminders.sql"
    }

    @Test
    fun `AC-1 migration V6 adds a Remind column and a nullable own reminder column to tasks`() {
        migrateTo("5")
        val before = columnsOf("tasks")

        migrateTo("6")
        val after = columnsOf("tasks")

        withClue("V6 keeps every task column V5 had") { (before.keys - after.keys).shouldBeEmpty() }
        val added = after.values.filter { it.name !in before.keys }
        withClue("V6 adds two task columns: $added") { added shouldHaveSize 2 }
        withClue("the own reminder column is nullable with no default but NULL: $added") {
            added.count { it.nullable && isNullDefault(it) } shouldBe 1
        }
        withClue("the Remind column is NOT NULL with a default, so existing tasks get one: $added") {
            added.count { !it.nullable && it.default != null } shouldBe 1
        }
    }

    @Test
    fun `AC-2 migration V6 adds one nullable column to occurrences for the own reminder of one time`() {
        migrateTo("5")
        val before = columnsOf("occurrences")

        migrateTo("6")
        val after = columnsOf("occurrences")

        withClue("V6 keeps every occurrence column V5 had") { (before.keys - after.keys).shouldBeEmpty() }
        val added = after.values.filter { it.name !in before.keys }
        added shouldHaveSize 1
        withClue("occurrences.${added.single().name} is nullable with no default but NULL") {
            added.single().nullable shouldBe true
            isNullDefault(added.single()) shouldBe true
        }
    }

    @Test
    fun `AC-1 migration V6 changes no table other than tasks and occurrences`() {
        migrateTo("5")
        val before = otherTables()

        migrateTo("6")

        otherTables() shouldBe before
    }

    @Test
    fun `AC-1 a task stored before V6 reminds at the time and has no own reminder after it`() {
        migrateTo("5")
        val accountId = storeOneTaskAtV5()

        migrateToLatest()

        val task = ActionTestSupport.tasks.get(accountId, "w").shouldNotBeNull()
        task.remindBefore shouldBe RemindBefore.AT_TIME
        task.ownReminder.shouldBeNull()
    }

    @Test
    fun `AC-2 an occurrence stored before V6 has no changed values after it`() {
        migrateTo("5")
        val accountId = storeOneTaskAtV5()

        migrateToLatest()

        val stored = PlanTestSupport.plans.occurrences(accountId)
        stored shouldHaveSize 1
        stored.single().overrides.shouldBeNull()
    }

    /** Inserts an account, a weekly open task and one of its occurrences with plain SQL on the V5 schema. */
    private fun storeOneTaskAtV5(): Long {
        val now = "2026-12-15 08:00:00.000000"
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate(
                    "INSERT INTO accounts (email, nickname, created_at) VALUES ('v5@example.test', 'V5', '$now')",
                )
            }
        }
        val accountId =
            SessionTestSupport
                .query("SELECT id FROM accounts WHERE email = 'v5@example.test'") { it.getLong(1) }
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
                statement.executeUpdate(
                    "INSERT INTO occurrences (account_id, id, task_id, repeat_date, planned_date, planned_time, " +
                        "status, move_count, hand_placed, waiting_since, not_moved, postponed_to, " +
                        "ignores_done_by, updated_at) VALUES ($accountId, 'occ-w', 'w', '2026-12-15', " +
                        "'2026-12-15', NULL, 'PLANNED', 0, FALSE, NULL, FALSE, NULL, FALSE, '$now')",
                )
            }
        }
        withClue("precondition: stored at V5") {
            SessionTestSupport.count("occurrences", "account_id = ?", accountId) shouldBe 1
        }
        return accountId
    }
}
