package app.stow.server.db

import app.stow.domain.MissedTasks
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.SessionTestSupport.query
import app.stow.server.testing.TestDatabase
import io.kotest.matchers.shouldBe
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 003 T-45 (AC-41a): the migration after V24, for the setting for missed
 * tasks. "Users who already have settings get the default choice, and a wait of
 * exactly 60 minutes (the old default) becomes 30."
 * The name of its column is left to the implementer.
 */
class MissedTasksMigrationTest {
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

    private fun insert(rows: String) {
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { it.executeUpdate("INSERT INTO $rows") }
        }
    }

    /** Version 24 with one account for each of [waits], by account id, whose settings are their change no. 1. */
    private fun accountsWith(waits: Map<Long, Int>) {
        migrateTo("24")
        val hours = """{"start":"08:00","end":"22:00"}"""
        waits.forEach { (id, wait) ->
            insert("accounts (id, email, nickname, created_at) VALUES ($id, 'v24-$id@example.test', 'V24', $NOW)")
            insert(
                "plan_settings (account_id, time_zone, grace_period_minutes, look_ahead_days, auto_move, " +
                    "cancel_near_next_repeat_days, ask_after_moves, late_marking_days, times_of_day, waking_hours, " +
                    "day_limits, busy_blocks, updated_at) " +
                    "VALUES ($id, 'Europe/Copenhagen', $wait, 14, TRUE, 2, 3, 7, " +
                    "'{\"morning\":$hours,\"afternoon\":$hours,\"evening\":$hours}', '{\"MONDAY\":$hours}', " +
                    "'{\"MONDAY\":{\"energy\":8,\"tasks\":6}}', '[]', $NOW)",
            )
            insert(
                "change_log (account_id, seq, entity_kind, entity_id, deleted, changed_at) " +
                    "VALUES ($id, 1, 'SETTINGS', 'settings', FALSE, $NOW)",
            )
        }
    }

    @Test
    fun `AC-41a users with settings get the default choice and only a wait of exactly 60 minutes becomes 30`() {
        val waits = mapOf(1L to 60, 2L to 45, 3L to 0, 4L to 30, 5L to 59, 6L to 61, 7L to 120, 8L to 60)
        accountsWith(waits)

        migrateTo("latest")

        waits.forEach { (id, wait) ->
            val stored = checkNotNull(plans.settings(id))
            stored.missedTasks shouldBe MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY
            stored.gracePeriodMinutes shouldBe (if (wait == 60) 30 else wait)
            stored.lookAheadDays shouldBe 14
        }
    }

    @Test
    fun `AC-41a AC-19 the phone of a user whose wait became 30 is told with its next sync`() {
        // It keeps 60 otherwise, and sends that back with the next setting changed on it.
        accountsWith(mapOf(1L to 60))

        migrateTo("latest")

        val later =
            query("SELECT entity_kind, entity_id, deleted FROM change_log WHERE account_id = ? AND seq > 1", 1L) {
                Triple(it.getString(1), it.getString(2), it.getBoolean(3))
            }
        later shouldBe listOf(Triple("SETTINGS", "settings", false))
    }
}
