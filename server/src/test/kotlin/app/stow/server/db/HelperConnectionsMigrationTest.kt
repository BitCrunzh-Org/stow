package app.stow.server.db

import app.stow.api.StowJson
import app.stow.domain.helper.Permission
import app.stow.server.helper.HelperConnections
import app.stow.server.testing.HelperTestSupport.Companion.accessTo
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.MutableClock
import app.stow.server.testing.RequestLogSupport.withServer
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SessionTestSupport.utc
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldStartWith
import io.ktor.http.HttpMethod
import org.flywaydb.core.Flyway
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * Spec 005 T-7: what the migrations V13 (AC-11, permissions last shown to the
 * helper), V14 (AC-14 to AC-16, setup rights, pause and end notes), V18 (T-20,
 * AC-35, the last look for alerts), V20 (T-22, AC-37, alert settings) and V21
 * (T-16, AC-13, "Ask me first") do to a connection made before them.
 */
class HelperConnectionsMigrationTest {
    private val clock = MutableClock(Instant.parse("2026-12-15T08:00:00Z"))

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

    /** Stores a user (id 1) with a connected helper (id 2) on the V12 schema. */
    private fun storeConnectionAtV12() {
        migrateTo("12")
        val now = "'2026-12-14 18:00:00'"
        TestDatabase.connect().use { connection ->
            connection.createStatement().use {
                it.executeUpdate(
                    "INSERT INTO accounts (id, email, nickname, created_at) VALUES " +
                        "(1, 'alma@example.test', 'Alma', $now), (2, 'bo@example.test', 'Bo', $now)",
                )
                it.executeUpdate(
                    "INSERT INTO helper_connections (account_id, helper_id, permissions, waiting, created_at) " +
                        "VALUES (1, 2, 'SEE_PLAN,MARK', FALSE, $now)",
                )
            }
        }
    }

    @Test
    fun `AC-11 migration V13 takes the permissions of an existing connection as already shown`() {
        storeConnectionAtV12()

        migrateTo("13")

        val shown = SessionTestSupport.query("SELECT shown_permissions FROM helper_connections") { it.getString(1) }
        shown shouldContainExactly listOf("SEE_PLAN,MARK")
    }

    @Test
    fun `AC-15 an existing connection has no setup rights and no pause and no end note after V14`() {
        storeConnectionAtV12()

        migrateTo("14")

        SessionTestSupport
            .query("SELECT script FROM flyway_schema_history WHERE version = '14'") { it.getString(1) }
            .single() shouldStartWith "V14__helper"
        Migrations.migrate(TestDatabase.dataSource())
        val connection =
            HelperConnections(Database.connect(TestDatabase.dataSource()), clock).ofUser(1).shouldNotBeNull()
        connection.access shouldBe accessTo(setOf(Permission.SEE_PLAN, Permission.MARK))
        connection.changed shouldBe null
        SessionTestSupport.count("helper_end_notes") shouldBe 0
        val columns = SessionTestSupport.columnsOf("helper_end_notes")
        withClue("$columns") { columns.filter { "email" in it.lowercase() }.shouldBeEmpty() }
    }

    /** From when they were connected would give an alert for every dose never marked since. */
    @Test
    fun `AC-35 for an existing connection the last look for alerts was when migration V18 ran`() {
        storeConnectionAtV12()
        val before = utcNow()

        migrateTo("18")

        val lookedAt =
            SessionTestSupport.query("SELECT alerts_looked_at FROM helper_connections") { it.utc("alerts_looked_at") }
        withClue("$lookedAt") { (lookedAt.single() in before..utcNow()) shouldBe true }
        SessionTestSupport.count("helper_alerts") shouldBe 0
    }

    /** The server brings the schema from V19 up to date when it starts. */
    @Test
    fun `AC-37 an existing connection has the default alert settings after migration V20`() {
        storeConnectionAtV12()
        TestDatabase.connect().use { connection ->
            connection.createStatement().use {
                it.executeUpdate("UPDATE helper_connections SET permissions = 'SEE_PLAN,GET_ALERTS'")
            }
        }
        migrateTo("19")

        withServer(clock) {
            val answer = send(HttpMethod.Get, "/api/helper/plan", bearer = signIn("bo@example.test", clock, null))

            answer.json()["alertSettings"] shouldBe
                StowJson.parseToJsonElement(
                    """{"email": true, "browser": true, "daily": false, "quietStart": "22:00", "quietEnd": "07:00"}""",
                )
        }
    }

    @Test
    fun `AC-13 an existing connection has Ask me first off after migration V21`() {
        storeConnectionAtV12()
        migrateTo("20")

        withServer(clock) {
            val answer = send(HttpMethod.Get, "/api/helper/plan", bearer = signIn("bo@example.test", clock, null))

            answer.json()["askFirst"] shouldBe StowJson.parseToJsonElement("false")
        }
        SessionTestSupport
            .query("SELECT script FROM flyway_schema_history WHERE version = '21'") { it.getString(1) }
            .single() shouldStartWith "V21__helper"
    }

    /** The database's own clock, which a migration has. */
    private fun utcNow(): Instant = SessionTestSupport.query("SELECT UTC_TIMESTAMP(6) AS n") { it.utc("n") }.single()
}
