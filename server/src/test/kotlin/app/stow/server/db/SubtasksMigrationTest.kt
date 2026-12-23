package app.stow.server.db

import app.stow.api.AppViewDto
import app.stow.server.config.ServerConfig
import app.stow.server.module
import app.stow.server.testing.ActionTestSupport
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.MutableClock
import app.stow.server.testing.PlanTestSupport
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.testApplication
import kotlinx.datetime.LocalDate
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import java.sql.Connection
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Spec 006 T-2 (AC-2, AC-4, AC-5, AC-12 server side): migration V11 (the
 * next free number at build time; whichever of slice 005 and slice 006
 * merges second renumbers it, and this test with it) stores subtasks and
 * their done marks.
 *
 * - It creates the tables `subtasks` and `subtask_done` (plan 006), each
 *   with an `account_id` column and removed with the account (V1 rules).
 * - It leaves `tasks` and `occurrences` as they were, so tasks and
 *   occurrences stored before it read as no subtasks and no marks.
 * - View settings stored before it read the progress switch as on.
 *
 * Every test starts from an empty test database. "Before" is Flyway at
 * target 10, "after" is target 11. Rows stored at V10 are read through the
 * current stores only after migrating to the latest version, as the stores
 * select every current column.
 */
class SubtasksMigrationTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val LOCATION = "classpath:db/migration"
        private const val EMAIL = "v10@example.test"
        private const val NOW = "2026-12-15 08:00:00.000000"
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

    private fun tableNames(): List<String> =
        SessionTestSupport.query(
            "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'flyway_schema_history'",
        ) { it.getString(1) }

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

    private fun tasksAndOccurrences(): List<String> =
        TestDatabase.connect().use { connection ->
            listOf("tasks", "occurrences").map { showCreateTable(connection, it) }
        }

    private fun execute(sql: String) {
        TestDatabase.connect().use { connection -> connection.createStatement().use { it.executeUpdate(sql) } }
    }

    @Test
    fun `AC-2 migration V11 is the subtasks migration`() {
        migrateTo("11")

        val scripts =
            SessionTestSupport.query(
                "SELECT script FROM flyway_schema_history WHERE success = 1 AND version = '11'",
            ) { it.getString(1) }
        scripts shouldHaveSize 1
        scripts.single() shouldStartWith "V11__"
    }

    @Test
    fun `AC-2 migration V11 creates the subtasks and subtask_done tables keyed by account`() {
        migrateTo("10")
        withClue("not there before V11") {
            tableNames().filter { it == "subtasks" || it == "subtask_done" }.shouldBeEmpty()
        }

        migrateTo("11")

        val tables = tableNames()
        tables shouldContain "subtasks"
        tables shouldContain "subtask_done"
        listOf("subtasks", "subtask_done").forEach { table ->
            withClue("$table.account_id") { SessionTestSupport.columnsOf(table) shouldContain "account_id" }
        }
    }

    @Test
    fun `AC-4 migration V11 leaves the tasks and occurrences tables as they were`() {
        migrateTo("10")
        val before = tasksAndOccurrences()

        migrateTo("11")

        tasksAndOccurrences() shouldBe before
    }

    @Test
    fun `AC-5 a task stored before V11 reads as having no subtasks and its occurrence no marks`() {
        migrateTo("10")
        val accountId = storeOneTaskAtV10()

        migrateToLatest()

        val task = ActionTestSupport.tasks.get(accountId, "w").shouldNotBeNull()
        task.title shouldBe "Vande blomster"
        task.subtasks.shouldBeEmpty()
        val occurrence = PlanTestSupport.plans.occurrences(accountId).single()
        occurrence.taskId shouldBe "w"
        occurrence.subtasksDone.shouldBeEmpty()
        ActionTestSupport.tasks
            .subtaskHistory(accountId, "w")
            .shouldBeEmpty()
    }

    @Test
    fun `AC-12 view settings stored before V11 read the subtask progress as on`() {
        migrateTo("10")
        val accountId = storeAccountAtV10()
        execute(
            "INSERT INTO view_settings (account_id, settings, updated_at) VALUES ($accountId, " +
                "'{\"startView\":\"WEEK\",\"calendarOn\":false}', '$NOW')",
        )

        migrateToLatest()

        val clock = MutableClock(PlanTestSupport.at(PlanTestSupport.D, PlanTestSupport.time(9)))
        testApplication {
            environment { config = MapApplicationConfig() }
            application {
                module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, FakeMailer(), jobsPollingInterval = null)
            }
            val token = signIn(EMAIL, clock)
            withClue("signed in to the account stored at V10") { accountIdOf(EMAIL) shouldBe accountId }

            val settings = snapshot(token).feed.viewSettings.shouldNotBeNull()

            settings.startView shouldBe AppViewDto.WEEK
            settings.calendarOn shouldBe false
            settings.subtaskProgress shouldBe true
        }
    }

    @Test
    fun `AC-2 the subtasks and marks of an account are removed with the account`() {
        migrateTo("11")

        listOf("subtasks", "subtask_done").forEach { table ->
            val rules =
                SessionTestSupport.query(
                    "SELECT DELETE_RULE FROM information_schema.REFERENTIAL_CONSTRAINTS " +
                        "WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                    table,
                ) { it.getString(1) }
            withClue("$table has a foreign key that deletes its rows with the account or task: $rules") {
                rules shouldContain "CASCADE"
            }
        }
    }

    private fun storeAccountAtV10(): Long {
        execute("INSERT INTO accounts (email, nickname, created_at) VALUES ('$EMAIL', 'V10', '$NOW')")
        return SessionTestSupport
            .query("SELECT id FROM accounts WHERE email = '$EMAIL'") { it.getLong(1) }
            .single()
    }

    private fun storeTaskRow(accountId: Long) {
        execute(
            "INSERT INTO tasks (account_id, id, title, note, start_date, task_type, time_mode, fixed_time, " +
                "preferred_time, duration_minutes, anchored, priority, energy, rest_after_minutes, " +
                "repeat_kind, repeat_n, repeat_weekdays, cancel_near_kind, cancel_near_days, done_by, " +
                "auto_move_off, alert_helper_after_minutes, if_not_done, is_private, created_at, updated_at) " +
                "VALUES ($accountId, 'w', 'Vande blomster', NULL, '2026-12-15', 'HOUSEHOLD', " +
                "'OPEN_FOR_DAY', NULL, 'ANY', 30, FALSE, 'NORMAL', 1, 0, 'WEEKDAYS', NULL, 'TUESDAY', " +
                "'FOLLOW_USER', NULL, NULL, FALSE, NULL, 'NOTHING', FALSE, '$NOW', '$NOW')",
        )
    }

    /** Inserts an account, a one-off open task and its occurrence on D with plain SQL on the V10 schema. */
    private fun storeOneTaskAtV10(): Long {
        val accountId = storeAccountAtV10()
        storeTaskRow(accountId)
        storeOccurrenceRow(accountId, LocalDate(2026, 12, 15))
        withClue("precondition: stored at V10") {
            SessionTestSupport.count("tasks", "account_id = ?", accountId) shouldBe 1
            SessionTestSupport.count("occurrences", "account_id = ?", accountId) shouldBe 1
        }
        return accountId
    }

    private fun storeOccurrenceRow(
        accountId: Long,
        date: LocalDate,
    ) {
        execute(OCCURRENCE_INSERT.replace(":account", accountId.toString()).replace(":date", date.toString()))
    }
}

/** One Planned occurrence row on the V10 schema; `:account` and `:date` are filled in. */
private const val OCCURRENCE_INSERT =
    "INSERT INTO occurrences (account_id, id, task_id, repeat_date, planned_date, planned_time, status, " +
        "move_count, hand_placed, waiting_since, not_moved, postponed_to, ignores_done_by, override_title, " +
        "override_energy, override_duration_minutes, override_note, updated_at) " +
        "VALUES (:account, 'w-:date', 'w', ':date', ':date', NULL, 'PLANNED', 0, FALSE, NULL, FALSE, NULL, FALSE, " +
        "NULL, NULL, NULL, NULL, '2026-12-15 08:00:00.000000')"
