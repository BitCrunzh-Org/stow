package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.TimeRangeDto
import app.stow.api.helper.HelperBusyDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.HelperScreenFixtures.FETCHED
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_busy_only_user
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import app.stow.ui.resources.helper_settings_changed_meanwhile
import app.stow.ui.resources.helper_settings_gone
import app.stow.ui.resources.helper_settings_saved
import app.stow.ui.resources.setup_energy
import app.stow.ui.settings.PlanSettingsFixtures.CHOIR
import app.stow.ui.settings.PlanSettingsFixtures.SCHOOL
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.busy
import app.stow.ui.settings.busyDay
import app.stow.ui.settings.energy
import app.stow.ui.settings.less
import app.stow.ui.settings.more
import app.stow.ui.settings.page
import app.stow.ui.settings.tasks
import app.stow.ui.settings.wakingEnd
import app.stow.ui.settings.wakingStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.DayOfWeek.MONDAY
import kotlinx.datetime.DayOfWeek.SUNDAY
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * Slice 005 T-14, second part: the helper changes the capacity, waking hours and busy time (AC-14, AC-22, AC-33,
 * AC-43, AC-44), at phone and wide width. How a change is put onto the user's newest settings and sent is in
 * `HelperSettingsChangeTest`, what the plan tells in the server's `HelperSettingsRouteTest`.
 *
 * API: `HelperFrame` gains `sendSettings: suspend (HelperSettingsChange) -> HelperSendResult` after `loadPushPreview`.
 * [HelperTags] gains `SETTINGS_OPEN` (in the Plan area), `SETTINGS` (the page, in its place), `SETTINGS_BACK`,
 * `SETTINGS_SAVE` (day limits and waking hours), `SETTINGS_SAVED`, `SETTINGS_GONE` and `BUSY_LOCKED` (busy time the
 * helper cannot change). `SEND_PROBLEM` says why a save was not done. The rest are the phone's pages with their
 * `SettingsTags`: `page(DAYS)` and `page(BUSY)`, and `busy(index)` is the place among the blocks that can be changed.
 *
 * New Danish strings for the owner to read: `helper_settings_saved` ("Gemt."), `helper_settings_gone` ("Du kan ikke
 * ændre indstillingerne længere."), `helper_settings_changed_meanwhile` ("Den optagede tid er ændret i mellemtiden.
 * Se på den, og prøv igen.") and `helper_busy_only_user` ("Kun %1$s kan ændre den."). The button and the heading are
 * not pinned; suggested are `settings_title` ("Indstillinger") and "Saras indstillinger".
 *
 * Readings:
 * - AC-22 has six areas, so the settings are a page of Plan: it shows the load against the limits and the busy time
 *   they decide. *Helpers* gives Connection what is between the two people, not the plan.
 * - The phone saves each tap. Here the days have a Save, as each save is a request that can be refused; busy time is
 *   saved one block at a time, as on the phone.
 * - The settings are the user's, so no word on the page may be "dine" or "mig".
 * - Without plan settings yet there is nothing to change, so there is no button.
 */
@OptIn(ExperimentalTestApi::class)
class HelperSettingsScreenTest {
    private val settings = SETTINGS.copy(busy = listOf(SCHOOL))
    private val monday = SettingsTags.energy(MONDAY)
    private val full = PermissionPreset.FULL_SUPPORT.permissions

    private fun seen(
        block: BusyBlockDto,
        mayChange: Boolean,
    ) = block.run { HelperBusyDto(days, start, end, energy, restAfterMinutes, pauses, title, mayChange) }

    private fun with(
        settings: PlanSettingsDto? = this.settings,
        permissions: Set<Permission> = full,
        inSetup: Boolean = false,
    ): HelperPlanState.Shown {
        val busy = listOf(seen(CHOIR, mayChange = false), seen(SCHOOL, mayChange = settings != null))
        val now = shown(HelperScreenFixtures.plan.copy(planSettings = settings, busy = busy))
        val until = if (inSetup) FETCHED + 5.hours else null
        return now.copy(connection = now.connection.copy(permissions = permissions.sorted(), setupUntil = until))
    }

    private val withoutRights = with(settings = null, permissions = PermissionPreset.SEE_ONLY.permissions)

    private fun onSettings(
        page: SettingsPage = SettingsPage.DAYS,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest {
            val helperPage = HelperPage(this, size, with()).open(HelperArea.PLAN)
            choose(HelperTags.SETTINGS_OPEN)
            choose(SettingsTags.page(page))
            test(helperPage)
        }
    }

    private fun ComposeUiTest.assertProblem(expected: StringResource) {
        assertEquals(words(expected), says(HelperTags.SEND_PROBLEM).trim())
    }

    private fun ComposeUiTest.assertEnergy(points: Int) {
        assertEquals(words(Res.string.setup_energy, points), says(monday).trim())
    }

    /** The settings after the last change sent, put onto [now]. */
    private fun HelperPage.saved(now: PlanSettingsDto = settings): PlanSettingsDto? {
        val last = settingsSent.last() as HelperSettingsChange.OfPlan
        return last.onto(now)
    }

    private fun PlanSettingsDto.monday(
        energy: Int,
        tasks: Int = 4,
    ) = copy(dayLimits = dayLimits + (MONDAY to DayLimitDto(energy, tasks)))

    @Test
    fun `AC-14 AC-22 AC-33 the settings are opened from Plan by a helper who may change them now`() =
        runComposeUiTest {
            val page = HelperPage(this, HelperPage.PHONE, with()).open(HelperArea.PLAN)
            val seeOnly = PermissionPreset.SEE_ONLY.permissions
            val states =
                listOf(
                    with() to true,
                    with(permissions = seeOnly, inSetup = true) to true,
                    withoutRights to false,
                    with(settings = null) to false,
                )
            states.forEach { (state, isThere) ->
                page.state = state
                waitForIdle()
                assertEquals(isThere, isShown(HelperTags.SETTINGS_OPEN), "${state.connection}")
            }
        }

    @Test
    fun `AC-33 day limits and waking hours are sent once with Save and are saved when the server says so`() =
        onSettings { page ->
            val gate = CompletableDeferred<HelperSendResult>()
            page.settingsAnswer = { gate.await() }
            choose(HelperTags.SETTINGS_SAVE)
            choose(SettingsTags.less(monday))
            choose(SettingsTags.more(SettingsTags.wakingStart(SUNDAY)))
            assertEquals(emptyList(), page.settingsSent, "nothing is changed, or not saved yet")
            // The user changes the same day meanwhile.
            val newer = settings.monday(energy = 5, tasks = 2)
            page.state = with(newer)
            waitForIdle()
            assertEnergy(4)

            choose(HelperTags.SETTINGS_SAVE)
            assertFalse(isShown(HelperTags.SETTINGS_SAVED), "saved before the server has said so")
            gate.complete(HelperSendResult.Done)
            waitForIdle()

            assertEquals(words(Res.string.helper_settings_saved), says(HelperTags.SETTINGS_SAVED).trim())
            assertEnergy(4)
            val hours = SUNDAY to TimeRangeDto(LocalTime(8, 30), LocalTime(22, 0))
            val expected = newer.monday(energy = 4, tasks = 2)
            assertEquals(expected.copy(wakingHours = expected.wakingHours + hours), page.saved(newer))
            assertEquals(1, page.settingsSent.size)

            choose(SettingsTags.more(SettingsTags.tasks(MONDAY)))
            assertFalse(isShown(HelperTags.SETTINGS_SAVED), "this change is not saved")
        }

    @Test
    fun `AC-29 AC-33 a save that was not done is said in words and the choices are kept`() =
        onSettings { page ->
            choose(SettingsTags.less(monday))
            mapOf(
                HelperSendResult.NoAnswer to Res.string.helper_send_no_answer,
                HelperSendResult.Refused(RejectReason.NOT_APPLICABLE) to Res.string.helper_send_refused,
                HelperSendResult.Refused(RejectReason.NOT_ALLOWED) to Res.string.helper_send_not_allowed,
            ).forEach { (result, words) ->
                page.settingsAnswer = { result }
                choose(HelperTags.SETTINGS_SAVE)
                assertProblem(words)
                assertEnergy(4)
                assertFalse(isShown(HelperTags.SETTINGS_SAVED))
            }
            assertEquals(1, page.settingsSent.distinct().size)
        }

    @Test
    fun `AC-33 waking hours that end before they start are said and not taken`() =
        onSettings { page ->
            val end = SettingsTags.wakingEnd(SUNDAY)
            // From 22:00 down to 08:30, and one more.
            repeat(28) { choose(SettingsTags.less(end)) }
            assertTrue(isShown(SettingsTags.PROBLEM))
            choose(HelperTags.SETTINGS_SAVE)

            val hours = TimeRangeDto(LocalTime(8, 0), LocalTime(8, 30))
            assertEquals(hours, page.saved()?.wakingHours?.get(SUNDAY))
        }

    @Test
    fun `AC-17 AC-33 private busy time is shown as busy only and cannot be opened`() =
        onSettings(SettingsPage.BUSY) {
            val says = says(HelperTags.BUSY_LOCKED)
            assertTrue(words(Res.string.helper_busy_only_user, "Sara") in says, says)
            assertTrue("18" in says && "20" in says, says)
            onNodeWithTag(HelperTags.BUSY_LOCKED).assertHasNoClickAction()
            assertTrue("Skole" in says(SettingsTags.busy(0)))
            assertFalse(isShown(SettingsTags.busy(1)))
        }

    @Test
    fun `AC-33 busy time is added and changed and removed one at a time without a Private switch`() =
        onSettings(SettingsPage.BUSY) { page ->
            choose(SettingsTags.BUSY_ADD)
            assertFalse(isShown(SettingsTags.BUSY_PRIVATE))
            choose(SettingsTags.BUSY_SAVE)
            assertTrue(isShown(SettingsTags.PROBLEM), "it needs a day")
            choose(SettingsTags.BUSY_CANCEL)
            assertEquals(emptyList(), page.settingsSent)

            choose(SettingsTags.BUSY_ADD)
            onNodeWithTag(SettingsTags.BUSY_TITLE).performTextInput("Kor ")
            choose(SettingsTags.busyDay(SUNDAY))
            choose(SettingsTags.BUSY_SAVE)
            assertFalse(isShown(SettingsTags.BUSY_SAVE), "the editor closes when it is done")
            val added = checkNotNull(page.saved()).busy
            assertEquals(listOf(SCHOOL.title, "Kor"), added.map { it.title })
            assertEquals(listOf(SUNDAY) to false, added.last().let { it.days to it.private })

            page.state = with(settings.copy(busy = added))
            waitForIdle()
            choose(SettingsTags.busy(0))
            choose(SettingsTags.more(SettingsTags.BUSY_ENERGY))
            choose(SettingsTags.BUSY_SAVE)
            assertEquals(listOf(SCHOOL.copy(energy = 5), added.last()), page.saved(settings.copy(busy = added))?.busy)

            choose(SettingsTags.busy(0))
            choose(SettingsTags.BUSY_REMOVE)
            assertEquals(listOf(added.last()), page.saved(settings.copy(busy = added))?.busy)
            assertEquals(3, page.settingsSent.size)
        }

    @Test
    fun `AC-33 busy time the user has changed meanwhile is said and the editor keeps what was chosen`() =
        onSettings(SettingsPage.BUSY) { page ->
            page.settingsAnswer = { HelperSendResult.Outdated }
            choose(SettingsTags.busy(0))
            choose(SettingsTags.more(SettingsTags.BUSY_ENERGY))
            choose(SettingsTags.BUSY_SAVE)

            assertProblem(Res.string.helper_settings_changed_meanwhile)
            assertEquals(words(Res.string.setup_energy, SCHOOL.energy + 1), says(SettingsTags.BUSY_ENERGY).trim())
        }

    @Test
    fun `AC-11 AC-14 AC-33 when the rights end the open page says so and has nothing to send`() {
        val saves = listOf(HelperTags.SETTINGS_SAVE, SettingsTags.BUSY_SAVE, SettingsTags.BUSY_ADD)
        SettingsPage.entries.filter { it in setOf(SettingsPage.DAYS, SettingsPage.BUSY) }.forEach { tab ->
            onSettings(tab) { page ->
                if (tab == SettingsPage.DAYS) choose(SettingsTags.less(monday)) else choose(SettingsTags.busy(0))
                page.state = withoutRights
                waitForIdle()

                assertEquals(words(Res.string.helper_settings_gone), says(HelperTags.SETTINGS_GONE).trim())
                assertEquals(emptyList(), saves.filter { isShown(it) })
                assertEquals(emptyList(), page.settingsSent)
                choose(HelperTags.SETTINGS_BACK)
                assertTrue(isShown(HelperTags.DAY))

                page.state = HelperPlanState.Paused(TUESDAY)
                waitForIdle()
                assertFalse(isShown(HelperTags.SETTINGS))
            }
        }
    }

    @Test
    fun `AC-43 AC-44 the page speaks of the user and the keyboard is back on the button after it`() =
        onSettings { page ->
            val toTheUser = Regex("""\b(dig|din|dit|dine|mig|min|mit|mine)\b""", RegexOption.IGNORE_CASE)
            listOf(SettingsPage.DAYS, SettingsPage.BUSY).forEach { tab ->
                choose(SettingsTags.page(tab))
                assertEquals(null, toTheUser.find(says(HelperTags.SETTINGS))?.value, "$tab")
            }
            choose(HelperTags.SETTINGS_BACK)
            assertFalse(isShown(HelperTags.SETTINGS))

            onNodeWithTag(HelperTags.SETTINGS_OPEN).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
            assertTrue(isShown(HelperTags.SETTINGS), "the focus did not come back to the button")
            assertEquals(emptyList(), page.settingsSent)
        }
}
