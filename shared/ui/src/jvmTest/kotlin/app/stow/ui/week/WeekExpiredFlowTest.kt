package app.stow.ui.week

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
import app.stow.client.store.ServerCopy
import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.ExpiredReason
import app.stow.client.views.ExpiredReasonKind
import app.stow.client.views.MoveReasonKey
import app.stow.domain.Now
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.next.FakeQueue
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.next.NextFixtures.occurrenceOf
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.copyWith
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * T-24 the Week view's expired list and moved mark (spec 003 AC-33, AC-34), as state in [WeekFlow], on the JVM
 * over [FakeQueue] (the real `LocalApply` over a server copy). Today is Tuesday 15 December 2026, 15:00 in
 * Copenhagen. The pure logic is `Lists.expired`, `Lists.replan` and `Moves.marks` (T-13, already tested in
 * `shared/client`); these tests pin how the Week view uses it.
 *
 * The plan:
 * - the tax return ("Selvangivelse", High) expired on Sunday 13 December (Done by passed);
 * - hoovering ("Støvsug", Normal) was cancelled on Thursday 10 December as the next one, on Monday
 *   14 December, was near;
 * - watering plants ("Vand planter", Daily care, Low) was cancelled on Sunday 6 December because the next
 *   repeat arrived;
 * - an old letter ("Gammelt brev") expired on Saturday 14 November, 31 days ago, so it is off the list;
 * - windows ("Pudse vinduer") was due Wednesday and the planner moved it to Friday (move 7, automatic).
 *
 * API added to `app.stow.ui.week` (names chosen here):
 * - `WeekState` gains `expiredOpen: Boolean = false`, `expired: List<ExpiredEntry> = emptyList()` (from
 *   `Lists.expired` with `expiredFilter`, newest first), `expiredFilter: ExpiredFilter = ExpiredFilter()`,
 *   `marks: Map<String, MovedMark> = emptyMap()` (from `Moves.marks(plan, AppViewDto.WEEK)`, keyed by
 *   occurrence id) and `openMark: MovedMark? = null`. The Expired line's count stays `week.expiredCount`,
 *   which no filter changes.
 * - `WeekFlow` gains `fun openExpired()`, `fun closeExpired()`, `suspend fun filterExpired(filter:
 *   ExpiredFilter)`, `suspend fun replan(entry: ExpiredEntry)` (sends `Lists.replan(entry)`),
 *   `fun openMark(occurrenceId: String)` (nothing when that task has no mark), `fun closeMark()` and
 *   `suspend fun undoMove()` (sends the open mark's `undo` and closes the mark). Every action works out the
 *   state again itself, and the filter stays as chosen when the state is worked out again.
 */
class WeekExpiredFlowTest {
    private var now: Now = at(15, 0)

    private fun daysAgo(days: Int): LocalDate = TODAY.minus(days, DateTimeUnit.DAY)

    private val tax = openTask("tax", "Selvangivelse", priority = Priority.HIGH)
    private val hoover = openTask("hoover", "Støvsug")
    private val plants = openTask("plants", "Vand planter", priority = Priority.LOW).copy(type = TaskType.DAILY_CARE)
    private val letter = openTask("letter", "Gammelt brev")
    private val windows = openTask("windows", "Pudse vinduer")

    private fun dated(
        task: TaskDto,
        date: LocalDate,
        status: OccurrenceStatus,
    ): OccurrenceDto = occurrenceOf(task, status).copy(repeatDate = date, date = date)

    private fun move(
        id: Long,
        task: TaskDto,
        from: LocalDate,
        to: MoveTargetDto,
        reason: MoveReasonDto,
    ): MoveDto =
        MoveDto(
            id = id,
            taskId = task.id,
            fromDate = from,
            fromTime = null,
            to = to,
            reason = reason,
            actor = ActorDto.PLANNER,
            madeAt = Instant.parse("2026-12-01T08:00:00Z") + id.toInt().minutes,
        )

    private val windowsMoved = move(7, windows, WEDNESDAY, MoveTargetDto.Slot(FRIDAY, null), MoveReasonDto.Automatic)

    private fun plan(movedMarkOn: Boolean = true): ServerCopy =
        copyWith(
            tasks = listOf(tax, hoover, plants, letter, windows),
            occurrences =
                listOf(
                    dated(tax, daysAgo(2), OccurrenceStatus.EXPIRED),
                    dated(hoover, daysAgo(5), OccurrenceStatus.CANCELLED),
                    dated(plants, daysAgo(9), OccurrenceStatus.CANCELLED),
                    dated(letter, daysAgo(31), OccurrenceStatus.EXPIRED),
                    dated(windows, WEDNESDAY, OccurrenceStatus.PLANNED).copy(date = FRIDAY, moveCount = 1),
                ),
        ).copy(
            moves =
                listOf(
                    move(1, hoover, daysAgo(5), MoveTargetDto.Cancelled, MoveReasonDto.NearNextRepeat(daysAgo(1))),
                    move(2, plants, daysAgo(9), MoveTargetDto.Cancelled, MoveReasonDto.NextRepeatArrived),
                    move(3, tax, daysAgo(2), MoveTargetDto.Expired, MoveReasonDto.DoneByPassed),
                    windowsMoved,
                ),
            viewSettings = ViewSettingsDto(week = WeekDetailsDto(movedMark = movedMarkOn)),
        )

    private lateinit var queue: FakeQueue

    private fun flowOver(copy: ServerCopy = plan()): WeekFlow {
        queue = FakeQueue(copy) { now }
        return WeekFlow(queue.plan, { now }, queue::enqueue, queue::cancel)
    }

    private fun WeekFlow.expiredTitles(): List<String> = state.value.expired.map { it.title }

    private fun WeekFlow.expiredEntry(title: String): ExpiredEntry = state.value.expired.single { it.title == title }

    // AC-33 the Expired line and list

    @Test
    fun `AC-33 the Expired line counts the entries of the last 30 days`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertEquals(3, assertNotNull(flow.state.value.week).expiredCount)
        }

    @Test
    fun `AC-33 the expired list is closed until it is opened and closes again`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            assertFalse(flow.state.value.expiredOpen)

            flow.openExpired()
            assertTrue(flow.state.value.expiredOpen)

            flow.closeExpired()
            assertFalse(flow.state.value.expiredOpen)
        }

    @Test
    fun `AC-33 the list holds the entries of the last 30 days newest first`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertEquals(listOf("Selvangivelse", "Støvsug", "Vand planter"), flow.expiredTitles())
        }

    @Test
    fun `AC-33 each entry says why it is there and gives its date`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertEquals(ExpiredReason.DoneByPassed, flow.expiredEntry("Selvangivelse").reason)
            assertEquals(daysAgo(2), flow.expiredEntry("Selvangivelse").date)
            assertEquals(ExpiredReason.NearNextRepeat(daysAgo(1)), flow.expiredEntry("Støvsug").reason)
            assertEquals(ExpiredReason.NextRepeatArrived, flow.expiredEntry("Vand planter").reason)
        }

    @Test
    fun `AC-33 an entry older than 30 days is not on the list`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertFalse("Gammelt brev" in flow.expiredTitles())
        }

    @Test
    fun `AC-33 the list can be filtered by type`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.filterExpired(ExpiredFilter(types = setOf(TaskType.DAILY_CARE)))

            assertEquals(listOf("Vand planter"), flow.expiredTitles())
        }

    @Test
    fun `AC-33 the list can be filtered by priority`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.filterExpired(ExpiredFilter(priorities = setOf(Priority.HIGH)))

            assertEquals(listOf("Selvangivelse"), flow.expiredTitles())
        }

    @Test
    fun `AC-33 the list can be filtered by reason`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.filterExpired(ExpiredFilter(reasons = setOf(ExpiredReasonKind.NEAR_NEXT_REPEAT)))

            assertEquals(listOf("Støvsug"), flow.expiredTitles())
        }

    @Test
    fun `AC-33 the list can be filtered by date`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.filterExpired(ExpiredFilter(from = daysAgo(6)))

            assertEquals(listOf("Selvangivelse", "Støvsug"), flow.expiredTitles())
        }

    @Test
    fun `AC-33 the chosen filter is kept in the state and a new filter replaces it`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.filterExpired(ExpiredFilter(priorities = setOf(Priority.HIGH)))

            flow.filterExpired(ExpiredFilter())

            assertEquals(ExpiredFilter(), flow.state.value.expiredFilter)
            assertEquals(3, flow.state.value.expired.size)
        }

    @Test
    fun `AC-33 a filter does not change the count on the Expired line`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.filterExpired(ExpiredFilter(types = setOf(TaskType.DAILY_CARE)))

            assertEquals(3, assertNotNull(flow.state.value.week).expiredCount)
        }

    @Test
    fun `AC-33 the filter stays when the week is worked out again`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            val filter = ExpiredFilter(types = setOf(TaskType.DAILY_CARE))
            flow.filterExpired(filter)

            flow.refresh()

            assertEquals(filter, flow.state.value.expiredFilter)
            assertEquals(listOf("Vand planter"), flow.expiredTitles())
        }

    @Test
    fun `AC-33 re-planning an expired task by hand sends ReplanExpired`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.replan(flow.expiredEntry("Selvangivelse"))

            assertEquals(listOf<Action>(Action.ReplanExpired("action-1", tax.id, daysAgo(2))), queue.enqueued)
        }

    @Test
    fun `AC-33 a re-planned task leaves the expired list and waits to be placed`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.replan(flow.expiredEntry("Selvangivelse"))

            assertEquals(listOf("Støvsug", "Vand planter"), flow.expiredTitles())
            assertEquals(2, assertNotNull(flow.state.value.week).expiredCount)
            assertTrue(
                flow.state.value.waiting
                    .any { it.title == "Selvangivelse" },
            )
        }

    // AC-34 the moved mark

    @Test
    fun `AC-34 no task carries a mark while the Moved mark detail is off`() =
        runBlocking {
            val flow = flowOver(plan(movedMarkOn = false))
            flow.refresh()

            assertEquals(emptyMap(), flow.state.value.marks)
        }

    @Test
    fun `AC-34 a task the planner moved carries a mark when the Moved mark detail is on`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            assertEquals(setOf("occ-windows"), flow.state.value.marks.keys)
        }

    @Test
    fun `AC-34 tapping the mark shows where the task came from and why`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.openMark("occ-windows")

            val mark = assertNotNull(flow.state.value.openMark)
            assertEquals(WEDNESDAY, mark.fromDate)
            assertEquals(MoveReasonKey.AUTOMATIC, mark.why.key)
            assertEquals(Action.UndoMoves("", listOf(7L)), mark.undo)
        }

    @Test
    fun `AC-34 a task without a mark opens nothing`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.openMark("occ-tax")

            assertNull(flow.state.value.openMark)
        }

    @Test
    fun `AC-34 closing the mark sends nothing`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openMark("occ-windows")

            flow.closeMark()

            assertNull(flow.state.value.openMark)
            assertEquals(emptyList(), queue.enqueued)
        }

    @Test
    fun `AC-34 Undo on the mark sends UndoMoves for that move and closes the mark`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openMark("occ-windows")

            flow.undoMove()

            assertEquals(listOf<Action>(Action.UndoMoves("action-1", listOf(7L))), queue.enqueued)
            assertNull(flow.state.value.openMark)
        }

    @Test
    fun `AC-34 after Undo the task is back on the day it came from`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()
            flow.openMark("occ-windows")

            flow.undoMove()

            val week = assertNotNull(flow.state.value.week)
            assertTrue(
                week.days
                    .single { it.date == WEDNESDAY }
                    .rows
                    .any { it.title == "Pudse vinduer" },
            )
            assertFalse(
                week.days
                    .single { it.date == FRIDAY }
                    .rows
                    .any { it.title == "Pudse vinduer" },
            )
        }

    @Test
    fun `AC-34 Undo without an open mark sends nothing`() =
        runBlocking {
            val flow = flowOver()
            flow.refresh()

            flow.undoMove()

            assertEquals(emptyList(), queue.enqueued)
        }
}
