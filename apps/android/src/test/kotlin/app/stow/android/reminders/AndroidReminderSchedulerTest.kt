package app.stow.android.reminders

import app.stow.android.reminders.Kit.TUESDAY
import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.at
import app.stow.android.reminders.Kit.medicine
import app.stow.android.reminders.Kit.planOf
import app.stow.android.reminders.Kit.planned
import app.stow.client.reminders.ExactAlarms
import app.stow.client.reminders.PlannedNotification
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * T-13 `AndroidReminderScheduler` (spec 004 AC-9, AC-10, AC-12, AC-22; ADR-0008): the Android `actual` of
 * `ReminderScheduler`, over three plain-Kotlin ports the app backs with Android classes.
 *
 * API (names chosen by these tests), in `app.stow.android.reminders`:
 * - `interface ReminderAlarms { fun exactAllowed(): Boolean; fun set(requestCode: Int, notificationId: String,
 *   at: Instant, exact: Boolean); fun cancel(requestCode: Int) }` (AlarmManager: `setExactAndAllowWhileIdle`
 *   when exact, else `setAndAllowWhileIdle`; `canScheduleExactAlarms()`)
 * - `interface ReminderNotifications { fun createChannels(channels: List<ChannelSpec>);
 *   fun show(reminder: ShownReminder); fun remove(notificationId: String); fun removeFor(occurrenceId: String) }`
 * - `interface ScheduledReminders { fun load(): List<PlannedNotification>;
 *   fun save(notifications: List<PlannedNotification>) }` (what was scheduled last, kept on the phone across
 *   process deaths and reboots; it holds no task text, as `PlannedNotification` holds none)
 * - `class AndroidReminderScheduler(alarms: ReminderAlarms, notifications: ReminderNotifications,
 *   store: ScheduledReminders, settings: () -> ReminderSettings) : ReminderScheduler, ExactAlarms`
 * - in `shared/client` `app.stow.client.reminders`: `fun interface ExactAlarms { fun allowed(): Boolean }`, the
 *   platform's answer that the Reminders settings page shows the AC-10 note from (`ReminderSettingsFlow`'s
 *   third argument).
 *
 * Each alarm is set under `RequestCodes.of(notification.id)`.
 *
 * Readings chosen:
 * - `replace` sets every alarm in the list again, even one the store says was set, because a reboot clears
 *   Android's alarms (AC-9 "after a reboot").
 * - `replace` makes the channels for the current settings, so a changed sound or Do Not Disturb setting is in
 *   place before the next reminder (settings changes reschedule, AC-9).
 * - Without exact alarms the alarm is still set, inexactly (AC-10 fallback).
 */
class AndroidReminderSchedulerTest {
    private val alarms = FakeAlarms()
    private val notifications = FakeNotifications()
    private val store = FakeScheduledStore()
    private var settings = ReminderSettings()
    private val scheduler = AndroidReminderScheduler(alarms, notifications, store) { settings }

    private val dentist = appointment("dentist", 12)
    private val medicine = medicine()
    private val today = planned(planOf(dentist, medicine))

    private fun alarmOf(notification: PlannedNotification): FakeAlarms.Alarm? {
        val code = RequestCodes.of(notification.id)
        return alarms.pending[code]
    }

    @Test
    fun `AC-9 every planned notification gets an alarm at its time`() =
        runBlocking<Unit> {
            scheduler.replace(today)

            for (notification in today) {
                assertEquals(notification.at, alarmOf(notification)?.at, "alarm for ${notification.kind}")
                assertEquals(notification.id, alarmOf(notification)?.notificationId)
            }
            assertEquals(today.size, alarms.pending.size)
        }

    @Test
    fun `AC-10 alarms are exact when the phone allows exact alarms`() =
        runBlocking<Unit> {
            scheduler.replace(today)

            assertTrue(alarms.pending.values.all { it.exact })
        }

    @Test
    fun `AC-10 without exact alarms the reminders still get inexact alarms`() =
        runBlocking<Unit> {
            alarms.exactAllowed = false

            scheduler.replace(today)

            assertEquals(today.size, alarms.pending.size)
            assertTrue(alarms.pending.values.none { it.exact })
        }

    @Test
    fun `AC-10 the scheduler tells the settings page whether exact alarms are allowed`() {
        val answer: ExactAlarms = scheduler

        alarms.exactAllowed = false
        assertFalse(answer.allowed())
        alarms.exactAllowed = true
        assertTrue(answer.allowed())
    }

    @Test
    fun `AC-22 rescheduling cancels the alarm of a task that is no longer planned`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            val withoutDentist = planned(planOf(medicine))

            scheduler.replace(withoutDentist)

            assertEquals(withoutDentist.map { it.id }.toSet(), alarms.idsPending())
        }

    @Test
    fun `AC-22 a moved task's alarm moves to the new time`() =
        runBlocking<Unit> {
            scheduler.replace(planned(planOf(dentist)))
            val moved = planned(planOf(dentist.copy(time = LocalTime(14, 0))))

            scheduler.replace(moved)

            assertEquals(
                moved.map { it.at }.toSet(),
                alarms.pending.values
                    .map { it.at }
                    .toSet(),
            )
            assertEquals(at(TUESDAY, 14), moved.minOf { it.at })
        }

    @Test
    fun `AC-22 a reminder scheduled before the app was restarted is cancelled when it drops out`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            val restarted = AndroidReminderScheduler(alarms, FakeNotifications(), store) { settings }

            restarted.replace(emptyList())

            assertTrue(alarms.pending.isEmpty(), "the store should tell the new process what to cancel")
        }

    @Test
    fun `AC-9 after a reboot every reminder is set again`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            val afterReboot = FakeAlarms()
            val rebooted = AndroidReminderScheduler(afterReboot, notifications, store) { settings }

            rebooted.replace(today)

            assertEquals(today.map { it.id }.toSet(), afterReboot.idsPending())
        }

    @Test
    fun `AC-8 rescheduling the same list keeps the same alarms`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            val before = alarms.pending.toMap()

            scheduler.replace(today)

            assertEquals(before, alarms.pending.toMap())
        }

    @Test
    fun `AC-9 cancelAll removes every pending alarm`() =
        runBlocking<Unit> {
            scheduler.replace(today)

            scheduler.cancelAll()

            assertTrue(alarms.pending.isEmpty())
        }

    @Test
    fun `AC-9 after cancelAll a new process has nothing left to cancel or set`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            scheduler.cancelAll()
            val other = FakeAlarms()
            other.pending[RequestCodes.of("unrelated")] = FakeAlarms.Alarm("unrelated", at(TUESDAY, 9), true)

            AndroidReminderScheduler(other, notifications, store) { settings }.replace(emptyList())

            assertEquals(setOf("unrelated"), other.idsPending())
        }

    @Test
    fun `AC-10 scheduling creates the four channels for the current settings`() =
        runBlocking<Unit> {
            settings = ReminderSettings(anchoredThroughFocus = true)

            scheduler.replace(today)

            assertEquals(ReminderChannels.specs(settings).toSet(), notifications.channels.toSet())
        }

    @Test
    fun `AC-12 after the sound setting changes the next scheduling uses channels with that sound`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            settings = settings.copy(sound = ReminderSound.SILENT)

            scheduler.replace(today)

            assertTrue(notifications.channels.isNotEmpty())
            assertTrue(notifications.channels.none { it.sound || it.vibrate })
        }

    private fun schedulerAt(now: Instant): AndroidReminderScheduler {
        val clock = Kit.clockAt(now)
        return AndroidReminderScheduler(alarms, notifications, store, clock) { settings }
    }

    @Test
    fun `AC-13 a notification that went off an hour ago and drops out of the list stays in the store`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            val gone = today.first()

            schedulerAt(gone.at + 1.hours).replace(today - gone)

            assertTrue(store.saved.any { it.id == gone.id }, "its buttons must still find it")
            assertTrue(RequestCodes.of(gone.id) !in alarms.pending, "its alarm is not set again")
        }

    @Test
    fun `AC-13 a notification older than 24 hours is forgotten`() =
        runBlocking<Unit> {
            scheduler.replace(today)
            val gone = today.first()

            schedulerAt(gone.at + 25.hours).replace(today - gone)

            assertTrue(store.saved.none { it.id == gone.id })
        }
}
