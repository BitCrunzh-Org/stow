package app.stow.ui.nav

import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.AppViewDto
import app.stow.api.RejectReason
import app.stow.api.ViewSettingsDto
import app.stow.client.store.ActionKind
import app.stow.client.store.Notice
import app.stow.client.sync.SyncStatus
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import app.stow.ui.text.label
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * T-16 navigation shell (AC-21, AC-43, AC-17, AC-16) as a Compose UI test on
 * the JVM target (plan 003 "Test strategy": CI only, Compose comes from
 * Google's Maven).
 *
 * API (plan 003 `shared/ui` `nav`; names chosen by these tests):
 * - `data class ShellState(settings: ViewSettingsDto, syncStatus: SyncStatus, notices: List<Notice>, zone: TimeZone)`
 * - `@Composable fun StowShell(state: ShellState, onAdd: () -> Unit, onSettings: () -> Unit,
 *    onDismissNotice: (Long) -> Unit, content: @Composable (AppViewDto) -> Unit)`;
 *   the shell keeps which view is selected, starting at `startView(state.settings)`
 * - `object ShellTags` with `BOTTOM_BAR`, `ADD_BUTTON`, `SETTINGS_BUTTON`, `SYNC_LINE`,
 *   `NOTICE`, `NOTICE_DISMISS` and `fun tab(view: AppViewDto): String`;
 *   bottom bar items are selectable (selected state in semantics)
 * - T-44 (AC-40): `StowShell` gains `onView: (AppViewDto) -> Unit = {}` before the trailing `content`: each press of a
 *   view in the bottom bar, also of the one shown, so that Today goes back to today.
 */
@OptIn(ExperimentalTestApi::class)
class StowShellTest {
    private val zone = TimeZone.of("Europe/Copenhagen")
    private var added = 0
    private var settingsOpened = 0
    private val chosen = mutableListOf<AppViewDto>()

    private fun ComposeUiTest.showShell(
        settings: ViewSettingsDto = ViewSettingsDto(),
        syncStatus: SyncStatus = SyncStatus.Quiet,
        notices: List<Notice> = emptyList(),
    ) = setContent {
        StowShell(
            state = ShellState(settings, syncStatus, notices, zone),
            onAdd = { added++ },
            onSettings = { settingsOpened++ },
            onDismissNotice = {},
            onView = { chosen += it },
        ) { view -> BasicText("content-$view") }
    }

    private fun notice(
        id: Long,
        title: String,
    ) = Notice(id, RejectReason.TASK_NOT_FOUND, ActionKind.MARK_DONE, "task-$id", title)

    @Test
    fun `AC-21 the app opens on Next by default`() =
        runComposeUiTest {
            showShell()

            onNodeWithText("content-NEXT").assertExists()
            onNodeWithTag(ShellTags.tab(AppViewDto.NEXT)).assertIsSelected()
        }

    @Test
    fun `AC-21 the app opens on the start view the user picked`() =
        runComposeUiTest {
            showShell(ViewSettingsDto(startView = AppViewDto.TODAY))

            onNodeWithText("content-TODAY").assertExists()
            onNodeWithTag(ShellTags.tab(AppViewDto.TODAY)).assertIsSelected()
            onNodeWithTag(ShellTags.tab(AppViewDto.NEXT)).assertIsNotSelected()
        }

    @Test
    fun `AC-21 the bottom bar holds Next Today and Week with their Danish names`() =
        runComposeUiTest {
            showShell()

            onNodeWithTag(ShellTags.BOTTOM_BAR).assertExists()
            AppViewDto.entries.forEach { view ->
                val name = runBlocking { getString(view.label()) }
                assertEquals(name, onNodeWithTag(ShellTags.tab(view)).shownText(), "bottom bar name of $view")
            }
        }

    @Test
    fun `AC-21 tapping Week in the bottom bar shows Week`() =
        runComposeUiTest {
            showShell()

            onNodeWithTag(ShellTags.tab(AppViewDto.WEEK)).performClick()

            onNodeWithText("content-WEEK").assertExists()
            onNodeWithText("content-NEXT").assertDoesNotExist()
            onNodeWithTag(ShellTags.tab(AppViewDto.WEEK)).assertIsSelected()
        }

    @Test
    fun `AC-40 pressing Today in the menu is told also while Today is shown`() =
        runComposeUiTest {
            showShell(ViewSettingsDto(startView = AppViewDto.TODAY))
            assertEquals(emptyList(), chosen)

            onNodeWithTag(ShellTags.tab(AppViewDto.TODAY)).performClick()
            assertEquals(listOf(AppViewDto.TODAY), chosen)
            onNodeWithText("content-TODAY").assertExists()

            onNodeWithTag(ShellTags.tab(AppViewDto.WEEK)).performClick()
            assertEquals(listOf(AppViewDto.TODAY, AppViewDto.WEEK), chosen)
        }

    @Test
    fun `AC-21 a hidden view has no place in the bottom bar`() =
        runComposeUiTest {
            showShell(ViewSettingsDto(weekHidden = true))

            onNodeWithTag(ShellTags.tab(AppViewDto.NEXT)).assertExists()
            onNodeWithTag(ShellTags.tab(AppViewDto.TODAY)).assertExists()
            onNodeWithTag(ShellTags.tab(AppViewDto.WEEK)).assertDoesNotExist()
        }

    @Test
    fun `AC-21 with only Next left the bottom bar is gone but plus and settings stay`() =
        runComposeUiTest {
            showShell(ViewSettingsDto(startView = AppViewDto.WEEK, todayHidden = true, weekHidden = true))

            onNodeWithTag(ShellTags.BOTTOM_BAR).assertDoesNotExist()
            onNodeWithText("content-NEXT").assertExists()
            onNodeWithTag(ShellTags.ADD_BUTTON).assertExists()
            onNodeWithTag(ShellTags.SETTINGS_BUTTON).assertExists()
        }

    @Test
    fun `AC-21 the plus button adds a task`() =
        runComposeUiTest {
            showShell()

            onNodeWithTag(ShellTags.ADD_BUTTON).performClick()

            assertEquals(1, added)
        }

    @Test
    fun `AC-21 the settings button opens settings`() =
        runComposeUiTest {
            showShell()

            onNodeWithTag(ShellTags.SETTINGS_BUTTON).performClick()

            assertEquals(1, settingsOpened)
        }

    @Test
    fun `AC-43 the plus and settings buttons have screen reader labels`() =
        runComposeUiTest {
            showShell()

            val plus = onNodeWithTag(ShellTags.ADD_BUTTON).screenReaderLabel()
            val settings = onNodeWithTag(ShellTags.SETTINGS_BUTTON).screenReaderLabel()
            assertTrue(plus.isNotBlank(), "the plus button has no screen reader label")
            assertTrue(settings.isNotBlank(), "the settings button has no screen reader label")
            assertTrue(plus != settings, "plus and settings share one label: $plus")
        }

    @Test
    fun `AC-17 the shell shows the sync line while sync is behind`() =
        runComposeUiTest {
            showShell(syncStatus = SyncStatus.Behind(Instant.parse("2026-12-16T13:05:00Z"), 3))

            onNodeWithTag(ShellTags.SYNC_LINE).assertExists()
        }

    @Test
    fun `AC-16 the shell shows one notice at a time`() =
        runComposeUiTest {
            showShell(notices = listOf(notice(1, "Vaske op"), notice(2, "Ringe til tandlægen")))

            onAllNodesWithTag(ShellTags.NOTICE).assertCountEquals(1)
            onNodeWithText("Vaske op", substring = true).assertExists()
        }

    @Test
    fun `AC-16 the shell shows no notice when there is none`() =
        runComposeUiTest {
            showShell()

            onNodeWithTag(ShellTags.NOTICE).assertDoesNotExist()
        }
}
