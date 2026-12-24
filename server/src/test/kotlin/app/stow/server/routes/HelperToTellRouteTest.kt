package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.IfNotDone
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.HelperAlertsServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test

/**
 * Spec 005 T-23: which alerts the browser may tell the helper of now (AC-37, with AC-10, AC-19 and AC-36). When that
 * is, is decided by `BrowserAlertTimes` in `shared/domain` and tested there. During a pause there is no plan at all
 * (`HelperGateTest`).
 *
 * Contract assumed here (for the implementer):
 *
 *     // HelperPlan, last: val toTell: List<Long> = emptyList()
 *
 * The ids of those of `alerts` in the same answer that are open and that `BrowserAlertTimes.mayTell` allows with the
 * connection's alert settings, the user's time zone and the time of the request, in the order of `alerts`. Empty
 * without GET_ALERTS now. It is made from the alerts the answer has, so no id of a private task's alert can be in it.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. The page does not know the user's time zone, and is told only what may be told now, not from when. The page
 *    asks every minute, so an alert is told within a minute of when it may be.
 * 2. It says what may be told and not what has been: the page keeps that. So an alert is in it for as long as it is
 *    open and it is not quiet, whether it was emailed or not.
 * 3. It is in the answer, so the `ETag` changes with it and a page that asks with the old one gets the new answer.
 *
 * It is 09:00 on day D, Tuesday 15 December 2026, in Copenhagen. No jobs run here.
 */
class HelperToTellRouteTest : HelperAlertsServerTest() {
    private companion object {
        const val ALERT_SETTINGS = "/api/helper/alert-settings"
        const val HANDLED = "/api/helper/handled"
    }

    /** [notDone] gives an alert about it. */
    private fun appointment(id: String): TaskDto = planTask(id, anchored = true).copy(ifNotDone = IfNotDone.TELL_HELPER)

    private suspend fun ApplicationTestBuilder.notDone(
        user: User,
        id: String,
    ) = shouldApply(user.token, Action.AnswerCheckIn("no-$id", CheckInKind.APPOINTMENT, id, D, CheckInAnswer.NO))

    private suspend fun ApplicationTestBuilder.set(
        helper: User,
        email: Boolean = true,
        browser: Boolean = true,
        daily: Boolean = false,
    ) {
        val json =
            """{"email": $email, "browser": $browser, "daily": $daily, "quietStart": "22:00", "quietEnd": "07:00"}"""
        send(HttpMethod.Patch, ALERT_SETTINGS, json, bearer = helper.token).status shouldBe HttpStatusCode.NoContent
    }

    private fun moveTo(
        date: LocalDate,
        time: LocalTime,
    ) = clock.setTo(at(date, time))

    /** The tasks of the alerts the browser may tell [helper] of now, in the order of the answer. */
    private suspend fun ApplicationTestBuilder.toldOf(helper: User): List<String> {
        val answer = helperPlan(helper.token)
        val alerts = answer.alerts.orEmpty().associate { it.id to it.taskId }
        return answer.toTell.map { id -> withClue("alert $id is in the answer") { alerts[id].shouldNotBeNull() } }
    }

    @Test
    fun `AC-37 an alert may be told at once whether it was emailed or not and only with the browser on`() =
        withServer {
            val alma = almaWith(plan, appointment("a"), appointment("b"))
            val bo = helperFor(alma)
            toldOf(bo).shouldBeEmpty()

            notDone(alma, "a")
            moveTo(D, time(10))
            notDone(alma, "b")

            withClue("newest first, as the alerts") { toldOf(bo) shouldBe listOf("b", "a") }
            execute("UPDATE $ALERTS_TABLE SET mailed_at = made_at WHERE task_id = 'a'")
            toldOf(bo) shouldBe listOf("b", "a")
            set(bo, email = false)
            toldOf(bo) shouldBe listOf("b", "a")
            set(bo, browser = false)
            toldOf(bo).shouldBeEmpty()
            withClue("they are still in Attention") { alertsOf(bo).size shouldBe 2 }
        }

    /** Nothing happens in the plan at 07:00, so only what may be told makes the answer another. */
    @Test
    fun `AC-37 AC-21 an alert in quiet hours waits until they end and the page's next question gets it then`() =
        withServer {
            val alma = almaWith(plan, appointment("a"))
            val bo = helperFor(alma)
            moveTo(D, time(23))
            notDone(alma, "a")
            toldOf(bo).shouldBeEmpty()
            moveTo(day(1), time(6, 58))
            val quiet = getPlan(bo.token)
            val etag = quiet.headers[HttpHeaders.ETag]
            moveTo(day(1), time(6, 59))
            getPlan(bo.token, ifNoneMatch = etag).status shouldBe HttpStatusCode.NotModified

            moveTo(day(1), time(7))

            val after = getPlan(bo.token, ifNoneMatch = etag).plan()
            after shouldBe quiet.plan().copy(toTell = after.alerts.orEmpty().map { it.id })
            after.toTell.size shouldBe 1
            moveTo(day(1), time(22))
            withClue("the next evening") { toldOf(bo).shouldBeEmpty() }
        }

    @Test
    fun `AC-37 with one summary a day the alerts of a day may be told from 8 the next morning`() =
        withServer {
            val alma = almaWith(plan, appointment("a"), appointment("b"), appointment("c"))
            val bo = helperFor(alma)
            set(bo, daily = true)
            notDone(alma, "a")
            moveTo(D, time(15))
            notDone(alma, "b")
            toldOf(bo).shouldBeEmpty()

            moveTo(day(1), time(7, 59))
            toldOf(bo).shouldBeEmpty()
            moveTo(day(1), time(8))
            toldOf(bo) shouldBe listOf("b", "a")
            moveTo(day(1), time(9))
            notDone(alma, "c")
            withClue("c is for the next morning") { toldOf(bo) shouldBe listOf("b", "a") }
        }

    /** 09:00 in Copenhagen is 03:00 in New York, where the quiet hours end at 13:00 in Copenhagen. */
    @Test
    fun `AC-37 quiet hours follow the user's time zone`() =
        withServer {
            val alma = almaWith(settings(timeZone = "America/New_York"), appointment("a"))
            val bo = helperFor(alma)
            notDone(alma, "a")
            alertsOf(bo).size shouldBe 1

            moveTo(D, time(12, 59))
            toldOf(bo).shouldBeEmpty()
            moveTo(D, time(13))
            toldOf(bo) shouldBe listOf("a")
        }

    @Test
    fun `AC-10 AC-19 AC-36 no closed Handled or private alert is told and none at all without Get alerts`() =
        withServer {
            val tasks = listOf("closed", "handled", "hidden", "open").map { medicine(it) }
            val alma = almaWith(plan, *tasks.toTypedArray())
            val bo = helperFor(alma)
            moveTo(D, time(10))
            tick(alma.token, plan)
            toldOf(bo).toSet() shouldBe tasks.map { it.id }.toSet()

            shouldApply(alma.token, Action.MarkDone("done", "closed", D))
            val handled = alertsOf(bo).single { it.taskId == "handled" }.id
            post(HANDLED, bo, """{"alerts": [$handled]}""").status shouldBe HttpStatusCode.NoContent
            shouldApply(alma.token, edit("hide", medicine("hidden").copy(private = true)))

            toldOf(bo) shouldBe listOf("open")
            withClue("a closed one is still shown") {
                alertsOf(bo).map { it.taskId }.toSet() shouldBe setOf("closed", "open")
            }
            change(alma, SUPPORT - Permission.GET_ALERTS).ok()
            helperPlan(bo.token).toTell.shouldBeEmpty()
            change(alma, SUPPORT).ok()
            toldOf(bo) shouldBe listOf("open")
        }
}
