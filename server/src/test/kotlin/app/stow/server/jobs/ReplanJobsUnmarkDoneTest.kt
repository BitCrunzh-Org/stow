package app.stow.server.jobs

import app.stow.api.Action
import app.stow.api.PlanSettingsDto
import app.stow.api.TaskDto
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.ReplanJobsServerTest
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Slice 003 T-42 (AC-39a) with the scheduled re-planning of slice 002 AC-22,
 * see [ReplanJobsServerTest]: `nextRunFor` is also when the grace period after
 * `takenBackAt` ends, for a Planned or Waiting occurrence of a movable task, so
 * the task is planned again then and not first at the end of the day.
 */
class ReplanJobsUnmarkDoneTest : ReplanJobsServerTest() {
    /** The wait is an hour here, so it is not the same as the duration. */
    private val hourPlan = plan.copy(gracePeriodMinutes = 60)

    /** The one task "t", done on D at 09:00 and taken back at 14:00 on the day [daysLater]. */
    private suspend fun ApplicationTestBuilder.takenBackAt14(
        task: TaskDto,
        daysLater: Int,
        with: PlanSettingsDto = hourPlan,
    ): User {
        clock.setTo(at(D, time(8)))
        val alice = signedIn(with, task)
        clock.setTo(at(D, time(9)))
        shouldApply(alice.token, Action.MarkDone("done", "t", D))
        clock.setTo(at(day(daysLater), time(14)))
        shouldApply(alice.token, Action.UnmarkDone("back", "t", D))
        return alice
    }

    @Test
    fun `AC-39a the server plans the 9 o'clock task again an hour after its tick was taken back`() =
        withServer {
            val alice = takenBackAt14(planTask("t", time = time(9)), daysLater = 0)

            jobs.nextRunFor(alice.id) shouldBe at(D, time(15))
            clock.setTo(at(D, time(14, 59)))
            jobs.runDue()
            movesOf(alice.id, "t").shouldBeEmpty()

            clock.setTo(at(D, time(15)))
            jobs.runDue()
            movesOf(alice.id, "t") shouldHaveSize 1
        }

    @Test
    fun `AC-39a the server plans yesterday's open task again an hour after its tick was taken back`() =
        withServer {
            val alice = takenBackAt14(planTask("t"), daysLater = 1)

            jobs.nextRunFor(alice.id) shouldBe at(day(1), time(15))
            clock.setTo(at(day(1), time(15)))
            jobs.runDue()
            occurrence(alice.id, "t", D).let { it.status to it.date } shouldBe (PLANNED to day(1))
        }

    @Test
    fun `AC-39a the server tries a task that is back on the waiting list again an hour later`() =
        withServer {
            val full = settings(energyPerDay = 10, busy = busyAllDayEnergy(10)).copy(gracePeriodMinutes = 60)
            clock.setTo(at(D, time(8)))
            val alice = signedIn(full, planTask("t"))
            clock.setTo(at(D, time(22)))
            jobs.runDue()
            occurrence(alice.id, "t", D).status shouldBe WAITING
            shouldApply(alice.token, Action.MarkDone("done", "t", D))
            clock.setTo(at(day(1), time(14)))
            shouldApply(alice.token, Action.UpdatePlanSettings("room", hourPlan), Action.UnmarkDone("back", "t", D))
            occurrence(alice.id, "t", D).status shouldBe WAITING

            jobs.nextRunFor(alice.id) shouldBe at(day(1), time(15))
            clock.setTo(at(day(1), time(15)))
            jobs.runDue()

            occurrence(alice.id, "t", D).status shouldBe PLANNED
        }
}
