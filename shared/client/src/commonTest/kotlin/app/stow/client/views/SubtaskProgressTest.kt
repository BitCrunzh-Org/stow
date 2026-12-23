package app.stow.client.views

import app.stow.api.Action
import app.stow.api.ViewSettingsDto
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.SubtaskFixtures.FILL
import app.stow.client.store.SubtaskFixtures.HANG
import app.stow.client.store.SubtaskFixtures.SORT
import app.stow.client.store.SubtaskFixtures.laundry
import app.stow.client.store.SubtaskFixtures.laundryOn
import app.stow.client.store.SubtaskFixtures.shopping
import app.stow.client.store.SubtaskFixtures.shoppingMonday
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Spec 006 T-3 "Phone store and sync" (AC-12 client side; plan 006
 * "shared/client": `SubtaskProgress` (done / total per occurrence)): the
 * share of ticked subtasks of one occurrence that fills the progress bar in
 * Today and Week, and the app-wide switch "Vis fremskridt for delopgaver"
 * read from the view settings, on by default.
 *
 * API expected (names chosen here), package `app.stow.client.views`, pure:
 * - `data class SubtaskProgress(val done: Int, val total: Int)` with
 *   `val fraction: Float` (done / total) and `val allDone: Boolean`;
 * - `SubtaskProgress.of(plan: ShownPlan, taskId: String, repeatDate: LocalDate): SubtaskProgress?`
 *   in its companion: null when the task has no subtasks or there is no
 *   such task or occurrence (no bar then). Only marks of subtasks still in
 *   the task's list count.
 * - `ViewPrefs.showsSubtaskProgress(settings: ViewSettingsDto?): Boolean`:
 *   `ViewSettingsDto.subtaskProgress`, true when nothing is synced yet.
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen. Laundry repeats
 * every day with three steps (sort, fill, hang); today sort is ticked.
 */
class SubtaskProgressTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val copy =
        ServerCopy(
            tasks = listOf(laundry, shopping),
            occurrences = listOf(laundryOn(MONDAY, SORT), laundryOn(TUESDAY), shoppingMonday),
            moves = emptyList(),
            settings = settings(),
        )

    private fun shown(vararg unsent: Action): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    private fun tick(subtaskId: String) = Action.MarkSubtask("tick-$subtaskId", "task-laundry", MONDAY, subtaskId, true)

    // Progress per occurrence

    @Test
    fun `AC-12 progress counts the ticked subtasks of the occurrence out of all its subtasks`() {
        val progress = SubtaskProgress.of(shown(), "task-laundry", MONDAY)

        assertEquals(SubtaskProgress(done = 1, total = 3), progress)
    }

    @Test
    fun `AC-12 the next repeat shows no progress yet`() {
        val progress = SubtaskProgress.of(shown(), "task-laundry", TUESDAY)

        assertEquals(SubtaskProgress(done = 0, total = 3), progress)
        assertEquals(0f, progress?.fraction)
    }

    @Test
    fun `AC-12 progress follows an unsent tick at once`() {
        val progress = SubtaskProgress.of(shown(tick(FILL.id)), "task-laundry", MONDAY)

        assertEquals(SubtaskProgress(done = 2, total = 3), progress)
    }

    @Test
    fun `AC-12 the bar is filled by the share of ticked subtasks`() {
        assertEquals(0.5f, SubtaskProgress(done = 1, total = 2).fraction)
        assertEquals(0.4f, SubtaskProgress(done = 2, total = 5).fraction)
        assertEquals(1f, SubtaskProgress(done = 3, total = 3).fraction)
    }

    @Test
    fun `AC-12 progress is all done only when every subtask is ticked`() {
        val partly = SubtaskProgress.of(shown(tick(FILL.id)), "task-laundry", MONDAY)
        val all = SubtaskProgress.of(shown(tick(FILL.id), tick(HANG.id)), "task-laundry", MONDAY)

        assertFalse(partly?.allDone ?: true)
        assertTrue(all?.allDone ?: false)
        assertEquals(1f, all?.fraction)
    }

    @Test
    fun `AC-12 a task without subtasks has no progress`() {
        assertNull(SubtaskProgress.of(shown(), "task-shopping", MONDAY))
    }

    @Test
    fun `AC-12 there is no progress for a task or occurrence the plan does not have`() {
        assertNull(SubtaskProgress.of(shown(), "task-gone", MONDAY))
        assertNull(SubtaskProgress.of(shown(), "task-laundry", LocalDate(2026, 12, 1)))
    }

    @Test
    fun `AC-12 a mark of a subtask the task no longer has does not count`() {
        val stale = laundryOn(MONDAY, SORT).copy(subtasksDone = listOf(SORT.id, "sub-old"))
        val plan = LocalApply.shownPlan(copy.copy(occurrences = listOf(stale)), emptyList(), mondayAfternoon)

        assertEquals(SubtaskProgress(done = 1, total = 3), SubtaskProgress.of(plan, "task-laundry", MONDAY))
    }

    @Test
    fun `AC-12 progress follows an unsent edit that drops a ticked subtask`() {
        val plan = shown(tick(FILL.id), Action.EditTask("a1", laundry.copy(subtasks = listOf(FILL, HANG))))

        assertEquals(SubtaskProgress(done = 1, total = 2), SubtaskProgress.of(plan, "task-laundry", MONDAY))
    }

    // The progress switch

    @Test
    fun `AC-12 progress is shown when nothing is synced yet`() {
        assertTrue(ViewPrefs.showsSubtaskProgress(null))
    }

    @Test
    fun `AC-12 progress is on in the default view settings`() {
        assertTrue(ViewPrefs.showsSubtaskProgress(ViewSettingsDto()))
    }

    @Test
    fun `AC-12 progress is hidden when the switch is off`() {
        assertFalse(ViewPrefs.showsSubtaskProgress(ViewSettingsDto(subtaskProgress = false)))
    }

    @Test
    fun `AC-12 turning the switch off sends the whole view settings with it off`() {
        val synced = ViewSettingsDto(calendarOn = false)

        val action = ViewPrefs.change(synced) { it.copy(subtaskProgress = false) }

        val expected = ViewSettingsDto(calendarOn = false, subtaskProgress = false)
        assertEquals(Action.UpdateViewSettings("", expected), action)
    }

    @Test
    fun `AC-12 an unsent switch change hides progress at once`() {
        val plan = shown(Action.UpdateViewSettings("a1", ViewSettingsDto(subtaskProgress = false)))

        assertFalse(ViewPrefs.showsSubtaskProgress(plan.viewSettings))
    }
}
