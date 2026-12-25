package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * T-7a (AC-16, PR #56 review): a plan action on a task the account has, sent
 * before the account has any plan settings, no longer applies (the plan
 * cannot be worked out yet): it is rejected `NOT_APPLICABLE`, not
 * `TASK_NOT_FOUND`, and changes nothing. A task id the account does not have
 * still gets `TASK_NOT_FOUND`.
 *
 * Scenarios are described on [PlanServerTest]; here the account only adds
 * tasks and has never sent `UpdatePlanSettings`. The occurrence is named by
 * the task's own date (the first date its rule gives).
 */
class NoPlanSettingsYetTest : PlanServerTest() {
    private val fixed = planTask("t1", time = time(10))
    private val open = planTask("t2")

    @Test
    fun `AC-16 a plan action on an existing task before any plan settings exist is rejected NOT_APPLICABLE`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("a1", fixed), add("a2", open)).results() shouldContainExactly
                listOf(applied("a1"), applied("a2"))
            val id = accountIdOf("alice@example.test")
            val occurrencesBefore = plans.occurrences(id)

            val actions =
                listOf(
                    Action.MarkDone("c1", "t1", D),
                    Action.MarkSkipped("c2", "t2", D),
                    Action.PostponeReminder("c3", "t1", D, 15),
                    Action.MoveByHand("c4", "t2", D, day(3), null),
                    Action.MoveByHand("c5", "t1", D, day(2), time(15)),
                    Action.ReplanExpired("c6", "t2", D),
                    Action.UnmarkDone("c7", "t1", D),
                )
            postActions(token, *actions.toTypedArray()).results() shouldContainExactly
                actions.map { rejected(it.clientActionId, NOT_APPLICABLE) }

            plans.settings(id) shouldBe null
            plans.occurrences(id) shouldContainExactly occurrencesBefore
            plans.moves(id).shouldBeEmpty()
            tasks.get(id, "t1") shouldBe fixed
            tasks.get(id, "t2") shouldBe open
        }

    @Test
    fun `AC-16 before any plan settings exist a missing task still gets TASK_NOT_FOUND`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("a1", fixed)).results() shouldContainExactly listOf(applied("a1"))

            val actions =
                listOf(
                    Action.MarkDone("c1", "missing", D),
                    Action.MarkSkipped("c2", "missing", D),
                    Action.PostponeReminder("c3", "missing", D, 15),
                    Action.MoveByHand("c4", "missing", D, day(3), null),
                    Action.ReplanExpired("c5", "missing", D),
                    Action.UnmarkDone("c6", "missing", D),
                )
            postActions(token, *actions.toTypedArray()).results() shouldContainExactly
                actions.map { rejected(it.clientActionId, TASK_NOT_FOUND) }
        }

    @Test
    fun `AC-16 in one batch before settings an existing task gets NOT_APPLICABLE, a missing one TASK_NOT_FOUND`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            postActions(
                token,
                add("a1", open),
                Action.MarkDone("c1", "t2", D),
                Action.MarkDone("c2", "missing", D),
            ).results() shouldContainExactly
                listOf(applied("a1"), rejected("c1", NOT_APPLICABLE), rejected("c2", TASK_NOT_FOUND))
        }

    @Test
    fun `AC-16 once plan settings are stored the same action on the task applies`() =
        withServer {
            val token = signIn("alice@example.test", clock)
            postActions(token, add("a1", open), Action.MarkDone("c1", "t2", D)).results() shouldContainExactly
                listOf(applied("a1"), rejected("c1", NOT_APPLICABLE))
            val id = accountIdOf("alice@example.test")

            postActions(token, Action.UpdatePlanSettings("s1", plan)).results() shouldContainExactly
                listOf(applied("s1"))
            postActions(token, Action.MarkDone("c2", "t2", D)).results() shouldContainExactly listOf(applied("c2"))

            occurrence(id, "t2", D).status shouldBe DONE
        }
}
