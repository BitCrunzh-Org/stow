package app.stow.ui.helpers

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.runComposeUiTest
import app.stow.domain.IfNotDone
import app.stow.domain.TaskType
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.nav.ShellTags
import app.stow.ui.task.TaskFormTags
import app.stow.ui.task.ifNotDone
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-25 (AC-42): the phone's task form knows whether the user has a helper, in the whole app
 * ([app.stow.ui.StowApp]) over a fake server. The fields themselves are tested in
 * [app.stow.ui.task.TaskFormHelperFieldsScreenTest].
 *
 * Readings:
 * - The form asks for nothing itself: it follows the app's one `Helpers`, which asks at each sync, also while the form
 *   is open. The last answer holds while the server cannot be reached; before the first there is no helper.
 * - A pause ends by itself, so it gives no line that the helper may not get alerts; only the permission does.
 * - A paused helper is still the user's helper. One who waits for the user's answer is not yet.
 */
@OptIn(ExperimentalTestApi::class)
class TaskFormHelperAppTest {
    private val server = HelpersPageServer()
    private val tellHelper = TaskFormTags.ifNotDone(IfNotDone.TELL_HELPER)

    private fun app(test: HelpersPagePhone.() -> Unit) =
        runComposeUiTest {
            server.proposals.planWith()
            val phone = HelpersPagePhone(this, server)
            try {
                phone.openApp()
                phone.await(ShellTags.ADD_BUTTON)
                phone.test()
            } finally {
                phone.close()
            }
        }

    /** A new appointment, with all its fields. */
    private fun HelpersPagePhone.addAppointment() {
        ui.choose(ShellTags.ADD_BUTTON)
        ui.choose(TaskFormTags.type(TaskType.APPOINTMENT))
        ui.choose(TaskFormTags.MORE)
    }

    /** Requests take turns, so the first is done when the second comes. */
    private fun HelpersPagePhone.syncTwice() {
        repeat(2) {
            val before = server.asked
            sync()
            awaitThat("the app asks") { server.asked > before }
        }
        ui.waitForIdle()
    }

    @Test
    fun `AC-42 the form has both fields with a helper also during a pause`() {
        listOf(null, LocalDate(2026, 12, 21)).forEach { pausedUntil ->
            server.overview = NOBODY.copy(helper = bo().helper?.copy(pausedUntil = pausedUntil))
            app {
                addAppointment()

                await(TaskFormTags.ALERT_HELPER)
                assertTrue(ui.isShown(tellHelper), "paused until $pausedUntil")
                assertFalse(ui.isShown(TaskFormTags.HELPER_NO_ALERTS), "paused until $pausedUntil")
            }
        }
    }

    @Test
    fun `AC-42 the form has neither without a helper or while one waits for an answer`() {
        listOf(NOBODY, bo(waiting = true, asks = CO_PLANNER)).forEach { overview ->
            server.overview = overview
            app {
                syncTwice()
                addAppointment()

                assertTrue(ui.isShown(TaskFormTags.IF_NOT_DONE))
                assertFalse(ui.isShown(TaskFormTags.ALERT_HELPER) || ui.isShown(tellHelper), "$overview")
            }
        }
    }

    @Test
    fun `AC-42 without contact the form goes by the last answer`() {
        server.overview = bo()
        app {
            addAppointment()
            await(TaskFormTags.ALERT_HELPER)

            server.failing = true
            syncTwice()

            assertTrue(ui.isShown(TaskFormTags.ALERT_HELPER) && ui.isShown(tellHelper))
        }
    }

    @Test
    fun `AC-42 the open form says it when the helper may no longer get alerts and stops when they may again`() {
        server.overview = bo()
        app {
            addAppointment()
            await(TaskFormTags.ALERT_HELPER)

            listOf(SUPPORT - Permission.GET_ALERTS, PermissionPreset.SEE_ONLY.permissions).forEach { without ->
                server.overview = bo(without)
                sync()
                await(TaskFormTags.HELPER_NO_ALERTS)
                assertTrue(ui.isShown(TaskFormTags.ALERT_HELPER) && ui.isShown(tellHelper), "$without")

                server.overview = bo()
                sync()
                awaitGone(TaskFormTags.HELPER_NO_ALERTS)
            }
        }
    }

    @Test
    fun `AC-42 the form follows when the helper is gone`() {
        server.overview = bo()
        app {
            addAppointment()
            await(TaskFormTags.ALERT_HELPER)

            server.overview = NOBODY
            sync()

            awaitGone(TaskFormTags.ALERT_HELPER)
            awaitGone(tellHelper)
        }
    }
}
