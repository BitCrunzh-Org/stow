package app.stow.ui.text

import app.stow.api.TaskDto
import app.stow.client.reminders.NotificationAction
import app.stow.client.reminders.NotificationKind
import app.stow.client.reminders.NotificationTextKey
import app.stow.client.reminders.PlannedNotification
import app.stow.client.sync.ShownPlan
import app.stow.ui.next.NextFixtures
import app.stow.ui.task.SubtaskFixtures.FILL
import app.stow.ui.task.SubtaskFixtures.HANG
import app.stow.ui.task.SubtaskFixtures.LAUNDRY
import app.stow.ui.task.SubtaskFixtures.SORT
import app.stow.ui.task.SubtaskFixtures.ticked
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Spec 006 T-5, subtasks never ring (AC-13; privacy rule 1): no notification text or notification action
 * mentions a subtask. The words come from `NotificationText` (spec 004 T-7) for a task that has subtasks, one
 * of them ticked; the phone's reminder planning (`app.stow.client.reminders`) is checked statically, since it
 * must not read subtasks at all.
 */
class NotificationSubtasksTest {
    private val laundry: TaskDto = LAUNDRY
    private val visit = NextFixtures.occurrenceOf(laundry).ticked(SORT.id)
    private val plan = ShownPlan(listOf(laundry), listOf(visit), emptyList(), null)
    private val subtaskWords = listOf(SORT.title, FILL.title, HANG.title, "delopgave", "Delopgave")

    private fun notification(
        key: NotificationTextKey,
        kind: NotificationKind,
    ): PlannedNotification {
        val bundle = kind == NotificationKind.DAILY_BUNDLE
        return PlannedNotification(
            id = "n-$kind-$key",
            at = Instant.parse("2026-12-15T08:00:00Z"),
            kind = kind,
            actions = NotificationAction.entries,
            occurrenceId = if (bundle) null else visit.id,
            count = if (bundle) 3 else null,
            textKey = key,
        )
    }

    private fun assertNoSubtask(
        words: String,
        what: String,
    ) {
        subtaskWords.forEach { assertFalse(it in words, "$what mentions a subtask: $words") }
    }

    @Test
    fun `AC-13 no notification text of a task with subtasks mentions a subtask`() {
        NotificationKind.entries.forEach { kind ->
            NotificationTextKey.entries.forEach { key ->
                val words = runBlocking { NotificationText.text(notification(key, kind), plan) }
                assertNoSubtask(words, "$kind $key")
            }
        }
    }

    @Test
    fun `AC-13 a reminder of a task with subtasks reads only the task's title`() {
        val words =
            runBlocking {
                NotificationText.text(notification(NotificationTextKey.TASK_TITLE, NotificationKind.OPEN_TASK), plan)
            }

        assertTrue("Vasketøj" in words, "reads: $words")
        assertNoSubtask(words, "the reminder")
    }

    @Test
    fun `AC-13 no notification action is about a subtask`() {
        NotificationAction.entries.forEach { action ->
            assertFalse("SUBTASK" in action.name, "action $action")
            assertNoSubtask(runBlocking { NotificationText.actionLabel(action) }, "action $action")
        }
        NotificationKind.entries.forEach { kind -> assertFalse("SUBTASK" in kind.name, "kind $kind") }
    }

    @Test
    fun `AC-13 the phone's reminder planning and notification words never read subtasks`() {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/client").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        val reminders = File(root, "shared/client/src/commonMain/kotlin/app/stow/client/reminders")
        assertTrue(reminders.isDirectory, "no reminders package at $reminders")
        val words = File(root, "shared/ui/src/commonMain/kotlin/app/stow/ui/text/NotificationText.kt")
        val readers =
            (reminders.walkTopDown() + words)
                .filter { it.isFile && it.extension == "kt" }
                .filter { Regex("""(?i)subtask""").containsMatchIn(it.readText()) }
                .map { it.name }
                .toList()

        assertTrue(readers.isEmpty(), "reminder planning mentions subtasks in $readers")
    }
}
