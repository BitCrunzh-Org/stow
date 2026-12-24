package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.RejectReason
import app.stow.api.helper.AlertSettingsDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alerts_at_once
import app.stow.ui.resources.helper_alerts_daily
import app.stow.ui.resources.helper_alerts_email
import app.stow.ui.resources.helper_alerts_quiet_end
import app.stow.ui.resources.helper_alerts_quiet_none
import app.stow.ui.resources.helper_alerts_quiet_start
import app.stow.ui.resources.helper_alerts_title
import app.stow.ui.resources.helper_alerts_user_clock
import app.stow.ui.resources.helper_send_no_answer
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_settings_saved
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.less
import app.stow.ui.settings.more
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 005 T-22, second part (AC-37, with AC-10, AC-15, AC-21, AC-22, AC-28, AC-44): the helper's own alert
 * settings, at phone and wide width. How a change is sent is in `HelperAlertSettingsTest` (`shared/client`), and the
 * whole way through the app in [HelperAppTest].
 *
 * API: the last parameter of `HelperFrame` becomes `connectionArea: @Composable (alertSettings: @Composable () -> Unit)
 * -> Unit`. The frame makes the panel, as what the helper does is kept there, and `ConnectionArea` places it above
 * Leave; it shows nothing without `HelperPlan.alertSettings`. A change goes to `sendSettings` as a
 * [HelperSettingsChange.Alerts]. [HelperTags] gains `ALERT_SETTINGS` (the panel), `ALERT_EMAIL` (a switch),
 * `ALERT_AT_ONCE` and `ALERT_DAILY` (a choice of two), `ALERT_QUIET_START` and `ALERT_QUIET_END` (the phone's steppers,
 * with `SettingsTags.less` and `more`). `SETTINGS_SAVED` and `SEND_PROBLEM` say what came of it.
 *
 * Danish strings for the owner to read:
 * - `helper_alerts_title` ("Dine beskeder"), the heading of the panel
 * - `helper_alerts_email` ("Send beskeder på mail")
 * - `helper_alerts_at_once` ("Hver besked med det samme")
 * - `helper_alerts_daily` ("Samlet én gang om dagen kl. 08:00")
 * - `helper_alerts_quiet_start` ("Stille fra %1$s") and `helper_alerts_quiet_end` ("Stille til %1$s"), a time as 22:00
 * - `helper_alerts_quiet_none` ("Ingen stille timer"), shown when the two are the same
 * - `helper_alerts_user_clock` ("Tiderne følger uret hos %1$s."), with the user's nickname
 *
 * Readings:
 * - They are the helper's own settings, not the user's plan settings, so they are in Connection (AC-28) under a heading
 *   of their own, and not with the settings in Plan.
 * - Only email, at once or daily, and quiet hours are shown. The browser choice comes with T-23, together with what
 *   makes it work; until then its stored value is sent back unchanged.
 * - At once or daily and the quiet hours are for browser notifications too, so they can be used with email off.
 * - Quiet hours and the summary follow the user's clock, and the panel says so.
 * - Each tap is saved at once and all count, as the user's reminder settings on the web. One that was not saved goes
 *   back with the reason. A choice that is made already is not sent again.
 * - Quiet hours go over midnight, so the steppers do too: half an hour after 23:30 is 00:00, and back.
 */
@OptIn(ExperimentalTestApi::class)
class HelperAlertSettingsScreenTest {
    /** Not the browser's default, so that a value sent back as another shows. */
    private val stored =
        AlertSettingsDto(
            email = true,
            browser = false,
            daily = false,
            quietStart = LocalTime(22, 0),
            quietEnd = LocalTime(7, 0),
        )
    private val email = HelperTags.ALERT_EMAIL
    private val atOnce = HelperTags.ALERT_AT_ONCE
    private val daily = HelperTags.ALERT_DAILY
    private val start = HelperTags.ALERT_QUIET_START
    private val end = HelperTags.ALERT_QUIET_END

    /** All controls of the panel, from the top. */
    private val controls =
        listOf(email, atOnce, daily) +
            listOf(start, end).flatMap { listOf(SettingsTags.less(it), SettingsTags.more(it)) }

    private var plans = 0

    /** The plan with [settings]; each one is newer than those before. */
    private fun with(settings: AlertSettingsDto?): HelperPlanState.Shown {
        val now = shown(HelperScreenFixtures.plan.copy(alertSettings = settings))
        return now.copy(fetchedAt = now.fetchedAt + (++plans).minutes)
    }

    private fun onConnection(
        settings: AlertSettingsDto = stored,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest { test(HelperPage(this, size, with(settings)).open(HelperArea.CONNECTION)) }
    }

    private fun ComposeUiTest.show(
        page: HelperPage,
        state: HelperPlanState,
    ) {
        page.state = state
        waitForIdle()
    }

    private fun ComposeUiTest.assertQuiet(
        from: String,
        to: String,
    ) {
        assertEquals(words(Res.string.helper_alerts_quiet_start, from), says(start).trim())
        assertEquals(words(Res.string.helper_alerts_quiet_end, to), says(end).trim())
        val saysNone = words(Res.string.helper_alerts_quiet_none) in says(HelperTags.ALERT_SETTINGS)
        assertEquals(from == to, saysNone, "from $from to $to")
    }

    private fun ComposeUiTest.assertSaved() {
        assertEquals(words(Res.string.helper_settings_saved), says(HelperTags.SETTINGS_SAVED).trim())
    }

    /** What is stored after all changes sent. */
    private fun HelperPage.saved(): AlertSettingsDto =
        settingsSent.fold(stored) { now, change -> (change as HelperSettingsChange.Alerts).onto(now) }

    @Test
    fun `AC-28 AC-37 the area shows how the helper gets alerts under its own heading and on whose clock`() =
        onConnection { page ->
            onNode(hasText(words(Res.string.helper_alerts_title)) and isHeading()).assertExists()
            val panel = says(HelperTags.ALERT_SETTINGS)
            listOf(
                words(Res.string.helper_alerts_email),
                words(Res.string.helper_alerts_at_once),
                words(Res.string.helper_alerts_daily),
                words(Res.string.helper_alerts_user_clock, "Sara"),
            ).forEach { assertTrue(it in panel, "\"$it\" is not in: $panel") }
            assertFalse("browser" in panel.lowercase(), "it comes with T-23: $panel")
            onNodeWithTag(email).assertIsOn()
            onNodeWithTag(atOnce).assertIsSelected()
            assertQuiet("22:00", "07:00")

            val quiet = stored.copy(quietStart = LocalTime(0, 0), quietEnd = LocalTime(9, 30))
            show(page, with(quiet.copy(email = false, daily = true)))
            onNodeWithTag(email).assertIsOff()
            onNodeWithTag(daily).assertIsSelected()
            assertQuiet("00:00", "09:30")
        }

    @Test
    fun `AC-10 AC-15 AC-37 without Get alerts or during a pause there are no alert settings`() =
        onConnection { page ->
            listOf(with(settings = null), HelperPlanState.Paused(TUESDAY)).forEach { state ->
                show(page, with(stored))
                assertTrue(isShown(HelperTags.ALERT_SETTINGS))
                show(page, state)
                assertEquals(emptyList(), (controls + HelperTags.ALERT_SETTINGS).filter { isShown(it) }, "$state")
                assertTrue(isShown(HelperTags.HEADING))
            }
        }

    @Test
    fun `AC-37 each choice is saved at once and the others can be used with email off`() =
        onConnection { page ->
            choose(email)
            assertSaved()
            onNodeWithTag(email).assertIsOff()

            choose(daily)
            onNodeWithTag(daily).assertIsSelected()
            choose(SettingsTags.less(start))
            repeat(2) { choose(SettingsTags.more(end)) }
            assertQuiet("21:30", "08:00")
            assertSaved()
            assertFalse(isShown(HelperTags.SETTINGS_SAVE))
            val expected =
                stored.copy(email = false, daily = true, quietStart = LocalTime(21, 30), quietEnd = LocalTime(8, 0))
            assertEquals(expected, page.saved())
        }

    @Test
    fun `AC-37 quiet hours are set over midnight and the same start and end is none`() =
        onConnection(stored.copy(quietStart = LocalTime(23, 30), quietEnd = LocalTime(0, 30))) { page ->
            choose(SettingsTags.more(start))
            assertQuiet("00:00", "00:30")
            choose(SettingsTags.less(end))
            assertQuiet("00:00", "00:00")
            assertEquals(LocalTime(0, 0) to LocalTime(0, 0), page.saved().run { quietStart to quietEnd })
            choose(SettingsTags.less(end))
            assertQuiet("00:00", "23:30")
            assertEquals(LocalTime(0, 0) to LocalTime(23, 30), page.saved().run { quietStart to quietEnd })
        }

    @Test
    fun `AC-21 AC-37 a double press is sent once and an older plan does not take the choice back meanwhile`() =
        onConnection { page ->
            val gate = CompletableDeferred<HelperSendResult>()
            page.settingsAnswer = { gate.await() }
            repeat(2) { choose(daily) }
            show(page, with(stored))
            onNodeWithTag(daily).assertIsSelected()
            assertFalse(isShown(HelperTags.SETTINGS_SAVED), "saved before the server has said so")

            gate.complete(HelperSendResult.Done)
            waitForIdle()
            assertSaved()
            onNodeWithTag(daily).assertIsSelected()
            assertEquals(1, page.settingsSent.size)

            // Changed back on another page.
            show(page, with(stored))
            onNodeWithTag(atOnce).assertIsSelected()
        }

    @Test
    fun `AC-37 a change that was not saved goes back with the reason and can be tried again`() =
        onConnection { page ->
            mapOf(
                HelperSendResult.NoAnswer to Res.string.helper_send_no_answer,
                HelperSendResult.NoAccess to Res.string.helper_send_not_allowed,
                HelperSendResult.Refused(RejectReason.NOT_ALLOWED) to Res.string.helper_send_not_allowed,
            ).forEach { (result, reason) ->
                page.settingsAnswer = { result }
                choose(email)
                assertEquals(words(reason), says(HelperTags.SEND_PROBLEM).trim())
                assertFalse(isShown(HelperTags.SETTINGS_SAVED))
                onNodeWithTag(email).assertIsOn()
            }

            page.settingsAnswer = { HelperSendResult.Done }
            choose(email)
            assertSaved()
            assertFalse(isShown(HelperTags.SEND_PROBLEM))
            onNodeWithTag(email).assertIsOff()
        }

    @Test
    fun `AC-37 a change that fails while the helper looks at another area is still told`() =
        onConnection { page ->
            val gate = CompletableDeferred<HelperSendResult>()
            page.settingsAnswer = { gate.await() }
            choose(daily)
            choose(HelperTags.area(HelperArea.TASKS))
            gate.complete(HelperSendResult.NoAnswer)
            waitForIdle()

            choose(HelperTags.area(HelperArea.CONNECTION))
            onNodeWithTag(atOnce).assertIsSelected()
            assertTrue(words(Res.string.helper_send_no_answer) in says(HelperTags.SEND_PROBLEM))
        }

    // ---- Keyboard, screen readers and width --------------------------------------

    @Test
    fun `AC-44 Tab goes through every setting in order and Enter chooses`() =
        onConnection { page ->
            onNodeWithTag(email).performScrollTo().requestFocus()
            waitForIdle()
            controls.zipWithNext().forEach { (from, to) ->
                onNodeWithTag(from).performKeyInput { pressKey(Key.Enter) }
                waitForIdle()
                onNodeWithTag(from).performKeyInput { pressKey(Key.Tab) }
                waitForIdle()
                onNodeWithTag(to).assertIsFocused()
            }
            onNodeWithTag(controls.last()).performKeyInput { pressKey(Key.Enter) }
            waitForIdle()

            // Each time went back and forth again.
            assertEquals(stored.copy(email = false, daily = true), page.saved())
        }

    @Test
    fun `AC-44 every control in the panel has a name of its own for a screen reader`() =
        onConnection {
            val inPanel = hasClickAction() and hasAnyAncestor(hasTestTag(HelperTags.ALERT_SETTINGS))
            val nodes = onAllNodes(inPanel).fetchSemanticsNodes()
            assertEquals(controls, nodes.map { it.config.getOrNull(SemanticsProperties.TestTag) })
            val names = nodes.map { it.says().trim() }
            assertTrue(names.none { it.isEmpty() } && names.distinct() == names, "$names")
        }

    @Test
    fun `AC-22 the panel fits a phone and a wide page`() =
        onConnection {
            val page = onNodeWithTag(HelperTags.PAGE).fetchSemanticsNode().boundsInRoot
            val hasText = SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)
            val inPanel = hasAnyAncestor(hasTestTag(HelperTags.ALERT_SETTINGS))
            val parts = onAllNodes((hasText or hasClickAction()) and inPanel, useUnmergedTree = true)
            parts.fetchSemanticsNodes().forEach {
                val left = it.positionInRoot.x
                val fits = it.size.width > 0 && left >= page.left && left + it.size.width <= page.right
                assertTrue(fits, "outside the page: ${it.says()}")
            }
        }
}
