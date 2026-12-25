package app.stow.server.testing

import app.stow.api.Action
import app.stow.api.PlanSettingsDto
import app.stow.api.TaskDto
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.jobs.ReplanJobs
import app.stow.server.module
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.junit.jupiter.api.BeforeAll
import java.sql.Types
import java.time.Duration
import kotlin.test.BeforeTest
import kotlin.test.fail

/**
 * Base for the T-10 tests (AC-22; design §3; Tasks "When a task is
 * re-planned"; ADR-0005): scheduled re-planning without any client action.
 *
 * Scenarios are told in the user's time (Copenhagen unless a test says
 * otherwise, waking hours 08:00 to 22:00, "The same day" for missed tasks,
 * a grace period of 30 minutes after a task's 30); "D" is
 * Tuesday 15 December 2026 and "D+n" the days after it.
 *
 * Contract assumed here (for the implementer), package `app.stow.server.jobs`:
 *
 * - `class ReplanJobs(dataSource: javax.sql.DataSource, clock: java.time.Clock)`
 *   - `fun nextRunFor(accountId: Long): java.time.Instant?`: when the account's
 *     next scheduled re-plan is due, as kept in the database. Null for an
 *     account without plan settings. For an account with plan settings it is
 *     the earliest of
 *     - for each Planned occurrence of a movable fixed-time task that the
 *       setting for missed tasks re-plans the same day (`ReplanJobsMissedTasksTest`):
 *       its time (or its postponed time, if the reminder was postponed) plus its
 *       duration (as changed for this time) and the account's grace period, on its
 *       day, in the user's time zone, if that is still to come;
 *     - the end of the user's waking hours on the user's current day (the
 *       weekday's own end time), in the user's time zone, or, once that has
 *       passed, the next day's.
 *     Anchored fixed-time occurrences may or may not get a run of their own at
 *     their grace end (not pinned: it moves nothing either way).
 *   - `fun runDue()`: re-plans, at the clock's "now", every account whose next
 *     run is at or before now, exactly as after an action batch (AC-17: under
 *     the account row lock, planner moves stored with actor `PLANNER`, the
 *     planner's reason and `madeAt` = now, change-log rows written), then
 *     schedules each account's next run. A run that has nothing to change
 *     writes nothing, also no change-log rows. An account without plan
 *     settings is skipped without error.
 *   The jobs are kept in MariaDB, so any `ReplanJobs` on the same database
 *   (another instance, or the server after a restart) sees the same schedule.
 * - After every batch with an applied action (`ActionService`), the account's
 *   next run is scheduled again from the new plan (a new fixed-time task, a
 *   postpone, a Done, a new time zone all change it).
 * - `Application.module(config, clock, mailer, jobsPollingInterval: java.time.Duration? = <production default>)`:
 *   with an interval the server runs a db-scheduler instance that polls the
 *   database at that interval and runs the due re-plans with the injected
 *   [MutableClock] as its clock (db-scheduler `SchedulerBuilder.clock`), so a
 *   test moving the clock makes jobs due; it is stopped when the application
 *   stops. With `null` no scheduler thread runs, but jobs are still scheduled
 *   in the database; tests then drive [ReplanJobs.runDue] by hand.
 * - Flyway creates db-scheduler's job table `scheduled_tasks` (AC-3 rules).
 */
abstract class ReplanJobsServerTest {
    companion object {
        /** Starts the test database before any test runs (see `AuthLinkRouteTest`). */
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }

        /** A short polling interval for tests with a running scheduler. */
        val FAST_POLLING: Duration = Duration.ofMillis(100)

        /** How long a test waits for a running scheduler to do something. */
        val SCHEDULER_WAIT: Duration = Duration.ofSeconds(30)

        const val SCHEDULER_TABLE = "scheduled_tasks"
    }

    protected val clock = MutableClock(at(D, time(8)))
    protected val plan = settings()

    /** The jobs seam, on the test database, sharing the test's clock. */
    protected val jobs: ReplanJobs by lazy { ReplanJobs(TestDatabase.dataSource(), clock) }

    data class User(
        val token: String,
        val id: Long,
    )

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    /** The server; without [pollingInterval] no scheduler thread runs, so only [jobs] re-plans on a schedule. */
    protected fun withServer(
        pollingInterval: Duration? = null,
        block: suspend ApplicationTestBuilder.() -> Unit,
    ) = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            module(
                ServerConfig.fromEnv(TestEnv.forTestDatabase()),
                clock,
                FakeMailer(),
                jobsPollingInterval = pollingInterval,
            )
        }
        block()
    }

    /** Signs in [email], stores [settings] and adds [tasks] in one batch. */
    protected suspend fun ApplicationTestBuilder.signedIn(
        settings: PlanSettingsDto,
        vararg tasks: TaskDto,
        email: String = "alice@example.test",
    ): User {
        val token = signIn(email, clock)
        val actions =
            listOf(Action.UpdatePlanSettings("setup-settings", settings)) +
                tasks.mapIndexed { index, task -> add("setup-$index", task) }
        withClue("setup") {
            postActions(token, *actions.toTypedArray()).results() shouldContainExactly
                actions.map { applied(it.clientActionId) }
        }
        return User(token, accountIdOf(email))
    }

    /** Waits until [condition] holds, for a running scheduler; fails after [SCHEDULER_WAIT]. */
    protected fun awaitUntil(
        what: String,
        condition: () -> Boolean,
    ) {
        val deadline = System.nanoTime() + SCHEDULER_WAIT.toNanos()
        while (!condition()) {
            if (System.nanoTime() > deadline) fail("Timed out after $SCHEDULER_WAIT waiting until $what")
            Thread.sleep(POLL_MILLIS)
        }
    }

    /** Every value in db-scheduler's job table as text (binary columns decoded as UTF-8). */
    protected fun schedulerTableText(): String =
        TestDatabase.connect().use { connection ->
            connection.createStatement().use { statement ->
                statement.executeQuery("SELECT * FROM $SCHEDULER_TABLE").use { rows ->
                    val columns = rows.metaData.columnCount
                    buildString {
                        while (rows.next()) {
                            for (index in 1..columns) {
                                val value =
                                    if (rows.metaData.getColumnType(index) in BINARY_TYPES) {
                                        rows.getBytes(index)?.toString(Charsets.UTF_8)
                                    } else {
                                        rows.getString(index)
                                    }
                                append(value).append('|')
                            }
                            append('\n')
                        }
                    }
                }
            }
        }
}

private val BINARY_TYPES = setOf(Types.BLOB, Types.BINARY, Types.VARBINARY, Types.LONGVARBINARY)

private const val POLL_MILLIS = 25L
