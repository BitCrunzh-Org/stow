package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.HelperAlertsServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlin.test.Test

/**
 * Spec 005 T-20, second part: the five alerts through the real routes, and how
 * they close (AC-35, AC-36). The contract and the readings are on
 * [HelperAlertsServerTest]; the job that needs no action is in
 * `HelperAlertJobsTest`, so here a `tick` (the user's settings sent again) is
 * what makes the server look.
 */
class HelperAlertsRouteTest : HelperAlertsServerTest() {
    private companion object {
        val CO_PLANNER = PermissionPreset.CO_PLANNER.permissions
        val FULL_SUPPORT = PermissionPreset.FULL_SUPPORT.permissions
    }

    /** "The dentist", open for D so any time of day will do, with If not done on Tell the helper. */
    private val dentist = planTask("d", anchored = true).copy(ifNotDone = IfNotDone.TELL_HELPER)

    /** Every day is full, so a task with a Done by date is put on that day. */
    private val fullPlan = settings(energyPerDay = 10, busy = busyAllDayEnergy(10))

    private fun answer(
        id: String,
        answer: CheckInAnswer?,
        taskId: String = "d",
        kind: CheckInKind = CheckInKind.APPOINTMENT,
        date: LocalDate = D,
    ): Action = Action.AnswerCheckIn(id, kind, taskId, date, answer)

    /** Alma with the [waitingPlan]: "b" finds no room when D ends, as only D+1 has any and Anchored "a" fills it. */
    private suspend fun ApplicationTestBuilder.almaWithoutRoom(): User =
        almaWith(waitingPlan, planTask("a", date = day(1), anchored = true), planTask("b"))

    private fun waitingB(madeAt: java.time.Instant) = alert(AlertKind.WAITING, "b", D, madeAt)

    // ---------------------------------------------------------------- Late

    @Test
    fun `AC-35 AC-36 medicine at 8 is late once at 10 and its alert closes as done at 10 35`() =
        withServer {
            val alma = almaWith(plan, medicine())
            val bo = helperFor(alma)
            clock.setTo(at(D, time(9, 59)))
            tick(alma.token, plan)
            alertsOf(bo).shouldBeEmpty()

            clock.setTo(at(D, time(10)))
            repeat(2) { tick(alma.token, plan) }
            val open = alertsOf(bo)
            open.shouldBeAlerts(lateAlert())

            clock.setTo(at(D, time(10, 35)))
            repeat(2) { shouldApply(alma.token, Action.MarkDone("done", "m", D)) }

            val closed = alertsOf(bo)
            closed.shouldBeAlerts(lateAlert().closed(AlertEnd.DONE, at(D, time(10, 35))))
            closed.single().id shouldBe open.single().id
        }

    @Test
    fun `AC-35 a done or skipped or private task and one without the setting give no Late alert`() =
        withServer {
            val hidden = medicine("private").copy(private = true)
            val unset = medicine("unset").copy(alertHelperAfterMinutes = null)
            val alma = almaWith(plan, medicine(), medicine("done"), medicine("skipped"), hidden, unset)
            val bo = helperFor(alma)
            shouldApply(alma.token, Action.MarkDone("1", "done", D), Action.MarkSkipped("2", "skipped", D))

            clock.setTo(at(D, time(10)))
            tick(alma.token, plan)
            alertsOf(bo).shouldBeAlerts(lateAlert())

            clock.setTo(at(D, time(10, 5)))
            shouldApply(alma.token, edit("share", hidden.copy(private = false)))
            withClue("a wait that ended while the task was private") { alertsOf(bo).shouldBeAlerts(lateAlert()) }
        }

    // ---------------------------------------------------------------- Not done

    @Test
    fun `AC-35 AC-36 a No to the appointment question gives one alert that closes when it was done after all`() =
        withServer {
            val alma = almaWith(plan, dentist, planTask("unset", anchored = true))
            val bo = helperFor(alma)
            clock.setTo(at(D, time(12)))

            repeat(2) { shouldApply(alma.token, answer("no", CheckInAnswer.NO)) }
            shouldApply(alma.token, answer("again", CheckInAnswer.NO), answer("u", CheckInAnswer.NO, "unset"))

            val notDone = alert(AlertKind.NOT_DONE, "d", D, at(D, time(12))).copy(date = D)
            alertsOf(bo).shouldBeAlerts(notDone)
            clock.setTo(at(D, time(13)))
            shouldApply(alma.token, Action.MarkDone("done", "d", D))
            alertsOf(bo).shouldBeAlerts(notDone.closed(AlertEnd.DONE, at(D, time(13))))
        }

    /** The first answer is the one that is kept (spec 004 AC-17). */
    @Test
    fun `AC-35 a Yes or a dismissal gives no alert and neither does a No that comes after it`() =
        withServer {
            listOf(CheckInAnswer.YES, null).forEach { first ->
                freshDatabase()
                val alma = almaWith(plan, dentist)
                val bo = helperFor(alma)

                shouldApply(alma.token, answer("first", first), answer("second", CheckInAnswer.NO))

                withClue("$first") { alertsOf(bo).shouldBeEmpty() }
            }
        }

    // ---------------------------------------------------------------- Waiting list

    @Test
    fun `AC-35 AC-36 a task on the waiting list gives an alert that closes when it gets a place`() =
        withServer {
            val alma = almaWithoutRoom()
            val bo = helperFor(alma)
            val evening = at(D, time(22, 30))
            clock.setTo(evening)

            repeat(2) { tick(alma.token, waitingPlan) }

            occurrence(alma.id, "b", D).status shouldBe OccurrenceStatus.WAITING
            alertsOf(bo).shouldBeAlerts(waitingB(evening))

            clock.setTo(at(D, time(22, 40)))
            shouldApply(alma.token, delete("room", "a"))

            occurrence(alma.id, "b", D).date shouldBe day(1)
            alertsOf(bo).shouldBeAlerts(waitingB(evening).closed(AlertEnd.PLACED, at(D, time(22, 40))))
        }

    @Test
    fun `AC-35 a task that waits again gives a new alert and the newest is first`() =
        withServer {
            val alma = almaWithoutRoom()
            val bo = helperFor(alma, CO_PLANNER)
            clock.setTo(at(D, time(10)))
            shouldApply(alma.token, Action.PostponeToAnotherDay("1", "b", D))
            clock.setTo(at(D, time(11)))
            shouldApply(alma.token, Action.MoveByHand("2", "b", D, day(2), null))
            clock.setTo(at(D, time(12)))

            withClue("the helper takes it off that day and there is no other") {
                postAsHelper(bo.token, Action.PostponeToAnotherDay("3", "b", D)).results() shouldContainExactly
                    listOf(applied("3"))
            }

            alertsOf(bo).shouldBeAlerts(
                waitingB(at(D, time(12))),
                waitingB(at(D, time(10))).closed(AlertEnd.PLACED, at(D, time(11))),
            )
        }

    @Test
    fun `AC-35 the alert names the time of the task by its repeat date also when it had been moved`() =
        withServer {
            val alma = almaWithoutRoom()
            val bo = helperFor(alma)
            shouldApply(alma.token, Action.MoveByHand("1", "b", D, day(2), null))
            clock.setTo(at(D, time(10)))

            shouldApply(alma.token, Action.PostponeToAnotherDay("2", "b", D))

            occurrence(alma.id, "b", D).status shouldBe OccurrenceStatus.WAITING
            alertsOf(bo).shouldBeAlerts(waitingB(at(D, time(10))))
        }

    // ---------------------------------------------------------------- Done by at risk

    @Test
    fun `AC-35 AC-36 a task put on its full Done by day gives an alert until the date is changed or passes`() =
        withServer {
            val form = planTask("f", doneBy = day(1))
            val alma = almaWith(fullPlan, form, planTask("g", doneBy = day(1)))
            val bo = helperFor(alma)
            val evening = at(D, time(22, 30))
            clock.setTo(evening)

            repeat(2) { tick(alma.token, fullPlan) }

            fun risk(id: String) = alert(AlertKind.DONE_BY_AT_RISK, id, D, evening).copy(date = day(1), doneBy = day(1))
            alertsOf(bo).sortedBy { it.taskId }.shouldBeAlerts(risk("f"), risk("g"))

            clock.setTo(at(day(1), time(9)))
            shouldApply(alma.token, edit("later", form.copy(doneBy = day(5))))
            clock.setTo(at(day(1), time(22, 30)))
            tick(alma.token, fullPlan)

            alertsOf(bo).filter { it.madeAt == risk("f").madeAt }.sortedBy { it.taskId }.shouldBeAlerts(
                risk("f").closed(AlertEnd.DONE_BY_CHANGED, at(day(1), time(9))),
                risk("g").closed(AlertEnd.EXPIRED, at(day(1), time(22, 30))),
            )
        }

    // ---------------------------------------------------------------- Keeps sliding

    /** Task "b" is not done on D, D+1 and D+2 and is moved when each of them ends. */
    private suspend fun ApplicationTestBuilder.slideThreeTimes(user: User) {
        (0..2).forEach { offset ->
            clock.setTo(at(day(offset), time(22, 30)))
            tick(user.token, plan)
        }
        withClue("precondition: moved three times") { occurrence(user.id, "b", D).moveCount shouldBe 3 }
    }

    @Test
    fun `AC-35 AC-36 at follow-up level None the helper is told once that a task keeps sliding until it is answered`() =
        withServer {
            val alma = almaWith(plan, planTask("b"))
            val none = ReminderSettingsDto(followUp = FollowUpLevel.NONE)
            shouldApply(alma.token, Action.UpdateReminderSettings("none", none))
            val bo = helperFor(alma)

            slideThreeTimes(alma)

            val sliding = alert(AlertKind.KEEPS_SLIDING, "b", D, at(day(2), time(22, 30)))
            alertsOf(bo).shouldBeAlerts(sliding)
            clock.setTo(at(day(2), time(22, 40)))
            val keep = answer("keep", CheckInAnswer.KEEP, "b", CheckInKind.KEEPS_SLIDING, day(3))
            postAsHelper(bo.token, keep).results() shouldContainExactly listOf(applied("keep"))
            alertsOf(bo).shouldBeAlerts(sliding.closed(AlertEnd.ANSWERED, at(day(2), time(22, 40))))
        }

    @Test
    fun `AC-35 keeps sliding gives no alert at another level or without the permission to answer`() =
        withServer {
            listOf(
                FollowUpLevel.LIGHT to SUPPORT,
                FollowUpLevel.NONE to SUPPORT - Permission.ANSWER_SLIDING,
            ).forEach { (level, permissions) ->
                freshDatabase()
                clock.setTo(at(D, time(9)))
                val alma = almaWith(plan, planTask("b"))
                val reminders = ReminderSettingsDto(followUp = level)
                shouldApply(alma.token, Action.UpdateReminderSettings("level", reminders))
                val bo = helperFor(alma, permissions)

                slideThreeTimes(alma)

                withClue("$level $permissions") { alertsOf(bo).shouldBeEmpty() }
            }
        }

    // ---------------------------------------------------------------- what the answer holds

    @Test
    fun `AC-36 an alert closes also when the helper marks the task done and tells a skipped one apart`() =
        withServer {
            val alma = almaWith(plan, medicine("m"), medicine("n", time = time(8, 30)))
            val bo = helperFor(alma, FULL_SUPPORT)
            clock.setTo(at(D, time(10)))
            tick(alma.token, plan)
            clock.setTo(at(D, time(10, 30)))
            tick(alma.token, plan)
            clock.setTo(at(D, time(11)))

            postAsHelper(bo.token, Action.MarkDone("1", "m", D)).results() shouldContainExactly listOf(applied("1"))
            shouldApply(alma.token, Action.MarkSkipped("2", "n", D))

            alertsOf(bo).shouldBeAlerts(
                lateAlert("n", time = time(8, 30)).closed(AlertEnd.SKIPPED, at(D, time(11))),
                lateAlert("m").closed(AlertEnd.DONE, at(D, time(11))),
            )
        }

    /** Plan 005 "Migrations": alerts "still read right after a title change". */
    @Test
    fun `AC-35 an alert keeps the title that time of the task had when the alert was made`() =
        withServer {
            val alma = almaWith(plan, medicine(title = "Medicin æøå"), medicine("n", title = "Piller"))
            val bo = helperFor(alma)
            shouldApply(alma.token, Action.EditOccurrence("once", "n", D, title = "Kun halv dosis"))
            clock.setTo(at(D, time(10)))
            tick(alma.token, plan)

            shouldApply(
                alma.token,
                edit("rename", medicine(title = "Vitaminer")),
                Action.EditOccurrence("again", "n", D, title = "Hel dosis"),
            )

            alertsOf(bo).associate { it.taskId to it.title } shouldBe
                mapOf("m" to "Medicin æøå", "n" to "Kun halv dosis")
            withClue("a new title does not close an alert") { alertsOf(bo).mapNotNull { it.end }.shouldBeEmpty() }
        }

    @Test
    fun `AC-36 a closed alert is shown until the day after it closed ends and an open one stays`() =
        withServer {
            val alma = almaWith(plan, medicine("m"), medicine("n"))
            val bo = helperFor(alma)
            clock.setTo(at(D, time(10)))
            tick(alma.token, plan)
            shouldApply(alma.token, Action.MarkDone("done", "m", D))

            clock.setTo(at(day(1), time(23, 59)))
            alertsOf(bo).map { it.taskId to it.end }.toSet() shouldBe setOf("m" to AlertEnd.DONE, "n" to null)

            clock.setTo(at(day(2), time(0)))
            alertsOf(bo).map { it.taskId to it.end } shouldContainExactly listOf("n" to null)
        }

    /** The task is then far behind the days the planner looks at, and still in the plan and not marked. */
    @Test
    fun `AC-36 an alert of an earlier day stays open at every later look until the task is marked`() =
        withServer {
            val alma = almaWith(plan, medicine("m"), medicine("n", date = day(1)))
            val bo = helperFor(alma)
            listOf(D, day(1)).forEach {
                clock.setTo(at(it, time(10)))
                tick(alma.token, plan)
            }
            val both = arrayOf(lateAlert("n", date = day(1)), lateAlert("m"))

            clock.setTo(at(day(3), time(12)))
            tick(alma.token, plan)
            alertsOf(bo).shouldBeAlerts(*both)
            shouldApply(alma.token, Action.MarkDone("done", "n", day(1)))
            alertsOf(bo).shouldBeAlerts(both[0].closed(AlertEnd.DONE, at(day(3), time(12))), both[1])

            clock.setTo(at(day(40), time(12)))
            tick(alma.token, plan)
            alertsOf(bo).shouldBeAlerts(both[1])
        }

    @Test
    fun `AC-40 an alert of a deleted task is gone from the answer and stays stored for the user`() =
        withServer {
            val alma = almaWith(plan, medicine())
            val bo = helperFor(alma)
            clock.setTo(at(D, time(10)))
            tick(alma.token, plan)
            alertsOf(bo) shouldNotBe emptyList<Any>()

            shouldApply(alma.token, delete("delete", "m"))

            alertsOf(bo).shouldBeEmpty()
            count(ALERTS_TABLE) shouldBe 1
        }

    /** Plan 005 "Alerts": "Signals and check-in answers make alerts in the transaction that stores them". */
    @Test
    fun `AC-35 what happened and its alert are stored together or not at all so no alert is lost`() =
        withServer {
            val alma = almaWithoutRoom()
            shouldApply(alma.token, Action.AddTask("dentist", dentist.copy(date = day(1), private = false)))
            val bo = helperFor(alma)
            clock.setTo(at(D, time(22, 30)))
            val no = answer("no", CheckInAnswer.NO, date = day(1))
            val sameSettings = Action.UpdatePlanSettings("same", waitingPlan)
            val fail = "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'no'"
            execute("CREATE TRIGGER broken BEFORE INSERT ON $ALERTS_TABLE FOR EACH ROW $fail")

            listOf(no, sameSettings).forEach {
                postActions(alma.token, it).status shouldBe HttpStatusCode.InternalServerError
            }

            count("check_ins") shouldBe 0
            occurrence(alma.id, "b", D).status shouldBe OccurrenceStatus.PLANNED
            execute("DROP TRIGGER broken")
            shouldApply(alma.token, no)
            tick(alma.token, waitingPlan)
            alertsOf(bo).map { it.kind }.toSet() shouldBe setOf(AlertKind.NOT_DONE, AlertKind.WAITING)
        }
}
