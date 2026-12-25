package app.stow.ui.text

import app.stow.api.AppViewDto
import app.stow.api.RejectReason
import app.stow.client.store.ActionKind
import app.stow.client.views.ExpiredReasonKind
import app.stow.client.views.MoveReasonKey
import app.stow.planner.LoadLevel
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-16 plain words (AC-42, AC-16): every reason, load level and view name the
 * client logic hands out as a key has Danish words in Compose resources
 * (`composeResources/values/strings.xml`, Danish as the default language).
 *
 * API (plan 003 `shared/ui` `resources`; names chosen by these tests), in
 * package `app.stow.ui.text`, each returning a Compose `StringResource`:
 * - `RejectReason.noticeWords()` - the notice naming the task, task title as `%1$s`
 * - `ActionKind.noticeWordsWithoutTask()` - the notice for an action without a task (OQ-14 #91 item 4)
 * - `LoadLevel.plainWords()`, `MoveReasonKey.plainWords()`, `ExpiredReasonKind.plainWords()`
 *   (`MoveReasonKey` may take the shown title as `%1$s` and the next date as `%2$s`)
 * - `AppViewDto.label()` - the bottom bar names
 *
 * Runs on the JVM target only: resources are read with the suspend `getString`.
 */
class PlainWordsTest {
    private val title = "Vaske op"

    private fun text(
        resource: StringResource,
        vararg args: Any,
    ): String = runBlocking { getString(resource, *args) }

    private fun assertAllWorded(
        what: String,
        words: Map<out Enum<*>, String>,
    ) {
        words.forEach { (key, text) -> assertTrue(text.isNotBlank(), "$what $key has no words") }
        assertEquals(words.size, words.values.toSet().size, "$what: two values share the same words: $words")
    }

    @Test
    fun `AC-16 every reject reason has its own notice words`() {
        assertAllWorded("RejectReason", RejectReason.entries.associateWith { text(it.noticeWords(), title) })
    }

    @Test
    fun `AC-16 a notice for a rejected action names the task`() {
        RejectReason.entries.forEach { reason ->
            val words = text(reason.noticeWords(), title)
            assertTrue(title in words, "the $reason notice does not name the task: $words")
        }
    }

    @Test
    fun `AC-16 a notice for an action without a task has words for every kind of action`() {
        ActionKind.entries.forEach { kind ->
            val words = text(kind.noticeWordsWithoutTask())
            assertTrue(words.isNotBlank(), "ActionKind $kind has no notice words")
            assertTrue("%" !in words, "ActionKind $kind notice has an unfilled placeholder: $words")
        }
    }

    @Test
    fun `AC-16 each action kind without a task is worded for its own kind of change`() {
        val taskless =
            listOf(
                ActionKind.PUSH_REST_OF_TODAY,
                ActionKind.UNDO_MOVES,
                ActionKind.UPDATE_PLAN_SETTINGS,
                ActionKind.UPDATE_VIEW_SETTINGS,
                // Slice 004 T-4 (spec 004 AC-3, AC-20, AC-23): reminder settings and an end-of-day answer.
                ActionKind.UPDATE_REMINDER_SETTINGS,
                ActionKind.ANSWER_CHECK_IN,
            )
        assertAllWorded("ActionKind", taskless.associateWith { text(it.noticeWordsWithoutTask()) })
    }

    @Test
    fun `AC-39a a refused UnmarkDone says that the mark was not taken off`() {
        assertEquals("Markeringen som færdig blev ikke fjernet.", text(ActionKind.UNMARK_DONE.noticeWordsWithoutTask()))
    }

    @Test
    fun `AC-42 every load level has its own plain words`() {
        assertAllWorded("LoadLevel", LoadLevel.entries.associateWith { text(it.plainWords()) })
    }

    @Test
    fun `AC-42 every move reason has its own plain words`() {
        assertAllWorded("MoveReasonKey", MoveReasonKey.entries.associateWith { text(it.plainWords(), title, "17/12") })
    }

    @Test
    fun `AC-42 every expired list reason has its own plain words`() {
        assertAllWorded("ExpiredReasonKind", ExpiredReasonKind.entries.associateWith { text(it.plainWords(), "17/12") })
    }

    @Test
    fun `AC-21 every view has its own name for the bottom bar`() {
        assertAllWorded("AppViewDto", AppViewDto.entries.associateWith { text(it.label()) })
    }
}
