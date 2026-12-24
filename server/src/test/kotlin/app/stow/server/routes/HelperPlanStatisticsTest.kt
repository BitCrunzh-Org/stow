package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperEndedDto
import app.stow.domain.OccurrenceStatus
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import kotlinx.datetime.LocalDate
import kotlin.test.Test

/**
 * Spec 005 T-18, first part (AC-26, with AC-17, AC-19 and AC-20): what `GET /api/helper/plan` carries for the
 * Statistics area. The contract is on `HelperServerTest`; the sums are in `CompletionStatsTest`.
 *
 * Readings:
 * - The answer holds every ended time of a shared task, however old, since the helper can choose any dates and there
 *   is no route to ask again. A time that is skipped or has not ended is not in it, as it is not counted.
 * - Each says only whether it was done. How else it ended is not needed to count.
 *
 * It is 09:00 on day D, Tuesday 15 December 2026, in Copenhagen.
 */
class HelperPlanStatisticsTest : HelperServerTest() {
    /** Ends the one time of the single task [taskId] on [date]. */
    private fun end(
        taskId: String,
        date: LocalDate,
        status: OccurrenceStatus,
        moves: Int = 0,
    ) = execute(
        "UPDATE occurrences SET status = '$status', planned_date = '$date', move_count = $moves " +
            "WHERE task_id = '$taskId'",
    )

    @Test
    fun `AC-26 the answer has each ended time by day and task with whether it was done and its moves`() =
        withServer {
            val ids = listOf("missed", "done", "cancelled", "expired", "skipped", "waiting", "planned")
            val user = signedIn(plan, *ids.map { planTask(it) }.toTypedArray())
            end("done", day(-40), OccurrenceStatus.DONE, moves = 2)
            end("missed", day(-3), OccurrenceStatus.MISSED)
            end("cancelled", day(-3), OccurrenceStatus.CANCELLED, moves = 1)
            end("expired", day(-1), OccurrenceStatus.EXPIRED)
            end("skipped", day(-1), OccurrenceStatus.SKIPPED)
            putOnWaitingList("waiting")

            helperPlan(helperOf(user)).statistics shouldBe
                listOf(
                    HelperEndedDto("done", day(-40), done = true, moves = 2),
                    HelperEndedDto("cancelled", day(-3), done = false, moves = 1),
                    HelperEndedDto("missed", day(-3), done = false, moves = 0),
                    HelperEndedDto("expired", day(-1), done = false, moves = 0),
                )
        }

    @Test
    fun `AC-26 what is marked done today and what was marked late are in the next answer on their own days`() =
        withServer {
            val user = signedIn(plan, planTask("teeth", anchored = true, repeat = RepeatRuleDto.Daily))
            val helper = helperOf(user)
            helperPlan(helper).statistics shouldBe emptyList()
            clock.setTo(at(day(1), time(9)))

            shouldApply(user.token, Action.MarkDone("late", "teeth", D), Action.MarkDone("now", "teeth", day(1)))

            helperPlan(helper).statistics shouldBe
                listOf(
                    HelperEndedDto("teeth", D, done = true, moves = 0),
                    HelperEndedDto("teeth", day(1), done = true, moves = 0),
                )
        }

    @Test
    fun `AC-19 the statistics of a task made private are gone and back when it is shared again`() =
        withServer {
            val task = planTask("s")
            val user = signedIn(plan, task, planTask("other"), planTask("p").copy(private = true))
            listOf("s", "other", "p").forEach { end(it, day(-2), OccurrenceStatus.DONE) }
            val helper = helperOf(user)

            suspend fun counted() = helperPlan(helper).statistics.shouldNotBeNull().map { it.taskId }
            counted() shouldBe listOf("other", "s")

            shouldApply(user.token, edit("hide", task.copy(private = true)))
            counted() shouldBe listOf("other")

            shouldApply(user.token, edit("show", task))
            counted() shouldBe listOf("other", "s")
        }

    @Test
    fun `AC-20 without the history permission the answer has no statistics`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            end("s", day(-2), OccurrenceStatus.DONE)

            val response = getPlan(helperOf(user, WITHOUT_HISTORY))

            response.plan().statistics shouldBe null
            response.bodyAsText() shouldNotContain day(-2).toString()
        }
}
