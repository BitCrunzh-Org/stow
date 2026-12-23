package app.stow.client.reminders

import app.stow.api.CheckInDto
import app.stow.client.checkins.CheckInFixtures.MONDAY
import app.stow.client.checkins.CheckInFixtures.THURSDAY
import app.stow.client.checkins.CheckInFixtures.TUESDAY
import app.stow.client.checkins.CheckInFixtures.appointment
import app.stow.client.checkins.CheckInFixtures.at
import app.stow.client.checkins.CheckInFixtures.move
import app.stow.client.checkins.CheckInFixtures.occurrenceOf
import app.stow.client.checkins.CheckInFixtures.openTask
import app.stow.client.checkins.CheckInFixtures.plan
import app.stow.client.reminders.ReminderFixtures.ofKind
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel.DAILY
import app.stow.domain.FollowUpLevel.LIGHT
import app.stow.domain.FollowUpLevel.NONE
import app.stow.domain.OccurrenceStatus
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-13a keeping the morning note and question notifications in step (spec 004
 * AC-9, AC-20, AC-22; OQ-5 proposed defaults, issue 180: "they are ordinary
 * planned notifications …, so they are rescheduled and dropped like the
 * others"; "a question answered or dismissed in the app removes its
 * notification"). `ReminderSync` is unchanged in API (see [ReminderSyncTest]);
 * these tests check that the new kinds go through it.
 *
 * Readings chosen where the spec is open:
 * - Answering or dismissing a question in the app records a check-in in the
 *   shown plan (T-4 `LocalApply`); the next reschedule leaves the question out,
 *   so the platform cancels its pending notification.
 * - An answer that reaches the phone from another phone does the same (AC-20
 *   "on any of the user's phones").
 *
 * Scenario: the dentist appointment on Monday 14 December 2026 at 10:00 ended
 * Missed; it is Monday 23:00 in Copenhagen (UTC+01:00), waking hours 08:00 to
 * 22:00, so the question is due Tuesday 08:00.
 */
class ReminderSyncCheckInTest {
    private val dentist = appointment("dentist", MONDAY)
    private val mondayNight = at(MONDAY, 23)
    private val answered = CheckInDto(CheckInKind.APPOINTMENT, dentist.id, MONDAY, CheckInAnswer.NO)
    private val dismissed = CheckInDto(CheckInKind.APPOINTMENT, dentist.id, MONDAY, answer = null)

    private fun missedDentist(): ShownPlan {
        val plan =
            plan(
                DAILY,
                tasks = listOf(dentist),
                occurrences = listOf(occurrenceOf(dentist, status = OccurrenceStatus.MISSED)),
            )
        return plan
    }

    private fun List<PlannedNotification>.questions() = ofKind(NotificationKind.APPOINTMENT_QUESTION)

    @Test
    fun `AC-9 the morning note and the questions are scheduled with the other notifications`() =
        runTest {
            val rig = ReminderRig(missedDentist(), now = mondayNight)

            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()

            val kinds =
                rig.scheduler.pending
                    .map { it.kind }
                    .toSet()
            assertTrue(NotificationKind.MORNING_NOTE in kinds, "$kinds")
            assertTrue(NotificationKind.APPOINTMENT_QUESTION in kinds, "$kinds")
            assertTrue(NotificationKind.DAY_FEELING_QUESTION in kinds, "$kinds")
        }

    @Test
    fun `AC-20 a question answered in the app has its pending notification cancelled`() =
        runTest {
            val rig = ReminderRig(missedDentist(), now = mondayNight)
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            assertEquals(
                1,
                rig.scheduler.pending
                    .questions()
                    .size,
            )

            rig.plans.value = missedDentist().copy(checkIns = listOf(answered))
            testScheduler.runCurrent()

            assertEquals(emptyList(), rig.scheduler.pending.questions())
        }

    @Test
    fun `AC-20 a question dismissed in the app has its pending notification cancelled`() =
        runTest {
            val rig = ReminderRig(missedDentist(), now = mondayNight)
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()

            rig.plans.value = missedDentist().copy(checkIns = listOf(dismissed))
            testScheduler.runCurrent()

            assertEquals(emptyList(), rig.scheduler.pending.questions())
        }

    @Test
    fun `AC-22 a question answered after it was scheduled does not fire`() =
        runTest {
            val rig = ReminderRig(missedDentist(), now = mondayNight)
            val question = rig.expected().questions().single()
            rig.plans.value = missedDentist().copy(checkIns = listOf(answered))
            rig.clock.now = question.at

            assertFalse(rig.sync.shouldFire(question))
        }

    @Test
    fun `AC-22 a question still unanswered when its time comes fires`() =
        runTest {
            val rig = ReminderRig(missedDentist(), now = mondayNight)
            val question = rig.expected().questions().single()
            rig.clock.now = question.at

            assertTrue(rig.sync.shouldFire(question))
        }

    @Test
    fun `AC-22 the morning note does not fire after the follow-up level was set to None`() =
        runTest {
            val rig = ReminderRig(missedDentist(), now = mondayNight)
            val note = rig.expected().ofKind(NotificationKind.MORNING_NOTE).first()
            rig.plans.value = plan(NONE, tasks = listOf(dentist), occurrences = missedDentist().occurrences)
            rig.clock.now = note.at

            assertFalse(rig.sync.shouldFire(note))
        }

    @Test
    fun `AC-9 a Light morning note appears once a sync brings the planner's move`() =
        runTest {
            val laundry = openTask("laundry", TUESDAY)
            val quiet = plan(LIGHT, tasks = listOf(laundry), occurrences = listOf(occurrenceOf(laundry, THURSDAY)))
            val rig = ReminderRig(quiet, now = mondayNight)
            rig.sync.start(backgroundScope)
            testScheduler.runCurrent()
            assertEquals(emptyList(), rig.scheduler.pending.ofKind(NotificationKind.MORNING_NOTE))

            rig.plans.value = quiet.copy(moves = listOf(move(1, laundry.id, at(MONDAY, 22, 30))))
            testScheduler.runCurrent()

            val notes = rig.scheduler.pending.ofKind(NotificationKind.MORNING_NOTE)
            assertEquals(listOf(at(TUESDAY, 8)), notes.map { it.at })
            assertEquals(1, notes.single().note?.moved)
        }
}
