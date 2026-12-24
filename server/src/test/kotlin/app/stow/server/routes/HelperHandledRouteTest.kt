package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.ResultResponse
import app.stow.api.TaskDto
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.add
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
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlin.test.Test

/**
 * Spec 005 T-21, first part: the helper marks what is in Attention Handled
 * ("Håndteret"; AC-23, AC-36, with AC-10, AC-15 to AC-17 and AC-19). Tasks that
 * keep sliding are in `HelperSlidingRouteTest`.
 *
 * Contract assumed here (for the implementer):
 * - `Routes.HELPER_HANDLED` = `POST /api/helper/handled`, behind `helperGate`, with a small body. In
 *   `app.stow.api.helper`, `@Serializable`:
 *
 *       data class HandledRequest(
 *           val alerts: List<Long> = emptyList(),             // ids of HelperAlertDto
 *           val waiting: List<HandledTaskDto> = emptyList(),  // times of tasks on the waiting list
 *           val sliding: List<HandledTaskDto> = emptyList(),  // times of tasks that keep sliding
 *       )
 *       data class HandledTaskDto(val taskId: String, val repeatDate: LocalDate)
 *
 *   One request may name several things, as a waiting task and its alert are one line in Attention. They are marked
 *   together, in one transaction.
 * - `204` without a body. `400 invalid_request` when the body is not as above or names nothing.
 *   `403 not_allowed`, and nothing is marked, unless the helper may see all of it now: SEE_PLAN always, GET_ALERTS
 *   for alerts, SEE_HISTORY for the other two. For sliding ones ANSWER_SLIDING will do as well (T-24).
 * - `HelperPlan.alerts` has no Handled ones. `HelperWaitingDto` gets `val handled: Boolean = false`, last: the task
 *   stays in `waiting`, as the Tasks area shows that list too (AC-27).
 * - Migration V19: `helper_alerts.handled_at`, and the table `helper_handled` for the waiting and sliding ones. Its
 *   rows belong to the connection and go with it. They hold ids and dates, no text.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. What cannot be marked (unknown, another connection's, private, no longer waiting) also gives `204` and changes
 *    nothing, as an unknown end note does. So the answer tells nothing, and a repeat is harmless.
 * 2. "Any alert" is also a closed one that is still shown.
 * 3. A Handled alert is as a closed one to `AlertRules` (`open = false`): it does not come again for the same facts.
 *    The row stays for the user's "Alerts sent" (AC-40), and `end` is not touched.
 * 4. A Handled waiting task is back when it has had a place, and then goes to the waiting list anew. For as long as it
 *    waits it stays Handled.
 * 5. An alert and its waiting task are marked apart: only what the request names is marked.
 * 6. Marking is not in the user's activity (AC-40), as it changes nothing of theirs.
 */
class HelperHandledRouteTest : HelperAlertsServerTest() {
    private companion object {
        const val HANDLED = "/api/helper/handled"
        const val NOWHERE = 999_999_999L
    }

    private fun named(
        taskId: String,
        repeatDate: Any = D,
    ) = """{"taskId": "$taskId", "repeatDate": "$repeatDate"}"""

    private suspend fun ApplicationTestBuilder.handle(
        by: User,
        alerts: List<Long> = emptyList(),
        waiting: List<String> = emptyList(),
        sliding: List<String> = emptyList(),
    ): HttpResponse {
        val tasks = { ids: List<String> -> ids.joinToString(",", "[", "]") { named(it) } }
        return post(HANDLED, by, """{"alerts": $alerts, "waiting": ${tasks(waiting)}, "sliding": ${tasks(sliding)}}""")
    }

    private suspend fun HttpResponse.shouldBeDone() = (status to bodyAsText()) shouldBe (HttpStatusCode.NoContent to "")

    /** Each task on the waiting list, and whether it is Handled. */
    private suspend fun ApplicationTestBuilder.waitingOf(helper: User): Map<String, Boolean> =
        helperPlan(helper.token).waiting.shouldNotBeNull().associate { it.taskId to it.handled }

    /** Alma and Bo at 10:00 on D, when [tasks] are late. */
    private suspend fun ApplicationTestBuilder.late(vararg tasks: TaskDto): Pair<User, User> {
        val alma = almaWith(plan, *tasks)
        val bo = helperFor(alma)
        clock.setTo(at(D, time(10)))
        tick(alma.token, plan)
        withClue("precondition") { alertsOf(bo).size shouldBe tasks.size }
        return alma to bo
    }

    /** Alma with the [waitingPlan], where "b" waits from 10:00 on D and Bo has an alert about it. */
    private suspend fun ApplicationTestBuilder.waitingB(permissions: Set<Permission> = SUPPORT): Pair<User, User> {
        val alma = almaWith(waitingPlan, planTask("a", date = day(1), anchored = true), planTask("b"))
        val bo = helperFor(alma, permissions)
        clock.setTo(at(D, time(10)))
        shouldApply(alma.token, Action.PostponeToAnotherDay("wait", "b", D))
        withClue("precondition") { occurrence(alma.id, "b", D).status shouldBe OccurrenceStatus.WAITING }
        return alma to bo
    }

    // ---------------------------------------------------------------- alerts

    @Test
    fun `AC-23 AC-36 a Handled alert is off the list and nothing changes for the user`() =
        withServer {
            val (alma, bo) = late(medicine("m"), medicine("n"))
            val before = helperPlan(bo.token)
            val storedBefore = stored(alma.id)
            val (gone, left) = before.alerts.orEmpty().partition { it.taskId == "m" }

            repeat(2) { handle(bo, alerts = gone.map { it.id }).shouldBeDone() }

            helperPlan(bo.token) shouldBe before.copy(alerts = left, toTell = left.map { it.id })
            stored(alma.id) shouldBe storedBefore
            activityOf(alma).shouldBeEmpty()
            withClue("kept for the user's list (AC-40)") { count(ALERTS_TABLE) shouldBe 2 }
        }

    @Test
    fun `AC-36 a closed alert that is still shown can be marked Handled too`() =
        withServer {
            val (alma, bo) = late(medicine())
            shouldApply(alma.token, Action.MarkDone("done", "m", D))
            val closed = alertsOf(bo).single()
            closed.end shouldBe AlertEnd.DONE

            handle(bo, alerts = listOf(closed.id)).shouldBeDone()

            alertsOf(bo).shouldBeEmpty()
        }

    @Test
    fun `AC-36 AC-19 a Handled alert does not come again for the same dose and the next dose gives its own`() =
        withServer {
            val daily = medicine(repeat = RepeatRuleDto.Daily)
            val (alma, bo) = late(daily)
            handle(bo, alerts = alertsOf(bo).map { it.id }).shouldBeDone()

            clock.setTo(at(D, time(11)))
            tick(alma.token, plan)
            withClue("at a later look") { alertsOf(bo).shouldBeEmpty() }
            shouldApply(alma.token, edit("hide", daily.copy(private = true)), edit("show", daily))
            withClue("after the task was private") { alertsOf(bo).shouldBeEmpty() }
            shouldApply(alma.token, Action.MarkDone("done", "m", D))
            withClue("when it would have closed") { alertsOf(bo).shouldBeEmpty() }

            clock.setTo(at(day(1), time(10)))
            tick(alma.token, plan)
            alertsOf(bo).shouldBeAlerts(lateAlert(date = day(1)))
        }

    // ---------------------------------------------------------------- waiting

    @Test
    fun `AC-23 a Handled waiting task is still on the waiting list and stays Handled while it waits`() =
        withServer {
            val (alma, bo) = waitingB()
            waitingOf(bo) shouldBe mapOf("b" to false)
            val storedBefore = stored(alma.id)

            repeat(2) { handle(bo, waiting = listOf("b")).shouldBeDone() }

            waitingOf(bo) shouldBe mapOf("b" to true)
            stored(alma.id) shouldBe storedBefore
            activityOf(alma).shouldBeEmpty()
            withClue("only what the request names") { alertsOf(bo).map { it.end } shouldBe listOf(null) }
            clock.setTo(at(D, time(12)))
            tick(alma.token, waitingPlan)
            withClue("still waiting at a later look") { waitingOf(bo) shouldBe mapOf("b" to true) }
        }

    @Test
    fun `AC-23 AC-36 a Handled waiting task and its alert are back when it goes to the waiting list anew`() =
        withServer {
            val (alma, bo) = waitingB()
            handle(bo, alerts = alertsOf(bo).map { it.id }, waiting = listOf("b")).shouldBeDone()
            clock.setTo(at(D, time(11)))
            tick(alma.token, waitingPlan)
            waitingOf(bo) shouldBe mapOf("b" to true)
            withClue("no new alert while it waits") { alertsOf(bo).shouldBeEmpty() }

            shouldApply(alma.token, Action.MoveByHand("place", "b", D, day(2), null))
            waitingOf(bo) shouldBe emptyMap()
            clock.setTo(at(D, time(12)))
            shouldApply(alma.token, Action.PostponeToAnotherDay("again", "b", D))

            waitingOf(bo) shouldBe mapOf("b" to false)
            alertsOf(bo).shouldBeAlerts(alert(AlertKind.WAITING, "b", D, at(D, time(12))))
            handle(bo, waiting = listOf("b")).shouldBeDone()
            withClue("it can be marked again") { waitingOf(bo) shouldBe mapOf("b" to true) }
        }

    // ---------------------------------------------------------------- who may, and what gives no hint

    @Test
    fun `AC-17 private and unknown things and those of another connection get one answer and stay as they are`() =
        withServer {
            val task = medicine()
            val (alma, bo) = late(task, medicine("n"))
            putOnWaitingList("n")
            val hiddenAlert = alertsOf(bo).single { it.taskId == "m" }.id
            shouldApply(alma.token, edit("hide", task.copy(private = true)))
            val carl = signUp("Carl")
            clock.setTo(at(D, time(9)))
            val settings = Action.UpdatePlanSettings("s", plan)
            shouldApply(carl.token, settings, add("c", medicine("c")), add("w", planTask("w")))
            val dina = helperFor(carl, nickname = "Dina")
            clock.setTo(at(D, time(10)))
            tick(carl.token, plan)
            putOnWaitingList("w")
            val others = helperPlan(dina.token)
            val own = helperPlan(bo.token)

            handle(
                bo,
                alerts =
                    listOf(
                        others.alerts
                            .shouldNotBeNull()
                            .single()
                            .id,
                    ),
            ).shouldBeDone()
            handle(bo, alerts = listOf(hiddenAlert)).shouldBeDone()
            handle(bo, alerts = listOf(NOWHERE, -1)).shouldBeDone()
            listOf("m", "w", "no-such-id").forEach {
                handle(bo, waiting = listOf(it), sliding = listOf(it)).shouldBeDone()
            }
            post(HANDLED, bo, """{"waiting": [${named("n", day(5))}]}""").shouldBeDone()

            helperPlan(dina.token) shouldBe others
            helperPlan(bo.token) shouldBe own
            shouldApply(alma.token, edit("show", task))
            withClue("shared again") { alertsOf(bo).map { it.id }.contains(hiddenAlert) shouldBe true }
        }

    @Test
    fun `AC-10 AC-20 each kind needs the permission to see it and without one of them nothing is marked`() =
        withServer {
            val (alma, bo) = waitingB()
            val alert = alertsOf(bo).map { it.id }
            val refused = """{"result":"${ResultResponse.NOT_ALLOWED}"}"""

            suspend fun refuses(answer: HttpResponse) =
                (answer.status to answer.bodyAsText()) shouldBe (HttpStatusCode.Forbidden to refused)

            allow(setOf(Permission.SEE_PLAN, Permission.GET_ALERTS))
            refuses(handle(bo, waiting = listOf("b")))
            refuses(handle(bo, waiting = listOf("no-such-id")))
            refuses(handle(bo, sliding = listOf("b")))
            refuses(handle(bo, alerts = alert, waiting = listOf("b")))
            allow(SEE_ONLY)
            refuses(handle(bo, alerts = alert))
            refuses(handle(bo, alerts = listOf(NOWHERE)))
            allow(setOf(Permission.GET_ALERTS, Permission.SEE_HISTORY))
            refuses(handle(bo, alerts = alert, waiting = listOf("b")))
            allow(SUPPORT)
            alertsOf(bo).map { it.id } shouldBe alert
            waitingOf(bo) shouldBe mapOf("b" to false)

            allow(SEE_ONLY)
            handle(bo, waiting = listOf("b")).shouldBeDone()
            allow(setOf(Permission.SEE_PLAN, Permission.GET_ALERTS))
            handle(bo, alerts = alert).shouldBeDone()
            allow(SUPPORT)
            alertsOf(bo).shouldBeEmpty()
            waitingOf(bo) shouldBe mapOf("b" to true)
            withClue("the user is no helper") {
                handle(alma, waiting = listOf("b")).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
            }
        }

    @Test
    fun `AC-15 AC-16 nothing is marked during a pause or after the end and a new connection starts unmarked`() =
        withServer {
            val (alma, bo) = waitingB()
            val alert = alertsOf(bo).map { it.id }
            post(PAUSE, alma, until(day(1))).ok()
            handle(bo, alerts = alert, waiting = listOf("b"))
                .shouldBeJson("""{"result": "paused", "until": "${day(1)}"}""", HttpStatusCode.Forbidden)
            post(PAUSE, alma, RESUME).ok()
            alertsOf(bo).map { it.id } shouldBe alert
            waitingOf(bo) shouldBe mapOf("b" to false)
            handle(bo, waiting = listOf("b")).shouldBeDone()

            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent
            handle(bo, waiting = listOf("b")).shouldRefuse(HttpStatusCode.Forbidden, "not_connected")
            join(alma, bo, SUPPORT)

            waitingOf(bo) shouldBe mapOf("b" to false)
        }

    // ---------------------------------------------------------------- the request

    @Test
    fun `AC-23 an unclear request is refused whole and marks nothing`() =
        withServer {
            val (_, bo) = waitingB()
            val alert = alertsOf(bo).single().id
            val bad =
                listOf(
                    "",
                    "[]",
                    "{}",
                    """{"alerts": [], "waiting": [], "sliding": []}""",
                    """{"alerts": $alert}""",
                    """{"alerts": [$alert, "x"]}""",
                    """{"alerts": [$alert], "waiting": ["b"]}""",
                    """{"alerts": [$alert], "waiting": [{"taskId": "b"}]}""",
                    """{"alerts": [$alert], "waiting": [${named("b", "2026-02-30")}]}""",
                )

            bad.forEach {
                withClue(it) { post(HANDLED, bo, it).shouldRefuse(HttpStatusCode.BadRequest, "invalid_request") }
            }

            alertsOf(bo).map { it.id } shouldContainExactly listOf(alert)
            waitingOf(bo) shouldBe mapOf("b" to false)
        }

    @Test
    fun `AC-23 the same request many times at once is done once and none fails`() =
        withServer {
            val (_, bo) = waitingB()
            val alert = alertsOf(bo).map { it.id }

            val answers =
                coroutineScope { List(8) { async { handle(bo, alert, listOf("b"), listOf("b")) } }.awaitAll() }

            answers.map { it.status }.toSet() shouldBe setOf(HttpStatusCode.NoContent)
            alertsOf(bo).shouldBeEmpty()
            waitingOf(bo) shouldBe mapOf("b" to true)
        }
}
