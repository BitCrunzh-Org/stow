package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.api.toBusyBlocks
import app.stow.client.store.ServerCopy
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.occurrence
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.Now
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

/**
 * T-37 (spec 003 AC-50; plan 003 "sync/LocalApply.kt"; AC-41 "Each
 * plan-settings change sends one `UpdatePlanSettings`"): a busy title or
 * Private switch the user changed shows at once, before it is sent, and the
 * local planner's busy time (`toBusyBlocks`) keeps both.
 *
 * Required API: `BusyBlockDto.title` / `private` and `BusyBlock.title` /
 * `private` (see `shared/api` `BusyBlockTitleTest`); nothing new in
 * `LocalApply`.
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen; the server copy has
 * school on Monday to Wednesday without a title.
 */
class LocalApplyBusyTitleTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val therapy =
        BusyBlockDto(
            days = listOf(DayOfWeek.TUESDAY),
            start = LocalTime(14, 0),
            end = LocalTime(15, 0),
            energy = 2,
            restAfterMinutes = 30,
            pauses = emptyList(),
            title = "Terapi hos Lone",
            private = true,
        )

    private val copy =
        ServerCopy(
            tasks = listOf(task("task-laundry", title = "Vasketøj")),
            occurrences = listOf(occurrence("occ-laundry-mon", "task-laundry")),
            moves = emptyList(),
            settings = settings(),
        )

    private val titled: PlanSettingsDto =
        settings().let { base -> base.copy(busy = base.busy.map { it.copy(title = "Skole") } + therapy) }

    private fun shown(vararg unsent: Action): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    @Test
    fun `AC-50 busy time from the server copy shows without a title and not private`() {
        val busy = shown().settings?.busy.orEmpty()

        assertEquals(listOf(null), busy.map { it.title })
        assertEquals(listOf(false), busy.map { it.private })
    }

    @Test
    fun `AC-50 an unsent busy title and Private switch show at once`() {
        val plan = shown(Action.UpdatePlanSettings("a1", titled))

        assertEquals(titled, plan.settings)
        assertEquals(listOf("Skole", "Terapi hos Lone"), plan.settings?.busy?.map { it.title })
        assertEquals(listOf(false, true), plan.settings?.busy?.map { it.private })
    }

    @Test
    fun `AC-50 the last unsent busy title change wins`() {
        val renamed = titled.copy(busy = titled.busy.map { it.copy(title = "Psykolog") })

        val plan = shown(Action.UpdatePlanSettings("a1", titled), Action.UpdatePlanSettings("a2", renamed))

        assertEquals(listOf("Psykolog", "Psykolog"), plan.settings?.busy?.map { it.title })
    }

    @Test
    fun `AC-50 a busy title change leaves tasks and occurrences as they were`() {
        val before = shown()

        val after = shown(Action.UpdatePlanSettings("a1", titled))

        assertEquals(before.tasks, after.tasks)
        assertEquals(before.occurrences, after.occurrences)
    }

    @Test
    fun `AC-50 the busy time the local planner gets keeps the title and Private switch`() {
        val blocks = assertNotNull(shown(Action.UpdatePlanSettings("a1", titled)).settings).toBusyBlocks()

        assertEquals(listOf("Skole", "Terapi hos Lone"), blocks.map { it.title })
        assertEquals(listOf(false, true), blocks.map { it.private })
    }
}
