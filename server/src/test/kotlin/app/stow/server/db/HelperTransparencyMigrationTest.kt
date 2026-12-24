package app.stow.server.db

import app.stow.api.StowJson
import app.stow.api.helper.SentAlertsResponse
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.MutableClock
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpMethod
import kotlinx.serialization.json.jsonObject
import org.flywaydb.core.Flyway
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Spec 005 T-19 (AC-12, AC-40, AC-41): what migration V22 makes of the rows there are, seen through the user's routes.
 *
 * Contract assumed here (for the implementer), beyond `HelperTransparencyServerTest`:
 * - A task gets the nickname of the account that added it (`tasks.added_by_helper`).
 * - A move by a helper has no account. Each change by a helper is in `helper_activity` with their nickname (V16), and
 *   is stored there with a time a little before its moves. So a move gets the nickname of the account's latest entry
 *   that is not after it, and none when there is no such entry.
 * - An alert gets the nickname of its connection's helper, and none when the connection has ended.
 * - Nobody has been active yet.
 *
 * It adds nothing to the change log. A phone keeps the fields only from when it knows them, so the app version that
 * brings them must ask for the full plan once.
 */
class HelperTransparencyMigrationTest {
    private companion object {
        const val DAY = "2026-12-14"
        const val NOW = "'$DAY 18:00:00'"
    }

    private val clock = MutableClock(Instant.parse("2026-12-15T08:00:00Z"))

    @BeforeTest
    fun emptyTheTestDatabase() {
        TestDatabase.dropAllTables()
    }

    /** Alma (1) with her helper Bo (2) and, before him, Eva (3). */
    private fun storeAtV21() {
        Flyway
            .configure()
            .dataSource(TestDatabase.dataSource())
            .locations("classpath:db/migration")
            .target("21")
            .load()
            .migrate()
        val names = listOf("alma", "bo", "eva")
        val accounts = names.mapIndexed { i, name -> "(${i + 1}, '$name@example.test', '$name', $NOW)" }
        val tasks = listOf("own" to "NULL", "by-bo" to "2", "by-eva" to "3").map { (id, by) -> taskRow(id, by) }
        listOf(
            "accounts (id, email, nickname, created_at) VALUES ${accounts.joinToString()}",
            "helper_connections (id, account_id, helper_id, permissions, shown_permissions, waiting, " +
                "alerts_looked_at, alert_mail, alert_browser, alert_daily, quiet_start, quiet_end, ask_first, " +
                "created_at) VALUES (7, 1, 2, 'SEE_PLAN', 'SEE_PLAN', FALSE, $NOW, TRUE, TRUE, FALSE, '22:00', " +
                "'07:00', FALSE, $NOW)",
            "tasks (account_id, id, added_by_helper, title, start_date, task_type, time_mode, preferred_time, " +
                "duration_minutes, anchored, priority, energy, rest_after_minutes, repeat_kind, cancel_near_kind, " +
                "auto_move_off, if_not_done, is_private, created_at, updated_at) VALUES ${tasks.joinToString()}",
            "moves (account_id, task_id, from_date, to_kind, to_date, reason, actor, made_at) VALUES " +
                listOf(
                    moveRow("HELPER", "09:00:00"),
                    moveRow("HELPER", "10:00:00.000200"),
                    moveRow("USER", "10:30:00"),
                    moveRow("HELPER", "11:00:00.000200"),
                ).joinToString(),
            "helper_activity (account_id, kind, title, nickname, made_at) VALUES " +
                "(1, 'MOVED', 'Task', 'Eva then', '$DAY 10:00:00.000100'), " +
                "(1, 'MOVED', 'Task', 'Bo then', '$DAY 11:00:00.000100')",
            "helper_alerts (account_id, connection_id, kind, task_id, repeat_date, title, made_at) VALUES " +
                "(1, NULL, 'WAITING', 'own', '$DAY', 'Task', $NOW), (1, 7, 'WAITING', 'own', '$DAY', 'Task', $NOW)",
        ).forEach { insert(it) }
    }

    private fun taskRow(
        id: String,
        addedBy: String,
    ) = "(1, '$id', $addedBy, 'Task', '$DAY', 'OTHER', 'OPEN_FOR_DAY', 'ANY', 30, FALSE, 'NORMAL', 1, 0, 'NONE', " +
        "'FOLLOW_USER', FALSE, 'NOTHING', FALSE, $NOW, $NOW)"

    private fun moveRow(
        actor: String,
        time: String,
    ) = "(1, 'own', '$DAY', 'SLOT', '2026-12-16', 'BY_HAND', '$actor', '$DAY $time')"

    private fun insert(rows: String) {
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { it.executeUpdate("INSERT INTO $rows") }
        }
    }

    @Test
    fun `AC-40 AC-41 migration V22 names the helper on what there is as far as it can be known`() {
        storeAtV21()

        withServer(clock) {
            val alma = signIn("alma@example.test", clock, null)
            val feed = snapshot(alma).feed

            feed.tasks.associate { it.id to it.addedBy } shouldBe
                mapOf("by-bo" to "bo", "by-eva" to "eva", "own" to null)
            withClue("moves, oldest first") {
                feed.moves.map { it.movedBy } shouldBe listOf(null, "Eva then", null, "Bo then")
            }
            val sent = send(HttpMethod.Get, "/api/helpers/alerts", bearer = alma).bodyAsText()
            val alerts = StowJson.decodeFromString(SentAlertsResponse.serializer(), sent).alerts
            alerts.map { it.nickname } shouldBe listOf("bo", null)
            val helper = send(HttpMethod.Get, "/api/helpers", bearer = alma).json().getValue("helper").jsonObject
            ("lastActive" in helper) shouldBe false
        }
        SessionTestSupport
            .query("SELECT script FROM flyway_schema_history WHERE version = '22'") { it.getString(1) }
            .single() shouldStartWith "V22__helper"
    }
}
