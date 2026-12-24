package app.stow.domain.helper

import app.stow.domain.CheckIn
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.OccurrenceStatus.CANCELLED
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.domain.OccurrenceStatus.EXPIRED
import app.stow.domain.OccurrenceStatus.MISSED
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.SKIPPED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.domain.Task
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 005 T-20, first part: when an open alert no longer holds (spec 005
 * AC-36; *Helpers* "When an alert closes"). The expected API is in
 * [AlertRulesLateTest].
 *
 * Readings:
 * 10. An alert closes when what its text says is no longer so. A changed setting,
 *     such as Alert helper if late or the follow-up level, does not close it.
 * 11. It closes at `now`, so "Done at 10:35" is when the server got the mark.
 * 12. Alerts close whatever the helper's access is, so none is out of date after
 *     a pause. That a connection has ended closes nothing here.
 * 13. A task made private does not close its alert: the helper's answer leaves it
 *     out while the task is private, and it is back when the task is shared again
 *     (AC-19, plan 005 "Migrations"). Private or not, it closes as usual.
 * 14. Late and Not done hold until the task is marked, or is no longer on the day
 *     (for Late: and time) they name. A late task on the waiting list has MOVED.
 * 15. Done by at risk holds while the task is Planned on its Done by day, also if
 *     that day gets room again: the planner put it there as it had no other place.
 * 16. Any answer to "This one keeps sliding" closes it, also a dismissal, as it
 *     is not asked again. Moving once more does not.
 */
class AlertRulesClosingTest {
    private val medicine = medicine()
    private val late = lateFacts(medicine).stored()
    private val notDone = notDoneFacts().stored()
    private val waiting = waitingFacts().stored()
    private val atRisk = atRiskFacts().stored()
    private val sliding = slidingFacts().stored()

    private val now = MONDAY.at(10, 35)

    /** How [alert] ends in a look at 10:35 with [task] and [occurrence] as they are now; null while it is open. */
    private fun endOf(
        alert: HelperAlert,
        task: Task?,
        occurrence: AlertOccurrence?,
        access: HelperAccess? = SUPPORT_ACCESS,
        answers: List<CheckIn> = emptyList(),
    ): AlertEnd? {
        val result =
            look(
                task,
                *listOfNotNull(occurrence).toTypedArray(),
                now = now,
                lookedAt = MONDAY.at(10),
                access = access,
                followUp = FollowUpLevel.NONE,
                alerts = listOf(alert),
                answers = answers,
            )
        assertEquals(emptyList(), result.opened)
        result.closed.forEach { assertEquals(AlertClosing(alert, it.end, now), it) }
        return result.closed.singleOrNull()?.end
    }

    private fun endsByStatus(
        alert: HelperAlert,
        task: Task,
        at: AlertOccurrence,
    ): Map<OccurrenceStatus, AlertEnd?> =
        (OccurrenceStatus.entries - OccurrenceStatus.MOVED).associateWith { status ->
            endOf(alert, task, at.copy(occurrence = at.occurrence.copy(status = status)))
        }

    @Test
    fun `AC-36 a Late alert closes as Done at 10 35 when the task is marked done then`() {
        val result =
            look(
                medicine,
                medicine.occurrence(MONDAY, status = DONE),
                now = MONDAY.at(10, 35),
                lookedAt = MONDAY.at(10),
                alerts = listOf(late),
            )

        assertEquals(listOf(AlertClosing(late, AlertEnd.DONE, MONDAY.at(10, 35))), result.closed)
        assertEquals(emptyList(), result.opened)
    }

    @Test
    fun `AC-36 a Late alert stays while the task is not marked and closes with any other status`() {
        val expected =
            mapOf(
                PLANNED to null,
                MISSED to null,
                EXPIRED to null,
                DONE to AlertEnd.DONE,
                SKIPPED to AlertEnd.SKIPPED,
                CANCELLED to AlertEnd.CANCELLED,
                WAITING to AlertEnd.MOVED,
            )

        assertEquals(expected, endsByStatus(late, medicine, medicine.occurrence(MONDAY)))
    }

    @Test
    fun `AC-36 a Late alert closes when the task gets another day or time`() {
        assertEquals(AlertEnd.MOVED, endOf(late, medicine, medicine.occurrence(MONDAY, date = TUESDAY)))
        assertEquals(AlertEnd.MOVED, endOf(late, medicine, medicine.occurrence(MONDAY, time = TEN)))
        assertEquals(AlertEnd.MOVED, endOf(late, medicine, medicine.occurrence(MONDAY, time = null)))
    }

    @Test
    fun `AC-36 a Late alert stays when Alert helper if late is switched off`() {
        assertEquals(null, endOf(late, medicine(alertAfter = null), medicine.occurrence(MONDAY)))
    }

    @Test
    fun `AC-36 another day of the same series being done does not close the alert`() {
        val result =
            look(
                medicine,
                medicine.occurrence(MONDAY, status = MISSED),
                medicine.occurrence(TUESDAY, status = DONE),
                now = TUESDAY.at(9),
                lookedAt = MONDAY.at(12),
                alerts = listOf(late),
            )

        assertEquals(emptyList(), result.closed)
    }

    @Test
    fun `AC-36 a Not done alert stays while the task is not marked and closes with any other status`() {
        val expected =
            mapOf(
                PLANNED to null,
                MISSED to null,
                EXPIRED to null,
                DONE to AlertEnd.DONE,
                SKIPPED to AlertEnd.SKIPPED,
                CANCELLED to AlertEnd.CANCELLED,
                WAITING to AlertEnd.MOVED,
            )

        assertEquals(expected, endsByStatus(notDone, dentist(), dentist().occurrence(TUESDAY)))
    }

    @Test
    fun `AC-36 a Not done alert closes when the appointment gets another day`() {
        assertEquals(AlertEnd.MOVED, endOf(notDone, dentist(), dentist().occurrence(TUESDAY, date = FRIDAY)))
    }

    @Test
    fun `AC-36 a waiting task that got a place closes its alert`() {
        assertEquals(AlertEnd.PLACED, endOf(waiting, photos(), photos().occurrence(MONDAY, date = WEDNESDAY)))
    }

    @Test
    fun `AC-36 a waiting alert stays while the task waits and closes with any other status`() {
        val expected =
            mapOf(
                WAITING to null,
                PLANNED to AlertEnd.PLACED,
                // It got a place, was Anchored there and was then missed.
                MISSED to AlertEnd.PLACED,
                DONE to AlertEnd.DONE,
                SKIPPED to AlertEnd.SKIPPED,
                CANCELLED to AlertEnd.CANCELLED,
                EXPIRED to AlertEnd.EXPIRED,
            )

        assertEquals(expected, endsByStatus(waiting, photos(), photos().occurrence(MONDAY)))
    }

    @Test
    fun `AC-36 a Done by alert stays on the Done by day and closes with any other status`() {
        val form = housingForm()
        val ends = endsByStatus(atRisk, form, form.occurrence(MONDAY, date = FRIDAY))
        val expected =
            mapOf(
                PLANNED to null,
                DONE to AlertEnd.DONE,
                SKIPPED to AlertEnd.SKIPPED,
                CANCELLED to AlertEnd.CANCELLED,
                EXPIRED to AlertEnd.EXPIRED,
                WAITING to AlertEnd.MOVED,
            )

        assertEquals(expected, ends - MISSED)
    }

    @Test
    fun `AC-36 a Done by alert closes when the task gets another day or Done by date`() {
        val onFriday = housingForm().occurrence(MONDAY, date = FRIDAY)

        val moved = endOf(atRisk, housingForm(), housingForm().occurrence(MONDAY, date = WEDNESDAY))

        assertEquals(AlertEnd.MOVED, moved)
        assertEquals(AlertEnd.DONE_BY_CHANGED, endOf(atRisk, housingForm(doneBy = SUNDAY), onFriday))
        assertEquals(AlertEnd.DONE_BY_CHANGED, endOf(atRisk, housingForm(doneBy = null), onFriday))
    }

    @Test
    fun `AC-36 a sliding alert closes with every answer and when the question is dismissed`() {
        val answers = listOf(CheckInAnswer.KEEP, CheckInAnswer.SMALLER, CheckInAnswer.LET_GO, null)
        val occurrence = photos().occurrence(MONDAY, date = FRIDAY)
        for (answer in answers) {
            // The question's day is the one the task slid to then, not where it is now.
            val checkIn = CheckIn(CheckInKind.KEEPS_SLIDING, photos().id, WEDNESDAY, answer)

            val end = endOf(sliding, photos(), occurrence, answers = listOf(checkIn))

            assertEquals(AlertEnd.ANSWERED, end, "$answer")
        }
    }

    @Test
    fun `AC-36 an answer about another task does not close a sliding alert`() {
        val other = CheckIn(CheckInKind.KEEPS_SLIDING, housingForm().id, WEDNESDAY, CheckInAnswer.KEEP)

        assertEquals(null, endOf(sliding, photos(), photos().occurrence(MONDAY), answers = listOf(other)))
    }

    @Test
    fun `AC-36 a sliding alert stays while the task moves or waits and closes with any other status`() {
        val ends = endsByStatus(sliding, photos(), photos().occurrence(MONDAY, date = FRIDAY))
        val expected =
            mapOf(
                PLANNED to null,
                WAITING to null,
                DONE to AlertEnd.DONE,
                SKIPPED to AlertEnd.SKIPPED,
                CANCELLED to AlertEnd.CANCELLED,
                EXPIRED to AlertEnd.EXPIRED,
            )

        assertEquals(expected, ends - MISSED)
    }

    @Test
    fun `AC-36 every kind of alert closes when its task is deleted or its time is gone from the plan`() {
        val alerts =
            listOf(
                late to medicine,
                notDone to dentist(),
                waiting to photos(),
                atRisk to housingForm(),
                sliding to photos(),
            )
        for ((alert, task) in alerts) {
            assertEquals(AlertEnd.DELETED, endOf(alert, null, null), "${alert.facts.kind} task")
            assertEquals(AlertEnd.DELETED, endOf(alert, task, null), "${alert.facts.kind} time")
        }
    }

    @Test
    fun `AC-36 a Handled or closed alert is not closed again`() {
        val handled = late.copy(open = false)

        assertEquals(null, endOf(handled, medicine, medicine.occurrence(MONDAY, status = DONE)))
        assertEquals(null, endOf(handled, null, null))
    }

    @Test
    fun `AC-36 alerts also close during a pause and without Get alerts`() {
        val done = medicine.occurrence(MONDAY, status = DONE)
        val paused = access(PermissionPreset.SUPPORT.permissions, pausedUntil = SUNDAY.at(0))

        assertEquals(AlertEnd.DONE, endOf(late, medicine, done, access = paused))
        assertEquals(AlertEnd.DONE, endOf(late, medicine, done, access = access(setOf(Permission.SEE_PLAN))))
        assertEquals(null, endOf(late, medicine, medicine.occurrence(MONDAY), access = paused))
    }

    @Test
    fun `AC-19 the alert of a task made private stays as it is so it is back when the task is shared`() {
        assertEquals(null, endOf(late, medicine(private = true), medicine.occurrence(MONDAY)))
    }

    @Test
    fun `AC-19 the alert of a private task still closes when the task is done`() {
        val done = medicine.occurrence(MONDAY, status = DONE)

        assertEquals(AlertEnd.DONE, endOf(late, medicine(private = true), done))
    }

    @Test
    fun `AC-36 one look closes the alert of the old time and gives one for the new time`() {
        val moved = medicine.occurrence(MONDAY, time = TEN)

        val result =
            look(medicine, moved, lookedAt = MONDAY.at(11), now = MONDAY.at(12), alerts = listOf(late))

        assertEquals(listOf(AlertClosing(late, AlertEnd.MOVED, MONDAY.at(12))), result.closed)
        assertEquals(listOf(lateFacts(medicine, time = TEN)), result.opened)
    }
}
