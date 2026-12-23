package app.stow.ui.settings

import app.stow.api.Action
import app.stow.api.ReminderSettingsDto
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.at
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-12 the reminder settings' state holder (spec 004 AC-3: the Reminders and Follow-up pages, kept on the server
 * and following the user to a new phone like view settings, slice 003 AC-49; AC-10: the note when the phone
 * falls back to inexact alarms), on the JVM with the fake queue of the Next view tests: its plan is the real
 * `LocalApply` over a server copy with the unsent actions on top, so "applied locally at once" is what
 * `SyncEngine.plan` would show.
 *
 * API assumed (names chosen here, after [ViewSettingsFlow]), package `app.stow.ui.settings`:
 * - `data class ReminderSettingsState(settings: ReminderSettingsDto = ReminderSettingsDto(),
 *    exactAlarms: Boolean = true)`: the settings shown (the synced ones with the unsent change on top, the AC-3
 *   defaults before any sync) and whether the phone may use exact alarms (false: the AC-10 fallback note shows)
 * - `class ReminderSettingsFlow(plan: StateFlow<ShownPlan?>, enqueue: suspend (Action) -> Action,
 *    exactAlarms: () -> Boolean = { true })`, wired as `ReminderSettingsFlow(engine.plan, engine::enqueue, …)`,
 *   with `val state: StateFlow<ReminderSettingsState>` (read when made), `fun refresh()` (reads the plan and
 *   [exactAlarms] again), and `suspend fun setBundleTime(time: LocalTime)`, `setGentleRepeats(repeats: Int)`,
 *   `setShowTitles(on: Boolean)`, `setSound(sound: ReminderSound)`, `setAnchoredThroughFocus(on: Boolean)`,
 *   `setOpenTaskReminders(on: Boolean)`, `setFollowUp(level: FollowUpLevel)`.
 *
 * Each change sends one `Action.UpdateReminderSettings` with the whole settings to `enqueue`, built on the latest
 * shown settings, so two quick changes both stay; the queue gives the action its id.
 *
 * Readings chosen where the spec is open:
 * - A change to the value a setting already has sends nothing (as view settings).
 * - Gentle repeats outside 0 to 3 send nothing (the server would refuse them, AC-3).
 * - [exactAlarms] is a question to the platform (Android 14+ may refuse exact alarms, AC-10); iOS and the
 *   default answer true. It is asked again on refresh, so coming back from the phone's settings updates the note.
 */
class ReminderSettingsFlowTest {
    private lateinit var queue: FakeQueue

    private fun flowOver(
        settings: ReminderSettingsDto?,
        exactAlarms: () -> Boolean = { true },
    ): ReminderSettingsFlow {
        val copy = NextFixtures.copyOf().copy(reminderSettings = settings)
        queue = FakeQueue(copy) { at(12) }
        return ReminderSettingsFlow(queue.plan, queue::enqueue, exactAlarms)
    }

    private fun sent(): List<ReminderSettingsDto> {
        val updates = queue.enqueued.map { it as Action.UpdateReminderSettings }
        return updates.map { it.settings }
    }

    // ---- What the pages start with ------------------------------------------------------

    @Test
    fun `AC-3 shows the defaults before any reminder settings are synced`() {
        val flow = flowOver(null)

        val expected =
            ReminderSettingsDto(
                bundleTime = LocalTime(10, 0),
                gentleRepeats = 1,
                showTitles = true,
                sound = ReminderSound.DEFAULT,
                anchoredThroughFocus = false,
                followUp = FollowUpLevel.LIGHT,
                openTaskReminders = false,
            )
        assertEquals(expected, flow.state.value.settings)
    }

    @Test
    fun `AC-3 shows the synced reminder settings`() {
        val synced = ReminderSettingsDto(bundleTime = LocalTime(9, 30), sound = ReminderSound.SILENT)

        val flow = flowOver(synced)

        assertEquals(synced, flow.state.value.settings)
    }

    @Test
    fun `AC-3 picks up reminder settings that changed on another phone on refresh`() {
        val copy = NextFixtures.copyOf()
        val plan = MutableStateFlow<ShownPlan?>(LocalApply.shownPlan(copy, emptyList(), at(12)))
        val flow = ReminderSettingsFlow(plan, { it })
        val fromServer = ReminderSettingsDto(followUp = FollowUpLevel.DAILY, showTitles = false)

        plan.value = LocalApply.shownPlan(copy.copy(reminderSettings = fromServer), emptyList(), at(12))
        flow.refresh()

        assertEquals(fromServer, flow.state.value.settings)
    }

    // ---- Each setting sends the whole settings ----------------------------------------------

    @Test
    fun `AC-3 a later bundle time sends UpdateReminderSettings with the whole settings`() =
        runBlocking<Unit> {
            val synced = ReminderSettingsDto(gentleRepeats = 2, followUp = FollowUpLevel.NONE)
            val flow = flowOver(synced)

            flow.setBundleTime(LocalTime(11, 0))

            assertEquals(listOf(synced.copy(bundleTime = LocalTime(11, 0))), sent())
        }

    @Test
    fun `AC-3 choosing 3 gentle repeats sends the whole settings`() =
        runBlocking<Unit> {
            val synced = ReminderSettingsDto(sound = ReminderSound.VIBRATE)
            val flow = flowOver(synced)

            flow.setGentleRepeats(3)

            assertEquals(listOf(synced.copy(gentleRepeats = 3)), sent())
        }

    @Test
    fun `AC-3 choosing no gentle repeats sends 0`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setGentleRepeats(0)

            assertEquals(listOf(ReminderSettingsDto(gentleRepeats = 0)), sent())
        }

    @Test
    fun `AC-3 gentle repeats outside 0 to 3 send nothing`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setGentleRepeats(4)
            flow.setGentleRepeats(-1)

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(1, flow.state.value.settings.gentleRepeats)
        }

    @Test
    fun `AC-3 hiding titles on the lock screen sends the whole settings`() =
        runBlocking<Unit> {
            val synced = ReminderSettingsDto(bundleTime = LocalTime(8, 30))
            val flow = flowOver(synced)

            flow.setShowTitles(false)

            assertEquals(listOf(synced.copy(showTitles = false)), sent())
        }

    @Test
    fun `AC-3 each sound choice is sent with the whole settings`() =
        runBlocking<Unit> {
            val synced = ReminderSettingsDto(gentleRepeats = 0)
            val flow = flowOver(synced)

            flow.setSound(ReminderSound.VIBRATE)
            flow.setSound(ReminderSound.SILENT)
            flow.setSound(ReminderSound.DEFAULT)

            val expected =
                listOf(
                    synced.copy(sound = ReminderSound.VIBRATE),
                    synced.copy(sound = ReminderSound.SILENT),
                    synced.copy(sound = ReminderSound.DEFAULT),
                )
            assertEquals(expected, sent())
        }

    @Test
    fun `AC-3 letting Anchored daily care through Focus sends the whole settings`() =
        runBlocking<Unit> {
            val synced = ReminderSettingsDto(showTitles = false)
            val flow = flowOver(synced)

            flow.setAnchoredThroughFocus(true)

            assertEquals(listOf(synced.copy(anchoredThroughFocus = true)), sent())
        }

    @Test
    fun `AC-3 turning on reminders of tasks without a time sends the whole settings`() =
        runBlocking<Unit> {
            val synced = ReminderSettingsDto(followUp = FollowUpLevel.DAILY)
            val flow = flowOver(synced)

            flow.setOpenTaskReminders(true)

            assertEquals(listOf(synced.copy(openTaskReminders = true)), sent())
        }

    @Test
    fun `AC-3 each follow-up level is sent with the whole settings`() =
        runBlocking<Unit> {
            val synced = ReminderSettingsDto(bundleTime = LocalTime(9, 0))
            val flow = flowOver(synced)

            flow.setFollowUp(FollowUpLevel.NONE)
            flow.setFollowUp(FollowUpLevel.DAILY)
            flow.setFollowUp(FollowUpLevel.LIGHT)

            val expected =
                listOf(
                    synced.copy(followUp = FollowUpLevel.NONE),
                    synced.copy(followUp = FollowUpLevel.DAILY),
                    synced.copy(followUp = FollowUpLevel.LIGHT),
                )
            assertEquals(expected, sent())
        }

    // ---- Unchanged, quick changes, shown at once ---------------------------------------------

    @Test
    fun `AC-3 a setting set to the value it already has sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setBundleTime(LocalTime(10, 0))
            flow.setGentleRepeats(1)
            flow.setShowTitles(true)
            flow.setSound(ReminderSound.DEFAULT)
            flow.setAnchoredThroughFocus(false)
            flow.setOpenTaskReminders(false)
            flow.setFollowUp(FollowUpLevel.LIGHT)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-3 two quick changes both stay`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setSound(ReminderSound.SILENT)
            flow.setFollowUp(FollowUpLevel.DAILY)

            val both = ReminderSettingsDto(sound = ReminderSound.SILENT, followUp = FollowUpLevel.DAILY)
            assertEquals(both, sent().last())
            assertEquals(both, queue.plan.value?.reminderSettings)
        }

    @Test
    fun `AC-3 a change shows on the page at once`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setShowTitles(false)

            assertFalse(flow.state.value.settings.showTitles)
        }

    // ---- AC-10 exact alarms -------------------------------------------------------------------

    @Test
    fun `AC-10 exact alarms count as allowed unless the phone says otherwise`() {
        val copy = NextFixtures.copyOf()
        val plan = MutableStateFlow<ShownPlan?>(LocalApply.shownPlan(copy, emptyList(), at(12)))

        val flow = ReminderSettingsFlow(plan, { it })

        assertTrue(flow.state.value.exactAlarms)
    }

    @Test
    fun `AC-10 the state says when the phone refused exact alarms`() {
        val flow = flowOver(null, exactAlarms = { false })

        assertFalse(flow.state.value.exactAlarms)
    }

    @Test
    fun `AC-10 refresh asks the phone again about exact alarms`() {
        var allowed = false
        val flow = flowOver(null, exactAlarms = { allowed })

        allowed = true
        flow.refresh()

        assertTrue(flow.state.value.exactAlarms)
    }
}
