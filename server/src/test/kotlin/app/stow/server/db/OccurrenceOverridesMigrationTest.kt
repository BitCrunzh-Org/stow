package app.stow.server.db

import app.stow.server.testing.PlanTestSupport
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import java.sql.Connection
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-35 (spec 003 AC-48; plan 003 "Per-occurrence edits"; slice 002 AC-3):
 * migration `V4__occurrence_overrides.sql` adds nullable columns to
 * `occurrences` for the values changed for one time of a task, and changes
 * no other table. Occurrences stored before it have no changed values.
 *
 * Column names are left to the implementer; `ExposedTablesTest` already
 * checks that the Exposed `Occurrences` table maps every column with the
 * right type and nullability, and `MigrationsTest` that text columns are
 * `utf8mb4`.
 *
 * Every test starts from an empty test database. The schema "before" is
 * Flyway at target 3, "after" is target 4, so later migrations (V5 …) do not
 * change what is checked here. Rows stored at V3 are read through the
 * current stores only after migrating to the latest version, as the stores
 * select every current column.
 */
class OccurrenceOverridesMigrationTest {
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

    private fun occurrenceColumns(): Map<String, Column> =
        SessionTestSupport
            .query(
                "SELECT COLUMN_NAME, IS_NULLABLE, COLUMN_DEFAULT FROM information_schema.COLUMNS " +
                    "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'occurrences'",
            ) { Column(it.getString(1), it.getString(2) == "YES", it.getString(3)) }
            .associateBy { it.name }

    private fun tableNames(): List<String> =
        SessionTestSupport.query(
            "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'flyway_schema_history'",
        ) { it.getString(1) }

    private fun createTables(): Map<String, String> =
        TestDatabase.connect().use { connection ->
            tableNames().filter { it != "occurrences" }.sorted().associateWith { showCreateTable(connection, it) }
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

    @Test
    fun `AC-48 migration V4 is the occurrence overrides migration`() {
        migrateTo("4")

        val scripts =
            SessionTestSupport.query(
                "SELECT version, script FROM flyway_schema_history WHERE success = 1",
            ) { "${it.getString(1)} ${it.getString(2)}" }
        scripts shouldContain "4 V4__occurrence_overrides.sql"
    }

    @Test
    fun `AC-48 migration V4 adds only nullable columns to the occurrences table`() {
        migrateTo("3")
        val before = occurrenceColumns()

        migrateTo("4")
        val after = occurrenceColumns()

        withClue("V4 keeps every column V3 had") { (before.keys - after.keys).shouldBeEmpty() }
        val added = after.values.filter { it.name !in before.keys }
        withClue("V4 adds columns for the changed values") { added.shouldNotBeEmpty() }
        added.forEach { column ->
            withClue("occurrences.${column.name} is nullable") { column.nullable shouldBe true }
            withClue("occurrences.${column.name} has no default but NULL") {
                (column.default == null || column.default.equals("NULL", ignoreCase = true)) shouldBe true
            }
        }
    }

    @Test
    fun `AC-48 migration V4 changes no table other than occurrences`() {
        migrateTo("3")
        val before = createTables()

        migrateTo("4")

        createTables() shouldBe before
    }

    @Test
    fun `AC-48 an occurrence stored before V4 has no changed values after it`() {
        migrateTo("3")
        val accountId = storeOneOccurrenceAtV3()

        migrateToLatest()

        val stored = PlanTestSupport.plans.occurrences(accountId)
        stored shouldHaveSize 1
        stored.single().overrides.shouldBeNull()
    }

    /** Inserts an account, a weekly task and one of its occurrences with plain SQL on the V3 schema. */
    private fun storeOneOccurrenceAtV3(): Long {
        val now = "2026-12-15 08:00:00.000000"
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate(
                    "INSERT INTO accounts (email, nickname, created_at) VALUES ('v3@example.test', 'V3', '$now')",
                )
            }
        }
        val accountId =
            SessionTestSupport
                .query("SELECT id FROM accounts WHERE email = 'v3@example.test'") { it.getLong(1) }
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
        withClue("precondition: stored at V3") {
            SessionTestSupport.count("occurrences", "account_id = ?", accountId) shouldBe 1
        }
        return accountId
    }
}
