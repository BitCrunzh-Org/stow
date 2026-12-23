package app.stow.android.reminders

import app.stow.android.reminders.Kit.TUESDAY
import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.at
import app.stow.android.reminders.Kit.first
import app.stow.android.reminders.Kit.occurrenceOf
import app.stow.android.reminders.Kit.planned
import app.stow.api.CheckInDto
import app.stow.api.ReminderSettingsDto
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-13a the morning note and the question notifications on Android (spec 004 AC-7, AC-10, AC-15, AC-16,
 * AC-17, AC-19, AC-20, AC-22; OQ-5 answer and proposed defaults, issue 180).
 *
 * - Channels: the morning note goes to "daily bundle and notes", both questions to "questions"
 *   (`ReminderChannels.of`), also when the question is about an Anchored task.
 * - Open only: the shown notification has the Open button only.
 * - Taps: the morning note opens Week, a question opens Today (where its card is answered), not the task's
 *   sheet, even though the appointment question carries the Missed occurrence's id.
 * - A question answered or dismissed since scheduling is not shown when its alarm goes off (AC-20, AC-22).
 *
 * API (names chosen by these tests): `ReminderTap` gains `data object Week`; `FiredReminders` picks the tap
 * from the notification's kind (`MORNING_NOTE` -> Week, `APPOINTMENT_QUESTION` and `DAY_FEELING_QUESTION`
 * -> Today, others as in T-13). The Week extra on the tap intent (`ReminderIntents`) and its reading in
 * `MainActivity` are Android code, checked in the walk-through (AC-25); the plain part is
 * `ReminderTaps.requestOf` (see [ReminderTapsTest]).
 *
 * Scenario: an Anchored dentist appointment on Monday 14 December 2026 at 10:00 ended Missed; it is Monday
 * 23:00 in Copenhagen (UTC+01:00), default waking hours 08:00 to 22:00, follow-up Daily. The question and
 * the morning note are due Tuesday 08:00, the end-of-day question Tuesday 21:00.
 */
class FiredCheckInsTest {
    private val monday = LocalDate(2026, 12, 14)
    private val mondayNight = at(monday, 23)
    private val dentist = appointment("dentist", 10, anchored = true).copy(date = monday)
    private val missed = occurrenceOf(dentist, status = OccurrenceStatus.MISSED)

    private fun plan(
        level: FollowUpLevel = FollowUpLevel.DAILY,
        showTitles: Boolean = true,
        checkIns: List<CheckInDto> = emptyList(),
    ): ShownPlan {
        val settings = ReminderSettingsDto(followUp = level, showTitles = showTitles)
        return ShownPlan(
            tasks = listOf(dentist),
            occurrences = listOf(missed),
            moves = emptyList(),
            settings = null,
            reminderSettings = settings,
            checkIns = checkIns,
        )
    }

    private fun rigFor(
        plan: ShownPlan,
        now: Instant = mondayNight,
    ): Pair<FiringRig, List<PlannedNotification>> {
        val rig = FiringRig(plan, now)
        val list = planned(plan, now)
        runBlocking { rig.schedule(list) }
        return rig to list
    }

    private fun channelOf(reminder: ShownReminder): ReminderChannel {
        val specs = ReminderChannels.specs(ReminderSettings(followUp = FollowUpLevel.DAILY))
        return specs.single { it.id == reminder.channelId }.kind
    }

    // Channels

    @Test
    fun `AC-10 the morning note goes to the daily bundle and notes channel`() {
        val plan = plan()

        val note = planned(plan, mondayNight).first(NotificationKind.MORNING_NOTE)

        assertEquals(ReminderChannel.BUNDLE_AND_NOTES, ReminderChannels.of(note, plan))
    }

    @Test
    fun `AC-10 the appointment question goes to the questions channel`() {
        val plan = plan()

        val question = planned(plan, mondayNight).first(NotificationKind.APPOINTMENT_QUESTION)

        assertEquals(ReminderChannel.QUESTIONS, ReminderChannels.of(question, plan))
    }

    @Test
    fun `AC-10 the end-of-day question goes to the questions channel`() {
        val plan = plan()

        val question = planned(plan, mondayNight).first(NotificationKind.DAY_FEELING_QUESTION)

        assertEquals(ReminderChannel.QUESTIONS, ReminderChannels.of(question, plan))
    }

    @Test
    fun `AC-10 a question goes to the questions channel also when the phone has no plan`() {
        val question = planned(plan(), mondayNight).first(NotificationKind.APPOINTMENT_QUESTION)

        assertEquals(ReminderChannel.QUESTIONS, ReminderChannels.of(question, null))
    }

    // Firing

    @Test
    fun `AC-16 the morning note is shown on its channel with Open only and opens Week`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(plan())
            val note = list.first(NotificationKind.MORNING_NOTE)

            rig.fired.fire(note.id)

            val shown = rig.notifications.shown.single()
            assertEquals("text:MORNING_NOTE", shown.text)
            assertEquals(ReminderChannel.BUNDLE_AND_NOTES, channelOf(shown))
            assertEquals(listOf(ReminderButton.OPEN), shown.buttons)
            assertEquals(ReminderTap.Week, shown.tap)
        }

    @Test
    fun `AC-17 the appointment question is shown on the questions channel with Open only and opens Today`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(plan())
            val question = list.first(NotificationKind.APPOINTMENT_QUESTION)

            rig.fired.fire(question.id)

            val shown = rig.notifications.shown.single()
            assertEquals("text:APPOINTMENT_QUESTION", shown.text)
            assertEquals(ReminderChannel.QUESTIONS, channelOf(shown))
            assertEquals(listOf(ReminderButton.OPEN), shown.buttons)
            assertEquals(ReminderTap.Today, shown.tap)
        }

    @Test
    fun `AC-19 the end-of-day question is shown on the questions channel and opens Today`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(plan())
            val question = list.first(NotificationKind.DAY_FEELING_QUESTION)
            assertEquals(at(TUESDAY, 21), question.at)

            rig.fired.fire(question.id)

            val shown = rig.notifications.shown.single()
            assertEquals("text:DAY_FEELING_QUESTION", shown.text)
            assertEquals(ReminderChannel.QUESTIONS, channelOf(shown))
            assertEquals(listOf(ReminderButton.OPEN), shown.buttons)
            assertEquals(ReminderTap.Today, shown.tap)
        }

    @Test
    fun `AC-7 a question fired after titles were hidden reads the neutral question text`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(plan())
            rig.plans.value = plan(showTitles = false)

            rig.fired.fire(list.first(NotificationKind.APPOINTMENT_QUESTION).id)

            assertEquals(
                "text:QUESTION_HIDDEN",
                rig.notifications.shown
                    .single()
                    .text,
            )
        }

    @Test
    fun `AC-20 a question answered in the app since scheduling is not shown when its alarm goes off`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(plan())
            val answer = CheckInDto(CheckInKind.APPOINTMENT, dentist.id, monday, CheckInAnswer.YES)
            rig.plans.value = plan(checkIns = listOf(answer))

            rig.fired.fire(list.first(NotificationKind.APPOINTMENT_QUESTION).id)

            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-20 a question dismissed since scheduling is not shown when its alarm goes off`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(plan())
            rig.plans.value = plan(checkIns = listOf(CheckInDto(CheckInKind.DAY_FEELING, null, TUESDAY, null)))

            rig.fired.fire(list.first(NotificationKind.DAY_FEELING_QUESTION).id)

            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-22 the morning note is not shown after the follow-up level was set to None`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(plan())
            rig.plans.value = plan(level = FollowUpLevel.NONE)

            rig.fired.fire(list.first(NotificationKind.MORNING_NOTE).id)

            assertTrue(rig.notifications.shown.isEmpty())
        }
}
