package app.stow.server.db

import app.stow.domain.OccurrenceStatus
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.TestDatabase
import io.kotest.matchers.shouldBe
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 003 T-42 (AC-39a): the migration after V23, for the place a done
 * occurrence had, leaves the marks there are as they are, without a place.
 * The names of its columns are left to the implementer.
 */
class OccurrenceBeforeDoneMigrationTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val NOW = "'2026-12-15 08:00:00'"
    }

    @BeforeTest
    fun emptyTheTestDatabase() {
        TestDatabase.dropAllTables()
    }

    private fun migrateTo(version: String) {
        Flyway
            .configure()
            .dataSource(TestDatabase.dataSource())
            .locations("classpath:db/migration")
            .target(version)
            .load()
            .migrate()
    }

    @Test
    fun `AC-39a a mark as done from before the migration is still done and has no remembered place`() {
        migrateTo("23")
        listOf(
            "accounts (id, email, nickname, created_at) VALUES (1, 'v23@example.test', 'V23', $NOW)",
            "tasks (account_id, id, title, start_date, task_type, time_mode, preferred_time, duration_minutes, " +
                "anchored, priority, energy, rest_after_minutes, repeat_kind, cancel_near_kind, auto_move_off, " +
                "if_not_done, is_private, created_at, updated_at) VALUES (1, 't', 'Task', '2026-12-15', 'OTHER', " +
                "'OPEN_FOR_DAY', 'ANY', 30, FALSE, 'NORMAL', 1, 0, 'NONE', 'FOLLOW_USER', FALSE, 'NOTHING', " +
                "FALSE, $NOW, $NOW)",
            "occurrences (account_id, id, task_id, repeat_date, planned_date, status, move_count, hand_placed, " +
                "not_moved, ignores_done_by, updated_at) VALUES (1, 'occ', 't', '2026-12-15', '2026-12-15', " +
                "'DONE', 0, FALSE, FALSE, FALSE, $NOW)",
        ).forEach { rows ->
            TestDatabase.connect().use { connection ->
                connection.createStatement().use { it.executeUpdate("INSERT INTO $rows") }
            }
        }

        migrateTo("latest")

        val stored = plans.occurrences(1).single()
        stored.status shouldBe OccurrenceStatus.DONE
        stored.beforeDone shouldBe null
        stored.takenBackAt shouldBe null
    }
}
