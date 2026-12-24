package app.stow.ui.helper

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.PermissionsChanged
import app.stow.api.helper.PermissionsRequest
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanHolder
import app.stow.domain.helper.Permission
import app.stow.ui.helper.ConnectingServer.Companion.NOBODY
import app.stow.ui.helper.ConnectingServer.Companion.SUPPORT
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_request_failed
import app.stow.ui.resources.helper_state_not_connected
import app.stow.ui.resources.helper_state_paused
import app.stow.ui.resources.helper_state_waiting
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Slice 005 T-9 (AC-28, AC-11, AC-14, AC-15, AC-16, AC-44): the Connection area and what is told once, over a fake
 * server. The logic is tested in `HelperConnectionTest` (`shared/client`).
 *
 * API (names chosen here, more in [HelperInvitationScreenTest]), package `app.stow.ui.helper`:
 * - [HelperFrame] gains the last parameter `connectionArea: @Composable () -> Unit`: all of the Connection area with
 *   its [HelperTags.HEADING], shown there below the state's line, also without a plan. Others it gains have defaults.
 * - [HelperTags] gains `PERMISSIONS` (those the helper has), `ASKED` (what waits for the user), `SETUP`, `ASK_MORE`,
 *   `LEAVE`, `LEAVE_DIALOG` (around the confirmation, which is an overlay or Compose's own dialog),
 *   `LEAVE_CONFIRM`, `LEAVE_CANCEL`; `CHANGED_ADDED`, `CHANGED_REMOVED`, `CHANGED_OK`;
 *   `ended(id: Long)` and `endedOk(id: Long)`.
 * - Danish string without arguments: `helper_request_failed`, in [HelperTags.PROBLEM].
 *
 * Readings: "Ask for more" opens the page for choosing with what the helper has now, or with what an open request
 * asks for, as a new one replaces it. What is told once shows in whichever area is open, from the start. Leave is
 * in the Connection area also during a pause and while waiting, as the helper can leave at any time (AC-16); the
 * server does not name the user during a pause.
 */
@OptIn(ExperimentalTestApi::class)
class HelperConnectionScreenTest {
    private val setup = Instant.parse("2026-12-15T13:05:00Z")
    private val leaves = "DELETE ${Routes.HELPER_CONNECTION}"

    private fun connected(
        connection: HelperConnectionResponse = SUPPORT,
        test: ConnectingPage.() -> Unit,
    ) = runComposeUiTest {
        ConnectingPage(this).apply {
            server.connection = connection
            open()
            awaitAnswerShown()
            test()
        }
    }

    /**
     * The menu moves down when the plan is shown, which a press just then would miss. So this waits for the page and
     * not for [HelperPlanHolder.state], which has the answer before the page is drawn again.
     */
    private fun ConnectingPage.awaitAnswerShown() {
        val checking = words(Res.string.helper_checking)
        await(HelperTags.area(HelperArea.CONNECTION))
        awaitThat("the page shows the server's answer") {
            // Read once, as the line may go at any time.
            ui.onAllNodesWithTag(HelperTags.STATE).fetchSemanticsNodes().none { checking in it.says() }
        }
    }

    private fun ConnectingPage.openArea() {
        await(HelperTags.area(HelperArea.CONNECTION))
        ui.choose(HelperTags.area(HelperArea.CONNECTION))
        await(HelperTags.LEAVE)
    }

    private fun ConnectingPage.awaitFailure() = awaitWords(HelperTags.PROBLEM, words(Res.string.helper_request_failed))

    private fun ComposeUiTest.permissionsIn(tag: String): List<Permission> {
        val said = says(tag)
        return Permission.entries.filter { words(it.words()) in said }
    }

    private fun permissionsSent(sent: ConnectingServer.Sent): Set<Permission> {
        val request = StowJson.decodeFromString<PermissionsRequest>(sent.body)
        return request.permissions.toSet()
    }

    @Test
    fun `AC-28 the area shows the permissions and what waits and until when the setup rights hold`() =
        connected(SUPPORT.copy(asked = SUPPORT.permissions + Permission.MOVE_TASKS, setupUntil = setup)) {
            openArea()

            assertEquals(SUPPORT.permissions, ui.permissionsIn(HelperTags.PERMISSIONS))
            assertTrue(Permission.MOVE_TASKS in ui.permissionsIn(HelperTags.ASKED))
            val setupSays = ui.says(HelperTags.SETUP)
            assertTrue("15/12" in setupSays && Regex("""\b14[.:]05\b""") in setupSays, setupSays)
            val controls = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes()
            assertEquals(emptyList(), controls.filter { it.says().isBlank() }.map { it.boundsInRoot })

            server.connection = SUPPORT
            plan.onShown()
            awaitGone(HelperTags.SETUP)
            assertFalse(ui.isShown(HelperTags.ASKED))
        }

    @Test
    fun `AC-11 the helper asks for more once and hears when it could not be sent`() =
        connected {
            openArea()
            ui.choose(HelperTags.ASK_MORE)
            awaitFocus(HelperTags.HEADING)
            ui.onNodeWithTag(HelperTags.permission(Permission.ADD_TASKS)).assertIsOn()
            ui.onNodeWithTag(HelperTags.permission(Permission.MOVE_TASKS)).assertIsOff()

            ui.choose(HelperTags.permission(Permission.MOVE_TASKS))
            server.failing = true
            ui.choose(HelperTags.ASK_SEND)
            awaitFailure()
            ui.onNodeWithTag(HelperTags.permission(Permission.MOVE_TASKS)).assertIsOn()

            server.failing = false
            server.sent.clear()
            pressTwice(HelperTags.ASK_SEND)

            await(HelperTags.ASKED)
            assertFalse(ui.isShown(HelperTags.ASK_SEND))
            assertFalse(ui.isShown(HelperTags.PROBLEM))
            val sent = server.changes(Routes.HELPER_REQUESTS).single()
            assertEquals(SUPPORT.permissions.toSet() + Permission.MOVE_TASKS, permissionsSent(sent))
            assertEquals(SUPPORT.permissions, ui.permissionsIn(HelperTags.PERMISSIONS))

            ui.choose(HelperTags.ASK_MORE)
            ui.onNodeWithTag(HelperTags.permission(Permission.MOVE_TASKS)).assertIsOn()
        }

    @Test
    fun `AC-11 the page for asking follows an answer from the user that comes while it is open`() =
        connected(SUPPORT.copy(asked = SUPPORT.permissions + Permission.MOVE_TASKS)) {
            openArea()
            ui.choose(HelperTags.ASK_MORE)
            ui.onNodeWithTag(HelperTags.permission(Permission.MOVE_TASKS)).assertIsOn()

            server.connection = SUPPORT.copy(permissions = (SUPPORT.permissions + Permission.MARK).sorted())
            plan.onShown()

            awaitThat("the permissions now") {
                val marks = ui.onNodeWithTag(HelperTags.permission(Permission.MARK)).fetchSemanticsNode()
                marks.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On
            }
            ui.onNodeWithTag(HelperTags.permission(Permission.MOVE_TASKS)).assertIsOff()
            ui.onNodeWithTag(HelperTags.ASK_SEND).assertIsNotEnabled()
        }

    @Test
    fun `AC-16 leaving is confirmed first and Escape or Cancel leaves nothing`() =
        connected {
            openArea()
            ui.choose(HelperTags.LEAVE)
            assertTrue("Sara" in ui.says(HelperTags.LEAVE_DIALOG))
            if (ui.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty()) {
                ui.onNodeWithTag(HelperTags.LEAVE_DIALOG).performKeyInput { pressKey(Key.Escape) }
            } else {
                // The JVM test window does not pass Escape on to Compose's own dialogs, which close on it themselves.
                ui.choose(HelperTags.LEAVE_CANCEL)
            }
            awaitGone(HelperTags.LEAVE_DIALOG)

            ui.choose(HelperTags.LEAVE)
            ui.choose(HelperTags.LEAVE_CANCEL)
            awaitGone(HelperTags.LEAVE_DIALOG)

            assertEquals(emptyList(), server.sent.map { it.call })
        }

    @Test
    fun `AC-16 leaving takes the plan away and says so when it failed`() =
        connected {
            openArea()
            server.failing = true
            ui.choose(HelperTags.LEAVE)
            ui.choose(HelperTags.LEAVE_CONFIRM)
            awaitFailure()

            server.failing = false
            server.sent.clear()
            if (!ui.isShown(HelperTags.LEAVE_CONFIRM)) ui.choose(HelperTags.LEAVE)
            pressTwice(HelperTags.LEAVE_CONFIRM)

            awaitWords(HelperTags.STATE, words(Res.string.helper_state_not_connected))
            assertEquals(listOf(leaves), server.sent.map { it.call })
            assertFalse(ui.isShown(HelperTags.LEAVE_DIALOG))
            assertFalse(ui.isShown(HelperTags.LEAVE), "nothing is left to leave")
            assertFalse("Sara" in ui.pageSays())
        }

    @Test
    fun `AC-15 a paused or waiting helper sees that and can still leave`() {
        val waiting = NOBODY.copy(state = ConnectionState.WAITING, nickname = "Sara", asked = SUPPORT.permissions)
        val paused = words(Res.string.helper_state_paused, "18/12")
        mapOf(null to words(Res.string.helper_state_waiting), LocalDate(2026, 12, 18) to paused)
            .forEach { (until, expected) ->
                runComposeUiTest {
                    ConnectingPage(this).run {
                        server.connection = if (until == null) waiting else SUPPORT
                        server.pausedUntil = until
                        open()
                        awaitWords(HelperTags.STATE, expected)
                        openArea()
                        assertEquals(expected, says(HelperTags.STATE).trim())
                        assertFalse(isShown(HelperTags.ASK_MORE))

                        choose(HelperTags.LEAVE)
                        choose(HelperTags.LEAVE_CONFIRM)

                        awaitWords(HelperTags.STATE, words(Res.string.helper_state_not_connected))
                        assertEquals(listOf(leaves), server.sent.map { it.call })
                    }
                }
            }
    }

    @Test
    fun `AC-11 what the user has changed is told until the helper says OK`() =
        connected(
            SUPPORT.copy(changed = PermissionsChanged(listOf(Permission.ADD_TASKS), listOf(Permission.MOVE_TASKS))),
        ) {
            await(HelperTags.CHANGED_OK)
            assertEquals(listOf(Permission.ADD_TASKS), ui.permissionsIn(HelperTags.CHANGED_ADDED))
            assertEquals(listOf(Permission.MOVE_TASKS), ui.permissionsIn(HelperTags.CHANGED_REMOVED))

            server.failing = true
            ui.choose(HelperTags.CHANGED_OK)
            awaitFailure()
            assertTrue(ui.isShown(HelperTags.CHANGED_OK))

            server.failing = false
            server.sent.clear()
            pressTwice(HelperTags.CHANGED_OK)
            awaitGone(HelperTags.CHANGED_OK)
            assertFalse(ui.isShown(HelperTags.PROBLEM))
            val seen = server.changes(Routes.HELPER_CONNECTION_SEEN).single()
            assertEquals(SUPPORT.permissions.toSet(), permissionsSent(seen))
        }

    @Test
    fun `AC-16 an ended connection is told once and OK confirms that note alone`() =
        connected(NOBODY.copy(ended = listOf(EndedConnectionDto(31, "Sara"), EndedConnectionDto(32, "Bo")))) {
            await(HelperTags.ended(31))
            assertTrue("Din forbindelse med Sara er afsluttet." in ui.says(HelperTags.ended(31)))
            assertTrue("Din forbindelse med Bo er afsluttet." in ui.says(HelperTags.ended(32)))

            pressTwice(HelperTags.endedOk(31))

            awaitGone(HelperTags.ended(31))
            assertTrue(ui.isShown(HelperTags.ended(32)))
            assertEquals(listOf("$leaves?ended=31"), server.sent.map { it.call })
        }
}
