package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.helper.AlertSettingsDto
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.client.helper.NotificationPermission
import app.stow.ui.helper.HelperScreenFixtures.shown
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alerts_browser
import app.stow.ui.resources.helper_alerts_browser_about
import app.stow.ui.resources.helper_alerts_browser_allow
import app.stow.ui.resources.helper_alerts_browser_blocked
import app.stow.ui.resources.helper_alerts_browser_unsupported
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-23 (AC-37, AC-38, AC-44): browser notifications among the helper's own alert settings, at phone and wide
 * width. How each setting is saved is in [HelperAlertSettingsScreenTest], and what is told in [HelperAppTest].
 *
 * API: `HelperFrame` gains `notifications: BrowserNotifications` after `sendHandled`, without a default, and what it
 * needs to open Attention after a press on a notification, with a default. [HelperTags] gains `ALERT_BROWSER` (a
 * switch, right after `ALERT_EMAIL`) and `ALERT_ALLOW` (a button, right after the switch and its line).
 *
 * Danish strings for the owner to read:
 * - `helper_alerts_browser` ("Vis beskeder i browseren")
 * - `helper_alerts_browser_about` ("De kommer kun, mens Stow er åben i browseren."), always below the switch
 * - `helper_alerts_browser_allow` ("Tillad i denne browser")
 * - `helper_alerts_browser_blocked` ("Denne browser blokerer beskeder fra Stow. Du kan ændre det i browserens
 *   indstillinger.")
 * - `helper_alerts_browser_unsupported` ("Denne browser kan ikke vise beskeder fra Stow.")
 *
 * Readings:
 * - The setting belongs to the connection and the permission to this browser. So the switch shows and changes only the
 *   setting, also where the browser blocks notifications or cannot show them, and what the browser says never
 *   changes the setting.
 * - What is in the way in this browser is shown only while the setting is on, as it is in the way of nothing else.
 * - The browser asks only at a press: on the button, or on the switch when that turns the setting on and it was never
 *   asked. It asks in the press itself, before the setting is saved, as some browsers refuse to ask later.
 * - The button goes when the browser has an answer. The keyboard then goes on from the switch above it, and a screen
 *   reader is told when the answer was no.
 */
@OptIn(ExperimentalTestApi::class)
class HelperBrowserAlertsScreenTest {
    private val on =
        AlertSettingsDto(
            email = true,
            browser = true,
            daily = false,
            quietStart = LocalTime(22, 0),
            quietEnd = LocalTime(7, 0),
        )
    private val browser = HelperTags.ALERT_BROWSER
    private val allow = HelperTags.ALERT_ALLOW
    private val blocked = words(Res.string.helper_alerts_browser_blocked)
    private val unsupported = words(Res.string.helper_alerts_browser_unsupported)

    private fun onConnection(
        settings: AlertSettingsDto = on,
        permission: NotificationPermission = NotificationPermission.NOT_ASKED,
        test: ComposeUiTest.(HelperPage) -> Unit,
    ) = listOf(HelperPage.PHONE, HelperPage.WIDE).forEach { size ->
        runComposeUiTest {
            val page = HelperPage(this, size, shown(HelperScreenFixtures.plan.copy(alertSettings = settings)))
            page.notifications.permission.value = permission
            test(page.open(HelperArea.CONNECTION))
        }
    }

    private fun ComposeUiTest.panel() = says(HelperTags.ALERT_SETTINGS)

    /** The settings chosen by each change sent. */
    private fun HelperPage.chosen() = settingsSent.map { (it as HelperSettingsChange.Alerts).onto(it.opened) }

    @Test
    fun `AC-37 AC-38 the switch says that they come only while Stow is open and what is in the way here`() {
        val inTheWay =
            mapOf(
                NotificationPermission.NOT_ASKED to words(Res.string.helper_alerts_browser_allow),
                NotificationPermission.ALLOWED to null,
                NotificationPermission.BLOCKED to blocked,
                NotificationPermission.UNSUPPORTED to unsupported,
            )
        assertEquals(NotificationPermission.entries.toSet(), inTheWay.keys)
        for (setting in listOf(true, false)) {
            onConnection(on.copy(browser = setting)) { page ->
                inTheWay.forEach { (permission, expected) ->
                    page.notifications.permission.value = permission
                    waitForIdle()

                    val switch = onNodeWithTag(browser)
                    if (setting) switch.assertIsOn() else switch.assertIsOff()
                    assertEquals(words(Res.string.helper_alerts_browser), says(browser).trim())
                    assertTrue(words(Res.string.helper_alerts_browser_about) in panel(), panel())
                    val said = inTheWay.values.filterNotNull().filter { it in panel() }
                    assertEquals(listOfNotNull(expected.takeIf { setting }), said, "$permission, setting $setting")
                }
                assertEquals(0, page.notifications.asked, "the browser asked without a press")
                assertEquals(emptyList(), page.settingsSent)
            }
        }
    }

    @Test
    fun `AC-37 the button makes the browser ask and a no changes nothing in the setting`() =
        onConnection { page ->
            choose(allow)
            assertEquals(1, page.notifications.asked)
            assertTrue(isShown(allow), "until the helper has answered the browser")

            page.notifications.permission.value = NotificationPermission.BLOCKED
            waitForIdle()

            assertFalse(isShown(allow))
            val announced = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            onNode(hasText(blocked) and announced).assertExists()
            onNodeWithTag(browser).assertIsOn()
            assertEquals(emptyList(), page.settingsSent)
        }

    @Test
    fun `AC-37 turning the switch on makes the browser ask in the same press when it never has`() {
        NotificationPermission.entries.forEach { permission ->
            onConnection(on.copy(browser = false), permission) { page ->
                val saved = CompletableDeferred<HelperSendResult>()
                page.settingsAnswer = { saved.await() }

                choose(browser)

                val expected = if (permission == NotificationPermission.NOT_ASKED) 1 else 0
                assertEquals(expected, page.notifications.asked, "$permission")
                saved.complete(HelperSendResult.Done)
                waitForIdle()
                onNodeWithTag(browser).assertIsOn()
                assertEquals(listOf(on), page.chosen(), "$permission")
            }
        }
    }

    @Test
    fun `AC-37 turning the switch off is saved and never makes the browser ask`() =
        onConnection { page ->
            choose(browser)

            onNodeWithTag(browser).assertIsOff()
            assertFalse(isShown(allow))
            assertEquals(listOf(on.copy(browser = false)), page.chosen())
            assertEquals(0, page.notifications.asked)
        }

    @Test
    fun `AC-44 Tab goes from the switch to the button and the keyboard goes on from the switch after an answer`() {
        listOf(NotificationPermission.ALLOWED, NotificationPermission.BLOCKED).forEach { answer ->
            onConnection { page ->
                onNodeWithTag(browser).performScrollTo().requestFocus()
                onNodeWithTag(browser).performKeyInput { pressKey(Key.Tab) }
                waitForIdle()
                onNodeWithTag(allow).assertIsFocused()
                onNodeWithTag(allow).performKeyInput { pressKey(Key.Enter) }
                waitForIdle()
                assertEquals(1, page.notifications.asked)

                page.notifications.permission.value = answer
                waitForIdle()

                onNodeWithTag(browser).assertIsFocused()
            }
        }
    }
}
