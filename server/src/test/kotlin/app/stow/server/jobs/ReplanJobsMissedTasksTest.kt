package app.stow.server.jobs

import app.stow.api.Action
import app.stow.api.MoveReasonDto
import app.stow.api.PlanSettingsDto
import app.stow.domain.MissedTasks
import app.stow.domain.MissedTasks.END_OF_DAY
import app.stow.domain.MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY
import app.stow.domain.MissedTasks.SAME_DAY
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.server.testing.ChangeFeedTestSupport.changeLogSeqs
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.ReplanJobsServerTest
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlinx.datetime.LocalTime
import kotlin.test.Test

/**
 * Slice 003 T-45: the scheduled re-planning (spec 002 AC-22) follows the user's
 * setting for missed tasks (spec 001 AC-11, spec 003 AC-41a), see
 * [ReplanJobsServerTest] and [ReplanJobsTest], where it is "The same day".
 *
 * `nextRunFor` is at the end of a wait only for an occurrence that is re-planned
 * then: any with SAME_DAY, with the default one whose Done by date is its own day,
 * and none with END_OF_DAY. The end of the day is always a run. One that is not
 * re-planned the same day and is not over when its day ends has a run when it is
 * over. "t" is on D at 10:00 and takes 30 minutes; the wait is 30 minutes.
 */
class ReplanJobsMissedTasksTest : ReplanJobsServerTest() {
    private fun choosing(choice: MissedTasks): PlanSettingsDto = plan.copy(missedTasks = choice)

    private fun runDueAt(
        time: LocalTime,
        daysLater: Int = 0,
    ) {
        clock.setTo(at(day(daysLater), time))
        jobs.runDue()
    }

    @Test
    fun `AC-22 AC-41a at the end of the day no run is scheduled during the day and the task moves when it ends`() =
        withServer {
            // Also one that must be done tomorrow, with the default.
            val byDefault = END_OF_DAY_EXCEPT_DUE_TODAY
            val cases = listOf(END_OF_DAY to null, byDefault to null, byDefault to day(1))
            val users =
                cases.mapIndexed { index, (choice, doneBy) ->
                    val task = planTask("t", time = time(10), doneBy = doneBy)
                    signedIn(choosing(choice), task, email = "user-$index@example.test")
                }
            val seqs = users.map { changeLogSeqs(it.id) }
            users.forEach { jobs.nextRunFor(it.id) shouldBe at(D, time(22)) }

            runDueAt(time(11))
            runDueAt(time(21, 59))
            users.forEach { plans.moves(it.id).shouldBeEmpty() }
            users.map { changeLogSeqs(it.id) } shouldBe seqs

            runDueAt(time(22))
            users.zip(cases).forEach { (user, case) ->
                movesOf(user.id, "t").single().reason shouldBe MoveReasonDto.Automatic
                occurrence(user.id, "t", D).let { it.status to it.date } shouldBe (PLANNED to day(1))
                // It is at 10:00 on D+1 now, which is the Done by day of the third.
                jobs.nextRunFor(user.id) shouldBe at(day(1), if (case.second == null) time(22) else time(11))
            }
        }

    @Test
    fun `AC-22 AC-41a by default a task that must be done today gets a later time today when its wait ends`() =
        withServer {
            val alice = signedIn(choosing(END_OF_DAY_EXCEPT_DUE_TODAY), planTask("t", time = time(10), doneBy = D))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(11))

            runDueAt(time(10, 59))
            plans.moves(alice.id).shouldBeEmpty()

            runDueAt(time(11))
            movesOf(alice.id, "t") shouldHaveSize 1
            val moved = occurrence(alice.id, "t", D)
            (moved.status to moved.date) shouldBe (PLANNED to D)
            moved.time shouldBe time(11, 30)
            withClue("its new time has a wait too") {
                jobs.nextRunFor(alice.id) shouldBe at(D, time(12, 30))
            }

            runDueAt(time(12, 30))
            movesOf(alice.id, "t") shouldHaveSize 2
            occurrence(alice.id, "t", D).let { it.date to it.time } shouldBe (D to time(13))
        }

    @Test
    fun `AC-22 AC-10 the same day a task that can be done another day also gets a later time today`() =
        withServer {
            val alice = signedIn(choosing(SAME_DAY), planTask("t", time = time(10)))

            runDueAt(time(11))

            occurrence(alice.id, "t", D).let { it.date to it.time } shouldBe (D to time(11, 30))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(12, 30))
        }

    @Test
    fun `AC-22 AC-10 a task that must be done today and finds no time stays and nothing is written`() =
        withServer {
            // Busy every day from 11:00 to 22:00.
            val busy = busyAllDayEnergy(0).map { it.copy(start = time(11), end = time(22)) }
            val byDefault = choosing(END_OF_DAY_EXCEPT_DUE_TODAY).copy(busy = busy)
            val alice = signedIn(byDefault, planTask("t", time = time(10), doneBy = D))
            val before = occurrence(alice.id, "t", D)
            val seqs = changeLogSeqs(alice.id)

            runDueAt(time(11))

            occurrence(alice.id, "t", D) shouldBe before
            plans.moves(alice.id).shouldBeEmpty()
            plans.signals(alice.id).shouldBeEmpty()
            changeLogSeqs(alice.id) shouldBe seqs
            jobs.nextRunFor(alice.id) shouldBe at(D, time(22))
        }

    @Test
    fun `AC-22 AC-11 a task that is not over when the day ends moves when it is over`() =
        withServer {
            // Over at 22:15, also when it is postponed to 21:45 or takes 75 minutes this time.
            val late = signedIn(choosing(END_OF_DAY), planTask("t", time = time(21, 45)), email = "late@example.test")
            val byDefault = choosing(END_OF_DAY_EXCEPT_DUE_TODAY)
            val postponed = signedIn(byDefault, planTask("t", time = time(10)), email = "postponed@example.test")
            val longer = signedIn(byDefault, planTask("t", time = time(21)), email = "longer@example.test")
            shouldApply(longer.token, Action.EditOccurrence("longer", "t", D, durationMinutes = 75))
            clock.setTo(at(D, time(21, 30)))
            shouldApply(postponed.token, Action.PostponeReminder("later", "t", D, 15))
            val users = listOf(late, postponed, longer)

            runDueAt(time(22))
            users.forEach {
                plans.moves(it.id).shouldBeEmpty()
                jobs.nextRunFor(it.id) shouldBe at(D, time(22, 15))
            }

            runDueAt(time(22, 15))
            users.forEach {
                occurrence(it.id, "t", D).let { o -> o.status to o.date } shouldBe (PLANNED to day(1))
                // Tomorrow's end of the day, also for one that is at 21:45 tomorrow.
                jobs.nextRunFor(it.id) shouldBe at(day(1), time(22))
            }
        }

    @Test
    fun `AC-22 AC-41a a task that must be done tomorrow and is on tomorrow has its run tomorrow`() =
        withServer {
            val tomorrow = planTask("t", date = day(1), time = time(10), doneBy = day(1))
            val alice = signedIn(choosing(END_OF_DAY_EXCEPT_DUE_TODAY), tomorrow)

            runDueAt(time(22))

            jobs.nextRunFor(alice.id) shouldBe at(day(1), time(11))
        }

    @Test
    fun `AC-22 AC-41a at the end of the day a task that must be done today has no run until it expires`() =
        withServer {
            val alice = signedIn(choosing(END_OF_DAY), planTask("t", time = time(10), doneBy = D))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(22))

            runDueAt(time(22))

            occurrence(alice.id, "t", D).status shouldBe EXPIRED
        }

    @Test
    fun `AC-22 AC-11 the same day the run is after the duration also one changed for this time and one postponed`() =
        withServer {
            val alice = signedIn(choosing(SAME_DAY), planTask("t", time = time(10)).copy(durationMinutes = 60))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(11, 30))

            shouldApply(alice.token, Action.EditOccurrence("longer", "t", D, durationMinutes = 90))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(12))

            clock.setTo(at(D, time(10)))
            shouldApply(alice.token, Action.PostponeReminder("later", "t", D, 15))
            jobs.nextRunFor(alice.id) shouldBe at(D, time(12, 15))

            runDueAt(time(12, 14))
            plans.moves(alice.id).shouldBeEmpty()
            runDueAt(time(12, 15))
            movesOf(alice.id, "t") shouldHaveSize 1
        }

    @Test
    fun `AC-22 AC-41a another choice changes when the next run is`() =
        withServer {
            val alice = signedIn(choosing(SAME_DAY), planTask("t", time = time(10)))
            val runs = mapOf(END_OF_DAY to time(22), SAME_DAY to time(11), END_OF_DAY_EXCEPT_DUE_TODAY to time(22))

            runs.forEach { (choice, run) ->
                shouldApply(alice.token, Action.UpdatePlanSettings("choose-$choice", choosing(choice)))
                withClue(choice) { jobs.nextRunFor(alice.id) shouldBe at(D, run) }
            }
        }

    @Test
    fun `AC-41a AC-17 choosing the same day in the afternoon re-plans the task missed in the morning at once`() =
        withServer {
            val alice = signedIn(choosing(END_OF_DAY), planTask("t", time = time(10)))
            clock.setTo(at(D, time(15)))

            shouldApply(alice.token, Action.UpdatePlanSettings("choose", choosing(SAME_DAY)))

            movesOf(alice.id, "t") shouldHaveSize 1
        }

    @Test
    fun `AC-39a AC-22 at the end of the day a tick taken back just before it keeps its wait`() =
        withServer {
            val alice = signedIn(choosing(END_OF_DAY), planTask("t", time = time(10)))
            clock.setTo(at(D, time(10)))
            shouldApply(alice.token, Action.MarkDone("done", "t", D))
            clock.setTo(at(D, time(21, 45)))
            shouldApply(alice.token, Action.UnmarkDone("back", "t", D))

            runDueAt(time(22))
            plans.moves(alice.id).shouldBeEmpty()
            jobs.nextRunFor(alice.id) shouldBe at(D, time(22, 15))

            runDueAt(time(22, 15))
            occurrence(alice.id, "t", D).let { it.status to it.date } shouldBe (PLANNED to day(1))
        }
}
