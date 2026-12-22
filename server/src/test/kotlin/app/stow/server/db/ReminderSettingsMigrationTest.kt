package app.stow.server.db

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.StowJson
import app.stow.api.ViewSettingsDto
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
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
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.LocalTime
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeAll
import java.sql.Connection
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Slice 004 T-2 (spec 004 AC-3; plan 004 "Server": migration V7 part 1, a
 * "settings table like `view_settings`"): migration V7 creates the
 * `reminder_settings` table (one row per account) and changes no table that
 * existed before it. No row is written for accounts that existed before V7;
 * such an account reads the defaults, as does a new account.
 *
 * The script must be version 7 and its name must start with
 * `V7__reminder_settings` (the plan names `V7__reminder_settings_and_checkins.sql`
 * for parts 1 and 2 together; T-2 may ship `V7__reminder_settings.sql` and
 * T-3 its own later version, so only the prefix is pinned). Column design
 * is left to the implementer; `ExposedTablesTest` checks that the Exposed
 * table maps every column, and `MigrationsTest` the InnoDB, `utf8mb4` and
 * `DATETIME(6)` rules for every table.
 *
 * Every test starts from an empty test database. "Before" is Flyway at
 * target 6, "after" is target 7. Rows stored at V6 are read through the
 * server only after migrating to the latest version, as the stores select
 * every current column.
 *
 * Slice 004 T-4a (spec 004 AC-3, AC-4a; tasks T-4a "server migration V9"):
 * migration V9 (script name starting `V9__open_task_reminders`) brings
 * "remind me of tasks without a time" to `reminder_settings`. It changes no
 * other table, and reminder settings stored before it (at V8, without the
 * switch) read with the switch off and every other setting kept. How V9
 * stores the switch is left to the implementer; rows stored at V8 are read
 * through the server only after migrating to the latest version.
 */
class ReminderSettingsMigrationTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        private const val LOCATION = "classpath:db/migration"
        private const val TABLE = "reminder_settings"
        private const val EMAIL = "v6@example.test"

        /** Reminder settings as the V8 server wrote them, before the switch for tasks without a time. */
        private const val V8_SETTINGS_JSON =
            """{"bundleTime":"08:30","gentleRepeats":3,"showTitles":false,"sound":"VIBRATE",""" +
                """"anchoredThroughFocus":true,"followUp":"DAILY"}"""
    }

    private val clock = Clock.fixed(Instant.parse("2026-12-22T08:00:00Z"), ZoneOffset.UTC)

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

    private fun tablesOtherThanReminderSettings(): Map<String, String> =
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
    fun `AC-3 migration V7 is the reminder settings migration`() {
        migrateTo("7")

        val script =
            SessionTestSupport
                .query("SELECT script FROM flyway_schema_history WHERE success = 1 AND version = '7'") {
                    it.getString(1)
                }.single()
        script shouldStartWith "V7__reminder_settings"
    }

    @Test
    fun `AC-3 migration V7 creates the reminder settings table`() {
        migrateTo("6")
        tableNames() shouldNotContain TABLE

        migrateTo("7")

        tableNames() shouldContain TABLE
    }

    @Test
    fun `AC-3 the reminder settings table belongs to an account and is removed with it`() {
        migrateTo("7")

        val references =
            SessionTestSupport.query(
                "SELECT REFERENCED_TABLE_NAME, DELETE_RULE FROM information_schema.REFERENTIAL_CONSTRAINTS " +
                    "WHERE CONSTRAINT_SCHEMA = DATABASE() AND TABLE_NAME = ?",
                TABLE,
            ) { "${it.getString(1)} ${it.getString(2)}" }
        references shouldContain "accounts CASCADE"
    }

    @Test
    fun `AC-3 migration V7 changes no table that existed before it`() {
        migrateTo("6")
        val before = tablesOtherThanReminderSettings()

        migrateTo("7")

        tablesOtherThanReminderSettings() shouldBe before
    }

    @Test
    fun `AC-3 migration V7 writes no reminder settings for accounts that existed before it`() {
        migrateTo("6")
        storeAccountAtV6()

        migrateTo("7")

        SessionTestSupport.count(TABLE) shouldBe 0
    }

    // ---- Accounts that existed before V7 ----

    @Test
    fun `AC-3 an account that existed before V7 reads the default reminder settings`() {
        migrateTo("6")
        storeAccountAtV6()
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)

            snapshot(token).feed.reminderSettings shouldBe ReminderSettingsDto()
        }
    }

    @Test
    fun `AC-3 an account with view settings from before V7 keeps them and reads the default reminder settings`() {
        migrateTo("6")
        val accountId = storeAccountAtV6()
        val view = ViewSettingsDto(startView = AppViewDto.TODAY, calendarOn = false)
        storeViewSettingsAtV6(accountId, view)
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)

            val feed = snapshot(token).feed
            feed.viewSettings shouldBe view
            feed.reminderSettings shouldBe ReminderSettingsDto()
        }
    }

    @Test
    fun `AC-3 an account that existed before V7 can store reminder settings after it`() {
        migrateTo("6")
        storeAccountAtV6()
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)
            val changed = ReminderSettingsDto(gentleRepeats = 2, showTitles = false)

            postActions(token, Action.UpdateReminderSettings("r1", changed)).results() shouldBe listOf(applied("r1"))

            snapshot(token).feed.reminderSettings shouldBe changed
        }
    }

    // ---- New accounts ----

    @Test
    fun `AC-3 signing up writes no reminder settings row and the new account reads the defaults`() {
        migrateToLatest()

        withServer {
            val token = signIn("new@example.test", clock)

            snapshot(token).feed.reminderSettings shouldBe ReminderSettingsDto()
        }
        withClue("defaults are filled in when read, as for view settings") {
            SessionTestSupport.query("SELECT account_id FROM $TABLE") { it.getLong(1) }.shouldBeEmpty()
        }
    }

    // ---- Migration V9: reminders for tasks without a time (T-4a) ----

    @Test
    fun `AC-4a migration V9 is the migration for reminders of tasks without a time`() {
        migrateTo("9")

        val script =
            SessionTestSupport
                .query("SELECT script FROM flyway_schema_history WHERE success = 1 AND version = '9'") {
                    it.getString(1)
                }.single()
        script shouldStartWith "V9__open_task_reminders"
    }

    @Test
    fun `AC-4a migration V9 changes no table other than reminder settings`() {
        migrateTo("8")
        val before = tablesOtherThanReminderSettings()

        migrateTo("9")

        tablesOtherThanReminderSettings() shouldBe before
    }

    @Test
    fun `AC-4a migration V9 keeps every reminder settings row stored before it`() {
        migrateTo("8")
        storeReminderSettingsAtV8(storeAccountAtV6(), V8_SETTINGS_JSON)

        migrateTo("9")

        SessionTestSupport.count(TABLE) shouldBe 1
    }

    @Test
    fun `AC-4a reminder settings stored before V9 read with reminders for tasks without a time off`() {
        migrateTo("8")
        storeReminderSettingsAtV8(storeAccountAtV6(), V8_SETTINGS_JSON)
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)

            snapshot(token).feed.reminderSettings shouldBe v8Settings
        }
    }

    @Test
    fun `AC-4a an account with no reminder settings before V9 reads them off`() {
        migrateTo("8")
        storeAccountAtV6()
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)

            snapshot(token).feed.reminderSettings?.openTaskReminders shouldBe false
        }
    }

    @Test
    fun `AC-4a reminder settings stored before V9 can turn on reminders for tasks without a time after it`() {
        migrateTo("8")
        storeReminderSettingsAtV8(storeAccountAtV6(), V8_SETTINGS_JSON)
        migrateToLatest()

        withServer {
            val token = signIn(EMAIL, clock, nickname = null)
            val on = v8Settings.copy(openTaskReminders = true)

            postActions(token, Action.UpdateReminderSettings("o1", on)).results() shouldBe listOf(applied("o1"))

            snapshot(token).feed.reminderSettings shouldBe on
        }
    }

    /** What the V8 server stored for [V8_SETTINGS_JSON]: every setting changed, no switch for tasks without a time. */
    private val v8Settings =
        ReminderSettingsDto(
            bundleTime = LocalTime(8, 30),
            gentleRepeats = 3,
            showTitles = false,
            sound = ReminderSound.VIBRATE,
            anchoredThroughFocus = true,
            followUp = FollowUpLevel.DAILY,
        )

    /** Inserts a reminder settings row with plain SQL on the V8 schema (V7 table: account, JSON text, time). */
    private fun storeReminderSettingsAtV8(
        accountId: Long,
        json: String,
    ) {
        TestDatabase.connect().use { connection ->
            connection
                .prepareStatement("INSERT INTO $TABLE (account_id, settings, updated_at) VALUES (?, ?, ?)")
                .use { statement ->
                    statement.setLong(1, accountId)
                    statement.setString(2, json)
                    statement.setString(3, "2026-12-21 08:00:00.000000")
                    statement.executeUpdate()
                }
        }
    }

    /** Inserts one account with plain SQL on the V6 schema (unchanged up to V8); returns its id. */
    private fun storeAccountAtV6(): Long {
        val now = "2026-12-21 08:00:00.000000"
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeUpdate(
                    "INSERT INTO accounts (email, nickname, created_at) VALUES ('$EMAIL', 'V6', '$now')",
                )
            }
        }
        return SessionTestSupport
            .query("SELECT id FROM accounts WHERE email = '$EMAIL'") { it.getLong(1) }
            .single()
    }

    /** Inserts a view settings row with plain SQL on the V6 schema (V5 table: account, JSON text, time). */
    private fun storeViewSettingsAtV6(
        accountId: Long,
        settings: ViewSettingsDto,
    ) {
        val json = StowJson.encodeToString(ViewSettingsDto.serializer(), settings)
        TestDatabase.connect().use { connection ->
            connection
                .prepareStatement("INSERT INTO view_settings (account_id, settings, updated_at) VALUES (?, ?, ?)")
                .use { statement ->
                    statement.setLong(1, accountId)
                    statement.setString(2, json)
                    statement.setString(3, "2026-12-21 08:00:00.000000")
                    statement.executeUpdate()
                }
        }
    }
}
