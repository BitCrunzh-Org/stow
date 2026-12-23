package app.stow.ui.today

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.Action
import app.stow.api.ViewSettingsDto
import app.stow.client.store.DriverFactory
import app.stow.client.store.SqlDelightStore
import app.stow.client.views.SubtaskProgress
import app.stow.domain.Now
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.task.SubtaskFixtures.FILL
import app.stow.ui.task.SubtaskFixtures.HANG
import app.stow.ui.task.SubtaskFixtures.LAUNDRY
import app.stow.ui.task.SubtaskFixtures.SORT
import app.stow.ui.task.SubtaskFixtures.ticked
import app.stow.ui.task.SubtaskTags
import app.stow.ui.task.progressShown
import app.stow.ui.task.spoken
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * Spec 006 T-5, the subtask progress bar in the Today list (AC-12, AC-14) and no subtask list there (AC-10).
 * The state holder on the JVM over [FakeQueue]; the screen as Compose UI tests drawing the state holder's state.
 *
 * Today is Tuesday 15 December 2026, 15:00. Laundry ("Vasketøj", open for the day) has "Sortere tøj" (`s1`,
 * ticked), "Fylde maskinen" (`s2`) and "Hænge op" (`s3`); the diary ("Dagbog") has no subtasks.
 *
 * API expected (names chosen here):
 * - `TodayState.progress: Map<String, SubtaskProgress> = emptyMap()` (new last field): by occurrence id, the
 *   progress (`app.stow.client.views.SubtaskProgress.of`) of each shown task that has subtasks, worked out on
 *   every refresh; empty while "Vis fremskridt for delopgaver" is off (`ViewPrefs.showsSubtaskProgress`).
 * - In a list row with an entry: a thin determinate progress bar under the title, tagged
 *   `SubtaskTags.progress(occurrenceId)` (inside the row's merged node, so found in the unmerged tree), its
 *   share the ticked share, read by a screen reader as "2 af 5 delopgaver færdige" (Compose resource
 *   `subtask_progress`, "%1$d af %2$d delopgaver færdige").
 */
@OptIn(ExperimentalTestApi::class)
class TodaySubtaskProgressTest {
    private val now: Now = at(15, 0)
    private val store = SqlDelightStore(DriverFactory().createDriver())
    private val diary = openTask("diary", "Dagbog")

    private lateinit var queue: FakeQueue

    private fun flow(settings: ViewSettingsDto? = null): TodayFlow {
        val occurrences = listOf(occurrenceOf(LAUNDRY).ticked("s1"), occurrenceOf(diary))
        val copy = copyWith(listOf(LAUNDRY, diary), occurrences).copy(viewSettings = settings)
        queue = FakeQueue(copy) { now }
        val snoozes = StoredSnoozes(store, TimeZone.of("Europe/Copenhagen"))
        return TodayFlow(queue.plan, { now }, queue::enqueue, queue::cancel, snoozes)
    }

    private fun refreshed(settings: ViewSettingsDto? = null): TodayState =
        runBlocking {
            val flow = flow(settings)
            flow.refresh()
            flow.state.value
        }

    // The state holder

    @Test
    fun `AC-12 a task with subtasks has its progress while the setting is on by default`() {
        val state = refreshed()

        assertEquals(SubtaskProgress(1, 3), state.progress["occ-laundry"])
    }

    @Test
    fun `AC-12 a task without subtasks has no progress`() {
        val state = refreshed()

        assertTrue("occ-diary" !in state.progress)
    }

    @Test
    fun `AC-12 no progress is shown while Vis fremskridt for delopgaver is off`() {
        val state = refreshed(ViewSettingsDto(subtaskProgress = false))

        assertEquals(emptyMap(), state.progress)
    }

    @Test
    fun `AC-12 a new tick fills the bar further on the next refresh`() =
        runBlocking<Unit> {
            val flow = flow()
            queue.enqueue(Action.MarkSubtask("", LAUNDRY.id, TODAY, FILL.id, true))

            flow.refresh()

            assertEquals(SubtaskProgress(2, 3), flow.state.value.progress["occ-laundry"])
        }

    // The screen

    private val actions = RecordingTodayActions()

    private fun ComposeUiTest.show(state: TodayState) = setContent { TodayScreen(state, PushScreenState(), actions) }

    private fun ComposeUiTest.bar(occurrenceId: String): SemanticsNodeInteraction {
        val tag = SubtaskTags.progress(occurrenceId)
        return onNodeWithTag(tag, useUnmergedTree = true)
    }

    @Test
    fun `AC-12 Today shows a progress bar filled by the share of ticked subtasks`() =
        runComposeUiTest {
            show(refreshed())

            val share = assertNotNull(bar("occ-laundry").progressShown())
            assertEquals(1f / 3, share, 0.01f)
        }

    @Test
    fun `AC-12 the bar sits under the task's title`() =
        runComposeUiTest {
            show(refreshed())

            val title =
                onNode(hasText("Vasketøj") and hasAnyAncestor(hasTestTag(TodayTags.row("occ-laundry"))), true)
                    .getUnclippedBoundsInRoot()
            val bar = bar("occ-laundry").getUnclippedBoundsInRoot()
            assertTrue(bar.top >= (title.top + title.bottom) / 2, "the bar at ${bar.top} is not under $title")
        }

    @Test
    fun `AC-12 a task without subtasks shows no bar`() =
        runComposeUiTest {
            show(refreshed())

            bar("occ-diary").assertDoesNotExist()
        }

    @Test
    fun `AC-12 Today shows no bar while the setting is off`() =
        runComposeUiTest {
            show(refreshed(ViewSettingsDto(subtaskProgress = false)))

            bar("occ-laundry").assertDoesNotExist()
        }

    @Test
    fun `AC-14 the bar reads 2 af 5 delopgaver faerdige`() =
        runComposeUiTest {
            show(refreshed().copy(progress = mapOf("occ-laundry" to SubtaskProgress(2, 5))))

            val read = bar("occ-laundry").spoken()
            assertTrue("2 af 5 delopgaver færdige" in read, "reads: $read")
        }

    @Test
    fun `AC-10 Today never lists the subtasks`() =
        runComposeUiTest {
            show(refreshed())

            listOf(SORT, FILL, HANG).forEach { subtask ->
                onAllNodes(hasText(subtask.title, substring = true), useUnmergedTree = true).assertCountEquals(0)
                onNodeWithTag(SubtaskTags.tick(subtask.id), useUnmergedTree = true).assertDoesNotExist()
            }
        }
}
