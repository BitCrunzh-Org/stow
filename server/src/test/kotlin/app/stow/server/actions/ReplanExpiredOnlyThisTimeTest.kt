package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RepeatRuleDto
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.server.jobs.ReplanJobs
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.comparables.shouldBeLessThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import org.slf4j.LoggerFactory
import kotlin.test.Test

/**
 * T-7a (AC-15, AC-17; owner answer to #57): re-planning an expired task by
 * hand is "only this time". The re-planned occurrence ignores its Done by
 * date, so the planner places it after that date and never expires it again;
 * the task itself, and its later repeats, keep their Done by date.
 *
 * Scenarios and the base contract are described on [PlanServerTest]. "e" is a
 * movable task open on D with Done by D, which expires when D ends (22:30).
 *
 * Contract assumed here (for the implementer):
 * - `ReplanExpired` on an Expired occurrence is Applied. It leaves the
 *   task exactly as stored (`TaskStore.get` gives the same `TaskDto`,
 *   `doneBy` included) and marks only that occurrence as one that ignores
 *   the Done by date. How the mark is stored is not pinned, but it is kept
 *   in the database: the re-plan after the batch, re-plans after later
 *   batches and scheduled re-plans (`ReplanJobs.runDue`, which reads the
 *   plan from the database) all honour it.
 * - The marked occurrence is placed as if its task had no Done by date:
 *   Planned on today or later where it fits, otherwise Waiting. It never
 *   becomes Expired again while it is not done.
 * - Every other occurrence of the task keeps the Done by rules (AC-18a).
 */
class ReplanExpiredOnlyThisTimeTest : PlanServerTest() {
    /** Scheduled re-planning on the test database with the test's clock (T-10 contract, `ReplanJobsServerTest`). */
    private val jobs: ReplanJobs by lazy { ReplanJobs(TestDatabase.dataSource(), clock) }

    private val e = planTask("e", doneBy = D)

    @Test
    fun `AC-15 ReplanExpired on an expired task with room puts it in the plan from today on, after its Done by date`() =
        withServer {
            val alice = withEExpired()
            clock.setTo(at(day(1), time(9)))

            postActions(alice.token, Action.ReplanExpired("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "e", D)
            withClue("there is room on every day, so it is planned, not left waiting") {
                stored.status shouldBe PLANNED
            }
            stored.date shouldBeGreaterThanOrEqualTo day(1)
            stored.date shouldBeLessThanOrEqualTo day(1 + plan.lookAheadDays)
        }

    @Test
    fun `AC-15 ReplanExpired keeps the task's Done by date and every other field of the task`() =
        withServer {
            val alice = withEExpired()
            clock.setTo(at(day(1), time(9)))

            postActions(alice.token, Action.ReplanExpired("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))

            tasks.get(alice.id, "e") shouldBe e
            tasks.get(alice.id, "e")?.doneBy shouldBe D
        }

    @Test
    fun `AC-15 and AC-17 the re-planned task is not expired again by later batches on later days`() =
        withServer {
            val alice = withEExpired()
            clock.setTo(at(day(1), time(9)))
            postActions(alice.token, Action.ReplanExpired("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))

            for (n in 1..3) {
                for (hour in listOf(time(15), time(22, 30))) {
                    clock.setTo(at(day(n), hour))
                    tick(alice.token, plan)
                    withClue("after a batch on D+$n at $hour") { shouldBeBackInPlan(alice, today = day(n)) }
                }
            }
            tasks.get(alice.id, "e") shouldBe e
        }

    @Test
    fun `AC-15 and AC-17 the re-planned task is not expired again by scheduled re-plans on later days`() =
        withServer {
            val alice = withEExpired()
            clock.setTo(at(day(1), time(9)))
            postActions(alice.token, Action.ReplanExpired("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))

            for (n in 1..4) {
                clock.setTo(at(day(n), time(22, 30)))
                jobs.runDue()
                withClue("after the scheduled re-plan at the end of D+$n") { shouldBeBackInPlan(alice, today = day(n)) }
            }
            withClue("it was re-planned as a missed task, not expired") {
                movesOf(alice.id, "e").last().to.shouldBeInstanceOf<MoveTargetDto.Slot>()
            }
            tasks.get(alice.id, "e") shouldBe e
        }

    @Test
    fun `AC-15 a re-planned task that finds no room waits, does not expire again, and is placed when room appears`() =
        withServer {
            // Every day is full of busy-time energy except D+1, which the Anchored "a" fills (one task a day).
            clock.setTo(at(D, time(9)))
            val alice = signedIn(waitingPlan, planTask("a", date = day(1), anchored = true), e)
            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, waitingPlan)
            withClue("precondition: e expired") { occurrence(alice.id, "e", D).status shouldBe EXPIRED }

            clock.setTo(at(day(1), time(9)))
            postActions(alice.token, Action.ReplanExpired("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))
            withClue("no room anywhere: it waits") { occurrence(alice.id, "e", D).status shouldBe WAITING }

            clock.setTo(at(day(1), time(22, 30)))
            tick(alice.token, waitingPlan)
            clock.setTo(at(day(2), time(22, 30)))
            jobs.runDue()
            withClue("still waiting on D+2, never expired again") {
                occurrence(alice.id, "e", D).status shouldBe WAITING
            }

            clock.setTo(at(day(3), time(9)))
            val roomier = waitingPlan.copy(busy = emptyList())
            postActions(alice.token, Action.UpdatePlanSettings("c2", roomier)).results() shouldContainExactly
                listOf(applied("c2"))
            val placed = occurrence(alice.id, "e", D)
            placed.status shouldBe PLANNED
            placed.date shouldBeGreaterThanOrEqualTo day(3)
            tasks.get(alice.id, "e") shouldBe e
        }

    @Test
    fun `AC-15 the re-planned occurrence can be marked done on a day after its Done by date`() =
        withServer {
            val alice = withEExpired()
            clock.setTo(at(day(1), time(9)))
            postActions(alice.token, Action.ReplanExpired("c1", "e", D))

            clock.setTo(at(day(2), time(9)))
            postActions(alice.token, Action.MarkDone("c2", "e", D)).results() shouldContainExactly
                listOf(applied("c2"))

            occurrence(alice.id, "e", D).status shouldBe DONE
        }

    @Test
    fun `AC-16 a second ReplanExpired of the re-planned occurrence is rejected NOT_APPLICABLE and changes nothing`() =
        withServer {
            val alice = withEExpired()
            clock.setTo(at(day(1), time(9)))
            postActions(alice.token, Action.ReplanExpired("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))
            val before = occurrence(alice.id, "e", D)
            val movesBefore = movesOf(alice.id, "e")

            postActions(alice.token, Action.ReplanExpired("c2", "e", D)).results() shouldContainExactly
                listOf(rejected("c2", NOT_APPLICABLE))

            occurrence(alice.id, "e", D) shouldBe before
            movesOf(alice.id, "e") shouldContainExactly movesBefore
        }

    @Test
    fun `AC-15 only this time - a later repeat of the re-planned task still expires by its Done by date`() =
        withServer {
            // "w" repeats every Tuesday from D with Done by D. With a 3-day look-ahead the D+7 repeat
            // only comes into the plan after the D one was re-planned by hand.
            val shortView = settings(lookAheadDays = 3)
            val weekly = planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)), doneBy = D)
            clock.setTo(at(D, time(9)))
            val alice = signedIn(shortView, weekly)
            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, shortView)
            withClue("precondition: the D occurrence expired") { occurrence(alice.id, "w", D).status shouldBe EXPIRED }

            clock.setTo(at(day(1), time(9)))
            postActions(alice.token, Action.ReplanExpired("c1", "w", D)).results() shouldContainExactly
                listOf(applied("c1"))
            withClue("the re-planned D occurrence is back in the plan") {
                listOf(PLANNED, WAITING) shouldContain occurrence(alice.id, "w", D).status
            }
            postActions(alice.token, Action.MarkDone("c2", "w", D)).results() shouldContainExactly
                listOf(applied("c2"))

            clock.setTo(at(day(5), time(9)))
            tick(alice.token, shortView)
            clock.setTo(at(day(7), time(22, 30)))
            tick(alice.token, shortView)
            jobs.runDue()

            val next = occurrence(alice.id, "w", day(7))
            withClue("the next repeat keeps the Done by rules") { next.status shouldBe EXPIRED }
            withClue("the next repeat's expiry is one Done by passed move") {
                movesOf(alice.id, "w")
                    .filter { it.to == MoveTargetDto.Expired && it.fromDate == day(7) }
                    .map { it.reason } shouldContainExactly listOf(MoveReasonDto.DoneByPassed)
            }
            occurrence(alice.id, "w", D).status shouldBe DONE
            tasks.get(alice.id, "w") shouldBe weekly
        }

    @Test
    fun `AC-15 ReplanExpired of a repeat changes no other occurrence of the task`() =
        withServer {
            val weekly = planTask("w", repeat = RepeatRuleDto.Weekdays(listOf(DayOfWeek.TUESDAY)), doneBy = D)
            clock.setTo(at(D, time(9)))
            val alice = signedIn(plan, weekly)
            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)
            clock.setTo(at(day(1), time(9)))
            val othersBefore = othersOf(alice, "w", D)

            postActions(alice.token, Action.ReplanExpired("c1", "w", D)).results() shouldContainExactly
                listOf(applied("c1"))

            othersOf(alice, "w", D) shouldBe othersBefore
        }

    @Test
    fun `AC-15 ReplanExpired and the re-plans after it log no task title or note`() {
        val title = "Replan-Title-Marker-K4"
        val note = "Replan-Note-Marker-J8"
        LogCapture().use { logs ->
            withServer {
                clock.setTo(at(D, time(9)))
                val alice = signedIn(plan, planTask("e", doneBy = D, title = title, note = note))
                clock.setTo(at(D, time(22, 30)))
                tick(alice.token, plan)
                clock.setTo(at(day(1), time(9)))
                postActions(
                    alice.token,
                    Action.ReplanExpired("c1", "e", D),
                    Action.ReplanExpired("c2", "e", D),
                )
                clock.setTo(at(day(1), time(22, 30)))
                jobs.runDue()
            }
            LoggerFactory.getLogger(ReplanExpiredOnlyThisTimeTest::class.java).error("capture-probe-R3")

            val text = logs.text()
            text shouldContain "capture-probe-R3"
            listOf(title, note).forEach { marker -> withClue(marker) { text shouldNotContain marker } }
        }
    }

    /** "e" is in the plan again: not Expired; Planned from [today] on (after [today] once it has ended) or Waiting. */
    private fun shouldBeBackInPlan(
        user: User,
        today: LocalDate,
    ) {
        val stored = occurrence(user.id, "e", D)
        stored.status shouldNotBe EXPIRED
        listOf(PLANNED, WAITING) shouldContain stored.status
        if (stored.status == PLANNED) {
            stored.date shouldBeGreaterThanOrEqualTo today
            if (clock.instant() >= at(today, time(22))) stored.date shouldBeGreaterThan today
        }
    }

    private fun othersOf(
        user: User,
        taskId: String,
        repeatDate: LocalDate,
    ) = occurrencesOf(user.id, taskId).filter { it.repeatDate != repeatDate }
}
