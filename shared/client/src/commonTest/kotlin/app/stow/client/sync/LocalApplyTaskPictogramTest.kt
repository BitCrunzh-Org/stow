package app.stow.client.sync

import app.stow.api.Action
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.Now
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * T-38 (spec 003 AC-52; tasks T-38 "client store and sync"): an unsent add or
 * edit shows the task's pictogram at once, and "Fjern billede" (an edit
 * without a pictogram) removes it at once. The pictogram belongs to the task,
 * so changing it does not move any of its times.
 *
 * API used: `LocalApply.shownPlan(copy, unsent, now)` (slice 003);
 * `TaskDto.pictogram` (`String?`, default null, T-38).
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen; the phone has
 * "Brush teeth" (pictogram `brush_teeth`) and laundry (no pictogram), both
 * open on Monday.
 */
class LocalApplyTaskPictogramTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val teeth = task("task-teeth", title = "Børste tænder").copy(pictogram = "brush_teeth")

    private val laundry = task("task-laundry", title = "Vasketøj")

    private val copy =
        ServerCopy(
            tasks = listOf(teeth, laundry),
            occurrences =
                listOf(
                    occurrence("occ-teeth-mon", "task-teeth"),
                    occurrence("occ-laundry-mon", "task-laundry"),
                ),
            moves = emptyList(),
            settings = settings(),
        )

    private fun shown(vararg unsent: Action): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    private fun ShownPlan.task(id: String) = tasks.single { it.id == id }

    @Test
    fun `AC-52 an unsent new task shows its pictogram at once`() {
        val shower = task("task-shower", title = "Bad").copy(pictogram = "shower")

        val plan = shown(Action.AddTask("a1", shower))

        assertEquals("shower", plan.task("task-shower").pictogram)
    }

    @Test
    fun `AC-52 an unsent new task without a pictogram shows none`() {
        val plan = shown(Action.AddTask("a1", task("task-shopping", title = "Indkøb")))

        assertNull(plan.task("task-shopping").pictogram)
    }

    @Test
    fun `AC-52 an unsent edit that picks a pictogram shows it at once`() {
        val plan = shown(Action.EditTask("a1", laundry.copy(pictogram = "washing_machine")))

        assertEquals("washing_machine", plan.task("task-laundry").pictogram)
    }

    @Test
    fun `AC-52 an unsent edit that changes the pictogram shows the new one`() {
        val plan = shown(Action.EditTask("a1", teeth.copy(pictogram = "toothbrush")))

        assertEquals("toothbrush", plan.task("task-teeth").pictogram)
    }

    @Test
    fun `AC-52 an unsent Fjern billede removes the pictogram at once`() {
        val plan = shown(Action.EditTask("a1", teeth.copy(pictogram = null)))

        assertNull(plan.task("task-teeth").pictogram)
    }

    @Test
    fun `AC-52 the pictogram of the last unsent edit wins`() {
        val plan =
            shown(
                Action.EditTask("a1", teeth.copy(pictogram = "toothbrush")),
                Action.EditTask("a2", teeth.copy(pictogram = "smile")),
            )

        assertEquals("smile", plan.task("task-teeth").pictogram)
    }

    @Test
    fun `AC-52 changing only the pictogram moves no time of the task`() {
        val unchanged = shown(Action.EditTask("a1", teeth))

        val plan = shown(Action.EditTask("a1", teeth.copy(pictogram = "toothbrush")))

        assertEquals(unchanged.occurrences.toSet(), plan.occurrences.toSet())
        assertEquals(unchanged.moves, plan.moves)
    }

    @Test
    fun `AC-52 an unsent edit of another task leaves the pictogram alone`() {
        val plan = shown(Action.EditTask("a1", laundry.copy(title = "Vask tøj")))

        assertEquals("brush_teeth", plan.task("task-teeth").pictogram)
    }
}
