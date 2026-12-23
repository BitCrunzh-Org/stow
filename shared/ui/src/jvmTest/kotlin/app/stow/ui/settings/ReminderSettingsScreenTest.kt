package app.stow.ui.settings

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.ReminderSettingsDto
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
import app.stow.ui.A11yFixtures.noActions
import app.stow.ui.resources.Res
import app.stow.ui.resources.settings_anchored_focus
import app.stow.ui.resources.settings_bundle_earlier
import app.stow.ui.resources.settings_bundle_later
import app.stow.ui.resources.settings_bundle_time
import app.stow.ui.resources.settings_follow_up_daily
import app.stow.ui.resources.settings_follow_up_light
import app.stow.ui.resources.settings_follow_up_none
import app.stow.ui.resources.settings_gentle_repeats
import app.stow.ui.resources.settings_inexact_alarms
import app.stow.ui.resources.settings_open_task_reminders
import app.stow.ui.resources.settings_page_follow_up
import app.stow.ui.resources.settings_page_reminders
import app.stow.ui.resources.settings_show_titles
import app.stow.ui.resources.settings_sound
import app.stow.ui.resources.settings_sound_default
import app.stow.ui.resources.settings_sound_silent
import app.stow.ui.resources.settings_sound_vibrate
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-12 the Reminders and Follow-up settings pages (spec 004 AC-3; AC-10: the settings say so when the phone
 * falls back to inexact alarms; AC-23: Danish texts in Compose resources, plain and blame-free, and a screen
 * reader label on every new control), as Compose UI tests on the JVM target. The screen stays stateless: it
 * shows a `ReminderSettingsState` (see [ReminderSettingsFlowTest]) and reports taps to `ReminderSettingsActions`
 * ([RecordingReminderActions]); the flow turns each into one `UpdateReminderSettings` with the whole settings.
 *
 * API assumed (names chosen here), package `app.stow.ui.settings`:
 * - `SettingsScreen(…, reminders: ReminderSettingsState, reminderActions: ReminderSettingsActions)`: two new
 *   parameters next to the existing ones.
 * - `SettingsPage.REMINDERS` and `SettingsPage.FOLLOW_UP`, two more tabs (`SettingsTags.page(page)`), each a
 *   plain scrolling column so every row exists and can be scrolled to. They do not wait for the plan settings:
 *   the reminder settings have their AC-3 defaults before any sync (as the view settings).
 * - `interface ReminderSettingsActions` with `bundleTime(time: LocalTime)`, `gentleRepeats(repeats: Int)`,
 *   `showTitles(on: Boolean)`, `sound(sound: ReminderSound)`, `anchoredThroughFocus(on: Boolean)`,
 *   `openTaskReminders(on: Boolean)`, `followUp(level: FollowUpLevel)`; each reports the whole new value.
 * - in `SettingsTags`: `BUNDLE_TIME` (a stepper as on the days page: value node showing `settings_bundle_time`
 *   with the time as "10:00", `less(BUNDLE_TIME)` / `more(BUNDLE_TIME)` icon buttons moving it half an hour,
 *   labelled `settings_bundle_earlier` / `settings_bundle_later`); `fun gentleRepeats(repeats: Int)` (a
 *   selectable choice for each of 0 to 3 under the heading `settings_gentle_repeats`, showing its number);
 *   `SHOW_TITLES`, `ANCHORED_FOCUS`, `OPEN_TASK_REMINDERS` (switch rows, tag on the toggleable row, its words
 *   on the row); `fun sound(sound: ReminderSound)` (a selectable choice each, under `settings_sound`);
 *   `fun followUp(level: FollowUpLevel)` (a selectable choice each, on the Follow-up page);
 *   `INEXACT_ALARMS` (the AC-10 note, text only, on the Reminders page only while `exactAlarms` is false).
 * - Danish strings (chosen here, see the last test): `settings_page_reminders`, `settings_page_follow_up`,
 *   `settings_bundle_time` (`%1$s` is the time), `settings_bundle_earlier`, `settings_bundle_later`,
 *   `settings_gentle_repeats`, `settings_show_titles`, `settings_sound`, `settings_sound_default`,
 *   `settings_sound_vibrate`, `settings_sound_silent`, `settings_anchored_focus`, `settings_open_task_reminders`,
 *   `settings_follow_up_none`, `settings_follow_up_light`, `settings_follow_up_daily`, `settings_inexact_alarms`.
 *
 * Readings chosen where the spec is open:
 * - Gentle repeats are four choices (0, 1, 2, 3) rather than a stepper, so every allowed value is visible.
 * - The bundle time moves by half an hour, like waking hours and the times of day.
 * - The AC-10 note is shown only when the phone says exact alarms are not allowed (Android 14+ refused); it
 *   explains that reminders may come a little late and where to allow exact alarms, without blame.
 */
@OptIn(ExperimentalTestApi::class)
class ReminderSettingsScreenTest {
    private val actions = RecordingReminderActions()

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private fun ComposeUiTest.show(
        page: SettingsPage,
        reminders: ReminderSettingsState = ReminderSettingsState(),
        planSettings: PlanSettingsState = PlanSettingsState(settings = PlanSettingsFixtures.SETTINGS),
    ) {
        setContent {
            SettingsScreen(
                views = ViewSettingsState(),
                viewActions = noActions<ViewSettingsActions>(),
                planSettings = planSettings,
                planActions = RecordingPlanActions(),
                onClose = {},
                account = AccountState(),
                accountActions = NoAccountActions,
                reminders = reminders,
                reminderActions = actions,
            )
        }
        onNodeWithTag(SettingsTags.page(page)).performScrollTo().performClick()
    }

    private fun ComposeUiTest.showReminders(settings: ReminderSettingsDto = ReminderSettingsDto()) =
        show(SettingsPage.REMINDERS, ReminderSettingsState(settings = settings))

    private fun ComposeUiTest.click(tag: String) {
        onNodeWithTag(tag).performScrollTo().performClick()
    }

    /** What a node shows and what the screen reader reads for it. */
    private fun ComposeUiTest.words(tag: String): String {
        val node = onNodeWithTag(tag).performScrollTo()
        return node.shownText() + " " + node.screenReaderLabel()
    }

    // ---- Pages ------------------------------------------------------------------------------

    @Test
    fun `AC-3 settings have a Reminders tab and a Follow-up tab`() =
        runComposeUiTest {
            show(SettingsPage.VIEWS)

            assertEquals(
                text(Res.string.settings_page_reminders),
                onNodeWithTag(SettingsTags.page(SettingsPage.REMINDERS)).shownText(),
            )
            assertEquals(
                text(Res.string.settings_page_follow_up),
                onNodeWithTag(SettingsTags.page(SettingsPage.FOLLOW_UP)).shownText(),
            )
        }

    @Test
    fun `AC-3 the Reminders page shows its defaults before the plan settings are synced`() =
        runComposeUiTest {
            show(SettingsPage.REMINDERS, planSettings = PlanSettingsState(settings = null))

            onNodeWithTag(SettingsTags.BUNDLE_TIME).performScrollTo().assertExists()
            onNodeWithTag(SettingsTags.SHOW_TITLES).performScrollTo().assertIsOn()
        }

    @Test
    fun `AC-3 the Follow-up page shows Light before the plan settings are synced`() =
        runComposeUiTest {
            show(SettingsPage.FOLLOW_UP, planSettings = PlanSettingsState(settings = null))

            onNodeWithTag(SettingsTags.followUp(FollowUpLevel.LIGHT)).performScrollTo().assertIsSelected()
        }

    // ---- Time of the daily bundle -----------------------------------------------------------------

    @Test
    fun `AC-3 the daily bundle comes at 10 00 by default`() =
        runComposeUiTest {
            showReminders()

            val shown = words(SettingsTags.BUNDLE_TIME)
            assertTrue("10:00" in shown, shown)
        }

    @Test
    fun `AC-3 the bundle time shows the synced time`() =
        runComposeUiTest {
            showReminders(ReminderSettingsDto(bundleTime = LocalTime(8, 30)))

            val shown = words(SettingsTags.BUNDLE_TIME)
            assertTrue("08:30" in shown, shown)
        }

    @Test
    fun `AC-3 a later bundle time reports a time after 10 00`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.more(SettingsTags.BUNDLE_TIME))

            val tap = actions.taps.single()
            assertTrue(tap.startsWith("bundle "), tap)
            assertTrue(LocalTime.parse(tap.removePrefix("bundle ")) > LocalTime(10, 0), tap)
        }

    @Test
    fun `AC-3 an earlier bundle time reports a time before 10 00`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.less(SettingsTags.BUNDLE_TIME))

            val tap = actions.taps.single()
            assertTrue(tap.startsWith("bundle "), tap)
            assertTrue(LocalTime.parse(tap.removePrefix("bundle ")) < LocalTime(10, 0), tap)
        }

    // ---- Gentle repeats ---------------------------------------------------------------------------

    @Test
    fun `AC-3 gentle repeats offer 0 to 3 with 1 chosen by default`() =
        runComposeUiTest {
            showReminders()

            (0..3).forEach { repeats ->
                val shown = words(SettingsTags.gentleRepeats(repeats))
                assertTrue("$repeats" in shown, "choice $repeats shows $shown")
            }
            onNodeWithTag(SettingsTags.gentleRepeats(1)).performScrollTo().assertIsSelected()
            listOf(0, 2, 3).forEach { repeats ->
                onNodeWithTag(SettingsTags.gentleRepeats(repeats)).performScrollTo().assertIsNotSelected()
            }
        }

    @Test
    fun `AC-3 no gentle repeat beyond 3 is offered`() =
        runComposeUiTest {
            showReminders()

            onNodeWithTag(SettingsTags.gentleRepeats(4)).assertDoesNotExist()
        }

    @Test
    fun `AC-3 choosing 3 gentle repeats reports 3`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.gentleRepeats(3))

            assertEquals(listOf("repeats 3"), actions.taps)
        }

    @Test
    fun `AC-3 choosing no gentle repeats reports 0`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.gentleRepeats(0))

            assertEquals(listOf("repeats 0"), actions.taps)
        }

    // ---- Titles on the lock screen ----------------------------------------------------------------

    @Test
    fun `AC-3 titles on the lock screen are shown by default`() =
        runComposeUiTest {
            showReminders()

            onNodeWithTag(SettingsTags.SHOW_TITLES).performScrollTo().assertIsOn()
        }

    @Test
    fun `AC-3 turning titles off reports false`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.SHOW_TITLES)

            assertEquals(listOf("titles false"), actions.taps)
        }

    @Test
    fun `AC-3 hidden titles show the switch off and turning it on reports true`() =
        runComposeUiTest {
            showReminders(ReminderSettingsDto(showTitles = false))

            onNodeWithTag(SettingsTags.SHOW_TITLES).performScrollTo().assertIsOff()
            click(SettingsTags.SHOW_TITLES)

            assertEquals(listOf("titles true"), actions.taps)
        }

    // ---- Sound ------------------------------------------------------------------------------------

    @Test
    fun `AC-3 sound offers the default sound vibrate only and silent with the default sound chosen`() =
        runComposeUiTest {
            showReminders()

            val choices =
                mapOf(
                    ReminderSound.DEFAULT to Res.string.settings_sound_default,
                    ReminderSound.VIBRATE to Res.string.settings_sound_vibrate,
                    ReminderSound.SILENT to Res.string.settings_sound_silent,
                )
            choices.forEach { (sound, resource) ->
                val shown = words(SettingsTags.sound(sound))
                assertTrue(text(resource) in shown, "$sound shows $shown")
            }
            onNodeWithTag(SettingsTags.sound(ReminderSound.DEFAULT)).performScrollTo().assertIsSelected()
            onNodeWithTag(SettingsTags.sound(ReminderSound.VIBRATE)).performScrollTo().assertIsNotSelected()
            onNodeWithTag(SettingsTags.sound(ReminderSound.SILENT)).performScrollTo().assertIsNotSelected()
        }

    @Test
    fun `AC-3 choosing vibrate only reports VIBRATE`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.sound(ReminderSound.VIBRATE))

            assertEquals(listOf("sound VIBRATE"), actions.taps)
        }

    @Test
    fun `AC-3 a synced silent sound shows Silent chosen`() =
        runComposeUiTest {
            showReminders(ReminderSettingsDto(sound = ReminderSound.SILENT))

            onNodeWithTag(SettingsTags.sound(ReminderSound.SILENT)).performScrollTo().assertIsSelected()
            onNodeWithTag(SettingsTags.sound(ReminderSound.DEFAULT)).performScrollTo().assertIsNotSelected()
        }

    // ---- Anchored daily care through Focus / Do Not Disturb -----------------------------------------

    @Test
    fun `AC-3 letting Anchored daily care through Focus is off by default`() =
        runComposeUiTest {
            showReminders()

            onNodeWithTag(SettingsTags.ANCHORED_FOCUS).performScrollTo().assertIsOff()
        }

    @Test
    fun `AC-3 turning on Anchored daily care through Focus reports true`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.ANCHORED_FOCUS)

            assertEquals(listOf("focus true"), actions.taps)
        }

    // ---- Tasks without a time ---------------------------------------------------------------------

    @Test
    fun `AC-3 remind me of tasks without a time is off by default`() =
        runComposeUiTest {
            showReminders()

            onNodeWithTag(SettingsTags.OPEN_TASK_REMINDERS).performScrollTo().assertIsOff()
        }

    @Test
    fun `AC-3 turning on reminders of tasks without a time reports true`() =
        runComposeUiTest {
            showReminders()

            click(SettingsTags.OPEN_TASK_REMINDERS)

            assertEquals(listOf("open tasks true"), actions.taps)
        }

    @Test
    fun `AC-3 reminders of tasks without a time that are on show the switch on`() =
        runComposeUiTest {
            showReminders(ReminderSettingsDto(openTaskReminders = true))

            onNodeWithTag(SettingsTags.OPEN_TASK_REMINDERS).performScrollTo().assertIsOn()
        }

    // ---- Follow-up level --------------------------------------------------------------------------

    @Test
    fun `AC-3 the Follow-up page offers None Light and Daily with Light chosen by default`() =
        runComposeUiTest {
            show(SettingsPage.FOLLOW_UP)

            val choices =
                mapOf(
                    FollowUpLevel.NONE to Res.string.settings_follow_up_none,
                    FollowUpLevel.LIGHT to Res.string.settings_follow_up_light,
                    FollowUpLevel.DAILY to Res.string.settings_follow_up_daily,
                )
            choices.forEach { (level, resource) ->
                val shown = words(SettingsTags.followUp(level))
                assertTrue(text(resource) in shown, "$level shows $shown")
            }
            onNodeWithTag(SettingsTags.followUp(FollowUpLevel.LIGHT)).performScrollTo().assertIsSelected()
            onNodeWithTag(SettingsTags.followUp(FollowUpLevel.NONE)).performScrollTo().assertIsNotSelected()
            onNodeWithTag(SettingsTags.followUp(FollowUpLevel.DAILY)).performScrollTo().assertIsNotSelected()
        }

    @Test
    fun `AC-3 choosing Daily reports DAILY`() =
        runComposeUiTest {
            show(SettingsPage.FOLLOW_UP)

            click(SettingsTags.followUp(FollowUpLevel.DAILY))

            assertEquals(listOf("follow up DAILY"), actions.taps)
        }

    @Test
    fun `AC-3 a synced level None shows None chosen`() =
        runComposeUiTest {
            val state = ReminderSettingsState(settings = ReminderSettingsDto(followUp = FollowUpLevel.NONE))
            show(SettingsPage.FOLLOW_UP, state)

            onNodeWithTag(SettingsTags.followUp(FollowUpLevel.NONE)).performScrollTo().assertIsSelected()
            onNodeWithTag(SettingsTags.followUp(FollowUpLevel.LIGHT)).performScrollTo().assertIsNotSelected()
        }

    @Test
    fun `AC-3 the reminder settings are not on the Follow-up page`() =
        runComposeUiTest {
            show(SettingsPage.FOLLOW_UP)

            onNodeWithTag(SettingsTags.BUNDLE_TIME).assertDoesNotExist()
        }

    // ---- AC-10 inexact alarms ---------------------------------------------------------------------

    @Test
    fun `AC-10 the Reminders page says so when the phone uses inexact alarms`() =
        runComposeUiTest {
            show(SettingsPage.REMINDERS, ReminderSettingsState(exactAlarms = false))

            val shown = onNodeWithTag(SettingsTags.INEXACT_ALARMS).performScrollTo().shownText()
            assertEquals(text(Res.string.settings_inexact_alarms), shown)
        }

    @Test
    fun `AC-10 no inexact alarm note while exact alarms are allowed`() =
        runComposeUiTest {
            show(SettingsPage.REMINDERS, ReminderSettingsState(exactAlarms = true))

            onNodeWithTag(SettingsTags.INEXACT_ALARMS).assertDoesNotExist()
        }

    // ---- Words and screen reader labels (AC-23) -------------------------------------------------

    @Test
    fun `AC-23 the bundle time buttons have Danish screen reader labels`() =
        runComposeUiTest {
            showReminders()

            val earlier = onNodeWithTag(SettingsTags.less(SettingsTags.BUNDLE_TIME)).performScrollTo()
            assertEquals(text(Res.string.settings_bundle_earlier), earlier.screenReaderLabel())
            val later = onNodeWithTag(SettingsTags.more(SettingsTags.BUNDLE_TIME)).performScrollTo()
            assertEquals(text(Res.string.settings_bundle_later), later.screenReaderLabel())
        }

    @Test
    fun `AC-23 the bundle time says what the time is for`() =
        runComposeUiTest {
            showReminders()

            val shown = words(SettingsTags.BUNDLE_TIME)
            assertTrue(text(Res.string.settings_bundle_time, "10:00") in shown, shown)
        }

    @Test
    fun `AC-23 each switch row says what it is for`() =
        runComposeUiTest {
            showReminders()

            val rows =
                mapOf(
                    SettingsTags.SHOW_TITLES to Res.string.settings_show_titles,
                    SettingsTags.ANCHORED_FOCUS to Res.string.settings_anchored_focus,
                    SettingsTags.OPEN_TASK_REMINDERS to Res.string.settings_open_task_reminders,
                )
            rows.forEach { (tag, resource) ->
                val shown = words(tag)
                assertTrue(text(resource) in shown, "$tag shows $shown")
            }
        }

    @Test
    fun `AC-23 the reminder settings words are plain Danish`() {
        val expected =
            mapOf(
                Res.string.settings_page_reminders to "Påmindelser",
                Res.string.settings_page_follow_up to "Opfølgning",
                Res.string.settings_bundle_earlier to "Samlet påmindelse tidligere",
                Res.string.settings_bundle_later to "Samlet påmindelse senere",
                Res.string.settings_gentle_repeats to "Blide gentagelser",
                Res.string.settings_show_titles to "Vis titler på låseskærmen",
                Res.string.settings_sound to "Lyd",
                Res.string.settings_sound_default to "Standardlyd",
                Res.string.settings_sound_vibrate to "Kun vibration",
                Res.string.settings_sound_silent to "Lydløs",
                Res.string.settings_anchored_focus to "Lad forankret daglig omsorg komme igennem Fokus og Forstyr ikke",
                Res.string.settings_open_task_reminders to "Påmind mig om opgaver uden tidspunkt",
                Res.string.settings_follow_up_none to "Ingen",
                Res.string.settings_follow_up_light to "Let",
                Res.string.settings_follow_up_daily to "Daglig",
                Res.string.settings_inexact_alarms to
                    "Påmindelser kan komme lidt senere end planlagt, fordi telefonen ikke tillader præcise " +
                    "alarmer. Du kan tillade dem i telefonens indstillinger.",
            )

        expected.forEach { (resource, danish) -> assertEquals(danish, text(resource)) }
        assertEquals("Samlet påmindelse om dagens opgaver: 10:00", text(Res.string.settings_bundle_time, "10:00"))
    }
}
