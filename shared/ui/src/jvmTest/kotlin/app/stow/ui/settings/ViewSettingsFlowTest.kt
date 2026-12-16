package app.stow.ui.settings

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.NextDetailsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.client.views.ViewPrefs
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.at
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-27 view settings state holder (spec 003 AC-21, AC-35, AC-49 UI), on the JVM with the fake queue of the
 * Next view tests: its plan is the real `LocalApply` over a server copy with the unsent actions on top, so
 * "applied locally at once" is what `SyncEngine.plan` would show.
 *
 * API (plan 003 `shared/ui` `settings`; names chosen by these tests), package `app.stow.ui.settings`:
 * - `data class ViewSettingsState(settings: ViewSettingsDto = ViewSettingsDto(),
 *    detailsView: AppViewDto = AppViewDto.NEXT)`: the settings shown (the synced ones with the unsent changes,
 *   the *Views* defaults before any sync) and the view whose detail switches and preview are shown
 * - `class ViewSettingsFlow(plan: StateFlow<ShownPlan?>, enqueue: suspend (Action) -> Action)`, wired as
 *   `ViewSettingsFlow(engine.plan, engine::enqueue)`, with `val state: StateFlow<ViewSettingsState>` (read from
 *   the plan when made), `fun refresh()` (reads the plan again), `suspend fun setStartView(view: AppViewDto)`,
 *   `suspend fun setShown(view: AppViewDto, shown: Boolean)`, `suspend fun setCalendarOn(on: Boolean)`,
 *   `suspend fun setDetail(view: AppViewDto, detail: ViewDetail, on: Boolean)`,
 *   `fun showDetailsOf(view: AppViewDto)`. Every change works out the state again itself.
 *
 * Each change sends one `UpdateViewSettings` with the whole settings (`ViewPrefs.change`), built on the
 * latest shown settings, so two quick changes both stay.
 *
 * Readings chosen where the spec is open:
 * - Hiding the view that is the start view also sets the start view back to Next, in the same one action,
 *   so the stored start view is never a hidden view.
 * - A hidden view cannot be picked as the start view, Next cannot be hidden, and a switch set to the value it
 *   already has sends nothing.
 * - Choosing which view's details to show is screen state only; it sends nothing.
 */
class ViewSettingsFlowTest {
    private lateinit var queue: FakeQueue

    private fun flowOver(settings: ViewSettingsDto?): ViewSettingsFlow {
        val copy = NextFixtures.copyOf().copy(viewSettings = settings)
        queue = FakeQueue(copy) { at(12) }
        return ViewSettingsFlow(queue.plan, queue::enqueue)
    }

    private fun sent(): List<ViewSettingsDto> = queue.enqueued.map { (it as Action.UpdateViewSettings).settings }

    private fun shownSettings(): ViewSettingsDto? = queue.plan.value?.viewSettings

    // What the screen starts with

    @Test
    fun `AC-49 shows the Views defaults before any view settings are synced`() {
        val flow = flowOver(null)

        assertEquals(ViewSettingsDto(), flow.state.value.settings)
    }

    @Test
    fun `AC-49 shows the synced view settings`() {
        val synced = ViewSettingsDto(startView = AppViewDto.WEEK, next = NextDetailsDto(energy = true))

        val flow = flowOver(synced)

        assertEquals(synced, flow.state.value.settings)
    }

    @Test
    fun `AC-35 shows the switches of Next first`() {
        val flow = flowOver(null)

        assertEquals(AppViewDto.NEXT, flow.state.value.detailsView)
    }

    @Test
    fun `AC-49 picks up view settings that changed elsewhere on refresh`() {
        val copy = NextFixtures.copyOf()
        val plan = MutableStateFlow<ShownPlan?>(LocalApply.shownPlan(copy, emptyList(), at(12)))
        val flow = ViewSettingsFlow(plan) { it }
        val fromServer = ViewSettingsDto(weekHidden = true)

        plan.value = LocalApply.shownPlan(copy.copy(viewSettings = fromServer), emptyList(), at(12))
        flow.refresh()

        assertEquals(fromServer, flow.state.value.settings)
    }

    // AC-21 start view

    @Test
    fun `AC-21 picking Week as start view sends UpdateViewSettings with the whole settings`() =
        runBlocking<Unit> {
            val synced = ViewSettingsDto(calendarOn = false, today = TodayDetailsDto(dayLoad = true))
            val flow = flowOver(synced)

            flow.setStartView(AppViewDto.WEEK)

            assertEquals(listOf(synced.copy(startView = AppViewDto.WEEK)), sent())
        }

    @Test
    fun `AC-21 a hidden view cannot be picked as start view`() =
        runBlocking<Unit> {
            val flow = flowOver(ViewSettingsDto(todayHidden = true))

            flow.setStartView(AppViewDto.TODAY)

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(AppViewDto.NEXT, flow.state.value.settings.startView)
        }

    @Test
    fun `AC-21 picking the start view it already has sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setStartView(AppViewDto.NEXT)

            assertEquals(emptyList(), queue.enqueued)
        }

    // AC-21 hidden views

    @Test
    fun `AC-21 hiding Today sends the settings with Today hidden`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setShown(AppViewDto.TODAY, false)

            assertEquals(listOf(ViewSettingsDto(todayHidden = true)), sent())
        }

    @Test
    fun `AC-21 hiding Week sends the settings with Week hidden`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setShown(AppViewDto.WEEK, false)

            assertEquals(listOf(ViewSettingsDto(weekHidden = true)), sent())
        }

    @Test
    fun `AC-21 showing a hidden Today again sends the settings with Today shown`() =
        runBlocking<Unit> {
            val flow = flowOver(ViewSettingsDto(todayHidden = true, weekHidden = true))

            flow.setShown(AppViewDto.TODAY, true)

            assertEquals(listOf(ViewSettingsDto(weekHidden = true)), sent())
        }

    @Test
    fun `AC-21 hiding the start view sets the start view back to Next in the same change`() =
        runBlocking<Unit> {
            val flow = flowOver(ViewSettingsDto(startView = AppViewDto.WEEK))

            flow.setShown(AppViewDto.WEEK, false)

            assertEquals(listOf(ViewSettingsDto(startView = AppViewDto.NEXT, weekHidden = true)), sent())
        }

    @Test
    fun `AC-21 Next cannot be hidden`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setShown(AppViewDto.NEXT, false)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-21 with Today and Week hidden only Next is left and the bottom bar is gone at once`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setShown(AppViewDto.TODAY, false)
            flow.setShown(AppViewDto.WEEK, false)

            assertEquals(listOf(AppViewDto.NEXT), ViewPrefs.visibleViews(shownSettings()))
            assertFalse(ViewPrefs.showsBottomBar(shownSettings()))
        }

    // AC-35 calendar and detail switches

    @Test
    fun `AC-35 turning the calendar off sends the settings with the calendar off`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setCalendarOn(false)

            assertEquals(listOf(ViewSettingsDto(calendarOn = false)), sent())
        }

    @Test
    fun `AC-35 turning on energy for Today changes Today only`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setDetail(AppViewDto.TODAY, ViewDetail.ENERGY, true)

            assertEquals(listOf(ViewSettingsDto(today = TodayDetailsDto(energy = true))), sent())
        }

    @Test
    fun `AC-35 turning off tasks per day for Week changes Week only`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setDetail(AppViewDto.WEEK, ViewDetail.TASKS_PER_DAY, false)

            assertEquals(listOf(ViewSettingsDto(week = WeekDetailsDto(tasksPerDay = false))), sent())
        }

    @Test
    fun `AC-35 turning on the Then line for Next changes Next only`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setDetail(AppViewDto.NEXT, ViewDetail.THEN_LINE, true)

            assertEquals(listOf(ViewSettingsDto(next = NextDetailsDto(thenLine = true))), sent())
        }

    @Test
    fun `AC-35 a detail the view does not use sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setDetail(AppViewDto.NEXT, ViewDetail.DAY_LOAD, true)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-35 a switch set to the value it already has sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setDetail(AppViewDto.TODAY, ViewDetail.DONE_COUNT, true)
            flow.setCalendarOn(true)
            flow.setShown(AppViewDto.WEEK, true)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-35 two quick changes both stay`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setDetail(AppViewDto.NEXT, ViewDetail.ENERGY, true)
            flow.setDetail(AppViewDto.NEXT, ViewDetail.THEN_LINE, true)

            val both = ViewSettingsDto(next = NextDetailsDto(energy = true, thenLine = true))
            assertEquals(both, sent().last())
            assertEquals(both, flow.state.value.settings)
        }

    // AC-49 saved through the queue and applied locally at once

    @Test
    fun `AC-49 a change goes through the queue and shows at once before any sync`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setDetail(AppViewDto.NEXT, ViewDetail.ENERGY, true)

            val expected = ViewSettingsDto(next = NextDetailsDto(energy = true))
            assertEquals(listOf<Action>(Action.UpdateViewSettings("action-1", expected)), queue.enqueued)
            assertEquals(expected, shownSettings())
            assertEquals(expected, flow.state.value.settings)
        }

    // Which view's details are shown

    @Test
    fun `AC-35 choosing Week shows the switches of Week and sends nothing`() {
        val flow = flowOver(null)

        flow.showDetailsOf(AppViewDto.WEEK)

        assertEquals(AppViewDto.WEEK, flow.state.value.detailsView)
        assertTrue(queue.enqueued.isEmpty())
    }

    @Test
    fun `AC-35 the chosen view stays chosen after a change`() =
        runBlocking<Unit> {
            val flow = flowOver(null)
            flow.showDetailsOf(AppViewDto.TODAY)

            flow.setDetail(AppViewDto.TODAY, ViewDetail.DAY_LOAD, true)

            assertEquals(AppViewDto.TODAY, flow.state.value.detailsView)
        }
}
