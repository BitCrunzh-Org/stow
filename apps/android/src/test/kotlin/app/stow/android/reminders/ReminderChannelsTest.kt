package app.stow.android.reminders

import app.stow.android.reminders.Kit.appointment
import app.stow.android.reminders.Kit.first
import app.stow.android.reminders.Kit.medicine
import app.stow.android.reminders.Kit.planOf
import app.stow.android.reminders.Kit.planned
import app.stow.android.reminders.Kit.task
import app.stow.client.reminders.NotificationKind
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import app.stow.domain.TaskType
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-13 notification channels (spec 004 AC-10, AC-12; *Views* "Getting through Focus modes", "Sound").
 *
 * API (names chosen by these tests), plain Kotlin in `app.stow.android.reminders`:
 * - `enum class ReminderChannel { REMINDERS, ANCHORED_CARE, BUNDLE_AND_NOTES, QUESTIONS }`
 * - `data class ChannelSpec(val id: String, val kind: ReminderChannel, val sound: Boolean, val vibrate: Boolean,
 *   val bypassDnd: Boolean)`; the real `ReminderNotifications` turns each into a `NotificationChannel` (names
 *   from Compose resources, AC-23) and deletes Stow's channels that are not in the list.
 * - `object ReminderChannels { fun specs(settings: ReminderSettings): List<ChannelSpec>;
 *   fun of(notification: PlannedNotification, plan: ShownPlan?): ReminderChannel }`
 *
 * Readings chosen:
 * - "Anchored care" is an Anchored task of type Daily care (AC-3 "Anchored daily care"); its reminders and
 *   gentle repeats always go to the Anchored care channel, and only that channel asks to pass Do Not Disturb,
 *   and only when "let Anchored daily care through" is on. Whether Android honours it is the user's system
 *   setting (manual, AC-25).
 * - A birthday and every other task reminder go to the reminders channel; the daily bundle to "daily bundle
 *   and notes". Questions get their channel now, though no planned notification uses it yet (the morning note
 *   and questions are not planned as notifications by any slice 004 task so far).
 * - Default sound plays the sound; vibrate only vibrates without sound; silent does neither.
 * - Android does not let an app change a channel's sound or Do Not Disturb flag after it has created it, so a
 *   channel's id changes with those settings (a new channel replaces the old one).
 */
class ReminderChannelsTest {
    private fun spec(
        kind: ReminderChannel,
        settings: ReminderSettings = ReminderSettings(),
    ): ChannelSpec = ReminderChannels.specs(settings).single { it.kind == kind }

    @Test
    fun `AC-10 there is one channel per kind of notification`() {
        val specs = ReminderChannels.specs(ReminderSettings())

        assertEquals(ReminderChannel.entries.toSet(), specs.map { it.kind }.toSet())
        assertEquals(specs.size, specs.map { it.id }.toSet().size, "channel ids should be unique")
        assertEquals(ReminderChannel.entries.size, specs.size)
    }

    @Test
    fun `AC-10 only the Anchored care channel passes Do Not Disturb when the user allows it`() {
        val specs = ReminderChannels.specs(ReminderSettings(anchoredThroughFocus = true))

        assertEquals(listOf(ReminderChannel.ANCHORED_CARE), specs.filter { it.bypassDnd }.map { it.kind })
    }

    @Test
    fun `AC-10 no channel passes Do Not Disturb by default`() {
        assertTrue(ReminderChannels.specs(ReminderSettings()).none { it.bypassDnd })
    }

    @Test
    fun `AC-10 turning Anchored care through Do Not Disturb on gives that channel a new id`() {
        val off = spec(ReminderChannel.ANCHORED_CARE)
        val on = spec(ReminderChannel.ANCHORED_CARE, ReminderSettings(anchoredThroughFocus = true))

        assertTrue(off.id != on.id, "Android cannot change a created channel's Do Not Disturb flag")
    }

    @Test
    fun `AC-12 with the default sound every channel plays a sound`() {
        assertTrue(ReminderChannels.specs(ReminderSettings(sound = ReminderSound.DEFAULT)).all { it.sound })
    }

    @Test
    fun `AC-12 vibrate only vibrates without a sound`() {
        val specs = ReminderChannels.specs(ReminderSettings(sound = ReminderSound.VIBRATE))

        assertTrue(specs.none { it.sound }, "no channel should play a sound")
        assertTrue(specs.all { it.vibrate }, "every channel should vibrate")
    }

    @Test
    fun `AC-12 silent neither plays a sound nor vibrates`() {
        val specs = ReminderChannels.specs(ReminderSettings(sound = ReminderSound.SILENT))

        assertTrue(specs.none { it.sound || it.vibrate })
    }

    @Test
    fun `AC-12 changing the sound gives every channel a new id`() {
        val ids =
            ReminderSound.entries.map { sound ->
                ReminderChannels.specs(ReminderSettings(sound = sound)).map { it.id }.toSet()
            }

        assertEquals(ids.sumOf { it.size }, ids.flatten().toSet().size, "Android cannot change a channel's sound")
    }

    @Test
    fun `AC-10 the channel ids stay the same for the same settings`() {
        val settings = ReminderSettings(sound = ReminderSound.VIBRATE, anchoredThroughFocus = true)

        assertEquals(ReminderChannels.specs(settings), ReminderChannels.specs(settings.copy()))
    }

    @Test
    fun `AC-10 an Anchored daily care reminder goes to the Anchored care channel`() {
        val plan = planOf(medicine())

        val reminder = planned(plan).first(NotificationKind.FIXED_TIME)

        assertEquals(ReminderChannel.ANCHORED_CARE, ReminderChannels.of(reminder, plan))
    }

    @Test
    fun `AC-10 the gentle repeat of Anchored daily care goes to the Anchored care channel`() {
        val plan = planOf(medicine())

        val repeat = planned(plan).first(NotificationKind.GENTLE_REPEAT)

        assertEquals(ReminderChannel.ANCHORED_CARE, ReminderChannels.of(repeat, plan))
    }

    @Test
    fun `AC-10 daily care that is not Anchored goes to the reminders channel`() {
        val plan = planOf(task("vitamins", type = TaskType.DAILY_CARE, time = LocalTime(9, 0)))

        val reminder = planned(plan).first(NotificationKind.FIXED_TIME)

        assertEquals(ReminderChannel.REMINDERS, ReminderChannels.of(reminder, plan))
    }

    @Test
    fun `AC-10 an Anchored appointment goes to the reminders channel`() {
        val plan = planOf(appointment("dentist", 12, anchored = true))

        val reminder = planned(plan).first(NotificationKind.FIXED_TIME)

        assertEquals(ReminderChannel.REMINDERS, ReminderChannels.of(reminder, plan))
    }

    @Test
    fun `AC-10 an open task's own reminder goes to the reminders channel`() {
        val plan = planOf(task("walk").copy(ownReminder = LocalTime(11, 0)))

        val reminder = planned(plan).first(NotificationKind.OWN_REMINDER)

        assertEquals(ReminderChannel.REMINDERS, ReminderChannels.of(reminder, plan))
    }

    @Test
    fun `AC-10 the daily bundle goes to the daily bundle and notes channel`() {
        val plan = planOf(task("laundry"))

        val bundle = planned(plan).first(NotificationKind.DAILY_BUNDLE)

        assertEquals(ReminderChannel.BUNDLE_AND_NOTES, ReminderChannels.of(bundle, plan))
    }

    @Test
    fun `AC-10 a reminder whose task the phone no longer has goes to the reminders channel`() {
        val plan = planOf(medicine())
        val reminder = planned(plan).first(NotificationKind.FIXED_TIME)

        assertEquals(ReminderChannel.REMINDERS, ReminderChannels.of(reminder, null))
    }
}
