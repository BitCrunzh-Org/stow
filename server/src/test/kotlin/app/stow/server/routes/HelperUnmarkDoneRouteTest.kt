package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.helper.HelperEndedDto
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.HelperAlertsServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * Slice 003 T-42 (AC-39a) and spec 005 AC-49: what the helper gets when a mark
 * as done is taken back, by the user or by them. Statistics, the day's load and
 * the alerts follow the task as any other that is not done. Which alerts there
 * are is in `AlertRulesTakenBackTest` in `shared/domain`.
 *
 * That the helper needs the permission to mark, and what they are told about a
 * private or unknown task, is in `HelperActionsRouteTest`; the line in Activity
 * is in `HelperActivityRouteTest`.
 */
class HelperUnmarkDoneRouteTest : HelperAlertsServerTest() {
    private val done = Action.MarkDone("done", "m", D)
    private val back = Action.UnmarkDone("back", "m", D)

    @Test
    fun `AC-39a AC-35 a late task whose tick is taken back gives a new alert and the first stays as done`() =
        withServer {
            val alma = almaWith(plan, medicine())
            val bo = helperFor(alma)
            clock.setTo(at(D, time(10)))
            tick(alma.token, plan)
            clock.setTo(at(D, time(10, 35)))
            shouldApply(alma.token, done)

            clock.setTo(at(D, time(11)))
            shouldApply(alma.token, back)
            repeat(2) { tick(alma.token, plan) }

            alertsOf(bo).shouldBeAlerts(
                lateAlert(madeAt = at(D, time(11))),
                lateAlert().closed(AlertEnd.DONE, at(D, time(10, 35))),
            )
        }

    @Test
    fun `AC-39a AC-35 a tick taken back before the wait has passed gives its alert when it has`() =
        withServer {
            val alma = almaWith(plan, medicine())
            val bo = helperFor(alma)
            shouldApply(alma.token, done, back)
            alertsOf(bo).shouldBeEmpty()

            clock.setTo(at(D, time(10)))
            tick(alma.token, plan)

            alertsOf(bo).shouldBeAlerts(lateAlert())
        }

    @Test
    fun `AC-39a AC-26 AC-18 the statistics and the day's load count the task as not done again`() =
        withServer {
            val alma = almaWith(plan, planTask("m", anchored = true), planTask("late", anchored = true))
            val bo = helperFor(alma)
            val before = helperPlan(bo.token)
            shouldApply(alma.token, done)
            helperPlan(bo.token).days.first().tasks shouldBe 1

            shouldApply(alma.token, back)

            val after = helperPlan(bo.token)
            after.statistics shouldBe emptyList()
            after.days shouldBe before.days
            after.occurrences shouldBe before.occurrences

            clock.setTo(at(day(1), time(9)))
            shouldApply(alma.token, Action.MarkDone("late-1", "late", D))
            shouldApply(alma.token, Action.UnmarkDone("late-2", "late", D))
            helperPlan(bo.token).statistics shouldBe
                listOf("late", "m").map { HelperEndedDto(it, D, done = false, moves = 0) }
        }

    @Test
    fun `AC-49 a helper who may mark tasks takes back a mark of the user and one who may not does not`() =
        withServer {
            val alma = almaWith(plan, planTask("m"))
            val bo = helperFor(alma, PermissionPreset.FULL_SUPPORT.permissions)
            shouldApply(alma.token, done)

            postAsHelper(bo.token, back).results()

            helperPlan(bo.token).occurrences.single().status shouldBe OccurrenceStatus.PLANNED
            shouldApply(alma.token, Action.MarkDone("again", "m", D))
            allow(SEE_ONLY)
            postAsHelper(bo.token, Action.UnmarkDone("no", "m", D)).results() shouldContainExactly
                listOf(rejected("no", NOT_ALLOWED))
            helperPlan(bo.token).occurrences.single().status shouldBe OccurrenceStatus.DONE
        }
}
