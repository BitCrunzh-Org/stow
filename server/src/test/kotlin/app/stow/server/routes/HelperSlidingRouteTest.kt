package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.api.RepeatRuleDto
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.HelperAlertsServerTest
import app.stow.server.testing.PlanReadTestSupport.stored
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlin.test.Test

/**
 * Spec 005 T-21, first part: the tasks that keep sliding, for Attention, and
 * marking them Handled (AC-23, with AC-17, AC-19, AC-20 and AC-36). The request
 * is described on `HelperHandledRouteTest`.
 *
 * Contract assumed here (for the implementer), in `app.stow.api.helper`:
 *
 *     // HelperPlan, last: null without SEE_HISTORY; those marked Handled are left out
 *     val sliding: List<HelperSlidingDto>? = null
 *     @Serializable
 *     data class HelperSlidingDto(val taskId: String, val repeatDate: LocalDate, val moves: Int)
 *
 * Each is one of `occurrences`, in the order they have there, so its day, time and title for this time are known.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. A time of a shared task keeps sliding when it has moved at least as often as the user's setting "ask after"
 *    says now (`askAfterMoves`, 3 by default), counted as the planner counts for its question, and it is still to be
 *    done: Planned, from today on. One on the waiting list is in Attention as that.
 * 2. With that setting at 0 nothing keeps sliding, as the planner then never asks either.
 * 3. It does not depend on the follow-up level or on "Answer keeps sliding": those say who is asked, and this list
 *    asks nothing. The number of moves is move history, so it needs SEE_HISTORY (AC-20).
 * 4. An answer to "This one keeps sliding" does not take it off the list; the spec names only Handled for that.
 * 5. A Handled one stays off for good, also when it moves again, as the question comes only once. Another time of the
 *    same series is its own item.
 */
class HelperSlidingRouteTest : HelperAlertsServerTest() {
    private companion object {
        const val HANDLED = "/api/helper/handled"
    }

    private data class Sliding(
        val taskId: String,
        val repeatDate: LocalDate = D,
        val moves: Int = 3,
    )

    private suspend fun ApplicationTestBuilder.slidingOf(helper: User): List<Sliding> =
        helperPlan(helper.token)
            .sliding
            .shouldNotBeNull()
            .map { Sliding(it.taskId, it.repeatDate, it.moves) }
            .sortedWith(compareBy({ it.taskId }, { it.repeatDate }))

    private suspend fun ApplicationTestBuilder.handleSliding(
        by: User,
        taskId: String,
        repeatDate: LocalDate = D,
    ) = post(HANDLED, by, """{"sliding": [{"taskId": "$taskId", "repeatDate": "$repeatDate"}]}""")
        .status shouldBe HttpStatusCode.NoContent

    /** Stores that [taskId] has moved [moves] times, for the time of it on [repeatDate]. */
    private fun setMoves(
        taskId: String,
        moves: Int,
        repeatDate: LocalDate = D,
    ) = execute(
        "UPDATE occurrences SET move_count = $moves WHERE task_id = '$taskId' AND repeat_date = '$repeatDate'",
    )

    /** Nobody marks anything, so what can move does so when the day [offset] days after D ends. */
    private suspend fun ApplicationTestBuilder.endDay(
        user: User,
        offset: Int,
    ) {
        clock.setTo(at(day(offset), time(22, 30)))
        tick(user.token, plan)
    }

    @Test
    fun `AC-23 a task keeps sliding from its third move until it is done`() =
        withServer {
            val alma = almaWith(plan, planTask("b"))
            val bo = helperFor(alma, SEE_ONLY)

            (0..1).forEach { endDay(alma, it) }
            withClue("moved twice") { slidingOf(bo).shouldBeEmpty() }
            endDay(alma, 2)

            withClue("precondition") { occurrence(alma.id, "b", D).moveCount shouldBe 3 }
            slidingOf(bo) shouldBe listOf(Sliding("b"))
            endDay(alma, 3)
            slidingOf(bo) shouldBe listOf(Sliding("b", moves = 4))
            clock.setTo(at(day(4), time(10)))
            shouldApply(alma.token, Action.MarkDone("done", "b", D))
            slidingOf(bo).shouldBeEmpty()
        }

    @Test
    fun `AC-23 how many moves it takes is the user's own setting and at 0 there are none`() =
        withServer {
            val alma = almaWith(plan, planTask("two"), planTask("five"), planTask("none"))
            val bo = helperFor(alma, SEE_ONLY)
            setMoves("two", 2)
            setMoves("five", 5)
            val five = Sliding("five", moves = 5)
            slidingOf(bo) shouldBe listOf(five)

            tick(alma.token, plan.copy(askAfterMoves = 2))
            slidingOf(bo) shouldBe listOf(five, Sliding("two", moves = 2))
            tick(alma.token, plan.copy(askAfterMoves = 6))
            slidingOf(bo).shouldBeEmpty()
            tick(alma.token, plan.copy(askAfterMoves = 0))
            slidingOf(bo).shouldBeEmpty()
        }

    @Test
    fun `AC-23 only what is still to be done from today on keeps sliding`() =
        withServer {
            val ids = listOf("done", "skipped", "missed", "waits", "expired", "past", "open")
            val alma = almaWith(plan, *ids.map { planTask(it) }.toTypedArray())
            val bo = helperFor(alma, SEE_ONLY)
            shouldApply(alma.token, Action.MarkDone("1", "done", D), Action.MarkSkipped("2", "skipped", D))
            execute("UPDATE occurrences SET status = 'MISSED' WHERE task_id = 'missed'")
            putOnWaitingList("waits")
            putOnExpiredList("expired", D)
            execute("UPDATE occurrences SET planned_date = '${day(-1)}' WHERE task_id = 'past'")
            ids.forEach { setMoves(it, 3) }

            slidingOf(bo) shouldBe listOf(Sliding("open"))
        }

    @Test
    fun `AC-20 without the history permission the answer holds none and with it a list also when it is empty`() =
        withServer {
            val alma = signUp("Alma")
            val bo = helperFor(alma)
            withClue("before plan settings") { slidingOf(bo).shouldBeEmpty() }
            shouldApply(alma.token, Action.UpdatePlanSettings("s", plan), Action.AddTask("a", planTask("b")))
            slidingOf(bo).shouldBeEmpty()
            setMoves("b", 7)
            getPlan(bo.token).bodyAsText() shouldContain """"moves":7"""

            allow(Permission.entries.toSet() - Permission.SEE_HISTORY)

            helperPlan(bo.token).sliding shouldBe null
            getPlan(bo.token).bodyAsText() shouldNotContain """"moves":7"""
        }

    @Test
    fun `AC-17 AC-19 a private task that slides is not told and is back when it is shared`() =
        withServer {
            val task = planTask("b")
            val alma = almaWith(plan, task, planTask("p").copy(private = true))
            val bo = helperFor(alma, SEE_ONLY)
            listOf("b", "p").forEach { setMoves(it, 3) }
            slidingOf(bo) shouldBe listOf(Sliding("b"))

            shouldApply(alma.token, edit("hide", task.copy(private = true)))
            slidingOf(bo).shouldBeEmpty()
            handleSliding(bo, "b")
            shouldApply(alma.token, edit("show", task))

            withClue("marking it while it was private did nothing") { slidingOf(bo) shouldBe listOf(Sliding("b")) }
        }

    @Test
    fun `AC-23 a Handled sliding task stays off the list when it moves again and nothing changes for the user`() =
        withServer {
            val alma = almaWith(plan, planTask("b"))
            val bo = helperFor(alma, SEE_ONLY)
            (0..2).forEach { endDay(alma, it) }
            val before = helperPlan(bo.token)
            val storedBefore = stored(alma.id)

            repeat(2) { handleSliding(bo, "b") }

            helperPlan(bo.token) shouldBe before.copy(sliding = emptyList())
            stored(alma.id) shouldBe storedBefore
            activityOf(alma).shouldBeEmpty()
            endDay(alma, 3)
            withClue("precondition") { occurrence(alma.id, "b", D).moveCount shouldBe 4 }
            slidingOf(bo).shouldBeEmpty()
        }

    @Test
    fun `AC-23 Handled is for one time of a series and one that does not slide yet cannot be marked ahead`() =
        withServer {
            val alma = almaWith(plan, planTask("r", repeat = RepeatRuleDto.EveryNDays(5)))
            val bo = helperFor(alma, SEE_ONLY)
            handleSliding(bo, "r", day(5))
            setMoves("r", 3)
            setMoves("r", 3, day(5))
            slidingOf(bo) shouldBe listOf(Sliding("r"), Sliding("r", day(5)))

            handleSliding(bo, "r")

            slidingOf(bo) shouldBe listOf(Sliding("r", day(5)))
        }

    @Test
    fun `AC-36 a Handled Keeps sliding alert does not come again and leaves the sliding task on its own`() =
        withServer {
            val alma = almaWith(plan, planTask("b"))
            val none = ReminderSettingsDto(followUp = FollowUpLevel.NONE)
            shouldApply(alma.token, Action.UpdateReminderSettings("none", none))
            val bo = helperFor(alma)
            (0..2).forEach { endDay(alma, it) }
            val alert = alertsOf(bo).single()
            alert.kind shouldBe AlertKind.KEEPS_SLIDING

            post(HANDLED, bo, """{"alerts": [${alert.id}]}""").status shouldBe HttpStatusCode.NoContent

            alertsOf(bo).shouldBeEmpty()
            slidingOf(bo) shouldBe listOf(Sliding("b"))
            endDay(alma, 3)
            withClue("precondition") { occurrence(alma.id, "b", D).status shouldBe OccurrenceStatus.PLANNED }
            alertsOf(bo).shouldBeEmpty()
        }
}
