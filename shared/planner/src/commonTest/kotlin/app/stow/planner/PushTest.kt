package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.UserSettings
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-10 push the rest of the day (AC-20). Expected values come from spec 001
 * AC-20 and the *Tasks* spec section "Push the rest of the day, manual moves
 * and history", and its worked example "pushing a hard afternoon":
 *
 * - "Push the rest of today" first returns a preview: which occurrences move
 *   and which stay ("3 tasks move to later days. Medicine at 20:00 stays.");
 * - applying it moves every Planned, movable occurrence left today, including
 *   those with auto-move off, by the re-planning rules, starting tomorrow;
 * - Anchored occurrences stay;
 * - one undo restores all of them while it is still the same day.
 *
 * Expected API (Push.kt / Planner.kt, as in plan.md):
 *
 *     data class PushPreview(val moving: List<Occurrence>, val staying: List<Occurrence>)
 *     fun Planner.previewPushRestOfDay(input: PlanInput): PushPreview
 *     fun Planner.pushRestOfDay(input: PlanInput): PlanResult
 *     fun Planner.undoMoves(input: PlanInput, moves: List<Move>): PlanResult
 *     MoveReason.Push   // the reason on every move a push makes (AC-21)
 *
 * Only days and statuses are asserted for occurrences on later days, never
 * their times (open issues #17, #18, #19). The actor of a push move is not
 * asserted: the spec says moves record who made them, but [PlanInput] does not
 * say who pushed.
 *
 * The days: Tuesday 15 December 2026 onward. It is Tuesday at 15:00 and the
 * user feels drained. Each day holds 8 energy points and 6 tasks, as in the
 * worked example.
 */
class PushTest {
    private val tuesday = LocalDate(2026, 12, 15)
    private val wednesday = LocalDate(2026, 12, 16)
    private val thursday = LocalDate(2026, 12, 17)
    private val friday = LocalDate(2026, 12, 18)

    private val tuesdayAfternoon = Now(tuesday, LocalTime(15, 0))
    private val tuesdayEvening = Now(tuesday, LocalTime(21, 0))
    private val eightPointsSixTasks = DayLimit(energy = 8, tasks = 6)

    private fun scenario(
        now: Now = tuesdayAfternoon,
        limit: DayLimit = eightPointsSixTasks,
        settings: UserSettings = UserSettings.DEFAULT,
    ): PlanScenario = PlanScenario(now, limit, settings)

    /** Evening medicine: Daily care, Anchored, at a fixed time. */
    private fun PlanScenario.medicine(
        name: String,
        at: LocalTime,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): TaskId {
        val task =
            Task.create(
                id = TaskId(name),
                title = name,
                date = tuesday,
                type = TaskType.DAILY_CARE,
                timeMode = TimeMode.FIXED_TIME,
                time = at,
                anchored = true,
                energy = Energy(1),
                repeat = RepeatRule.None,
            )
        return series(task, listOf(Occurrence(task.id, tuesday, at, status = status)))
    }

    /** A movable task of type Other, open for the day on Tuesday, with auto-move off for this task. */
    private fun PlanScenario.choreWithAutoMoveOff(name: String): TaskId {
        val task =
            Task.create(
                id = TaskId(name),
                title = name,
                date = tuesday,
                type = TaskType.OTHER,
                anchored = false,
                energy = Energy(1),
                repeat = RepeatRule.None,
                autoMoveOff = true,
            )
        return series(task, listOf(Occurrence(task.id, tuesday, null)))
    }

    /**
     * The worked example "pushing a hard afternoon": Tuesday holds the morning
     * medicine (done), the psychologist (done), Call the bank (done by Friday),
     * Laundry and Shopping, and the evening medicine at 20:00. Wednesday already
     * holds 4 points and 3 tasks; Thursday is empty.
     */
    @Suppress("LongParameterList")
    private class HardAfternoon(
        val scenario: PlanScenario,
        val morningMedicine: TaskId,
        val psychologist: TaskId,
        val bank: TaskId,
        val laundry: TaskId,
        val shopping: TaskId,
        val eveningMedicine: TaskId,
        val wednesdayTasks: List<TaskId>,
    )

    private fun hardAfternoon(now: Now = tuesdayAfternoon): HardAfternoon {
        val scenario = scenario(now)
        val morningMedicine = scenario.medicine("Medicine 08:00", LocalTime(8, 0), OccurrenceStatus.DONE)
        val psychologist = scenario.chore("Psychologist", tuesday, energy = 2, status = OccurrenceStatus.DONE)
        val bank = scenario.chore("Call the bank", tuesday, energy = 1, doneBy = friday)
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)
        val shopping = scenario.chore("Shopping", tuesday, energy = 2)
        val eveningMedicine = scenario.medicine("Medicine 20:00", LocalTime(20, 0))
        val wednesdayTasks =
            listOf(
                scenario.anchored("Wednesday class", wednesday, energy = 2),
                scenario.anchored("Wednesday walk", wednesday, energy = 1),
                scenario.anchored("Wednesday call", wednesday, energy = 1),
            )
        return HardAfternoon(
            scenario,
            morningMedicine,
            psychologist,
            bank,
            laundry,
            shopping,
            eveningMedicine,
            wednesdayTasks,
        )
    }

    private fun PlanScenario.preview(): PushPreview = Planner.previewPushRestOfDay(input())

    private fun PlanScenario.push(): PlanResult = Planner.pushRestOfDay(input())

    private fun PushPreview.movingIds(): Set<TaskId> = moving.map { it.taskId }.toSet()

    private fun PushPreview.stayingIds(): Set<TaskId> = staying.map { it.taskId }.toSet()

    // ------------------------------------------------------------ the preview

    @Test
    fun `AC-20 previews the movable tasks left today as moving and the Anchored ones as staying`() {
        val day = hardAfternoon()

        val preview = day.scenario.preview()

        assertEquals(setOf(day.bank, day.laundry, day.shopping), preview.movingIds(), "3 tasks move to later days")
        assertEquals(setOf(day.eveningMedicine), preview.stayingIds(), "Medicine at 20:00 stays")
    }

    @Test
    fun `AC-20 leaves tasks already done today out of the preview`() {
        val day = hardAfternoon()

        val preview = day.scenario.preview()

        val listed = preview.movingIds() + preview.stayingIds()
        assertTrue(day.morningMedicine !in listed, "the morning dose is done and is not listed")
        assertTrue(day.psychologist !in listed, "the psychologist is done and is not listed")
    }

    @Test
    fun `AC-20 leaves tasks on other days out of the preview`() {
        val day = hardAfternoon()

        val preview = day.scenario.preview()

        val listed = preview.movingIds() + preview.stayingIds()
        day.wednesdayTasks.forEach { assertTrue(it !in listed, "${it.value} is on Wednesday, not today") }
    }

    @Test
    fun `AC-20 previews a task with auto-move off as moving because the user asked for the push`() {
        val scenario = scenario()
        val letter = scenario.choreWithAutoMoveOff("Answer the letter")

        val preview = scenario.preview()

        assertEquals(setOf(letter), preview.movingIds())
    }

    @Test
    fun `AC-20 previews a movable task at a fixed time later today as moving`() {
        val scenario = scenario()
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))

        val preview = scenario.preview()

        assertEquals(setOf(call), preview.movingIds())
        assertEquals(emptySet(), preview.stayingIds())
    }

    @Test
    fun `AC-20 previews nothing to move when only Anchored tasks are left today`() {
        val scenario = scenario()
        val medicine = scenario.medicine("Medicine 20:00", LocalTime(20, 0))

        val preview = scenario.preview()

        assertEquals(emptySet(), preview.movingIds())
        assertEquals(setOf(medicine), preview.stayingIds())
    }

    @Test
    fun `AC-20 moves exactly the tasks the preview said would move`() {
        val day = hardAfternoon()
        val preview = day.scenario.preview()

        val result = day.scenario.push()

        val moved = result.moves.map { it.taskId }.toSet()
        assertEquals(preview.movingIds(), moved)
    }

    // ------------------------------------------------------------ applying the push

    @Test
    fun `AC-20 places the pushed tasks by the re-planning rules starting tomorrow as in the worked example`() {
        val day = hardAfternoon()

        val result = Replanned(day.scenario.push().occurrences)

        assertEquals(wednesday, result.dateOf(day.bank), "Call the bank goes first and lands on Wednesday")
        assertEquals(wednesday, result.dateOf(day.laundry), "Laundry fills Wednesday to 7 points and 5 tasks")
        assertEquals(thursday, result.dateOf(day.shopping), "Shopping would make Wednesday 9 points")
    }

    @Test
    fun `AC-20 never places a pushed task later today even when today has room`() {
        val scenario = scenario()
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))

        val result = Replanned(scenario.push().occurrences)

        assertEquals(wednesday, result.dateOf(laundry))
        assertEquals(wednesday, result.dateOf(call))
    }

    @Test
    fun `AC-20 keeps pushed tasks Planned and counts the move`() {
        val day = hardAfternoon()

        val result = Replanned(day.scenario.push().occurrences)

        listOf(day.bank, day.laundry, day.shopping).forEach { id ->
            val moved = result.planned(id)
            assertEquals(OccurrenceStatus.PLANNED, moved.status)
            assertEquals(1, moved.moveCount, "${id.value} has moved once")
        }
    }

    @Test
    fun `AC-20 keeps the Anchored evening medicine on its day and time`() {
        val day = hardAfternoon()
        val before = day.scenario.occurrence(day.eveningMedicine)

        val result = Replanned(day.scenario.push().occurrences)

        result.assertUntouched(before)
    }

    @Test
    fun `AC-20 leaves tasks already done today where they are`() {
        val day = hardAfternoon()
        val morningBefore = day.scenario.occurrence(day.morningMedicine)
        val psychologistBefore = day.scenario.occurrence(day.psychologist)

        val result = Replanned(day.scenario.push().occurrences)

        assertEquals(morningBefore, result.only(day.morningMedicine))
        assertEquals(psychologistBefore, result.only(day.psychologist))
    }

    @Test
    fun `AC-20 leaves the tasks already planned on Wednesday where they are`() {
        val day = hardAfternoon()
        val before = day.wednesdayTasks.map(day.scenario::occurrence)

        val result = Replanned(day.scenario.push().occurrences)

        before.forEach(result::assertUntouched)
    }

    @Test
    fun `AC-20 pushes a task with auto-move off for the task`() {
        val scenario = scenario()
        val letter = scenario.choreWithAutoMoveOff("Answer the letter")

        val result = Replanned(scenario.push().occurrences)

        assertEquals(wednesday, result.dateOf(letter))
    }

    @Test
    fun `AC-20 pushes tasks when auto-move is off in the user settings`() {
        val scenario = scenario(settings = UserSettings.DEFAULT.copy(autoMove = false))
        val laundry = scenario.chore("Laundry", tuesday, energy = 2)

        val result = Replanned(scenario.push().occurrences)

        assertEquals(wednesday, result.dateOf(laundry))
    }

    @Test
    fun `AC-20 puts a pushed task on the waiting list when no day in the look-ahead has room`() {
        // Each day holds 8 points and 2 tasks; every day from Wednesday to well past the
        // 14-day look-ahead holds 2 Anchored tasks, so no later day fits.
        val scenario = scenario(limit = DayLimit(energy = 8, tasks = 2))
        var day = wednesday
        val pastLookAhead = tuesday.plus(16, DateTimeUnit.DAY)
        while (day <= pastLookAhead) {
            scenario.anchoredTasks("Anchored on $day", day, count = 2)
            day = day.plus(1, DateTimeUnit.DAY)
        }
        val photos = scenario.chore("Sort old photos", tuesday)

        val result = Replanned(scenario.push().occurrences)

        assertEquals(OccurrenceStatus.WAITING, result.only(photos).status)
    }

    @Test
    fun `AC-20 records every push move with reason Push from its slot today to its new day`() {
        val day = hardAfternoon()
        val before = listOf(day.bank, day.laundry, day.shopping).associateWith(day.scenario::occurrence)

        val result = day.scenario.push()
        val after = Replanned(result.occurrences)

        assertEquals(3, result.moves.size, "one move per pushed task")
        result.moves.forEach { move ->
            val old = before.getValue(move.taskId)
            assertEquals(MoveReason.Push, move.reason)
            assertEquals(Slot(old.date, old.time), move.from)
            val to = move.to
            assertTrue(to is Slot, "${move.taskId.value} moved to a slot, not $to")
            assertEquals(after.dateOf(move.taskId), to.date)
        }
    }

    @Test
    fun `AC-20 makes no moves when only Anchored tasks are left today`() {
        val scenario = scenario()
        val medicine = scenario.medicine("Medicine 20:00", LocalTime(20, 0))
        val before = scenario.occurrence(medicine)

        val result = scenario.push()

        assertEquals(emptyList(), result.moves)
        Replanned(result.occurrences).assertUntouched(before)
    }

    // ------------------------------------------------------------ one undo, the same day

    @Test
    fun `AC-20 one undo the same evening brings every pushed task back to today`() {
        val day = hardAfternoon()
        val before = listOf(day.bank, day.laundry, day.shopping).map(day.scenario::occurrence)
        val pushed = day.scenario.push()
        val laterToday = day.scenario.input().copy(now = tuesdayEvening, occurrences = pushed.occurrences)

        val undone = Replanned(Planner.undoMoves(laterToday, pushed.moves).occurrences)

        before.forEach { old ->
            val back = undone.planned(old.taskId)
            assertEquals(tuesday, back.date, "${old.taskId.value} is back on Tuesday")
            assertEquals(old.time, back.time, "${old.taskId.value} is back in its slot")
            assertEquals(OccurrenceStatus.PLANNED, back.status)
        }
    }

    @Test
    fun `AC-20 one undo brings back a pushed task at a fixed time to its slot today`() {
        val scenario = scenario()
        val call = scenario.fixedChore("Call mum", tuesday, LocalTime(18, 0))
        val pushed = scenario.push()
        val laterToday = scenario.input().copy(now = Now(tuesday, LocalTime(16, 0)), occurrences = pushed.occurrences)

        val undone = Replanned(Planner.undoMoves(laterToday, pushed.moves).occurrences)

        assertEquals(tuesday, undone.dateOf(call))
        assertEquals(LocalTime(18, 0), undone.planned(call).time)
    }

    @Test
    fun `AC-20 undoing a push leaves the Anchored and the tasks on other days as they were`() {
        val day = hardAfternoon()
        val untouched = (day.wednesdayTasks + day.eveningMedicine).map(day.scenario::occurrence)
        val pushed = day.scenario.push()
        val laterToday = day.scenario.input().copy(now = tuesdayEvening, occurrences = pushed.occurrences)

        val undone = Replanned(Planner.undoMoves(laterToday, pushed.moves).occurrences)

        untouched.forEach(undone::assertUntouched)
    }
}
