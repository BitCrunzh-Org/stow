package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.HelperAlertsServerTest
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
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test

/**
 * Spec 005 T-20, second part: who gets the alerts, and that a pause, a
 * permission, a private task or a new connection never brings old ones (AC-15,
 * AC-16, AC-17, AC-19, AC-35). The contract and the readings are on
 * [HelperAlertsServerTest].
 *
 * No scheduler runs here, so the server has not looked by itself when a wait
 * ends: it looks when Alma changes something, or on a `tick`.
 */
class HelperAlertsAccessTest : HelperAlertsServerTest() {
    /** Late at 10:00 every day it is not marked. */
    private val daily = medicine(repeat = RepeatRuleDto.Daily)

    /** One way to stop alerts for a while and to start them again. */
    private class Gap(
        val name: String,
        val start: suspend ApplicationTestBuilder.(alma: User) -> Unit,
        val end: suspend ApplicationTestBuilder.(alma: User, bo: User) -> Unit,
    )

    private val gaps =
        listOf(
            Gap("a pause", { post(PAUSE, it, until(day(7))).ok() }) { alma, _ -> post(PAUSE, alma, RESUME).ok() },
            Gap("a permission taken away", { change(it, SEE_ONLY).ok() }) { alma, _ -> change(alma, SUPPORT).ok() },
            Gap("a permission asked for again", { change(it, SEE_ONLY).ok() }) { alma, bo ->
                post(ASK, bo, permissionsBody(SUPPORT)).ok()
                approve(alma)
            },
        )

    private suspend fun ApplicationTestBuilder.approve(alma: User) {
        val yes = """{"approve": true, "permissions": ${names(SUPPORT)}}"""
        post("$HELPERS/requests/${requestId(alma)}", alma, yes).ok()
    }

    /** Moves the clock on to each of [times] on [date] and has the server look then. */
    private suspend fun ApplicationTestBuilder.lookAt(
        alma: User,
        date: LocalDate,
        vararg times: LocalTime,
    ) = times.forEach {
        clock.setTo(at(date, it))
        tick(alma.token, plan)
    }

    // ---------------------------------------------------------------- AC-15, permissions

    @Test
    fun `AC-15 AC-35 a wait that ended during a pause or without the permission never gives an alert later`() =
        withServer {
            gaps.forEach { gap ->
                freshDatabase()
                clock.setTo(at(D, time(9)))
                val alma = almaWith(plan, daily)
                val bo = helperFor(alma)
                clock.setTo(at(D, time(9, 30)))
                gap.start(this, alma)
                clock.setTo(at(D, time(10, 5)))
                gap.end(this, alma, bo)

                withClue(gap.name) {
                    alertsOf(bo).shouldBeEmpty()
                    lookAt(alma, D, time(11))
                    alertsOf(bo).shouldBeEmpty()
                    lookAt(alma, day(1), time(10))
                    alertsOf(bo).shouldBeAlerts(lateAlert(date = day(1)))
                }
            }
        }

    @Test
    fun `AC-15 AC-35 a wait that ended before the pause or the change gives its alert with the access of then`() =
        withServer {
            gaps.forEach { gap ->
                freshDatabase()
                clock.setTo(at(D, time(9)))
                val alma = almaWith(plan, daily)
                val bo = helperFor(alma)
                clock.setTo(at(D, time(10, 5)))
                gap.start(this, alma)
                clock.setTo(at(D, time(10, 10)))
                gap.end(this, alma, bo)

                withClue(gap.name) { alertsOf(bo).shouldBeAlerts(lateAlert(madeAt = at(D, time(10, 5)))) }
            }
        }

    @Test
    fun `AC-15 after a pause that ends by itself what waits and what was late in it gives no alert`() =
        withServer {
            val alma = almaWith(waitingPlan, medicine(), planTask("a", date = day(1), anchored = true), planTask("b"))
            val bo = helperFor(alma)
            post(PAUSE, alma, until(day(1))).ok()
            clock.setTo(at(D, time(22, 30)))
            tick(alma.token, waitingPlan)
            withClue("precondition") { occurrence(alma.id, "b", D).status shouldBe OccurrenceStatus.WAITING }

            clock.setTo(at(day(1), time(9)))
            alertsOf(bo).shouldBeEmpty()
            tick(alma.token, waitingPlan)

            alertsOf(bo).shouldBeEmpty()
            count(ALERTS_TABLE) shouldBe 0
        }

    @Test
    fun `AC-36 an alert closes also during a pause and without the permission`() =
        withServer {
            gaps.forEach { gap ->
                freshDatabase()
                clock.setTo(at(D, time(9)))
                val alma = almaWith(plan, medicine())
                val bo = helperFor(alma)
                lookAt(alma, D, time(10))
                gap.start(this, alma)
                clock.setTo(at(D, time(10, 35)))
                shouldApply(alma.token, Action.MarkDone("done", "m", D))
                clock.setTo(at(D, time(11)))
                gap.end(this, alma, bo)

                withClue(gap.name) {
                    alertsOf(bo).shouldBeAlerts(lateAlert().closed(AlertEnd.DONE, at(D, time(10, 35))))
                }
            }
        }

    @Test
    fun `AC-20 AC-35 without Get alerts the answer holds no alerts and with it a list also when it is empty`() =
        withServer {
            val alma = signUp("Alma")
            val bo = helperFor(alma)
            withClue("before plan settings") { alertsOf(bo).shouldBeEmpty() }
            shouldApply(alma.token, Action.UpdatePlanSettings("s", plan), Action.AddTask("a", medicine()))
            lookAt(alma, D, time(10))
            val before = getPlan(bo.token).bodyAsText()
            before shouldContain "LATE"

            change(alma, SUPPORT - Permission.GET_ALERTS).ok()

            helperPlan(bo.token).alerts shouldBe null
            getPlan(bo.token).bodyAsText() shouldNotContain "LATE"
        }

    // ---------------------------------------------------------------- AC-17, AC-19

    @Test
    fun `AC-19 a task made private hides its alert and shared again brings it back as it is by then`() =
        withServer {
            val task = medicine(title = "Skiftende opgave")
            val alma = almaWith(plan, task, medicine("n"))
            val bo = helperFor(alma)
            lookAt(alma, D, time(10))
            alertsOf(bo).map { it.taskId }.toSet() shouldBe setOf("m", "n")

            shouldApply(alma.token, edit("hide", task.copy(private = true)))

            alertsOf(bo).shouldBeAlerts(lateAlert("n"))
            getPlan(bo.token).bodyAsText() shouldNotContain "Skiftende"
            clock.setTo(at(D, time(10, 35)))
            shouldApply(alma.token, Action.MarkDone("done", "m", D))
            alertsOf(bo).shouldBeAlerts(lateAlert("n"))

            shouldApply(alma.token, edit("show", task))

            val back = lateAlert().copy(title = "Skiftende opgave").closed(AlertEnd.DONE, at(D, time(10, 35)))
            alertsOf(bo).filter { it.taskId == "m" }.shouldBeAlerts(back)
        }

    // ---------------------------------------------------------------- connections

    @Test
    fun `AC-8 AC-35 a wait that ended before the user settled the connection gives no alert`() =
        withServer {
            val alma = almaWith(plan, daily)
            val bo = signUp("Bo")
            join(alma, bo, offered = SEE_ONLY, asked = SUPPORT)
            clock.setTo(at(D, time(10, 5)))

            approve(alma)

            alertsOf(bo).shouldBeEmpty()
            lookAt(alma, D, time(11))
            alertsOf(bo).shouldBeEmpty()
            lookAt(alma, day(1), time(10))
            alertsOf(bo).shouldBeAlerts(lateAlert(date = day(1)))
        }

    @Test
    fun `AC-16 alerts end with the connection and a new one starts without old ones`() =
        withServer {
            val alma = almaWith(plan, daily)
            val bo = helperFor(alma)
            lookAt(alma, D, time(10))
            alertsOf(bo).shouldBeAlerts(lateAlert())

            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent
            withClue("kept for the user's list (AC-40)") { count(ALERTS_TABLE) shouldBe 1 }
            clock.setTo(at(D, time(10, 20)))
            val carl = helperFor(alma, nickname = "Carl")

            alertsOf(carl).shouldBeEmpty()
            lookAt(alma, D, time(11))
            alertsOf(carl).shouldBeEmpty()
            lookAt(alma, day(1), time(10))
            alertsOf(carl).shouldBeAlerts(lateAlert(date = day(1)))

            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent
            join(alma, bo, SUPPORT)
            withClue("the first helper is back") { alertsOf(bo).shouldBeEmpty() }
        }

    @Test
    fun `AC-35 without a helper nothing gives an alert`() =
        withServer {
            val alma = almaWith(waitingPlan, medicine(), planTask("a", date = day(1), anchored = true), planTask("b"))
            clock.setTo(at(D, time(22, 30)))

            tick(alma.token, waitingPlan)

            withClue("precondition") { occurrence(alma.id, "b", D).status shouldBe OccurrenceStatus.WAITING }
            count(ALERTS_TABLE) shouldBe 0
        }

    @Test
    fun `AC-40 alerts go with the user's account and stay when the helper's is deleted`() =
        withServer {
            val alma = almaWith(plan, daily)
            val bo = helperFor(alma)
            lookAt(alma, D, time(10))
            alertsOf(bo).size shouldBe 1

            execute("DELETE FROM accounts WHERE id = ${bo.id}")
            count(ALERTS_TABLE) shouldBe 1
            lookAt(alma, day(1), time(10))
            count(ALERTS_TABLE) shouldBe 1

            execute("DELETE FROM accounts WHERE id = ${alma.id}")
            count(ALERTS_TABLE) shouldBe 0
        }
}
