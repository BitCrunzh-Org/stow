package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.FollowUpLevel
import app.stow.domain.Now
import app.stow.domain.ReminderSettings
import app.stow.domain.ReminderSound
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Slice 004 T-4 (spec 004 AC-3): a reminder settings change the user made
 * shows at once, before it is sent, like a view settings change (slice 003
 * AC-49), and the phone always has reminder settings to plan with: the
 * *Views* defaults until a feed or a change has brought others.
 *
 * Required API (beyond slice 003's `LocalApply`):
 * - `ShownPlan.reminderSettings: ReminderSettingsDto? = null`, after
 *   `viewSettings`: the server copy's reminder settings with the unsent
 *   `UpdateReminderSettings` on top (the last one wins); null when neither
 *   has any.
 * - `ShownPlan.reminders: ReminderSettings`, the shown reminder settings as
 *   domain settings: `ReminderSettings()` (the defaults) when
 *   [ShownPlan.reminderSettings] is null.
 * - `UpdateReminderSettings` always applies: it names no task and never
 *   changes tasks, occurrences, moves, plan or view settings.
 *
 * Slice 004 T-4a (spec 004 AC-3, AC-4a): the switch "remind me of tasks
 * without a time" reaches `ShownPlan.reminders.openTaskReminders`, off until
 * a feed or an unsent change turns it on, so planning (T-6a) can read it.
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen; the phone has
 * laundry on Monday and the server copy says the daily bundle comes at 09:00.
 */
class LocalApplyReminderSettingsTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val nineOClock = ReminderSettingsDto(bundleTime = LocalTime(9, 0))
    private val daily = ReminderSettingsDto(gentleRepeats = 2, followUp = FollowUpLevel.DAILY)
    private val silent = ReminderSettingsDto(sound = ReminderSound.SILENT, showTitles = false)

    private val copy =
        ServerCopy(
            tasks = listOf(task("task-laundry", title = "Vasketøj")),
            occurrences = listOf(occurrence("occ-laundry-mon", "task-laundry")),
            moves = emptyList(),
            settings = settings(),
            viewSettings = ViewSettingsDto(startView = AppViewDto.WEEK),
            reminderSettings = nineOClock,
        )

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
    ): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    @Test
    fun `AC-3 with nothing unsent the phone gets the server copy of the reminder settings`() {
        assertEquals(nineOClock, shown(copy).reminderSettings)
    }

    @Test
    fun `AC-3 with no reminder settings anywhere the shown plan has none`() {
        assertNull(shown(copy.copy(reminderSettings = null)).reminderSettings)
    }

    @Test
    fun `AC-3 with no reminder settings anywhere the phone plans with the defaults`() {
        assertEquals(ReminderSettings(), shown(copy.copy(reminderSettings = null)).reminders)
    }

    @Test
    fun `AC-3 the defaults are a bundle at 10 one gentle repeat titles shown default sound and Light`() {
        val defaults = shown(copy.copy(reminderSettings = null)).reminders

        assertEquals(LocalTime(10, 0), defaults.bundleTime)
        assertEquals(1, defaults.gentleRepeats)
        assertEquals(true, defaults.showTitles)
        assertEquals(ReminderSound.DEFAULT, defaults.sound)
        assertEquals(false, defaults.anchoredThroughFocus)
        assertEquals(FollowUpLevel.LIGHT, defaults.followUp)
        assertEquals(false, defaults.openTaskReminders)
    }

    @Test
    fun `AC-4a with no reminder settings anywhere reminders for tasks without a time are off`() {
        assertEquals(false, shown(copy.copy(reminderSettings = null)).reminders.openTaskReminders)
    }

    @Test
    fun `AC-4a stored reminder settings without the switch turned on keep it off`() {
        assertEquals(false, shown(copy).reminders.openTaskReminders)
    }

    @Test
    fun `AC-4a reminders for tasks without a time turned on in the server copy reach planning`() {
        val on = copy.copy(reminderSettings = nineOClock.copy(openTaskReminders = true))

        assertEquals(ReminderSettings(bundleTime = LocalTime(9, 0), openTaskReminders = true), shown(on).reminders)
    }

    @Test
    fun `AC-4a turning on reminders for tasks without a time shows at once before it is sent`() {
        val on = nineOClock.copy(openTaskReminders = true)

        val plan = shown(copy, Action.UpdateReminderSettings("a1", on))

        assertEquals(on, plan.reminderSettings)
        assertEquals(true, plan.reminders.openTaskReminders)
    }

    @Test
    fun `AC-4a turning reminders for tasks without a time off again shows at once`() {
        val on = copy.copy(reminderSettings = nineOClock.copy(openTaskReminders = true))

        val plan = shown(on, Action.UpdateReminderSettings("a1", nineOClock))

        assertEquals(false, plan.reminders.openTaskReminders)
    }

    @Test
    fun `AC-3 the stored reminder settings read as domain settings`() {
        assertEquals(ReminderSettings(bundleTime = LocalTime(9, 0)), shown(copy).reminders)
    }

    @Test
    fun `AC-3 an unsent reminder settings change shows at once`() {
        val plan = shown(copy, Action.UpdateReminderSettings("a1", daily))

        assertEquals(daily, plan.reminderSettings)
        assertEquals(FollowUpLevel.DAILY, plan.reminders.followUp)
    }

    @Test
    fun `AC-3 an unsent reminder settings change shows before the server has sent any`() {
        val plan = shown(copy.copy(reminderSettings = null), Action.UpdateReminderSettings("a1", silent))

        assertEquals(silent, plan.reminderSettings)
    }

    @Test
    fun `AC-3 the last of several unsent reminder settings changes wins`() {
        val plan =
            shown(
                copy,
                Action.UpdateReminderSettings("a1", daily),
                Action.UpdateReminderSettings("a2", silent),
            )

        assertEquals(silent, plan.reminderSettings)
    }

    @Test
    fun `AC-3 an unsent change with more than three gentle repeats is left out as the server would refuse it`() {
        val plan = shown(copy, Action.UpdateReminderSettings("a1", ReminderSettingsDto(gentleRepeats = 4)))

        assertEquals(nineOClock, plan.reminderSettings)
        assertEquals(LocalTime(9, 0), plan.reminders.bundleTime)
    }

    @Test
    fun `AC-3 a reminder settings change leaves the plan and the view settings as they were`() {
        val before = shown(copy)

        val after = shown(copy, Action.UpdateReminderSettings("a1", daily))

        assertEquals(before.tasks, after.tasks)
        assertEquals(before.occurrences, after.occurrences)
        assertEquals(before.moves, after.moves)
        assertEquals(before.settings, after.settings)
        assertEquals(before.viewSettings, after.viewSettings)
    }

    @Test
    fun `AC-3 a view settings change leaves the reminder settings as they were`() {
        val plan = shown(copy, Action.UpdateViewSettings("a1", ViewSettingsDto(todayHidden = true)))

        assertEquals(nineOClock, plan.reminderSettings)
    }

    @Test
    fun `AC-3 actions after a reminder settings change still apply`() {
        val plan =
            shown(
                copy,
                Action.UpdateReminderSettings("a1", daily),
                Action.EditTask("a2", task("task-laundry", title = "Tøjvask")),
            )

        assertEquals(daily, plan.reminderSettings)
        assertEquals("Tøjvask", plan.tasks.single { it.id == "task-laundry" }.title)
    }
}
