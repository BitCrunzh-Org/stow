package app.stow.domain.helper

import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInAnswer.NO
import app.stow.domain.FollowUpLevel
import app.stow.domain.IfNotDone
import app.stow.domain.OccurrenceStatus
import app.stow.domain.OccurrenceStatus.CANCELLED
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.MISSED
import app.stow.domain.OccurrenceStatus.SKIPPED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.domain.Task
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * Slice 005 T-20, first part: the alerts a check-in answer or a plan change
 * gives (spec 005 AC-35): **Not done**, **Waiting list**, **Done by at risk**
 * and **Keeps sliding**. The expected API is in [AlertRulesLateTest].
 *
 * Readings:
 * 6. These four come from what just happened, not from how the plan is, so one
 *    that happened in a pause, without the permission or while the task was
 *    private never comes later (AC-15).
 * 7. What happened gives an alert only if it is still so in the plan given: a
 *    task that got a place in the same look gives none.
 * 8. The answer's day is the day the occurrence is on, as the phone sends it.
 * 9. Not done comes once for each occurrence and Keeps sliding once for each task
 *    (AC-39 "asked once"), also after they closed. The other two come again when
 *    it happens again, but never while the first is still open.
 */
class AlertRulesEventsTest {
    private val waiting = AlertEvent(AlertKind.WAITING, photos().id, MONDAY)
    private val atRisk = AlertEvent(AlertKind.DONE_BY_AT_RISK, housingForm().id, MONDAY)
    private val sliding = AlertEvent(AlertKind.KEEPS_SLIDING, photos().id, MONDAY)

    private fun answered(
        answer: CheckInAnswer?,
        task: Task = dentist(),
        status: OccurrenceStatus = MISSED,
        access: HelperAccess? = SUPPORT_ACCESS,
        alerts: List<HelperAlert> = emptyList(),
    ) = look(
        task,
        dentist().occurrence(TUESDAY, status = status),
        now = WEDNESDAY.at(9),
        lookedAt = TUESDAY.at(12),
        access = access,
        alerts = alerts,
        answers = listOf(wentToDentist(answer)),
    ).opened

    private fun wentWaiting(
        task: Task = photos(),
        status: OccurrenceStatus = WAITING,
        access: HelperAccess? = SUPPORT_ACCESS,
        alerts: List<HelperAlert> = emptyList(),
        events: List<AlertEvent> = listOf(waiting),
    ) = look(
        task,
        photos().occurrence(MONDAY, status = status),
        access = access,
        alerts = alerts,
        events = events,
    ).opened

    private fun putOnDoneByDay(
        task: Task = housingForm(),
        occurrence: AlertOccurrence = housingForm().occurrence(MONDAY, date = FRIDAY),
        access: HelperAccess? = SUPPORT_ACCESS,
        alerts: List<HelperAlert> = emptyList(),
    ) = look(task, occurrence, access = access, alerts = alerts, events = listOf(atRisk)).opened

    private fun slid(
        task: Task = photos(),
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        access: HelperAccess? = SUPPORT_ACCESS,
        followUp: FollowUpLevel = FollowUpLevel.NONE,
        alerts: List<HelperAlert> = emptyList(),
    ) = look(
        task,
        photos().occurrence(MONDAY, date = WEDNESDAY, status = status),
        access = access,
        followUp = followUp,
        alerts = alerts,
        events = listOf(sliding),
    ).opened

    // Not done

    @Test
    fun `AC-35 No to the appointment question tells the helper which day it was`() {
        assertEquals(listOf(notDoneFacts()), answered(NO))
    }

    @Test
    fun `AC-35 the alert names the day the appointment was on and not its repeat date`() {
        val task = dentist()

        val result =
            look(
                task,
                task.occurrence(MONDAY, date = TUESDAY, status = MISSED),
                now = WEDNESDAY.at(9),
                answers = listOf(wentToDentist(NO)),
            )

        assertEquals(listOf(notDoneFacts().copy(repeatDate = MONDAY, date = TUESDAY)), result.opened)
    }

    @Test
    fun `AC-35 Yes or a dismissed appointment question gives no alert`() {
        assertEquals(emptyList(), answered(CheckInAnswer.YES))
        assertEquals(emptyList(), answered(null))
    }

    @Test
    fun `AC-35 No gives an alert only when If not done is Tell the helper`() {
        for (ifNotDone in IfNotDone.entries - IfNotDone.TELL_HELPER) {
            assertEquals(emptyList(), answered(NO, dentist(ifNotDone)), "$ifNotDone")
        }
    }

    @Test
    fun `AC-35 No gives no alert for an appointment that is done or skipped by now`() {
        for (status in listOf(DONE, SKIPPED, CANCELLED)) {
            assertEquals(emptyList(), answered(NO, status = status), "$status")
        }
    }

    @Test
    fun `AC-35 the same answer again gives no second alert`() {
        assertEquals(emptyList(), answered(NO, alerts = listOf(notDoneFacts().stored())))
        assertEquals(emptyList(), answered(NO, alerts = listOf(notDoneFacts().stored(open = false))))
    }

    @Test
    fun `AC-35 an answer about a task or a day not in the plan gives no alert`() {
        val task = dentist()

        val gone = look(null, answers = listOf(wentToDentist(NO)))
        val otherDay = look(task, task.occurrence(WEDNESDAY), answers = listOf(wentToDentist(NO)))

        assertEquals(emptyList(), gone.opened)
        assertEquals(emptyList(), otherDay.opened)
    }

    // Waiting list

    @Test
    fun `AC-35 a task that goes to the waiting list gives an alert without a day`() {
        assertEquals(listOf(waitingFacts()), wentWaiting())
    }

    @Test
    fun `AC-35 a task that has waited since before gives no alert`() {
        assertEquals(emptyList(), wentWaiting(events = emptyList()))
    }

    @Test
    fun `AC-35 a task that no longer waits at the look gives no waiting alert`() {
        for (status in OccurrenceStatus.entries - WAITING) {
            assertEquals(emptyList(), wentWaiting(status = status), "$status")
        }
    }

    @Test
    fun `AC-35 the same waiting task gives no second alert while the first is open`() {
        assertEquals(emptyList(), wentWaiting(alerts = listOf(waitingFacts().stored())))
    }

    @Test
    fun `AC-36 a Handled waiting alert does not come again while the task just goes on waiting`() {
        val handled = waitingFacts().stored(open = false)

        assertEquals(emptyList(), wentWaiting(alerts = listOf(handled), events = emptyList()))
    }

    @Test
    fun `AC-36 a task that got a place and goes to the waiting list again gives a new alert`() {
        assertEquals(listOf(waitingFacts()), wentWaiting(alerts = listOf(waitingFacts().stored(open = false))))
    }

    // Done by at risk

    @Test
    fun `AC-35 a task put on its Done by day gives an alert with that day and the date`() {
        assertEquals(listOf(atRiskFacts()), putOnDoneByDay())
    }

    @Test
    fun `AC-35 a task no longer on its Done by day at the look gives no alert`() {
        val form = housingForm()
        val elsewhere =
            listOf(
                form.occurrence(MONDAY, date = WEDNESDAY),
                form.occurrence(MONDAY, date = FRIDAY, status = DONE),
                form.occurrence(MONDAY, date = FRIDAY, status = SKIPPED),
                form.occurrence(MONDAY, date = FRIDAY, status = WAITING),
                form.occurrence(MONDAY, date = FRIDAY, status = EXPIRED),
            )
        for (occurrence in elsewhere) {
            assertEquals(emptyList(), putOnDoneByDay(occurrence = occurrence), "$occurrence")
        }
    }

    @Test
    fun `AC-35 the same task at risk gives no second alert while the first is open`() {
        assertEquals(emptyList(), putOnDoneByDay(alerts = listOf(atRiskFacts().stored())))
    }

    @Test
    fun `AC-36 a task put on its Done by day again after the alert closed gives a new one`() {
        assertEquals(listOf(atRiskFacts()), putOnDoneByDay(alerts = listOf(atRiskFacts().stored(open = false))))
    }

    // Keeps sliding

    @Test
    fun `AC-35 a task that keeps sliding goes to the helper at follow-up level None`() {
        assertEquals(listOf(slidingFacts()), slid())
    }

    @Test
    fun `AC-35 at Light and Daily the user is asked and the helper gets no alert`() {
        assertEquals(emptyList(), slid(followUp = FollowUpLevel.LIGHT))
        assertEquals(emptyList(), slid(followUp = FollowUpLevel.DAILY))
    }

    @Test
    fun `AC-35 keeps sliding needs both Get alerts and Answer keeps sliding`() {
        val both = setOf(Permission.GET_ALERTS, Permission.ANSWER_SLIDING)

        assertEquals(listOf(slidingFacts()), slid(access = access(both)))
        for (missing in both) {
            assertEquals(emptyList(), slid(access = access(Permission.entries.toSet() - missing)), "$missing")
        }
    }

    @Test
    fun `AC-35 keeps sliding is asked once for each task also after the alert closed`() {
        val lastWeek = slidingFacts().copy(repeatDate = LocalDate(2026, 12, 7))

        assertEquals(emptyList(), slid(alerts = listOf(slidingFacts().stored())))
        assertEquals(emptyList(), slid(alerts = listOf(lastWeek.stored(open = false))))
    }

    @Test
    fun `AC-35 a sliding task that is done or skipped by now gives no alert`() {
        for (status in listOf(DONE, SKIPPED, CANCELLED, EXPIRED)) {
            assertEquals(emptyList(), slid(status = status), "$status")
        }
    }

    @Test
    fun `AC-35 a sliding task that ended on the waiting list gives both alerts`() {
        val task = photos()

        val result =
            look(
                task,
                task.occurrence(MONDAY, status = WAITING),
                followUp = FollowUpLevel.NONE,
                events = listOf(waiting, sliding),
            )

        assertEquals(setOf(waitingFacts(), slidingFacts()), result.opened.toSet())
        assertEquals(2, result.opened.size)
    }

    // All four

    /** The four alerts for a helper with [access], and for tasks that are [private] or not. */
    private fun allFour(
        access: HelperAccess? = SUPPORT_ACCESS,
        private: Boolean = false,
    ) = answered(NO, dentist(private = private), access = access) +
        wentWaiting(photos(private), access = access) +
        putOnDoneByDay(housingForm(private = private), access = access) +
        slid(photos(private), access = access)

    @Test
    fun `AC-17 a private task gives none of the alerts`() {
        assertEquals(4, allFour().size)
        assertEquals(emptyList(), allFour(private = true))
    }

    @Test
    fun `AC-35 no connection or no Get alerts gives none of the alerts`() {
        assertEquals(emptyList(), allFour(access = null))
        assertEquals(emptyList(), allFour(access(Permission.entries.toSet() - Permission.GET_ALERTS)))
    }

    @Test
    fun `AC-15 a pause gives none of the alerts and its end does not either`() {
        val paused = access(PermissionPreset.SUPPORT.permissions, pausedUntil = SUNDAY.at(0))

        assertEquals(emptyList(), allFour(paused))
        val waitingSincePause =
            look(photos(), photos().occurrence(MONDAY, status = WAITING), access = paused, now = SUNDAY.at(8))
        assertEquals(emptyList(), waitingSincePause.opened)
    }

    @Test
    fun `AC-35 an event about a task or time not in the plan gives no alert`() {
        assertEquals(emptyList(), look(null, events = listOf(waiting)).opened)
        assertEquals(emptyList(), look(photos(), events = listOf(waiting)).opened)
    }

    @Test
    fun `AC-35 Late and Not done are not events of the planner`() {
        assertFailsWith<IllegalArgumentException> { AlertEvent(AlertKind.LATE, photos().id, MONDAY) }
        assertFailsWith<IllegalArgumentException> { AlertEvent(AlertKind.NOT_DONE, photos().id, MONDAY) }
    }
}
