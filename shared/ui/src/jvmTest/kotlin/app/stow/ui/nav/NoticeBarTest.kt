package app.stow.ui.nav

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.RejectReason
import app.stow.client.store.ActionKind
import app.stow.client.store.Notice
import app.stow.ui.screenReaderLabel
import app.stow.ui.text.noticeWords
import app.stow.ui.text.noticeWordsWithoutTask
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-16 notices (AC-16): one dismissible notice in plain Danish words for a
 * rejected action, naming the task; an action without a task is worded for its
 * kind of change (OQ-14 #91 item 4).
 *
 * API (plan 003 `shared/ui` `nav`; names chosen by these tests):
 * `@Composable fun NoticeBar(notice: Notice, onDismiss: (Long) -> Unit)`, tagged
 * `ShellTags.NOTICE`, showing the words as one text, with an icon-only
 * dismiss button tagged `ShellTags.NOTICE_DISMISS`.
 */
@OptIn(ExperimentalTestApi::class)
class NoticeBarTest {
    private val anchored = Notice(7, RejectReason.ANCHORED, ActionKind.MOVE_BY_HAND, "task-1", "Tandlæge")
    private val taskless = Notice(8, RejectReason.NOT_APPLICABLE, ActionKind.PUSH_REST_OF_TODAY, null, null)

    @Test
    fun `AC-16 a notice names the task in the words for its reject reason`() =
        runComposeUiTest {
            setContent { NoticeBar(anchored) {} }

            val expected = runBlocking { getString(RejectReason.ANCHORED.noticeWords(), "Tandlæge") }
            onNodeWithText(expected).assertExists()
        }

    @Test
    fun `AC-16 a notice for an action without a task is worded for its kind of change`() =
        runComposeUiTest {
            setContent { NoticeBar(taskless) {} }

            val expected = runBlocking { getString(ActionKind.PUSH_REST_OF_TODAY.noticeWordsWithoutTask()) }
            assertTrue(expected.isNotBlank() && "null" !in expected, "bad words for a notice without a task: $expected")
            onNodeWithText(expected).assertExists()
        }

    @Test
    fun `AC-16 dismissing a notice dismisses that notice`() =
        runComposeUiTest {
            val dismissed = mutableListOf<Long>()
            setContent { NoticeBar(anchored) { dismissed += it } }

            onNodeWithTag(ShellTags.NOTICE_DISMISS).performClick()

            assertEquals(listOf(7L), dismissed)
        }

    @Test
    fun `AC-43 the dismiss button has a screen reader label`() =
        runComposeUiTest {
            setContent { NoticeBar(anchored) {} }

            val label = onNodeWithTag(ShellTags.NOTICE_DISMISS).screenReaderLabel()
            assertTrue(label.isNotBlank(), "the notice dismiss button has no screen reader label")
        }
}
