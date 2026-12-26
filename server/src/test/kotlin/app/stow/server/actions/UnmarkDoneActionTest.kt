package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.OccurrenceDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.RejectReason.TOO_LATE
import app.stow.api.RepeatRuleDto
import app.stow.domain.OccurrenceStatus.CANCELLED
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.MISSED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import app.stow.server.testing.TestDatabase
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlin.test.Test

/**
 * Slice 003 T-42 (AC-39a; *Tasks* "Task status and repetition" rule 4): taking
 * a mark as done back. Scenarios are told as in [PlanServerTest].
 *
 * Contract assumed here (for the implementer):
 * - `Action.UnmarkDone(clientActionId, taskId, repeatDate)`, `unmark_done` in JSON.
 * - `MarkDone` stores `Occurrence.markedDone()` and `UnmarkDone` stores
 *   `Occurrence.unmarkedDone(...)`, see `OccurrenceTakenBackTest` in `shared/domain`. The
 *   next free migration, V24, adds nullable columns for `beforeDone` and `takenBackAt` to `occurrences`.
 * - It applies to a Done occurrence. `TASK_NOT_FOUND` as for `MarkDone`, else `NOT_APPLICABLE` when it is not
 *   done, else `TOO_LATE` when its day is before today minus the late-marking days.
 * - Which rule the planner has for it after that is in `TakenBackTest` in `shared/planner`.
 *
 * Readings:
 * - One that was marked done on the waiting list has no day to be late for, as with `MarkDone`, so that mark can be
 *   taken back later too.
 * - A Planned occurrence of an earlier day stays on that day for the wait of an hour, and is then planned again or,
 *   when its next repeat has arrived, cancelled. An Anchored one is Missed at once.
 * - A series edited meanwhile: the occurrence follows it as one never ticked does, and keeps its wait.
 */
class UnmarkDoneActionTest : PlanServerTest() {
    /** The wait is an hour here, so it is not the same as the duration. */
    private val hourPlan = plan.copy(gracePeriodMinutes = 60)

    private fun done(
        taskId: String,
        repeatDate: LocalDate = D,
        id: String = "done-$taskId",
    ): Action = Action.MarkDone(id, taskId, repeatDate)

    private fun back(
        taskId: String,
        repeatDate: LocalDate = D,
        id: String = "back-$taskId",
    ): Action = Action.UnmarkDone(id, taskId, repeatDate)

    /** This occurrence with its tick taken back at the clock's "now". */
    private fun OccurrenceDto.takenBack(
        date: LocalDate,
        hour: Int,
        minute: Int = 0,
    ) = copy(takenBackAt = LocalDateTime(date, time(hour, minute)))

    private fun execute(sql: String) {
        TestDatabase.connect().use { connection -> connection.createStatement().use { it.executeUpdate(sql) } }
    }

    // ---- Where it goes back to ----

    @Test
    fun `AC-39a a task ticked at 9 and taken back at 14 is in its slot and does not move until 15`() =
        withServer {
            clock.setTo(at(D, time(8)))
            val alice = signedIn(hourPlan, planTask("t", time = time(9)))
            val before = occurrence(alice.id, "t", D)
            clock.setTo(at(D, time(9)))
            shouldApply(alice.token, done("t"))

            clock.setTo(at(D, time(14)))
            shouldApply(alice.token, back("t"))
            occurrence(alice.id, "t", D) shouldBe before.takenBack(D, 14)
            clock.setTo(at(D, time(14, 59)))
            tick(alice.token, hourPlan)
            occurrence(alice.id, "t", D) shouldBe before.takenBack(D, 14)
            movesOf(alice.id, "t").shouldBeEmpty()

            clock.setTo(at(D, time(15)))
            tick(alice.token, hourPlan)
            movesOf(alice.id, "t") shouldHaveSize 1
        }

    @Test
    fun `AC-39a a task moved by hand and postponed keeps its place its moves and its postponed time`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t", date = day(1), time = time(9)))
            shouldApply(
                alice.token,
                Action.MoveByHand("move", "t", day(1), D, time(10)),
                Action.PostponeReminder("later", "t", day(1), 30),
            )
            val before = occurrence(alice.id, "t", day(1))

            shouldApply(alice.token, done("t", day(1)))
            shouldApply(alice.token, back("t", day(1)))

            before.handPlaced shouldBe true
            before.postponedTo shouldBe time(10, 30)
            occurrence(alice.id, "t", day(1)) shouldBe before.takenBack(D, 9)
        }

    @Test
    fun `AC-39a a task open for today stays today until the day ends`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t"))
            shouldApply(alice.token, done("t"))
            clock.setTo(at(D, time(14)))
            shouldApply(alice.token, back("t"))

            clock.setTo(at(D, time(21, 59)))
            tick(alice.token, hourPlan)
            occurrence(alice.id, "t", D).let { it.status to it.date } shouldBe (PLANNED to D)

            clock.setTo(at(D, time(22)))
            tick(alice.token, hourPlan)
            occurrence(alice.id, "t", D).let { it.status to it.date } shouldBe (PLANNED to day(1))
        }

    @Test
    fun `AC-39a a task ticked on the waiting list is back on it since the same time also when room has come`() =
        withServer {
            val alice = withBWaiting()
            val before = occurrence(alice.id, "b", D)
            shouldApply(alice.token, done("b"))
            occurrence(alice.id, "b", D).waitingSince shouldBe null
            clock.setTo(at(day(1), time(9)))

            // Skipping "a" gives room on D+1, and in the same batch the tick is taken back.
            shouldApply(alice.token, Action.MarkSkipped("room", "a", day(1)), back("b"))
            occurrence(alice.id, "b", D) shouldBe before.takenBack(day(1), 9)

            clock.setTo(at(day(1), time(10)))
            tick(alice.token, waitingPlan)
            occurrence(alice.id, "b", D).let { it.status to it.date } shouldBe (PLANNED to day(1))
        }

    @Test
    fun `AC-39a a missed Anchored task marked late is missed on its day again`() =
        withServer {
            val alice = signedIn(hourPlan, dailyAnchored)
            clock.setTo(at(day(1), time(9)))
            tick(alice.token, hourPlan)
            val before = occurrence(alice.id, "r", D)
            before.status shouldBe MISSED

            shouldApply(alice.token, done("r"))
            shouldApply(alice.token, back("r"))

            occurrence(alice.id, "r", D) shouldBe before.takenBack(day(1), 9)
            occurrence(alice.id, "r", day(1)).status shouldBe PLANNED
        }

    @Test
    fun `AC-39a an expired task marked done is expired again`() =
        withServer {
            val alice = withEExpired()
            shouldApply(alice.token, done("e"))
            shouldApply(alice.token, back("e"))

            occurrence(alice.id, "e", D).let { it.status to it.date } shouldBe (EXPIRED to D)
        }

    @Test
    fun `AC-39a a movable task of yesterday stays on its day in that planner run and is planned again after an hour`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t"))
            shouldApply(alice.token, done("t"))
            clock.setTo(at(day(1), time(14)))

            shouldApply(alice.token, back("t"))
            occurrence(alice.id, "t", D).let { it.status to it.date } shouldBe (PLANNED to D)
            movesOf(alice.id, "t").shouldBeEmpty()

            clock.setTo(at(day(1), time(15)))
            tick(alice.token, hourPlan)
            occurrence(alice.id, "t", D).let { it.status to it.date } shouldBe (PLANNED to day(1))
        }

    @Test
    fun `AC-39a a task that Stow does not move stays on its day as not moved`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t").copy(autoMoveOff = true))
            clock.setTo(at(day(1), time(9)))
            tick(alice.token, hourPlan)
            val before = occurrence(alice.id, "t", D)
            before.notMoved shouldBe true

            shouldApply(alice.token, done("t"))
            shouldApply(alice.token, back("t"))
            clock.setTo(at(day(1), time(12)))
            tick(alice.token, hourPlan)

            occurrence(alice.id, "t", D) shouldBe before.takenBack(day(1), 9)
        }

    @Test
    fun `AC-39a yesterday's time of a daily task never ends up on the day of today's`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("r", repeat = RepeatRuleDto.Daily))
            shouldApply(alice.token, done("r"))
            clock.setTo(at(day(1), time(9)))

            shouldApply(alice.token, back("r"))
            occurrencesOf(alice.id, "r").take(2).map { it.status to it.date } shouldBe
                listOf(PLANNED to D, PLANNED to day(1))

            clock.setTo(at(day(1), time(10)))
            tick(alice.token, hourPlan)
            occurrencesOf(alice.id, "r").take(2).map { it.status to it.date } shouldBe
                listOf(CANCELLED to D, PLANNED to day(1))
        }

    @Test
    fun `AC-39a a mark stored before places were remembered goes back as Planned and an old Anchored one as Missed`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("old"), planTask("fixed", anchored = true), planTask("new", day(1)))
            // As an earlier version stored them.
            execute("UPDATE occurrences SET status = 'DONE'")
            clock.setTo(at(day(1), time(9)))

            shouldApply(alice.token, back("old"), back("fixed"), back("new", day(1)))

            occurrence(alice.id, "old", D).let { it.status to it.date } shouldBe (PLANNED to D)
            occurrence(alice.id, "fixed", D).let { it.status to it.date } shouldBe (MISSED to D)
            occurrence(alice.id, "new", day(1)).let { it.status to it.date } shouldBe (PLANNED to day(1))
        }

    @Test
    fun `AC-39a ticked subtasks keep their ticks`() =
        withServer {
            val alice = signedIn(hourPlan, withSubtasks(planTask("t"), "Find poser", "Hæng op"))
            shouldApply(alice.token, mark("tick", "t", D, "s1"), done("t"))

            shouldApply(alice.token, back("t"))

            snapshot(alice.token)
                .feed.occurrences
                .single()
                .subtasksDone shouldBe listOf("s1")
        }

    @Test
    fun `AC-39a the phone gets the place with the mark and the time it was taken back`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t"))
            shouldApply(alice.token, done("t"))

            suspend fun ApplicationTestBuilder.synced() = snapshot(alice.token).feed.occurrences.single()
            synced().beforeDone?.status shouldBe PLANNED

            shouldApply(alice.token, back("t"))

            synced().beforeDone shouldBe null
            synced().takenBackAt shouldBe LocalDateTime(D, time(9))
        }

    // ---- When it does not apply ----

    @Test
    fun `AC-39a a mark can be taken back up to 7 days later and not after that`() =
        withServer {
            val alice = signedIn(hourPlan, dailyAnchored, planTask("n"))
            shouldApply(alice.token, done("r"), done("r", day(1), id = "done-next"))
            clock.setTo(at(day(8), time(9)))
            tick(alice.token, hourPlan)
            val before = occurrence(alice.id, "r", D)

            postActions(alice.token, back("r"), back("r", day(1), id = "limit")).results() shouldContainExactly
                listOf(rejected("back-r", TOO_LATE), applied("limit"))

            occurrence(alice.id, "r", D) shouldBe before
            occurrence(alice.id, "r", day(1)).status shouldBe MISSED
        }

    @Test
    fun `AC-39a a mark made on the waiting list can also be taken back 8 days after the day it had`() =
        withServer {
            val alice = withBWaiting()
            clock.setTo(at(day(8), time(9)))
            shouldApply(alice.token, done("b"))

            postActions(alice.token, back("b")).results() shouldContainExactly listOf(applied("back-b"))

            occurrence(alice.id, "b", D).status shouldBe WAITING
        }

    @Test
    fun `AC-39a a task that is not done is rejected NOT_APPLICABLE and stays as it is`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t"), planTask("s"), dailyAnchored)
            shouldApply(alice.token, Action.MarkSkipped("skip", "s", D))
            clock.setTo(at(D, time(10)))
            val before = listOf("t", "s").map { occurrence(alice.id, it, D) }

            postActions(alice.token, back("t"), back("s"), back("r", day(20))).results() shouldContainExactly
                listOf(
                    rejected("back-t", NOT_APPLICABLE),
                    rejected("back-s", NOT_APPLICABLE),
                    rejected("back-r", TASK_NOT_FOUND),
                )
            listOf("t", "s").map { occurrence(alice.id, it, D) } shouldBe before

            clock.setTo(at(day(9), time(9)))
            withClue("not done goes before too late") {
                postActions(alice.token, back("s", id = "old")).results() shouldContainExactly
                    listOf(rejected("old", NOT_APPLICABLE))
            }
        }

    @Test
    fun `AC-39a sent again with the same id it does not take a later mark back`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t"))
            shouldApply(alice.token, done("t"), back("t"), done("t", id = "again"))

            shouldApply(alice.token, back("t"))

            occurrence(alice.id, "t", D).status shouldBe DONE
        }

    // ---- Afterwards ----

    @Test
    fun `AC-39a a task taken back can be ticked and taken back again`() =
        withServer {
            val alice = signedIn(hourPlan, planTask("t"))
            val before = occurrence(alice.id, "t", D)
            shouldApply(alice.token, done("t"), back("t"))
            clock.setTo(at(D, time(11)))

            shouldApply(alice.token, done("t", id = "done-2"), back("t", id = "back-2"))

            occurrence(alice.id, "t", D) shouldBe before.takenBack(D, 11)
        }

    @Test
    fun `AC-39a a task taken back follows a new time of its task as one never ticked`() =
        withServer {
            val task = planTask("t", time = time(9))
            val alice = signedIn(hourPlan, task)
            shouldApply(alice.token, done("t"), back("t"))

            shouldApply(alice.token, edit("edit", task.copy(time = time(19))))

            occurrence(alice.id, "t", D).let { it.date to it.time } shouldBe (D to time(19))
        }

    @Test
    fun `AC-39a a new title during the wait does not make the task jump on`() =
        withServer {
            val task = planTask("t", time = time(9))
            val alice = signedIn(hourPlan, task)
            shouldApply(alice.token, done("t"))
            clock.setTo(at(D, time(14)))
            shouldApply(alice.token, back("t"))
            clock.setTo(at(D, time(14, 30)))

            shouldApply(alice.token, edit("edit", task.copy(title = "New")))

            occurrence(alice.id, "t", D).let { it.date to it.time } shouldBe (D to time(9))
            movesOf(alice.id, "t").shouldBeEmpty()
            clock.setTo(at(D, time(15)))
            tick(alice.token, hourPlan)
            occurrence(alice.id, "t", D).let { it.date to it.time } shouldNotBe (D to time(9))
        }
}
