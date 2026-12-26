package app.stow.ui.settings

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PauseDto
import app.stow.api.PlanSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.api.toBusyBlocks
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.domain.MissedTasks
import app.stow.domain.PreferredTime
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.settings.PlanSettingsFixtures.CHOIR
import app.stow.ui.settings.PlanSettingsFixtures.SCHOOL
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-28 part 1 plan settings state holder (spec 003 AC-41 without the account, AC-50 UI, AC-19 time zone
 * shown), on the JVM with the fake queue of the Next view tests: its plan is the real `LocalApply` over a
 * server copy with the unsent actions on top, so "applied locally at once" is what `SyncEngine.plan` shows.
 * The settings are [PlanSettingsFixtures.SETTINGS]; today is Tuesday 15 December 2026.
 *
 * API (plan 003 `shared/ui` `settings`; names chosen by these tests), package `app.stow.ui.settings`:
 * - `enum class PlanSettingsProblem { NO_DAYS, END_NOT_AFTER_START, TITLE_TOO_LONG, PAUSE_ENDS_BEFORE_START }`:
 *   why a change was not sent
 * - `data class BusyDraft(index: Int?, block: BusyBlockDto)`: the busy block in the editor; [index] is its
 *   place in the busy list, null for a new block
 * - `data class PlanSettingsState(settings: PlanSettingsDto? = null, busyDraft: BusyDraft? = null,
 *    problem: PlanSettingsProblem? = null)`
 * - `class PlanSettingsFlow(plan: StateFlow<ShownPlan?>, enqueue: suspend (Action) -> Action)`, wired as
 *   `PlanSettingsFlow(engine.plan, engine::enqueue)`, with `val state: StateFlow<PlanSettingsState>` (read
 *   from the plan when made), `fun refresh()`, and
 *   `suspend fun setDayLimit(day: DayOfWeek, energy: Int, tasks: Int)`,
 *   `suspend fun setWakingHours(day: DayOfWeek, start: LocalTime, end: LocalTime)`,
 *   `suspend fun setMissedTasks(choice: MissedTasks)` (T-46),
 *   `suspend fun setGracePeriod(minutes: Int)`, `suspend fun setLookAheadDays(days: Int)`,
 *   `suspend fun setAutoMove(on: Boolean)`, `suspend fun setCancelNearNextRepeat(days: Int?)` (null is off),
 *   `suspend fun setAskAfterMoves(moves: Int)`, `suspend fun setLateMarkingDays(days: Int)`,
 *   `suspend fun setTimeOfDay(part: PreferredTime, start: LocalTime, end: LocalTime)`,
 *   `fun addBusy()`, `fun editBusy(index: Int)`, `fun changeDraft(block: BusyBlockDto)`, `fun cancelBusy()`,
 *   `suspend fun saveBusy()`, `suspend fun removeBusy(index: Int)`.
 *
 * Each change sends one `UpdatePlanSettings` with the whole plan settings (time zone included), built on the
 * latest shown settings, so quick changes all stay. Busy time is edited in a draft that sends nothing until it
 * is saved; saving sends one `UpdatePlanSettings`.
 *
 * Readings chosen where the spec is open:
 * - A change to the value it already has sends nothing; so does saving a busy block without changes.
 * - Numbers below zero become zero (as setup does with day limits).
 * - Waking hours, a time of day and busy time must end after they start; busy time needs a weekday; a pause
 *   cannot end before it starts. Otherwise nothing is sent and the state says why; the next change clears it.
 * - A busy title is trimmed; an empty title is sent as no title (null), since the server refuses a blank one.
 *   The 60 character limit counts code points, as the server does.
 * - Without plan settings (before the first setup has synced) nothing is sent.
 * - Busy blocks have no id, so the editor and Remove use the place in the list; a place that is no longer
 *   there does nothing. When a pull moves blocks, the draft follows the block it was opened on
 *   ([BusyDraftPullTest]).
 */
class PlanSettingsFlowTest {
    private lateinit var queue: FakeQueue

    private fun flowOver(settings: PlanSettingsDto? = SETTINGS): PlanSettingsFlow {
        val copy = NextFixtures.copyOf().copy(settings = settings)
        queue = FakeQueue(copy) { at(12) }
        return PlanSettingsFlow(queue.plan, queue::enqueue)
    }

    private fun sent(): List<PlanSettingsDto> = queue.enqueued.map { (it as Action.UpdatePlanSettings).settings }

    private fun shownSettings(): PlanSettingsDto? = queue.plan.value?.settings

    private fun time(
        hour: Int,
        minute: Int = 0,
    ) = LocalTime(hour, minute)

    private fun PlanSettingsFlow.draft(): BusyBlockDto = assertNotNull(state.value.busyDraft).block

    // What the settings show

    @Test
    fun `AC-41 shows the synced plan settings`() {
        val flow = flowOver()

        assertEquals(SETTINGS, flow.state.value.settings)
        assertNull(flow.state.value.busyDraft)
        assertNull(flow.state.value.problem)
    }

    @Test
    fun `AC-19 the time zone shown follows the plan settings when the phone zone was sent`() {
        val copy = NextFixtures.copyOf().copy(settings = SETTINGS)
        val plan = MutableStateFlow<ShownPlan?>(LocalApply.shownPlan(copy, emptyList(), at(12)))
        val flow = PlanSettingsFlow(plan) { it }
        val moved = SETTINGS.copy(timeZone = "Europe/London")

        plan.value = LocalApply.shownPlan(copy.copy(settings = moved), emptyList(), at(12))
        flow.refresh()

        assertEquals(
            "Europe/London",
            flow.state.value.settings
                ?.timeZone,
        )
    }

    @Test
    fun `AC-41 without plan settings a change sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver(null)

            flow.setLookAheadDays(21)
            flow.setDayLimit(DayOfWeek.MONDAY, 3, 3)

            assertEquals(emptyList(), queue.enqueued)
            assertNull(flow.state.value.settings)
        }

    // Day limits and waking hours per weekday

    @Test
    fun `AC-41 lowering the energy limit on Monday sends one UpdatePlanSettings with Monday changed`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setDayLimit(DayOfWeek.MONDAY, 3, 4)

            val limits = SETTINGS.dayLimits + (DayOfWeek.MONDAY to DayLimitDto(3, 4))
            assertEquals(listOf(SETTINGS.copy(dayLimits = limits)), sent())
        }

    @Test
    fun `AC-41 raising the task limit on Friday changes Friday only`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setDayLimit(DayOfWeek.FRIDAY, 8, 7)

            val limits = SETTINGS.dayLimits + (DayOfWeek.FRIDAY to DayLimitDto(8, 7))
            assertEquals(listOf(SETTINGS.copy(dayLimits = limits)), sent())
        }

    @Test
    fun `AC-41 a day limit below zero becomes zero`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setDayLimit(DayOfWeek.SUNDAY, -1, -2)

            assertEquals(DayLimitDto(0, 0), sent().single().dayLimits[DayOfWeek.SUNDAY])
        }

    @Test
    fun `AC-41 a day limit it already has sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setDayLimit(DayOfWeek.MONDAY, 5, 4)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-41 later waking hours on Sunday change Sunday only`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setWakingHours(DayOfWeek.SUNDAY, time(9, 30), time(23, 0))

            val hours = SETTINGS.wakingHours + (DayOfWeek.SUNDAY to TimeRangeDto(time(9, 30), time(23, 0)))
            assertEquals(listOf(SETTINGS.copy(wakingHours = hours)), sent())
        }

    @Test
    fun `AC-41 waking hours that end before they start are not sent and say why`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setWakingHours(DayOfWeek.SUNDAY, time(22, 0), time(8, 0))

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(PlanSettingsProblem.END_NOT_AFTER_START, flow.state.value.problem)
        }

    @Test
    fun `AC-41 the next change that is sent clears the problem`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.setWakingHours(DayOfWeek.SUNDAY, time(22, 0), time(22, 0))

            flow.setWakingHours(DayOfWeek.SUNDAY, time(7, 0), time(22, 0))

            assertEquals(1, queue.enqueued.size)
            assertNull(flow.state.value.problem)
        }

    // Planner settings

    @Test
    fun `AC-41 a shorter grace period sends the settings with the new grace period`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setGracePeriod(15)

            assertEquals(listOf(SETTINGS.copy(gracePeriodMinutes = 15)), sent())
        }

    @Test
    fun `AC-41a each choice for missed tasks sends the settings with that choice and the same wait`() =
        runBlocking<Unit> {
            MissedTasks.entries.forEach { choice ->
                val before = SETTINGS.copy(missedTasks = MissedTasks.entries.first { it != choice })
                val flow = flowOver(before.copy(gracePeriodMinutes = 45))

                flow.setMissedTasks(choice)

                assertEquals(listOf(before.copy(missedTasks = choice, gracePeriodMinutes = 45)), sent())
            }
        }

    @Test
    fun `AC-41a the choice and the wait changed after it are sent together`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setMissedTasks(MissedTasks.SAME_DAY)
            flow.setGracePeriod(0)

            val both = SETTINGS.copy(missedTasks = MissedTasks.SAME_DAY, gracePeriodMinutes = 0)
            assertEquals(both, sent().last())
            assertEquals(both, flow.state.value.settings)
        }

    @Test
    fun `AC-41a the choice there already is sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setMissedTasks(SETTINGS.missedTasks)

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-41 looking 21 days ahead sends the settings with 21 look-ahead days`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setLookAheadDays(21)

            assertEquals(listOf(SETTINGS.copy(lookAheadDays = 21)), sent())
        }

    @Test
    fun `AC-41 turning the auto-move default off sends the settings with auto-move off`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setAutoMove(false)

            assertEquals(listOf(SETTINGS.copy(autoMove = false)), sent())
        }

    @Test
    fun `AC-41 cancel near next repeat can be set to 4 days`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setCancelNearNextRepeat(4)

            assertEquals(listOf(SETTINGS.copy(cancelNearNextRepeatDays = 4)), sent())
        }

    @Test
    fun `AC-41 cancel near next repeat can be turned off`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setCancelNearNextRepeat(null)

            assertEquals(listOf(SETTINGS.copy(cancelNearNextRepeatDays = null)), sent())
        }

    @Test
    fun `AC-41 asking after 5 moves sends the settings with 5`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setAskAfterMoves(5)

            assertEquals(listOf(SETTINGS.copy(askAfterMoves = 5)), sent())
        }

    @Test
    fun `AC-41 late marking 3 days back sends the settings with 3 late-marking days`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setLateMarkingDays(3)

            assertEquals(listOf(SETTINGS.copy(lateMarkingDays = 3)), sent())
        }

    @Test
    fun `AC-41 planner numbers below zero become zero`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setGracePeriod(-15)
            flow.setLookAheadDays(-1)
            flow.setCancelNearNextRepeat(-1)
            flow.setAskAfterMoves(-1)
            flow.setLateMarkingDays(-1)

            val last = sent().last()
            val numbers =
                listOf(
                    last.gracePeriodMinutes,
                    last.lookAheadDays,
                    last.cancelNearNextRepeatDays,
                    last.askAfterMoves,
                    last.lateMarkingDays,
                )
            assertEquals(listOf<Int?>(0, 0, 0, 0, 0), numbers)
        }

    @Test
    fun `AC-41 an earlier morning sends the settings with the new morning only`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setTimeOfDay(PreferredTime.MORNING, time(7, 0), time(11, 30))

            val times = SETTINGS.timesOfDay.copy(morning = TimeRangeDto(time(7, 0), time(11, 30)))
            assertEquals(listOf(SETTINGS.copy(timesOfDay = times)), sent())
        }

    @Test
    fun `AC-41 a later evening sends the settings with the new evening only`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setTimeOfDay(PreferredTime.EVENING, time(18, 0), time(23, 0))

            val times = SETTINGS.timesOfDay.copy(evening = TimeRangeDto(time(18, 0), time(23, 0)))
            assertEquals(listOf(SETTINGS.copy(timesOfDay = times)), sent())
        }

    @Test
    fun `AC-41 the time of day Any has no hours and sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setTimeOfDay(PreferredTime.ANY, time(7, 0), time(11, 0))

            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-41 a time of day that ends before it starts is not sent and says why`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setTimeOfDay(PreferredTime.AFTERNOON, time(17, 0), time(12, 0))

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(PlanSettingsProblem.END_NOT_AFTER_START, flow.state.value.problem)
        }

    // Through the queue, applied at once

    @Test
    fun `AC-41 a change goes through the queue and shows at once before any sync`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setLookAheadDays(21)

            val expected = SETTINGS.copy(lookAheadDays = 21)
            assertEquals(listOf<Action>(Action.UpdatePlanSettings("action-1", expected)), queue.enqueued)
            assertEquals(expected, shownSettings())
            assertEquals(expected, flow.state.value.settings)
        }

    @Test
    fun `AC-41 two quick changes both stay`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.setLookAheadDays(21)
            flow.setAutoMove(false)

            val both = SETTINGS.copy(lookAheadDays = 21, autoMove = false)
            assertEquals(both, sent().last())
            assertEquals(both, flow.state.value.settings)
        }

    @Test
    fun `AC-19 a change keeps the plan time zone`() =
        runBlocking<Unit> {
            val flow = flowOver(SETTINGS.copy(timeZone = "Europe/London"))

            flow.setAskAfterMoves(4)

            assertEquals("Europe/London", sent().single().timeZone)
        }

    // Busy time: add

    @Test
    fun `AC-41 adding busy time opens an empty draft and sends nothing`() {
        val flow = flowOver()

        flow.addBusy()

        val draft = assertNotNull(flow.state.value.busyDraft)
        assertNull(draft.index)
        assertTrue(draft.block.days.isEmpty())
        assertNull(draft.block.title)
        assertFalse(draft.block.private)
        assertTrue(draft.block.pauses.isEmpty())
        assertEquals(emptyList(), queue.enqueued)
    }

    @Test
    fun `AC-50 saving new busy time with a title and Private adds it at the end`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.addBusy()
            val physio =
                flow.draft().copy(
                    days = listOf(DayOfWeek.WEDNESDAY),
                    start = time(16, 0),
                    end = time(17, 0),
                    title = "Fysioterapi",
                    private = true,
                )

            flow.changeDraft(physio)
            flow.saveBusy()

            assertEquals(listOf(SETTINGS.copy(busy = listOf(SCHOOL, CHOIR, physio))), sent())
            assertNull(flow.state.value.busyDraft)
        }

    @Test
    fun `AC-41 changing the draft sends nothing until it is saved`() {
        val flow = flowOver()
        flow.addBusy()

        flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY), title = "Arbejde"))

        assertEquals("Arbejde", flow.draft().title)
        assertEquals(emptyList(), queue.enqueued)
    }

    @Test
    fun `AC-41 cancelling a busy draft sends nothing and closes it`() {
        val flow = flowOver()
        flow.addBusy()
        flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY)))

        flow.cancelBusy()

        assertNull(flow.state.value.busyDraft)
        assertEquals(emptyList(), queue.enqueued)
    }

    @Test
    fun `AC-41 busy time without a weekday is not saved and says why`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.addBusy()

            flow.saveBusy()

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(PlanSettingsProblem.NO_DAYS, flow.state.value.problem)
            assertNotNull(flow.state.value.busyDraft)
        }

    @Test
    fun `AC-41 busy time that ends before it starts is not saved and says why`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.addBusy()
            flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY), start = time(15), end = time(8)))

            flow.saveBusy()

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(PlanSettingsProblem.END_NOT_AFTER_START, flow.state.value.problem)
        }

    @Test
    fun `AC-41 changing the draft after a problem clears the problem`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.addBusy()
            flow.saveBusy()

            flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY)))

            assertNull(flow.state.value.problem)
        }

    // Busy time: title (AC-50)

    @Test
    fun `AC-50 a busy title is saved without the spaces around it`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.addBusy()
            flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY), title = "  Arbejde  "))

            flow.saveBusy()

            assertEquals(
                "Arbejde",
                sent()
                    .single()
                    .busy
                    .last()
                    .title,
            )
        }

    @Test
    fun `AC-50 an empty busy title is saved as no title`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.addBusy()
            flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY), title = "   "))

            flow.saveBusy()

            assertNull(
                sent()
                    .single()
                    .busy
                    .last()
                    .title,
            )
        }

    @Test
    fun `AC-50 a busy title of 60 characters is saved`() =
        runBlocking<Unit> {
            val flow = flowOver()
            val title = "a".repeat(60)
            flow.addBusy()
            flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY), title = title))

            flow.saveBusy()

            assertEquals(
                title,
                sent()
                    .single()
                    .busy
                    .last()
                    .title,
            )
        }

    @Test
    fun `AC-50 a busy title of 61 characters is not saved and says why`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.addBusy()
            flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY), title = "a".repeat(61)))

            flow.saveBusy()

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(PlanSettingsProblem.TITLE_TOO_LONG, flow.state.value.problem)
            assertNotNull(flow.state.value.busyDraft)
        }

    @Test
    fun `AC-50 a busy title of 60 emoji is saved since the limit counts characters`() =
        runBlocking<Unit> {
            val flow = flowOver()
            val title = "😀".repeat(60)
            flow.addBusy()
            flow.changeDraft(flow.draft().copy(days = listOf(DayOfWeek.MONDAY), title = title))

            flow.saveBusy()

            assertEquals(
                title,
                sent()
                    .single()
                    .busy
                    .last()
                    .title,
            )
        }

    // Busy time: change and remove

    @Test
    fun `AC-41 opening school puts school in the draft`() {
        val flow = flowOver()

        flow.editBusy(0)

        val draft = assertNotNull(flow.state.value.busyDraft)
        assertEquals(0, draft.index)
        assertEquals(SCHOOL, draft.block)
    }

    @Test
    fun `AC-41 school ending at 16 replaces school in its place`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.editBusy(0)

            flow.changeDraft(SCHOOL.copy(end = time(16)))
            flow.saveBusy()

            assertEquals(listOf(SETTINGS.copy(busy = listOf(SCHOOL.copy(end = time(16)), CHOIR))), sent())
            assertNull(flow.state.value.busyDraft)
        }

    @Test
    fun `AC-50 giving the choir a title keeps it private`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.editBusy(1)

            flow.changeDraft(CHOIR.copy(title = "Kor"))
            flow.saveBusy()

            val choir = sent().single().busy[1]
            assertEquals("Kor", choir.title)
            assertTrue(choir.private)
        }

    @Test
    fun `AC-41 saving busy time without changes sends nothing and closes it`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.editBusy(0)

            flow.saveBusy()

            assertEquals(emptyList(), queue.enqueued)
            assertNull(flow.state.value.busyDraft)
        }

    @Test
    fun `AC-41 opening busy time that is no longer there opens nothing`() {
        val flow = flowOver()

        flow.editBusy(2)

        assertNull(flow.state.value.busyDraft)
    }

    @Test
    fun `AC-41 removing school sends the settings without school`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.editBusy(0)

            flow.removeBusy(0)

            assertEquals(listOf(SETTINGS.copy(busy = listOf(CHOIR))), sent())
            assertNull(flow.state.value.busyDraft)
        }

    @Test
    fun `AC-41 removing busy time that is no longer there sends nothing`() =
        runBlocking<Unit> {
            val flow = flowOver()

            flow.removeBusy(2)

            assertEquals(emptyList(), queue.enqueued)
        }

    // Busy time: pauses for a date range

    @Test
    fun `AC-41 pausing school over Christmas gives those days back at once`() =
        runBlocking<Unit> {
            val flow = flowOver()
            val christmas = PauseDto(LocalDate(2026, 12, 21), LocalDate(2027, 1, 1))
            flow.editBusy(0)

            flow.changeDraft(SCHOOL.copy(pauses = listOf(christmas)))
            flow.saveBusy()

            val paused = SCHOOL.copy(pauses = listOf(christmas))
            assertEquals(listOf(SETTINGS.copy(busy = listOf(paused, CHOIR))), sent())
            val school = assertNotNull(shownSettings()).toBusyBlocks().first()
            assertFalse(school.isOn(LocalDate(2026, 12, 22)))
            assertTrue(school.isOn(LocalDate(2027, 1, 4)))
        }

    @Test
    fun `AC-41 a pause that ends before it starts is not saved and says why`() =
        runBlocking<Unit> {
            val flow = flowOver()
            flow.editBusy(0)

            val backwards = PauseDto(LocalDate(2027, 1, 1), LocalDate(2026, 12, 21))
            flow.changeDraft(SCHOOL.copy(pauses = listOf(backwards)))
            flow.saveBusy()

            assertEquals(emptyList(), queue.enqueued)
            assertEquals(PlanSettingsProblem.PAUSE_ENDS_BEFORE_START, flow.state.value.problem)
        }

    @Test
    fun `AC-41 ending a pause sends the block without it`() =
        runBlocking<Unit> {
            val sick = PauseDto(LocalDate(2026, 12, 14), LocalDate(2026, 12, 16))
            val flow = flowOver(SETTINGS.copy(busy = listOf(SCHOOL.copy(pauses = listOf(sick)), CHOIR)))
            flow.editBusy(0)

            flow.changeDraft(SCHOOL)
            flow.saveBusy()

            assertEquals(listOf(SETTINGS), sent())
        }
}
