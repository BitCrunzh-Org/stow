package app.stow.server.jobs

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TimeRangeDto
import app.stow.domain.OccurrenceStatus.MISSED
import app.stow.planner.Planner
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changeLogSeqs
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.isEmpty
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plannerInput
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.PlanTestSupport.withoutId
import app.stow.server.testing.ReplanJobsServerTest
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.datetime.DayOfWeek
import java.time.Duration
import java.time.Instant
import kotlin.test.Test

/**
 * T-10 (AC-22): the server re-plans a user on its own when a fixed-time
 * occurrence passes its grace period and when the user's day ends, both in
 * the user's time zone, and the result shows up in the change feed.
 *
 * These tests drive the jobs seam ([ReplanJobs], contract on
 * [ReplanJobsServerTest]) with the test clock, with no scheduler thread
 * running, so nothing waits on wall-clock time. Expected outcomes come from
 * the shared planner run on the stored plan, as in `ReplanAfterBatchTest`.
 */
class ReplanJobsTest : ReplanJobsServerTest() {
    /** The 30 minutes a task here takes and the grace period of 30. */
    private val durationAndGrace: Duration = Duration.ofMinutes(60)

    private fun slotOf(occurrence: OccurrenceDto) = occurrence.date to occurrence.time

    private fun runDueAt(instant: Instant) {
        clock.setTo(instant)
        jobs.runDue()
    }

    // ---- Grace period ----

    @Test
    fun `AC-22 a fixed-time task's re-plan is scheduled after its duration and grace period in the user's zone`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))

            jobs.nextRunFor(alice.id) shouldBe at(D, time(11))
        }

    @Test
    fun `AC-22 one minute before the grace period ends the due jobs move nothing and write no change`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            val seqs = changeLogSeqs(alice.id)

            runDueAt(at(D, time(10, 59)))

            slotOf(occurrence(alice.id, "t1", D)) shouldBe (D to time(10))
            plans.moves(alice.id).shouldBeEmpty()
            changeLogSeqs(alice.id) shouldBe seqs
        }

    @Test
    fun `AC-22 when the grace period ends the server re-plans the user as the planner says, with no client action`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            val now = at(D, time(11))
            clock.setTo(now)
            val expected = Planner.replan(plannerInput(alice.id, now)).occurrences.single()
            withClue("the planner moves it") { (expected.date to expected.time) shouldNotBe (D to time(10)) }

            jobs.runDue()

            slotOf(occurrence(alice.id, "t1", D)) shouldBe (expected.date to expected.time)
            movesOf(alice.id, "t1").map(::withoutId) shouldContainExactly
                listOf(
                    MoveDto(
                        id = 0,
                        taskId = "t1",
                        fromDate = D,
                        fromTime = time(10),
                        to = MoveTargetDto.Slot(expected.date, expected.time),
                        reason = MoveReasonDto.Automatic,
                        actor = ActorDto.PLANNER,
                        madeAt = kotlinInstant(now),
                    ),
                )
        }

    @Test
    fun `AC-22 the scheduled re-plan shows up in the change feed after the client's cursor`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            val before = snapshot(alice.token)

            runDueAt(at(D, time(11)))

            val after = changesSince(alice.token, before.cursor)
            after.feed.cursor shouldBeGreaterThan before.feed.cursor
            after.feed.occurrences shouldContain occurrence(alice.id, "t1", D)
            after.feed.moves shouldContainExactly plans.moves(alice.id)
            after.feed.moves.shouldNotBeEmpty()
        }

    @Test
    fun `AC-22 a postponed reminder moves the grace re-plan to the grace period after the postponed time`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            clock.setTo(at(D, time(10)))
            postActions(alice.token, Action.PostponeReminder("p1", "t1", D, 30)).results() shouldContainExactly
                listOf(applied("p1"))
            val postponedTo = occurrence(alice.id, "t1", D).postponedTo.shouldNotBeNull()
            val graceEnd = at(D, postponedTo) + durationAndGrace

            jobs.nextRunFor(alice.id) shouldBe graceEnd

            runDueAt(at(D, time(11)))
            withClue("11:00, the grace period after the postponed time has not ended") {
                movesOf(alice.id, "t1").shouldBeEmpty()
            }

            runDueAt(graceEnd)
            movesOf(alice.id, "t1") shouldHaveSize 1
        }

    @Test
    fun `AC-22 a re-plan that fell due while the server was down runs at the next check with the current time`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            val late = at(D, time(13))

            runDueAt(late)

            val move = movesOf(alice.id, "t1").single()
            move.madeAt shouldBe kotlinInstant(late)
            move.actor shouldBe ActorDto.PLANNER
        }

    // ---- End of the day ----

    @Test
    fun `AC-22 the end-of-day re-plan is scheduled when that weekday's waking hours end in the user's zone`() =
        withServer {
            // D is a Tuesday; on Tuesdays this user's day ends at 20:00.
            val shortTuesday = plan.copy(wakingHours = plan.wakingHours + (DayOfWeek.TUESDAY to tuesdayTo20))
            val alice = signedIn(shortTuesday, planTask("t1"))

            jobs.nextRunFor(alice.id) shouldBe at(D, time(20))
        }

    @Test
    fun `AC-22 a task open for the day is re-planned when that weekday's waking hours end`() =
        withServer {
            val shortTuesday = plan.copy(wakingHours = plan.wakingHours + (DayOfWeek.TUESDAY to tuesdayTo20))
            val alice = signedIn(shortTuesday, planTask("t1"))

            runDueAt(at(D, time(19, 59)))
            withClue("19:59, the day has not ended") { plans.moves(alice.id).shouldBeEmpty() }

            runDueAt(at(D, time(20)))
            occurrence(alice.id, "t1", D).date shouldBeGreaterThan D
            movesOf(alice.id, "t1").single().reason shouldBe MoveReasonDto.Automatic
        }

    @Test
    fun `AC-22 when the user's day ends a task open for the day is re-planned as the planner says`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))

            runDueAt(at(D, time(21, 59)))
            withClue("21:59, the day has not ended") {
                occurrence(alice.id, "t1", D).date shouldBe D
                plans.moves(alice.id).shouldBeEmpty()
            }

            val now = at(D, time(22))
            clock.setTo(now)
            val expected = Planner.replan(plannerInput(alice.id, now)).occurrences.single()
            jobs.runDue()

            slotOf(occurrence(alice.id, "t1", D)) shouldBe (expected.date to expected.time)
            val move = movesOf(alice.id, "t1").single()
            (move.fromDate to move.fromTime) shouldBe (D to null)
            move.reason shouldBe MoveReasonDto.Automatic
            move.actor shouldBe ActorDto.PLANNER
            move.madeAt shouldBe kotlinInstant(now)
        }

    @Test
    fun `AC-22 once the user's day has ended the next end-of-day re-plan is the next day's`() =
        withServer {
            val alice = signedIn(plan, planTask("later", date = day(3)))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(22))

            runDueAt(at(D, time(22)))

            jobs.nextRunFor(alice.id) shouldBe at(day(1), time(22))
        }

    // ---- Each user in their own time zone ----

    @Test
    fun `AC-22 two users in different zones get their grace re-plans at their own local times`() =
        withServer {
            val newYork = settings(timeZone = NEW_YORK)
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            val bob = signedIn(newYork, planTask("t1", time = time(10)), email = "bob@example.test")

            jobs.nextRunFor(alice.id) shouldBe at(D, time(11))
            jobs.nextRunFor(bob.id) shouldBe at(D, time(11), NEW_YORK)

            runDueAt(at(D, time(11)))
            withClue("11:00 in Copenhagen is 05:00 in New York") {
                movesOf(alice.id, "t1") shouldHaveSize 1
                movesOf(bob.id, "t1").shouldBeEmpty()
            }

            val newYorkGraceEnd = at(D, time(11), NEW_YORK)
            runDueAt(newYorkGraceEnd)
            movesOf(bob.id, "t1").single().madeAt shouldBe kotlinInstant(newYorkGraceEnd)
            withClue("Alice's task moved to later today at 11:00 and is missed again by 17:00 in Copenhagen") {
                movesOf(alice.id, "t1").map { it.madeAt } shouldContainExactly
                    listOf(kotlinInstant(at(D, time(11))), kotlinInstant(newYorkGraceEnd))
            }
        }

    @Test
    fun `AC-22 two users in different zones get their end-of-day re-plans when their own day ends`() =
        withServer {
            val newYork = settings(timeZone = NEW_YORK)
            val alice = signedIn(plan, planTask("t1"))
            val bob = signedIn(newYork, planTask("t1"), email = "bob@example.test")

            jobs.nextRunFor(alice.id) shouldBe at(D, time(22))
            jobs.nextRunFor(bob.id) shouldBe at(D, time(22), NEW_YORK)

            runDueAt(at(D, time(22)))
            withClue("22:00 in Copenhagen is 16:00 in New York") {
                occurrence(alice.id, "t1", D).date shouldBeGreaterThan D
                occurrence(bob.id, "t1", D).date shouldBe D
                plans.moves(bob.id).shouldBeEmpty()
            }

            runDueAt(at(D, time(22), NEW_YORK))
            occurrence(bob.id, "t1", D).date shouldBeGreaterThan D
        }

    // ---- Anchored tasks (AC-18) ----

    @Test
    fun `AC-22 AC-18 the scheduled re-plans never move an Anchored occurrence`() =
        withServer {
            val alice =
                signedIn(
                    plan,
                    planTask("med", time = time(10), anchored = true, repeat = RepeatRuleDto.Daily),
                    planTask("x", anchored = true),
                    planTask("m", time = time(10)),
                )
            val anchoredBefore = (occurrencesOf(alice.id, "med") + occurrencesOf(alice.id, "x")).associateBy { it.id }

            listOf(at(D, time(11)), at(D, time(22)), at(day(1), time(11)), at(day(1), time(22))).forEach(::runDueAt)

            withClue("control: the movable task was re-planned") { movesOf(alice.id, "m").shouldNotBeEmpty() }
            (movesOf(alice.id, "med") + movesOf(alice.id, "x")).shouldBeEmpty()
            (occurrencesOf(alice.id, "med") + occurrencesOf(alice.id, "x")).forEach { now ->
                val before = anchoredBefore[now.id] ?: return@forEach
                withClue("${now.taskId} of ${now.repeatDate}") { slotOf(now) shouldBe slotOf(before) }
            }
            withClue("Anchored tasks become Missed at the end of their day") {
                occurrence(alice.id, "med", D).status shouldBe MISSED
                occurrence(alice.id, "x", D).status shouldBe MISSED
                occurrence(alice.id, "med", day(1)).status shouldBe MISSED
            }
        }

    // ---- Accounts without plan settings ----

    @Test
    fun `AC-22 an account without plan settings is skipped without error and others are still re-planned`() =
        withServer {
            val carolToken = signIn("carol@example.test", clock)
            postActions(carolToken, add("c1", planTask("t1", time = time(10)))).results() shouldContainExactly
                listOf(applied("c1"))
            val carol = accountIdOf("carol@example.test")
            val alice = signedIn(plan, planTask("t1", time = time(10)))

            jobs.nextRunFor(carol).shouldBeNull()
            runDueAt(at(D, time(11)))

            movesOf(alice.id, "t1") shouldHaveSize 1
            plans.moves(carol).shouldBeEmpty()
        }

    // ---- Rescheduling after actions ----

    @Test
    fun `AC-22 a fixed-time task added later gets its own grace re-plan`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(14)))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(15))

            clock.setTo(at(D, time(9)))
            postActions(alice.token, add("c1", planTask("t2", time = time(9, 30)))).results() shouldContainExactly
                listOf(applied("c1"))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(10, 30))

            runDueAt(at(D, time(10, 30)))
            movesOf(alice.id, "t2") shouldHaveSize 1
            movesOf(alice.id, "t1").shouldBeEmpty()
        }

    @Test
    fun `AC-22 marking the only fixed-time task done leaves only the end of the day scheduled`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))
            clock.setTo(at(D, time(10, 15)))

            postActions(alice.token, Action.MarkDone("d1", "t1", D)).results() shouldContainExactly
                listOf(applied("d1"))

            jobs.nextRunFor(alice.id) shouldBe at(D, time(22))
        }

    @Test
    fun `AC-22 a new time zone sent through the settings action reschedules the jobs in that zone`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)))

            postActions(alice.token, Action.UpdatePlanSettings("s1", settings(timeZone = NEW_YORK)))
                .results() shouldContainExactly listOf(applied("s1"))

            jobs.nextRunFor(alice.id) shouldBe at(D, time(11), NEW_YORK)
        }

    // ---- Kept in the database, run once ----

    @Test
    fun `AC-22 the schedule is kept in the database, so after a restart a pending re-plan still runs`() {
        var alice: User? = null
        withServer { alice = signedIn(plan, planTask("t1", time = time(10))) }
        val id = checkNotNull(alice).id

        // A new jobs instance after the server stopped, as after a restart.
        val restarted = ReplanJobs(TestDatabase.dataSource(), clock)
        restarted.nextRunFor(id) shouldBe at(D, time(11))
        clock.setTo(at(D, time(11)))
        restarted.runDue()

        movesOf(id, "t1") shouldHaveSize 1
    }

    @Test
    fun `AC-22 running the due jobs twice at the same time changes nothing the second time`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)), planTask("t2"))
            runDueAt(at(D, time(22)))
            val occurrences = plans.occurrences(alice.id).toSet()
            val moves = plans.moves(alice.id)
            val seqs = changeLogSeqs(alice.id)
            val cursor = snapshot(alice.token).cursor
            withClue("precondition: the first run moved something") { moves.shouldNotBeEmpty() }

            jobs.runDue()

            plans.occurrences(alice.id).toSet() shouldBe occurrences
            plans.moves(alice.id) shouldBe moves
            changeLogSeqs(alice.id) shouldBe seqs
            changesSince(alice.token, cursor).feed.isEmpty() shouldBe true
        }

    @Test
    fun `AC-22 after a re-plan has run the account's next run is later than now`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", time = time(10)), planTask("t2"))
            val now = at(D, time(11))

            runDueAt(now)

            jobs.nextRunFor(alice.id).shouldNotBeNull() shouldBeGreaterThan now
        }

    // ---- Privacy (design §8.5, §8.6) ----

    @Test
    fun `AC-22 the scheduled re-plans keep task text and email addresses out of the logs and the job table`() =
        withServer {
            val alice =
                signedIn(
                    plan,
                    planTask("t1", time = time(10), title = TITLE_MARKER, note = NOTE_MARKER),
                    planTask("t2", title = TITLE_MARKER, note = NOTE_MARKER),
                    email = EMAIL_MARKER,
                )

            val logs =
                LogCapture().use { capture ->
                    runDueAt(at(D, time(11)))
                    runDueAt(at(D, time(22)))
                    capture.text()
                }

            withClue("precondition: the jobs re-planned the user") { plans.moves(alice.id).shouldNotBeEmpty() }
            listOf(TITLE_MARKER, NOTE_MARKER, EMAIL_MARKER).forEach { marker ->
                logs shouldNotContain marker
                schedulerTableText() shouldNotContain marker
            }
        }

    private companion object {
        const val NEW_YORK = "America/New_York"
        const val TITLE_MARKER = "Title-Marker-Zq81"
        const val NOTE_MARKER = "Note-Marker-Hv27"
        const val EMAIL_MARKER = "privacy-marker-x5@example.test"
        val tuesdayTo20 = TimeRangeDto(time(8), time(20))
    }
}
