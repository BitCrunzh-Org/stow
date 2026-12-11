package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.api.TaskDto
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.planner.Planner
import app.stow.planner.Slot
import app.stow.server.config.ServerConfig
import app.stow.server.db.Migrations
import app.stow.server.module
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.FakeMailer
import app.stow.server.testing.MutableClock
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plannerInput
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.PlanTestSupport.withoutId
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import app.stow.server.testing.TestEnv
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlinx.datetime.LocalDateTime
import org.junit.jupiter.api.BeforeAll
import java.time.Instant
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-7 (AC-17; design §3, §5): after each batch of accepted actions the server
 * runs the slice 001 planner for that user, with "now" from the server clock
 * in the user's time zone (a plan setting), and stores the occurrences, the
 * moves with their reason and who made them, and the signals.
 *
 * Expected outcomes come from the shared planner (`Planner.replan`) run on
 * the stored plan, so these tests pin what the server does with the planner,
 * not the planner's rules again.
 *
 * Contract assumed here (for the implementer):
 * - Adding a task stores its occurrences in the look-ahead window, each
 *   Planned on the day its repeat rule gives, at the task's time, unmoved.
 *   (A daily task has one for every day from today to at least today +
 *   look-ahead − 1; the last day is not pinned.)
 * - Planner moves are stored with actor `PLANNER`, the planner's reason and
 *   target, and `madeAt` = the server clock at the batch.
 * - Signals are stored as `SignalDto`s.
 *
 * Scenarios: "D" is Tuesday 15 December 2026; times are the user's.
 */
class ReplanAfterBatchTest {
    companion object {
        @BeforeAll
        @JvmStatic
        fun startTestDatabase() {
            TestDatabase.target
        }
    }

    private val clock = MutableClock(at(D, time(9)))
    private val plan = settings()

    private data class User(
        val token: String,
        val id: Long,
    )

    @BeforeTest
    fun freshDatabase() {
        TestDatabase.dropAllTables()
        Migrations.migrate(TestDatabase.dataSource())
    }

    private fun withServer(block: suspend ApplicationTestBuilder.() -> Unit) =
        testApplication {
            environment { config = MapApplicationConfig() }
            application {
                // No scheduler thread: here re-planning only follows action batches (T-10).
                module(ServerConfig.fromEnv(TestEnv.forTestDatabase()), clock, FakeMailer(), jobsPollingInterval = null)
            }
            block()
        }

    private suspend fun ApplicationTestBuilder.signedIn(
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

    private fun slotOf(occurrence: OccurrenceDto) = Slot(occurrence.date, occurrence.time)

    // ---- Stored occurrences ----

    @Test
    fun `AC-17 adding a task stores its occurrence, Planned and unmoved on its day at its time`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2), time = time(15)))

            occurrencesOf(alice.id, "t1").map { it.copy(id = "") } shouldContainExactly
                listOf(
                    OccurrenceDto(
                        id = "",
                        taskId = "t1",
                        repeatDate = day(2),
                        date = day(2),
                        time = time(15),
                        status = PLANNED,
                        moveCount = 0,
                        handPlaced = false,
                        waitingSince = null,
                        notMoved = false,
                        postponedTo = null,
                    ),
                )
        }

    @Test
    fun `AC-17 a daily task gets a Planned occurrence for each day of the look-ahead window from today`() =
        withServer {
            val alice = signedIn(plan, planTask("daily", time = time(20), repeat = RepeatRuleDto.Daily))

            val stored = occurrencesOf(alice.id, "daily")
            val expectedDays = (0 until plan.lookAheadDays).map(::day)
            stored.map { it.repeatDate }.toSet().containsAll(expectedDays) shouldBe true
            stored.filter { it.repeatDate in expectedDays }.forEach { occurrence ->
                withClue(occurrence.repeatDate) {
                    (occurrence.date to occurrence.time) shouldBe (occurrence.repeatDate to time(20))
                    occurrence.status shouldBe PLANNED
                }
            }
            withClue("none before today") { stored.none { it.repeatDate < D } shouldBe true }
        }

    // ---- Re-planning with the server clock ----

    @Test
    fun `AC-17 within the grace period after a fixed time nothing moves`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            clock.setTo(at(D, time(10, 30)))

            tick(alice.token, plan)

            slotOf(occurrence(alice.id, "t1", D)) shouldBe Slot(D, time(10))
            plans.moves(alice.id).shouldBeEmpty()
        }

    @Test
    fun `AC-17 a movable task whose time passed by the grace period is re-planned as the planner says`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            val now = at(D, time(11, 30))
            clock.setTo(now)
            val expected = Planner.replan(plannerInput(alice.id, now))
            val newSlot = expected.occurrences.single().let { Slot(it.date, it.time) }

            tick(alice.token, plan)

            withClue("the planner moves it") { newSlot shouldNotBe Slot(D, time(10)) }
            slotOf(occurrence(alice.id, "t1", D)) shouldBe newSlot
            movesOf(alice.id, "t1").map(::withoutId) shouldContainExactly
                listOf(
                    MoveDto(
                        id = 0,
                        taskId = "t1",
                        fromDate = D,
                        fromTime = time(10),
                        to = MoveTargetDto.Slot(newSlot.date, newSlot.time),
                        reason = MoveReasonDto.Automatic,
                        actor = ActorDto.PLANNER,
                        madeAt = kotlinInstant(now),
                    ),
                )
            expected.moves shouldHaveSize 1
        }

    @Test
    fun `AC-17 a task open for the day stays until the user's day ends, then is re-planned as the planner says`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            clock.setTo(at(D, time(21, 30)))
            tick(alice.token, plan)
            withClue("21:30, the day has not ended") { plans.moves(alice.id).shouldBeEmpty() }

            val now = at(D, time(22, 30))
            clock.setTo(now)
            val expected = Planner.replan(plannerInput(alice.id, now)).occurrences.single()
            tick(alice.token, plan)

            val stored = occurrence(alice.id, "t1", D)
            slotOf(stored) shouldBe Slot(expected.date, expected.time)
            stored.date shouldBeGreaterThan D
            val move = movesOf(alice.id, "t1").single()
            move.reason shouldBe MoveReasonDto.Automatic
            move.actor shouldBe ActorDto.PLANNER
            (move.fromDate to move.fromTime) shouldBe (D to null)
        }

    @Test
    fun `AC-17 the planner runs after a batch even when the batch only adds a task`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            clock.setTo(at(D, time(12)))

            postActions(alice.token, add("c1", planTask("t2", date = day(3)))).results() shouldContainExactly
                listOf(applied("c1"))

            movesOf(alice.id, "t1").single().reason shouldBe MoveReasonDto.Automatic
            occurrence(alice.id, "t2", day(3)).status shouldBe PLANNED
        }

    // ---- The user's time zone ----

    @Test
    fun `AC-17 "now" is taken in the user's time zone, not in UTC or the server's zone`() =
        withServer {
            clock.setTo(Instant.parse("2026-12-15T12:00:00Z"))
            val newYork = settings(timeZone = "America/New_York")
            val copenhagen = settings(timeZone = "Europe/Copenhagen")
            val alice = signedIn(newYork, planTask("t1"))
            val bob = signedIn(copenhagen, planTask("t1"), email = "bob@example.test")

            // 02:00 UTC on D+1 is 21:00 on D in New York and 03:00 on D+1 in Copenhagen.
            clock.setTo(Instant.parse("2026-12-16T02:00:00Z"))
            tick(alice.token, newYork)
            tick(bob.token, copenhagen)

            withClue("New York: D has not ended yet") {
                occurrence(alice.id, "t1", D).date shouldBe D
                plans.moves(alice.id).shouldBeEmpty()
            }
            withClue("Copenhagen: D has ended") {
                occurrence(bob.id, "t1", D).date shouldBeGreaterThan D
                movesOf(bob.id, "t1").single().reason shouldBe MoveReasonDto.Automatic
            }

            // 03:30 UTC is 22:30 on D in New York: now D has ended there too.
            clock.setTo(Instant.parse("2026-12-16T03:30:00Z"))
            tick(alice.token, newYork)
            occurrence(alice.id, "t1", D).date shouldBeGreaterThan D
        }

    @Test
    fun `AC-17 changing the time zone through the settings action changes the user's "now"`() =
        withServer {
            clock.setTo(Instant.parse("2026-12-15T12:00:00Z"))
            val copenhagen = settings(timeZone = "Europe/Copenhagen")
            val alice = signedIn(copenhagen, planTask("t1"))
            clock.setTo(Instant.parse("2026-12-16T02:00:00Z"))

            postActions(
                alice.token,
                Action.UpdatePlanSettings("c1", settings(timeZone = "America/New_York")),
            ).results() shouldContainExactly listOf(applied("c1"))

            withClue("21:00 on D in New York: the day has not ended") {
                occurrence(alice.id, "t1", D).date shouldBe D
                plans.moves(alice.id).shouldBeEmpty()
            }
        }

    // ---- Waiting list, expiry and signals ----

    @Test
    fun `AC-17 a task with no room goes to the waiting list, and the move and the signal are stored`() =
        withServer {
            val full = settings(energyPerDay = 10, busy = busyAllDayEnergy(10))
            val alice = signedIn(full, planTask("b"))
            val now = at(D, time(22, 30))
            clock.setTo(now)

            tick(alice.token, full)

            val b = occurrence(alice.id, "b", D)
            b.status shouldBe WAITING
            b.waitingSince shouldBe LocalDateTime(D, time(22, 30))
            val move = movesOf(alice.id, "b").single()
            move.to shouldBe MoveTargetDto.Waiting
            move.reason shouldBe MoveReasonDto.Automatic
            move.actor shouldBe ActorDto.PLANNER
            move.madeAt shouldBe kotlinInstant(now)
            plans.signals(alice.id) shouldContain SignalDto(SignalKindDto.ENTERED_WAITING_LIST, "b", D)
        }

    @Test
    fun `AC-17 a task not done when its Done by day ends expires, and the move and the signal are stored`() =
        withServer {
            val alice = signedIn(plan, planTask("e", doneBy = D))
            clock.setTo(at(D, time(22, 30)))

            tick(alice.token, plan)

            occurrence(alice.id, "e", D).status shouldBe EXPIRED
            val move = movesOf(alice.id, "e").single()
            move.to shouldBe MoveTargetDto.Expired
            move.reason shouldBe MoveReasonDto.DoneByPassed
            move.actor shouldBe ActorDto.PLANNER
            plans.signals(alice.id) shouldContain SignalDto(SignalKindDto.EXPIRED, "e", D)
        }

    @Test
    fun `AC-17 a planner run with nothing due stores no moves and no signals`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(15)), planTask("t2", date = day(2)))
            clock.setTo(at(D, time(12)))

            tick(alice.token, plan)
            tick(alice.token, plan)

            plans.moves(alice.id).shouldBeEmpty()
            plans.signals(alice.id).shouldBeEmpty()
        }
}
