package app.stow.server.db

import app.stow.api.Action
import app.stow.api.CheckInDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.StowJson
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.server.config.ServerConfig
import app.stow.server.module
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.LocalDate
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import java.sql.Connection
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 004 T-3 (spec 004 AC-17 to AC-20; plan 004 "Server": "`check_ins`
 * table keyed by account, kind, task, date"; OQ-2 decided: end-of-day answers
 * on the server, user only): migration V8 creates the `check_ins` table and
 * changes no table that existed before it. No check-in is written for
 * accounts that existed before V8; such an account has none and can answer
 * after it.
 *
 * The plan names `V7__reminder_settings_and_checkins.sql` for both parts; T-2
 * shipped `V7__reminder_settings.sql`, so T-3's script is version 8 and its
 * name must start with `V8__check_ins`. Column design is left to the
 * implementer, except that a check-in holds only ids, a date, enums and
 * timestamps (design §8: no task text), so no column is free text.
 * `ExposedTablesTest` checks that the Exposed table maps every column, and
 * `MigrationsTest` the InnoDB, `utf8mb4` and `DATETIME(6)` rules.
 *
 * Every test starts from an empty test database. "Before" is Flyway at
 * target 7, "after" is target 8. Rows stored at V7 are read through the
 * server only after migrating to the latest version.
 */
class CheckInsMigrationTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val LOCATION = "classpath:db/migration"
        private const val TABLE = "check_ins"
        private const val EMAIL = "v7@example.test"

        /** Longest `VARCHAR` a check-in needs: a task id (64, as in `tasks.id`). */
        private const val LONGEST_CODE = 64
    }

    private val clock = Clock.fixed(Instant.parse("2026-12-22T08:00:00Z"), ZoneOffset.UTC)

    @BeforeTest
    fun emptyTheTestDatabase() {
        TestDatabase.dropAllTables()
    }

    private fun migrateTo(version: String?) {
        Flyway
            .configure()
            .dataSource(TestDatabase.dataSource())
            .locations(LOCATION)
            .apply { if (version != null) target(version) }
            .load()
            .migrate()
    }

    /** Migrates to the latest version, so the current stores can read the rows stored at an older one. */
    private fun migrateToLatest() = migrateTo(null)

    private fun tableNames(): List<String> =
        SessionTestSupport.query(
            "SELECT TABLE_NAME FROM information_schema.TABLES WHERE TABLE_SCHEMA = DATABASE() " +
                "AND TABLE_TYPE = 'BASE TABLE' AND TABLE_NAME <> 'flyway_schema_history'",
        ) { it.getString(1) }

    private fun tablesOtherThanCheckIns(): Map<String, String> =
        TestDatabase.connect().use { connection ->
            tableNames()
                .filter { it != TABLE }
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

    private data class Column(
        val name: String,
        val type: String,
        val length: Long?,
    )

    private fun columns(): List<Column> =
        SessionTestSupport.query(
            "SELECT COLUMN_NAME, DATA_TYPE, CHARACTER_MAXIMUM_LENGTH FROM information_schema.COLUMNS " +
                "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ?",
            TABLE,
        ) { Column(it.getString(1), it.getString(2).lowercase(), it.getObject(3)?.toString()?.toLong()) }

    private fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { config = MapApplicationConfig() }
            application {
                module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, FakeMailer(), jobsPollingInterval = null)
            }
            block()
        }

    // ---- The migration ----

    @Test
    fun `AC-20 migration V8 is the check-ins migration`() {
        migrateTo("8")

        val script =
            SessionTestSupport
                .query("SELECT script FROM flyway_schema_history WHERE success = 1 AND version = '8'") {
                    it.getString(1)
                }.single()
        script shouldStartWith "V8__check_ins"
    }

    @Test
    fun `AC-20 migration V8 creates the check-ins table`() {
        migrateTo("7")
        tableNames() shouldNotContain TABLE

        migrateTo("8")

        tableNames() shouldContain TABLE
    }

    @Test
    fun `AC-20 the check-ins table belongs to an account and is removed with it`() {
        migrateTo("8")

        val references =
            SessionTestSupport.query(
                "SELECT REFERENCED_TABLE_NAME, DELETE_RULE FROM information_schema.REFERENTIAL_CONSTRAINTS " +
                    "WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                TABLE,
            ) { "${it.getString(1)} ${it.getString(2)}" }
        references shouldContain "accounts CASCADE"
    }

    @Test
    fun `AC-19 the check-ins table has no column that can hold task text`() {
        migrateTo("8")

        val all = columns()
        withClue(all) {
            all.map { it.type }.forEach { type ->
                (type in setOf("text", "tinytext", "mediumtext", "longtext", "json", "blob", "longblob")) shouldBe
                    false
            }
            all.filter { it.type == "varchar" || it.type == "char" }.forEach { column ->
                withClue(column.name) { (column.length ?: 0L).toInt() shouldBeLessThanOrEqual LONGEST_CODE }
            }
            all.map { it.name.lowercase() } shouldNotContain "title"
            all.map { it.name.lowercase() } shouldNotContain "note"
        }
    }

    @Test
    fun `AC-20 migration V8 changes no table that existed before it`() {
        migrateTo("7")
        val before = tablesOtherThanCheckIns()

        migrateTo("8")

        tablesOtherThanCheckIns() shouldBe before
    }

    @Test
    fun `AC-20 migration V8 writes no check-ins for accounts that existed before it`() {
        migrateTo("7")
        storeAccountAtV7()

        migrateTo("8")

        SessionTestSupport.count(TABLE) shouldBe 0
    }

    // ---- Accounts that existed before V8 ----

    @Test
    fun `AC-20 an account that existed before V8 has no check-ins and keeps its reminder settings`() {
        migrateTo("7")
        val accountId = storeAccountAtV7()
        val daily = ReminderSettingsDto(followUp = FollowUpLevel.DAILY)
        storeReminderSettingsAtV7(accountId, daily)
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)

            val feed = snapshot(token).feed
            feed.checkIns.shouldBeEmpty()
            feed.reminderSettings shouldBe daily
        }
    }

    @Test
    fun `AC-19 an account that existed before V8 can store an end-of-day answer after it`() {
        migrateTo("7")
        storeAccountAtV7()
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)
            val day = LocalDate(2026, 12, 21)

            postActions(token, Action.AnswerCheckIn("c1", CheckInKind.DAY_FEELING, null, day, CheckInAnswer.LIGHTER))
                .results() shouldContainExactly listOf(applied("c1"))

            snapshot(token).feed.checkIns shouldContainExactly
                listOf(CheckInDto(CheckInKind.DAY_FEELING, null, day, CheckInAnswer.LIGHTER))
        }
    }

    // ---- New accounts ----

    @Test
    fun `AC-20 signing up writes no check-in`() {
        migrateToLatest()

        withServer {
            val token = signIn("new@example.test", clock)

            snapshot(token).feed.checkIns.shouldBeEmpty()
        }
        SessionTestSupport.count(TABLE) shouldBe 0
    }

    /** Inserts one account with plain SQL on the V7 schema; returns its id. */
    private fun storeAccountAtV7(): Long {
        val now = "2026-12-21 08:00:00.000000"
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate(
                    "INSERT INTO accounts (email, nickname, created_at) VALUES ('$EMAIL', 'V7', '$now')",
                )
            }
        }
        return SessionTestSupport
            .query("SELECT id FROM accounts WHERE email = '$EMAIL'") { it.getLong(1) }
            .single()
    }

    /** Inserts a reminder settings row with plain SQL on the V7 schema (account, JSON text, time). */
    private fun storeReminderSettingsAtV7(
        accountId: Long,
        settings: ReminderSettingsDto,
    ) {
        val json = StowJson.encodeToString(ReminderSettingsDto.serializer(), settings)
        TestDatabase.connect().use { connection ->
            connection
                .prepareStatement("INSERT INTO reminder_settings (account_id, settings, updated_at) VALUES (?, ?, ?)")
                .use { statement ->
                    statement.setLong(1, accountId)
                    statement.setString(2, json)
                    statement.setString(3, "2026-12-21 08:00:00.000000")
                    statement.executeUpdate()
                }
        }
    }
}
