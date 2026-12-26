package app.stow.ui.helper

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AppViewDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.ReminderSettingsDto
import app.stow.api.ViewSettingsDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.FollowUpLevel
import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_settings_saved
import app.stow.ui.resources.settings_grace
import app.stow.ui.settings.PlanSettingsFixtures.SCHOOL
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.ViewDetail
import app.stow.ui.settings.energy
import app.stow.ui.settings.followUp
import app.stow.ui.settings.less
import app.stow.ui.settings.missedTasks
import app.stow.ui.settings.more
import app.stow.ui.settings.page
import app.stow.ui.settings.timeOfDayEnd
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.DayOfWeek.MONDAY
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 005 T-14, third part: the pages of the user's settings that need "Change the user's settings" (AC-10, AC-22,
 * AC-33, AC-43), at phone and wide width. How a change is put onto the user's newest settings and sent is in
 * `HelperSettingsChangeTest`; the page itself and the rest of its tags are in [HelperSettingsScreenTest].
 *
 * The pages are the phone's, with their `SettingsTags`, each a tab `page(...)`. No new [HelperTags].
 *
 * New Danish strings for the owner to read, in place of the phone's "Spørg mig, når ..." and "Påmind mig om ...", with
 * the user's nickname: suggested are "Spørg %2$s, når en opgave er flyttet %1$d gange" and "Påmind %1$s om opgaver
 * uden tidspunkt". Only the name in them is pinned.
 *
 * Readings:
 * - Planning has the Save of the days: it is mostly steppers, and each save plans the user's tasks anew. Views,
 *   reminders and follow-up are saved at each tap, as on the phone, so those pages have no Save.
 * - The setting for missed tasks (slice 003 AC-41a, T-46) is on Planning with the phone's tags, see
 *   `MissedTasksSettingScreenTest`, and is saved with the rest of that page.
 * - `SETTINGS_SAVED` comes only when the server says so. Until then, and until a newer plan comes, the page shows what
 *   was chosen, and taps made meanwhile all count.
 * - A tap that was not done goes back to what the user has, with `SEND_PROBLEM`: the same tap then tries again.
 * - When only one of the two permissions ends, its pages are gone and one of the others is there.
 * - The note about exact alarms is about the user's phone, which this page knows nothing of.
 */
@OptIn(ExperimentalTestApi::class)
class HelperOtherSettingsScreenTest {
    private val planning = SETTINGS.copy(busy = listOf(SCHOOL))
    private val views = ViewSettingsDto()
    private val reminders = ReminderSettingsDto()
    private val full = PermissionPreset.FULL_SUPPORT.permissions
    private val withoutSettings = full - Permission.CHANGE_SETTINGS
    private val withoutCapacity = full - Permission.CHANGE_CAPACITY
    private val capacityPages = setOf(SettingsPage.DAYS, SettingsPage.BUSY)
    private val settingsPages =
        setOf(SettingsPage.PLANNING, SettingsPage.VIEWS, SettingsPage.REMINDERS, SettingsPage.FOLLOW_UP)
    private val grace = SettingsTags.GRACE

    /** The plan as the server tells it to a helper with [permissions]; each one is newer than those before. */
    private fun with(
        permissions: Set<Permission> = full,
        planning: PlanSettingsDto = this.planning,
        views: ViewSettingsDto = this.views,
        reminders: ReminderSettingsDto = this.reminders,
    ): HelperPlanState.Shown {
        val maySettings = Permission.CHANGE_SETTINGS in permissions
        val plan =
            HelperScreenFixtures.plan.copy(
                permissions = permissions.sorted(),
                planSettings = planning.takeIf { maySettings || Permission.CHANGE_CAPACITY in permissions },
                viewSettings = views,
                reminderSettings = reminders.takeIf { maySettings },
            )
        val now = shown(plan)
        return now.copy(
            connection = now.connection.copy(permissions = permissions.sorted()),
            fetchedAt = now.fetchedAt + (++plans).minutes,
        )
    }

    private var plans = 0

    private fun onSettings(
        page: SettingsPage,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest {
            val helperPage = HelperPage(this, size, with()).open(HelperArea.PLAN)
            choose(HelperTags.SETTINGS_OPEN)
            choose(SettingsTags.page(page))
            test(helperPage)
        }
    }

    private fun ComposeUiTest.tabs() = SettingsPage.entries.filter { isShown(SettingsTags.page(it)) }.toSet()

    private fun ComposeUiTest.assertSaved() {
        assertEquals(words(Res.string.helper_settings_saved), says(HelperTags.SETTINGS_SAVED).trim())
    }

    private fun ComposeUiTest.assertProblem(expected: StringResource) {
        assertEquals(words(expected), says(HelperTags.SEND_PROBLEM).trim())
        assertFalse(isShown(HelperTags.SETTINGS_SAVED))
    }

    private fun ComposeUiTest.assertGrace(minutes: Int) {
        assertEquals(words(Res.string.settings_grace, minutes), says(grace).trim())
    }

    /** All changes sent, put onto [now] one after the other. */
    private inline fun <reified C : HelperSettingsChange, T : Any> HelperPage.saved(
        now: T,
        onto: C.(T) -> T?,
    ): T = settingsSent.distinct().fold(now) { settings, change -> checkNotNull((change as C).onto(settings)) }

    @Test
    fun `AC-10 AC-22 AC-33 a helper sees only the settings pages they may change`() =
        mapOf(
            full to capacityPages + settingsPages,
            withoutSettings to capacityPages,
            withoutCapacity to settingsPages,
        ).forEach { (permissions, pages) ->
            runComposeUiTest {
                HelperPage(this, HelperPage.PHONE, with(permissions)).open(HelperArea.PLAN)
                choose(HelperTags.SETTINGS_OPEN)
                assertEquals(pages, tabs())
                pages.forEach {
                    choose(SettingsTags.page(it))
                    onNodeWithTag(SettingsTags.page(it)).assertIsSelected()
                }
            }
        }

    @Test
    fun `AC-11 AC-33 when one permission ends its pages and what was chosen there are gone at once`() =
        onSettings(SettingsPage.PLANNING) { page ->
            choose(SettingsTags.more(grace))
            page.state = with(withoutSettings)
            waitForIdle()

            assertEquals(capacityPages, tabs())
            assertFalse(isShown(grace))
            MissedTasks.entries.forEach { assertFalse(isShown(SettingsTags.missedTasks(it)), "$it") }
            assertTrue(isShown(SettingsTags.energy(MONDAY)))
            choose(HelperTags.SETTINGS_SAVE)

            page.state = with(withoutCapacity)
            waitForIdle()
            assertFalse(isShown(SettingsTags.energy(MONDAY)))
            choose(SettingsTags.page(SettingsPage.PLANNING))
            assertGrace(30)
            assertEquals(emptyList(), page.settingsSent)

            page.state = with(PermissionPreset.SEE_ONLY.permissions)
            waitForIdle()
            assertTrue(isShown(HelperTags.SETTINGS_GONE))
            assertEquals(emptySet(), tabs())
        }

    @Test
    fun `AC-29 AC-33 the planning settings are saved together with Save when the server says so`() =
        onSettings(SettingsPage.PLANNING) { page ->
            choose(SettingsTags.more(grace))
            choose(SettingsTags.CANCEL_NEAR_ON)
            // From 3, and never below none; and from 12:00 down to the start at 08:00, which is not taken.
            repeat(4) { choose(SettingsTags.less(SettingsTags.ASK_AFTER)) }
            repeat(8) { choose(SettingsTags.less(SettingsTags.timeOfDayEnd(PreferredTime.MORNING))) }
            assertTrue(isShown(SettingsTags.PROBLEM))
            assertEquals(emptyList(), page.settingsSent, "not saved yet")
            val newer = planning.copy(lookAheadDays = 5, gracePeriodMinutes = 15)
            page.state = with(planning = newer)
            waitForIdle()

            page.settingsAnswer = { HelperSendResult.NoAnswer }
            choose(HelperTags.SETTINGS_SAVE)
            assertProblem(Res.string.helper_send_no_answer)
            assertGrace(45)
            page.settingsAnswer = { HelperSendResult.Done }
            choose(HelperTags.SETTINGS_SAVE)
            assertSaved()
            assertGrace(45)

            assertEquals(2, page.settingsSent.size)
            val morning = newer.timesOfDay.morning.copy(end = LocalTime(8, 30))
            val expected =
                newer.copy(
                    gracePeriodMinutes = 45,
                    cancelNearNextRepeatDays = null,
                    askAfterMoves = 0,
                    timesOfDay = newer.timesOfDay.copy(morning = morning),
                )
            assertEquals(expected, page.saved<HelperSettingsChange.OfPlan, _>(newer) { onto(it) })
        }

    @Test
    fun `AC-33 AC-41a the choice for missed tasks and the wait are saved together and nothing else is changed`() =
        onSettings(SettingsPage.PLANNING) { page ->
            onNodeWithTag(SettingsTags.missedTasks(MissedTasks.END_OF_DAY_EXCEPT_DUE_TODAY)).assertIsSelected()
            choose(SettingsTags.missedTasks(MissedTasks.SAME_DAY))
            choose(SettingsTags.more(grace))
            onNodeWithTag(SettingsTags.missedTasks(MissedTasks.SAME_DAY)).assertIsSelected()
            val rule = says(SettingsTags.MISSED_RULE)
            assertTrue(Regex("\\b45\\b").containsMatchIn(rule), rule)
            assertEquals(emptyList(), page.settingsSent, "not saved yet")

            choose(HelperTags.SETTINGS_SAVE)
            assertSaved()

            assertEquals(1, page.settingsSent.size)
            // What the user has changed since stays.
            val newer = planning.copy(lookAheadDays = 5, autoMove = false)
            val expected = newer.copy(missedTasks = MissedTasks.SAME_DAY, gracePeriodMinutes = 45)
            assertEquals(expected, page.saved<HelperSettingsChange.OfPlan, _>(newer) { onto(it) })
        }

    @Test
    fun `AC-33 AC-41a with the end of the day chosen the helper sees no wait and the user keeps theirs`() =
        onSettings(SettingsPage.PLANNING) { page ->
            val longer = planning.copy(gracePeriodMinutes = 45)
            page.state = with(planning = longer)
            waitForIdle()

            choose(SettingsTags.missedTasks(MissedTasks.END_OF_DAY))
            assertFalse(isShown(grace))
            onNodeWithTag(SettingsTags.missedTasks(MissedTasks.SAME_DAY)).assertIsNotSelected()
            choose(HelperTags.SETTINGS_SAVE)
            assertSaved()

            val expected = longer.copy(missedTasks = MissedTasks.END_OF_DAY)
            assertEquals(expected, page.saved<HelperSettingsChange.OfPlan, _>(longer) { onto(it) })
        }

    @Test
    fun `AC-33 each switch of the views is saved at once and gives way to what the user changes later`() =
        onSettings(SettingsPage.VIEWS) { page ->
            choose(SettingsTags.detailsOf(AppViewDto.TODAY))
            assertEquals(emptyList(), page.settingsSent, "only looked at")

            val energy = SettingsTags.detail(AppViewDto.TODAY, ViewDetail.ENERGY)
            val turned = views.copy(calendarOn = false, today = views.today.copy(energy = !views.today.energy))
            choose(SettingsTags.CALENDAR)
            choose(energy)
            assertFalse(isShown(HelperTags.SETTINGS_SAVE))
            assertSaved()
            onNodeWithTag(SettingsTags.CALENDAR).assertIsOff()
            assertEquals(turned, page.saved<HelperSettingsChange.Views, _>(views) { onto(it) })

            // The user turns the calendar on again.
            page.state = with(views = turned.copy(calendarOn = true))
            waitForIdle()
            onNodeWithTag(SettingsTags.CALENDAR).assertIsOn()
        }

    @Test
    fun `AC-33 reminders and the follow-up level are saved at once and quick taps all count`() =
        onSettings(SettingsPage.REMINDERS) { page ->
            val gate = CompletableDeferred<HelperSendResult>()
            page.settingsAnswer = { gate.await() }
            assertFalse(isShown(SettingsTags.INEXACT_ALARMS))
            // Two half hours later, the second before the first is saved.
            repeat(2) { choose(SettingsTags.more(SettingsTags.BUNDLE_TIME)) }
            assertTrue(page.settingsSent.isNotEmpty(), "sent at once")
            assertFalse(isShown(HelperTags.SETTINGS_SAVED), "saved before the server has said so")
            gate.complete(HelperSendResult.Done)
            waitForIdle()
            assertSaved()

            choose(SettingsTags.page(SettingsPage.FOLLOW_UP))
            val daily = SettingsTags.followUp(FollowUpLevel.DAILY)
            choose(daily)
            assertSaved()
            onNodeWithTag(daily).assertIsSelected()
            val time = reminders.bundleTime.let { LocalTime(it.hour + 1, it.minute) }
            val expected = reminders.copy(bundleTime = time, followUp = FollowUpLevel.DAILY)
            assertEquals(expected, page.saved<HelperSettingsChange.Reminders, _>(reminders) { onto(it) })
        }

    @Test
    fun `AC-29 AC-33 a switch that was not saved goes back with the reason and can be tried again`() =
        mapOf(
            SettingsPage.VIEWS to SettingsTags.CALENDAR,
            SettingsPage.REMINDERS to SettingsTags.SHOW_TITLES,
        ).forEach { (tab, switch) ->
            onSettings(tab) { page ->
                page.settingsAnswer = { HelperSendResult.Refused(RejectReason.NOT_ALLOWED) }
                choose(switch)
                assertProblem(Res.string.helper_send_not_allowed)
                onNodeWithTag(switch).assertIsOn()
                page.settingsAnswer = { HelperSendResult.Done }
                choose(switch)
                assertSaved()
                assertFalse(isShown(HelperTags.SEND_PROBLEM))
                onNodeWithTag(switch).assertIsOff()
                assertEquals(2, page.settingsSent.size)
                assertEquals(1, page.settingsSent.distinct().size)
            }
        }

    @Test
    fun `AC-43 the pages speak of the user by name and never to them`() =
        onSettings(SettingsPage.PLANNING) {
            // "60 min." is minutes.
            val toTheUser =
                Regex("""\b(dig|din|dit|dine|mig|(?<!\d )min|mit|mine)\b""", RegexOption.IGNORE_CASE)
            settingsPages.forEach { tab ->
                choose(SettingsTags.page(tab))
                assertEquals(null, toTheUser.find(says(HelperTags.SETTINGS))?.value, "$tab")
            }
            choose(SettingsTags.page(SettingsPage.PLANNING))
            assertTrue("Sara" in says(SettingsTags.ASK_AFTER))
            choose(SettingsTags.page(SettingsPage.REMINDERS))
            assertTrue("Sara" in says(SettingsTags.OPEN_TASK_REMINDERS))
        }
}
