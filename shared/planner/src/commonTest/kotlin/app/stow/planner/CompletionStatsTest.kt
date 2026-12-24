package app.stow.planner

import app.stow.domain.OccurrenceStatus
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Spec 005 T-18, AC-26 (*Tasks* "Completion statistics"; plan 005 "Rules", `CompletionStats`): done out of planned
 * per repeating task, per week and per task type. Today is Saturday 19 December 2026.
 *
 * API chosen here, in `app.stow.planner`. It takes neither tasks nor occurrences, so that the helper web app, which
 * has no private tasks and no statuses of the past, counts with the same code as the phone:
 *
 *     data class CompletionStats(
 *         val overall: DoneOfPlanned,
 *         val tasks: List<TaskCompletion>,   // those that repeat only; by task id
 *         val weeks: List<WeekCompletion>,   // oldest first
 *         val types: List<TypeCompletion>,   // in enum order
 *     ) {
 *         companion object {
 *             // The table "What is counted": true is done, false is not done, null is left out.
 *             fun countsAsDone(status: OccurrenceStatus): Boolean?
 *             fun of(ended: List<EndedOccurrence>, days: ClosedRange<LocalDate>): CompletionStats
 *         }
 *     }
 *     data class EndedOccurrence(
 *         val taskId: TaskId, val type: TaskType, val repeats: Boolean,
 *         val date: LocalDate, val done: Boolean, val moves: Int,
 *     )
 *     data class DoneOfPlanned(val done: Int, val planned: Int)
 *     data class TaskCompletion(val taskId: TaskId, val count: DoneOfPlanned, val moves: Int)
 *     data class WeekCompletion(val monday: LocalDate, val count: DoneOfPlanned)
 *     data class TypeCompletion(val type: TaskType, val count: DoneOfPlanned)
 *     sealed interface StatsPeriod {
 *         fun days(today: LocalDate): ClosedRange<LocalDate>
 *         data object Last7Days; data object Last30Days
 *         data class Chosen(val from: LocalDate, val to: LocalDate)
 *     }
 *
 * Readings:
 * - Expired is not in the table. It has ended and was not done, so it counts as Not done, like Cancelled.
 * - Moved is a status no ended occurrence has (*Tasks*: it "becomes Planned in the new slot"), so it is left out.
 * - An occurrence belongs to the day it stood on when it ended, not to the day its rule first gave it. One marked
 *   late keeps its own day.
 * - The last 7 days are today and the 6 days before it, as in "Teeth brushed 6 of 7 evenings" on the seventh
 *   evening; so too for 30. Both ends of chosen dates are included; an end before the start holds no days.
 * - Weeks run from Monday to Sunday. A week that is partly in the period counts only its days in it.
 * - Moves are those of the counted occurrences. The spec names them for repeating tasks only, so the overall numbers
 *   have none.
 * - A task, week or type with nothing ended in the period has no row, rather than "0 of 0".
 */
class CompletionStatsTest {
    private val saturday = LocalDate(2026, 12, 19)
    private val monday = LocalDate(2026, 12, 14)
    private val year = LocalDate(2026, 1, 1)..LocalDate(2026, 12, 31)

    private fun ended(
        id: String,
        date: LocalDate = saturday,
        done: Boolean = true,
        moves: Int = 0,
        type: TaskType = TaskType.HOUSEHOLD,
    ) = EndedOccurrence(TaskId(id), type, repeats = true, date, done, moves)

    private fun daysBefore(days: Int) = saturday.minus(days, DateTimeUnit.DAY)

    // ---------------------------------------------------------------- what is counted

    @Test
    fun `AC-26 done counts as done`() {
        assertEquals(true, CompletionStats.countsAsDone(OccurrenceStatus.DONE))
    }

    @Test
    fun `AC-26 missed and cancelled count as not done and so does expired`() {
        val notDone = listOf(OccurrenceStatus.MISSED, OccurrenceStatus.CANCELLED, OccurrenceStatus.EXPIRED)

        assertEquals(listOf<Boolean?>(false, false, false), notDone.map(CompletionStats::countsAsDone))
    }

    @Test
    fun `AC-26 skipped is left out and so is what has not ended`() {
        val leftOut =
            listOf(
                OccurrenceStatus.SKIPPED,
                OccurrenceStatus.PLANNED,
                OccurrenceStatus.WAITING,
                OccurrenceStatus.MOVED,
            )

        assertEquals(listOf<Boolean?>(null, null, null, null), leftOut.map(CompletionStats::countsAsDone))
    }

    // ---------------------------------------------------------------- per repeating task

    @Test
    fun `AC-26 teeth brushed on all evenings but Saturday reads 6 of 7`() {
        val evenings = (0..6).map { ended("teeth", daysBefore(it), done = it != 0) }

        val stats = CompletionStats.of(evenings, StatsPeriod.Last7Days.days(saturday))

        assertEquals(listOf(TaskCompletion(TaskId("teeth"), DoneOfPlanned(6, 7), moves = 0)), stats.tasks)
    }

    @Test
    fun `AC-26 a task that moved twice and was then done is one done task with 2 moves beside it`() {
        val stats = CompletionStats.of(listOf(ended("vacuum", moves = 2)), year)

        assertEquals(listOf(TaskCompletion(TaskId("vacuum"), DoneOfPlanned(1, 1), moves = 2)), stats.tasks)
        assertEquals(DoneOfPlanned(1, 1), stats.overall)
    }

    @Test
    fun `AC-26 the moves of a task are added up over its times in the period only`() {
        val times =
            listOf(
                ended("vacuum", saturday, moves = 1),
                ended("vacuum", daysBefore(6), done = false, moves = 3),
                ended("vacuum", daysBefore(7), moves = 5),
            )

        val stats = CompletionStats.of(times, StatsPeriod.Last7Days.days(saturday))

        assertEquals(listOf(TaskCompletion(TaskId("vacuum"), DoneOfPlanned(1, 2), moves = 4)), stats.tasks)
    }

    @Test
    fun `AC-26 two times of a task that ended on the same day count as two`() {
        val stats = CompletionStats.of(listOf(ended("vacuum"), ended("vacuum")), year)

        assertEquals(DoneOfPlanned(2, 2), stats.tasks.single().count)
    }

    @Test
    fun `AC-26 a single task counts in the overall numbers and has no row of its own`() {
        val single = ended("bank", done = false, type = TaskType.OTHER).copy(repeats = false)

        val stats = CompletionStats.of(listOf(single, ended("laundry")), year)

        assertEquals(listOf(TaskId("laundry")), stats.tasks.map { it.taskId })
        assertEquals(DoneOfPlanned(1, 2), stats.overall)
        assertEquals(listOf(WeekCompletion(monday, DoneOfPlanned(1, 2))), stats.weeks)
        assertEquals(DoneOfPlanned(0, 1), stats.types.single { it.type == TaskType.OTHER }.count)
    }

    // ---------------------------------------------------------------- overall

    @Test
    fun `AC-26 the overall numbers are split by type and only types with something ended are there`() {
        val all =
            listOf(
                ended("bank", type = TaskType.OTHER),
                ended("medicine", type = TaskType.DAILY_CARE),
                ended("laundry", type = TaskType.HOUSEHOLD, done = false),
                ended("teeth", type = TaskType.DAILY_CARE, done = false),
                ended("teeth", daysBefore(1), type = TaskType.DAILY_CARE),
            )

        val stats = CompletionStats.of(all, year)

        val expected =
            listOf(
                TypeCompletion(TaskType.DAILY_CARE, DoneOfPlanned(2, 3)),
                TypeCompletion(TaskType.HOUSEHOLD, DoneOfPlanned(0, 1)),
                TypeCompletion(TaskType.OTHER, DoneOfPlanned(1, 1)),
            )
        assertEquals(expected.sortedBy { it.type }, stats.types)
        assertEquals(DoneOfPlanned(3, 5), stats.overall)
    }

    @Test
    fun `AC-26 a week runs from Monday to Sunday`() {
        val sundayBefore = monday.minus(1, DateTimeUnit.DAY)
        val sunday = monday.plus(6, DateTimeUnit.DAY)
        val all = listOf(ended("a", sunday), ended("a", monday, done = false), ended("a", sundayBefore))

        val stats = CompletionStats.of(all, year)

        val expected =
            listOf(
                WeekCompletion(LocalDate(2026, 12, 7), DoneOfPlanned(1, 1)),
                WeekCompletion(monday, DoneOfPlanned(1, 2)),
            )
        assertEquals(expected, stats.weeks)
    }

    @Test
    fun `AC-26 the week over New Year is one week`() {
        val newYearsEve = LocalDate(2026, 12, 31)
        val newYearsDay = LocalDate(2027, 1, 1)

        val both = listOf(ended("a", newYearsEve), ended("a", newYearsDay))
        val stats = CompletionStats.of(both, newYearsEve..newYearsDay)

        assertEquals(listOf(WeekCompletion(LocalDate(2026, 12, 28), DoneOfPlanned(2, 2))), stats.weeks)
    }

    @Test
    fun `AC-26 a week partly in the period counts only its days in it and an empty week has no row`() {
        val tuesday = monday.plus(1, DateTimeUnit.DAY)
        val threeWeeksBefore = monday.minus(3, DateTimeUnit.WEEK)
        val all = listOf(ended("a", monday), ended("a", tuesday), ended("a", saturday), ended("a", threeWeeksBefore))

        val stats = CompletionStats.of(all, threeWeeksBefore..tuesday)

        val expected =
            listOf(
                WeekCompletion(threeWeeksBefore, DoneOfPlanned(1, 1)),
                WeekCompletion(monday, DoneOfPlanned(2, 2)),
            )
        assertEquals(expected, stats.weeks)
    }

    // ---------------------------------------------------------------- the period

    @Test
    fun `AC-26 the last 7 and 30 days end today and count today`() {
        assertEquals(LocalDate(2026, 12, 13)..saturday, StatsPeriod.Last7Days.days(saturday))
        assertEquals(LocalDate(2026, 11, 20)..saturday, StatsPeriod.Last30Days.days(saturday))
    }

    @Test
    fun `AC-26 chosen dates are the same whatever day it is and hold both their ends`() {
        val days = StatsPeriod.Chosen(LocalDate(2026, 12, 3), LocalDate(2026, 12, 5)).days(saturday)
        val all = (2..6).map { ended("a", LocalDate(2026, 12, it)) }

        assertEquals(LocalDate(2026, 12, 3)..LocalDate(2026, 12, 5), days)
        assertEquals(DoneOfPlanned(3, 3), CompletionStats.of(all, days).overall)
    }

    @Test
    fun `AC-26 with nothing ended in the period there are no rows and 0 of 0`() {
        val nothing = CompletionStats(DoneOfPlanned(0, 0), emptyList(), emptyList(), emptyList())
        val backwards = StatsPeriod.Chosen(from = saturday, to = monday).days(saturday)

        assertEquals(nothing, CompletionStats.of(emptyList(), year))
        assertEquals(nothing, CompletionStats.of(listOf(ended("a", daysBefore(7))), daysBefore(6)..saturday))
        assertEquals(nothing, CompletionStats.of(listOf(ended("a")), backwards))
    }

    @Test
    fun `AC-26 the same times in another order give the same answer`() {
        val all =
            listOf(
                ended("b", saturday, moves = 1),
                ended("a", monday, done = false, type = TaskType.OTHER),
                ended("c", daysBefore(20)),
            )

        val stats = CompletionStats.of(all, year)

        assertEquals(listOf("a", "b", "c"), stats.tasks.map { it.taskId.value })
        assertEquals(stats, CompletionStats.of(all.reversed(), year))
    }
}
