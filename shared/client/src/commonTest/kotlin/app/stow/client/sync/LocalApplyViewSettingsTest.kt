package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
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
 * T-36 (spec 003 AC-49, AC-35; plan 003 "sync/LocalApply.kt": "... plan and
 * view settings"): a view settings change the user made shows at once, before
 * it is sent, like a plan settings change.
 *
 * Required API (beyond T-7's `LocalApply`):
 * - `ShownPlan.viewSettings: ViewSettingsDto? = null`, the last field: the
 *   server copy's view settings with the unsent `UpdateViewSettings` on top
 *   (the last one wins); null when neither has any. The views fall back to the
 *   defaults themselves (T-11).
 * - `UpdateViewSettings` always applies: it names no task and never changes
 *   tasks, occurrences, moves or plan settings.
 *
 * Scenario: Monday 14 December 2026, 15:00 in Copenhagen; the phone has
 * laundry on Monday and the server copy says the app opens on Week.
 */
class LocalApplyViewSettingsTest {
    private val mondayAfternoon = Now(MONDAY, LocalTime(15, 0))

    private val weekFirst = ViewSettingsDto(startView = AppViewDto.WEEK)
    private val noCalendar = ViewSettingsDto(calendarOn = false, today = TodayDetailsDto().copy(dayLoad = true))
    private val onlyNext = ViewSettingsDto(todayHidden = true, weekHidden = true)

    private val copy =
        ServerCopy(
            tasks = listOf(task("task-laundry", title = "Vasketøj")),
            occurrences = listOf(occurrence("occ-laundry-mon", "task-laundry")),
            moves = emptyList(),
            settings = settings(),
            viewSettings = weekFirst,
        )

    private fun shown(
        copy: ServerCopy,
        vararg unsent: Action,
    ): ShownPlan = LocalApply.shownPlan(copy, unsent.toList(), mondayAfternoon)

    @Test
    fun `AC-49 with nothing unsent the views get the server copy of the view settings`() {
        assertEquals(weekFirst, shown(copy).viewSettings)
    }

    @Test
    fun `AC-49 with no view settings anywhere the shown plan has none`() {
        assertNull(shown(copy.copy(viewSettings = null)).viewSettings)
    }

    @Test
    fun `AC-49 an unsent view settings change shows at once`() {
        assertEquals(noCalendar, shown(copy, Action.UpdateViewSettings("a1", noCalendar)).viewSettings)
    }

    @Test
    fun `AC-49 an unsent view settings change shows before the server has sent any`() {
        val plan = shown(copy.copy(viewSettings = null), Action.UpdateViewSettings("a1", onlyNext))

        assertEquals(onlyNext, plan.viewSettings)
    }

    @Test
    fun `AC-49 the last of several unsent view settings changes wins`() {
        val plan =
            shown(
                copy,
                Action.UpdateViewSettings("a1", noCalendar),
                Action.UpdateViewSettings("a2", onlyNext),
            )

        assertEquals(onlyNext, plan.viewSettings)
    }

    @Test
    fun `AC-49 a view settings change leaves the tasks occurrences moves and plan settings as they were`() {
        val before = shown(copy)

        val after = shown(copy, Action.UpdateViewSettings("a1", onlyNext))

        assertEquals(before.tasks, after.tasks)
        assertEquals(before.occurrences, after.occurrences)
        assertEquals(before.moves, after.moves)
        assertEquals(before.settings, after.settings)
    }

    @Test
    fun `AC-49 a plan settings change leaves the view settings as they were`() {
        val plan = shown(copy, Action.UpdatePlanSettings("a1", settings(energyPerDay = 4)))

        assertEquals(weekFirst, plan.viewSettings)
    }

    @Test
    fun `AC-49 actions after a view settings change still apply`() {
        val plan =
            shown(
                copy,
                Action.UpdateViewSettings("a1", onlyNext),
                Action.EditTask("a2", task("task-laundry", title = "Tøjvask")),
            )

        assertEquals(onlyNext, plan.viewSettings)
        assertEquals("Tøjvask", plan.tasks.single { it.id == "task-laundry" }.title)
    }
}
