package app.stow.android.reminders

import app.stow.android.reminders.Kit.TUESDAY
import app.stow.android.reminders.Kit.WEDNESDAY
import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.at
import app.stow.android.reminders.Kit.first
import app.stow.android.reminders.Kit.medicine
import app.stow.android.reminders.Kit.occurrenceOf
import app.stow.android.reminders.Kit.planOf
import app.stow.android.reminders.Kit.planned
import app.stow.android.reminders.Kit.task
import app.stow.api.ReminderSettingsDto
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.domain.OccurrenceStatus
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import app.stow.domain.TaskType
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-13 an alarm goes off (spec 004 AC-7, AC-9, AC-10, AC-12, AC-13 … AC-15, AC-22; design §8): the alarm
 * receiver hands the notification id to `FiredReminders.fire`, which checks the phone's current plan and
 * shows the notification through `ReminderNotifications`. It needs no running app, only the phone's store and
 * plan (AC-9 "with the app closed and offline").
 *
 * API (names chosen by these tests), plain Kotlin in `app.stow.android.reminders`:
 * - `class FiredReminders(store: ScheduledReminders, plan: suspend () -> ShownPlan?, sync: ReminderSync,
 *   answers: NotificationAnswers, alarms: ReminderAlarms, notifications: ReminderNotifications,
 *   text: suspend (PlannedNotification, ShownPlan) -> String)` with `suspend fun fire(notificationId: String)`
 *   and `suspend fun press(notificationId: String, button: ReminderButton)` (see [FiredRemindersButtonsTest]).
 *   The app passes `NotificationText::text` from `shared/ui` as [text]; `plan` loads the phone's copy first.
 * - `data class ShownReminder(val notificationId: String, val requestCode: Int, val occurrenceId: String?,
 *   val channelId: String, val text: String, val buttons: List<ReminderButton>, val tap: ReminderTap)`;
 *   `requestCode` is `RequestCodes.of(notificationId)`.
 * - `enum class ReminderButton { DONE, POSTPONE, POSTPONE_15, POSTPONE_30, POSTPONE_60, OPEN }`
 * - `sealed interface ReminderTap { data class TaskSheet(val occurrenceId: String); data object Today }`
 *
 * Readings chosen:
 * - The AC-22 check is `ReminderSync.shouldFire` (T-8): a notification whose occurrence is done, moved or
 *   deleted since it was scheduled shows nothing.
 * - The text key is worked out again from the current plan and settings when the alarm goes off: titles
 *   hidden or a task made private since scheduling must not show the title on the lock screen (AC-7, design
 *   §8.2). The notification's text already follows the lock-screen rule (AC-7), so no separate public version
 *   is needed; the words come only from the phone's own copy of the plan (design §8.5).
 * - The channel and its sound are those of the current settings (AC-10, AC-12).
 * - Tapping a task's reminder (also a birthday's or an own reminder's) opens that occurrence's sheet; tapping
 *   the daily bundle opens Today (AC-15). Opening Week from the morning note is not testable here: no slice
 *   004 task plans the morning note as a notification yet. How `MainActivity` routes a tap into the shared UI
 *   is Android code and is checked in the walk-through (AC-25).
 */
class FiredRemindersTest {
    private val medicine = medicine()
    private val dentist = appointment("dentist", 12)
    private val laundry = task("laundry")

    private fun rigFor(
        plan: ShownPlan,
        now: Instant = Kit.earlyTuesday,
    ): Pair<FiringRig, List<PlannedNotification>> {
        val rig = FiringRig(plan, now)
        val list = planned(plan, now)
        runBlocking { rig.schedule(list) }
        return rig to list
    }

    private fun channelOf(
        reminder: ShownReminder,
        settings: ReminderSettings,
    ): ChannelSpec = ReminderChannels.specs(settings).single { it.id == reminder.channelId }

    @Test
    fun `AC-9 a due reminder is shown with its text`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))
            val reminder = list.first(NotificationKind.FIXED_TIME)

            rig.fired.fire(reminder.id)

            val shown = rig.notifications.shown.single()
            assertEquals(reminder.id, shown.notificationId)
            assertEquals(RequestCodes.of(reminder.id), shown.requestCode)
            assertEquals("text:TASK_TITLE", shown.text)
            assertEquals(reminder.occurrenceId, shown.occurrenceId)
        }

    @Test
    fun `AC-10 Anchored daily care is shown on the Anchored care channel`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(medicine))

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            val shown = rig.notifications.shown.single()
            assertEquals(ReminderChannel.ANCHORED_CARE, channelOf(shown, ReminderSettings()).kind)
        }

    @Test
    fun `AC-10 Anchored daily care passes Do Not Disturb when the user allowed it`() =
        runBlocking<Unit> {
            val allowed = ReminderSettingsDto(anchoredThroughFocus = true)
            val (rig, list) = rigFor(planOf(medicine, settings = allowed))

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            val channel = channelOf(rig.notifications.shown.single(), ReminderSettings(anchoredThroughFocus = true))
            assertTrue(channel.bypassDnd)
        }

    @Test
    fun `AC-12 a reminder rings on a channel with the sound the user chose`() =
        runBlocking<Unit> {
            val vibrate = ReminderSettingsDto(sound = ReminderSound.VIBRATE)
            val (rig, list) = rigFor(planOf(dentist, settings = vibrate))

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            val channel = channelOf(rig.notifications.shown.single(), ReminderSettings(sound = ReminderSound.VIBRATE))
            assertTrue(channel.vibrate && !channel.sound)
        }

    @Test
    fun `AC-22 a reminder for an occurrence done since scheduling is dropped when it fires`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))
            val done = occurrenceOf(dentist, status = OccurrenceStatus.DONE)
            rig.plans.value = ShownPlan(listOf(dentist), listOf(done), listOf(), null)

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-22 a reminder for a task deleted since scheduling is dropped when it fires`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist, medicine))
            rig.plans.value = planOf(medicine)

            rig.fired.fire(list.first { it.occurrenceId == occurrenceOf(dentist).id }.id)

            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-22 a reminder for a task moved since scheduling is dropped when it fires`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))
            val moved = occurrenceOf(dentist, date = WEDNESDAY)
            rig.plans.value = ShownPlan(listOf(dentist), listOf(moved), listOf(), null)

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-22 an alarm whose notification was cancelled shows nothing`() =
        runBlocking<Unit> {
            val (rig, _) = rigFor(planOf(dentist))

            rig.fired.fire("not-scheduled")

            assertTrue(rig.notifications.shown.isEmpty())
        }

    @Test
    fun `AC-7 a reminder scheduled before titles were hidden shows the neutral text`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))
            rig.plans.value = planOf(dentist, settings = ReminderSettingsDto(showTitles = false))

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            assertEquals(
                "text:TITLES_HIDDEN",
                rig.notifications.shown
                    .single()
                    .text,
            )
        }

    @Test
    fun `AC-7 a reminder scheduled before the task was made private shows the private text`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))
            rig.plans.value = planOf(dentist.copy(private = true))

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            assertEquals(
                "text:PRIVATE_TASK",
                rig.notifications.shown
                    .single()
                    .text,
            )
        }

    @Test
    fun `AC-7 a private task's reminder shows the private text`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(appointment("therapy", 12, private = true)))

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            assertEquals(
                "text:PRIVATE_TASK",
                rig.notifications.shown
                    .single()
                    .text,
            )
        }

    @Test
    fun `AC-13 a task reminder carries Done and Postpone`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))

            rig.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            assertEquals(
                listOf(ReminderButton.DONE, ReminderButton.POSTPONE),
                rig.notifications.shown
                    .single()
                    .buttons,
            )
        }

    @Test
    fun `AC-13 a gentle repeat carries Done and Postpone`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))

            rig.fired.fire(list.first(NotificationKind.GENTLE_REPEAT).id)

            assertEquals(
                listOf(ReminderButton.DONE, ReminderButton.POSTPONE),
                rig.notifications.shown
                    .single()
                    .buttons,
            )
        }

    @Test
    fun `AC-15 tapping a task reminder opens that task's sheet`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(dentist))
            val reminder = list.first(NotificationKind.FIXED_TIME)

            rig.fired.fire(reminder.id)

            assertEquals(
                ReminderTap.TaskSheet(reminder.occurrenceId!!),
                rig.notifications.shown
                    .single()
                    .tap,
            )
        }

    @Test
    fun `AC-15 tapping an own reminder opens that task's sheet`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(laundry.copy(ownReminder = LocalTime(11, 0))))
            val reminder = list.first(NotificationKind.OWN_REMINDER)

            rig.fired.fire(reminder.id)

            assertEquals(
                ReminderTap.TaskSheet(reminder.occurrenceId!!),
                rig.notifications.shown
                    .single()
                    .tap,
            )
        }

    @Test
    fun `AC-15 tapping the daily bundle opens Today`() =
        runBlocking<Unit> {
            val (rig, list) = rigFor(planOf(laundry))
            val bundle = list.first(NotificationKind.DAILY_BUNDLE)

            rig.fired.fire(bundle.id)

            val shown = rig.notifications.shown.single()
            assertEquals(ReminderTap.Today, shown.tap)
            assertEquals(listOf(ReminderButton.OPEN), shown.buttons)
            assertEquals("text:BUNDLE_COUNT", shown.text)
        }

    @Test
    fun `AC-15 a birthday notification opens the birthday's sheet and has only Open`() =
        runBlocking<Unit> {
            val birthday = task("mum", type = TaskType.BIRTHDAY, anchored = true)
            val (rig, list) = rigFor(planOf(birthday))
            val notification = list.first(NotificationKind.BIRTHDAY)

            rig.fired.fire(notification.id)

            val shown = rig.notifications.shown.single()
            assertEquals(ReminderTap.TaskSheet(notification.occurrenceId!!), shown.tap)
            assertEquals(listOf(ReminderButton.OPEN), shown.buttons)
        }

    @Test
    fun `AC-9 a reminder fires from the phone's own store in a fresh process`() =
        runBlocking<Unit> {
            val (scheduled, list) = rigFor(planOf(dentist))
            val freshProcess = FiringRig(planOf(dentist), at(TUESDAY, 12))
            freshProcess.store.saved = scheduled.store.saved

            freshProcess.fired.fire(list.first(NotificationKind.FIXED_TIME).id)

            assertEquals(1, freshProcess.notifications.shown.size)
        }
}
