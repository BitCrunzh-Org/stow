package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.CancelNearNextRepeat
import app.stow.domain.DayLimit
import app.stow.domain.Energy
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * T-12 worked examples (AC-24): the three worked examples of the *Tasks* spec,
 * run end to end through [Planner.replan] and [Planner.pushRestOfDay], step by
 * step. Each later step starts from the occurrences the planner returned in the
 * step before. Both users hold 8 energy points and 6 tasks per day, with the
 * default settings (missed tasks re-planned at the end of the day, grace 30 min,
 * waking hours 08-22, look-ahead 14 days, cancel near next repeat 2 days, ask
 * after 3 moves).
 *
 * Only planner results are asserted: dates, times where the spec determines
 * them, statuses, moves with their reasons, and signals. Out of the planner's
 * scope, and so not asserted: the push screen's wording, reminders, the helper's
 * neutral alert, the keeps-sliding question itself and its answer, the helper
 * note and the morning note (the planner only returns signals for them), the
 * "Cancelled, next one is on Saturday" text (the planner returns the reason with
 * the next date), and completion statistics. User actions (marking done,
 * skipping, making a task smaller) are simulated by editing the input.
 *
 * Setup the examples leave open, chosen here: medicine morning and evening are
 * two Daily care tasks; Wednesday's earlier load is the two medicine doses and
 * a 2-point Anchored task; teeth brushing is at 21:00; the family visit costs no
 * energy; the week of "priority and the waiting list" is filled with Anchored
 * tasks so that only the tasks named in the example can move, and the shopping
 * skipped on Sunday is the shopping planned for Monday.
 */
@Suppress("LargeClass")
class WorkedExamplesTest {
    private val eightPointsSixTasks = DayLimit(energy = 8, tasks = 6)

    private fun at(
        hour: Int,
        minute: Int = 0,
    ): LocalTime = LocalTime(hour, minute)

    private fun december(day: Int): LocalDate = LocalDate(2026, 12, day)

    private val tuesday15 = december(15)
    private val wednesday16 = december(16)
    private val thursday17 = december(17)
    private val friday18 = december(18)
    private val saturday19 = december(19)
    private val sunday20 = december(20)
    private val monday21 = december(21)
    private val tuesday22 = december(22)
    private val wednesday23 = december(23)
    private val saturday26 = december(26)

    /** Adds a task made by [Task.create] with one occurrence on its date, with [status]. */
    @Suppress("LongParameterList")
    private fun PlanScenario.task(
        id: TaskId,
        on: LocalDate,
        type: TaskType,
        time: LocalTime? = null,
        priority: Priority = Priority.NORMAL,
        energy: Int? = null,
        doneBy: LocalDate? = null,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
    ): TaskId {
        val task =
            Task.create(
                id = id,
                title = id.value,
                date = on,
                type = type,
                time = time,
                priority = priority,
                energy = energy?.let(::Energy),
                doneBy = doneBy,
                repeat = if (type == TaskType.DAILY_CARE) RepeatRule.Daily else RepeatRule.None,
            )
        return series(task, listOf(Occurrence(id, on, time, status = status)))
    }

    private fun PlanResult.movesOf(id: TaskId): List<Move> = moves.filter { it.taskId == id }

    private fun PlanResult.only(id: TaskId): Occurrence =
        occurrences.singleOrNull { it.taskId == id && it.status != OccurrenceStatus.MOVED }
            ?: error("Expected one current occurrence of ${id.value} in $occurrences")

    private fun PlanInput.after(
        result: PlanResult,
        now: Now = this.now,
    ): PlanInput = copy(now = now, occurrences = result.occurrences)

    // ================================================================ pushing a hard afternoon
    //
    // Tuesday 15 December, 15:00. Tuesday holds Medicine 08:00 (done), the
    // psychologist at 13:00 (done), Call the bank (done by Friday 18), Laundry,
    // Shopping and Medicine 20:00. Wednesday already holds 4 points and 3 tasks:
    // both medicine doses and a 2-point Anchored task. Thursday holds both doses.

    private val morningMedicine = TaskId("Medicine 08:00")
    private val eveningMedicine = TaskId("Medicine 20:00")
    private val psychologist = TaskId("Psychologist")
    private val bank = TaskId("Call the bank")
    private val laundry = TaskId("Laundry")
    private val shopping = TaskId("Shopping")
    private val wednesdayClass = TaskId("Wednesday class")

    private fun PlanScenario.medicine(
        id: TaskId,
        time: LocalTime,
        tuesdayStatus: OccurrenceStatus,
    ) {
        val task = Task.create(id = id, title = id.value, date = tuesday15, type = TaskType.DAILY_CARE, time = time)
        series(
            task,
            listOf(
                Occurrence(id, tuesday15, time, status = tuesdayStatus),
                Occurrence(id, wednesday16, time),
                Occurrence(id, thursday17, time),
            ),
        )
    }

    private fun hardAfternoon(): PlanInput {
        val scenario = PlanScenario(Now(tuesday15, at(15)), eightPointsSixTasks)
        scenario.medicine(morningMedicine, at(8), OccurrenceStatus.DONE)
        scenario.medicine(eveningMedicine, at(20), OccurrenceStatus.PLANNED)
        scenario.task(psychologist, tuesday15, TaskType.APPOINTMENT, at(13), status = OccurrenceStatus.DONE)
        scenario.task(bank, tuesday15, TaskType.OTHER, energy = 1, doneBy = friday18)
        scenario.task(laundry, tuesday15, TaskType.HOUSEHOLD)
        scenario.task(shopping, tuesday15, TaskType.HOUSEHOLD)
        scenario.anchored(wednesdayClass.value, wednesday16, energy = 2)
        return scenario.input()
    }

    /** Wednesday's load when only the pushed tasks in [placed] have been placed, as after that step. */
    private fun PlanInput.wednesdayLoadWith(
        result: PlanResult,
        placed: Set<TaskId>,
    ): DayLoad {
        val partly = occurrences.filterNot { it.taskId in placed } + result.occurrences.filter { it.taskId in placed }
        return Planner.dayLoad(copy(occurrences = partly), wednesday16)
    }

    @Test
    fun `AC-24 hard afternoon the preview has 3 tasks moving and Medicine at 20 00 staying`() {
        val preview = Planner.previewPushRestOfDay(hardAfternoon())

        assertEquals(setOf(bank, laundry, shopping), preview.moving.map { it.taskId }.toSet())
        assertEquals(listOf(Occurrence(eveningMedicine, tuesday15, at(20))), preview.staying)
    }

    @Test
    fun `AC-24 hard afternoon step 1 Call the bank goes first and lands on Wednesday at 5 points and 4 tasks`() {
        val input = hardAfternoon()

        val result = Planner.pushRestOfDay(input, Actor.USER)

        assertEquals(bank, result.moves.first().taskId, "Call the bank goes first because of its Done by date")
        assertEquals(wednesday16, result.only(bank).date)
        val load = input.wednesdayLoadWith(result, setOf(bank))
        assertEquals(5 to 4, load.energy to load.count, "Wednesday holds 5 points and 4 tasks")
    }

    @Test
    fun `AC-24 hard afternoon step 2 Laundry goes next and Wednesday reaches 7 points and 5 tasks`() {
        val input = hardAfternoon()

        val result = Planner.pushRestOfDay(input, Actor.USER)

        assertEquals(laundry, result.moves[1].taskId, "Laundry goes second")
        assertEquals(wednesday16, result.only(laundry).date)
        val load = input.wednesdayLoadWith(result, setOf(bank, laundry))
        assertEquals(7 to 5, load.energy to load.count, "Wednesday holds 7 points and 5 tasks")
    }

    @Test
    fun `AC-24 hard afternoon step 3 Shopping would make Wednesday 9 points so it lands on Thursday`() {
        val input = hardAfternoon()

        val result = Planner.pushRestOfDay(input, Actor.USER)

        assertEquals(shopping, result.moves[2].taskId, "Shopping goes last")
        assertEquals(thursday17, result.only(shopping).date)
        val wednesday = Planner.dayLoad(input.after(result), wednesday16)
        assertEquals(7 to 5, wednesday.energy to wednesday.count, "Wednesday stays at 7 points and 5 tasks")
    }

    @Test
    fun `AC-24 hard afternoon the 3 pushed tasks are Planned with one move each and reason Push`() {
        val result = Planner.pushRestOfDay(hardAfternoon(), Actor.USER)

        assertEquals(3, result.moves.size)
        result.moves.forEach { move ->
            assertEquals(Slot(tuesday15, null), move.from)
            assertEquals(MoveReason.Push, move.reason)
            assertEquals(Actor.USER, move.actor)
            val moved = result.only(move.taskId)
            assertEquals(Slot(moved.date, null), move.to)
            assertEquals(OccurrenceStatus.PLANNED, moved.status)
            assertEquals(1, moved.moveCount)
        }
    }

    @Test
    fun `AC-24 hard afternoon Medicine 20 00 the done tasks and Wednesday's tasks stay where they were`() {
        val input = hardAfternoon()
        val pushed = setOf(bank, laundry, shopping)
        val unmoved = input.occurrences.filter { it.taskId !in pushed }

        val result = Planner.pushRestOfDay(input, Actor.USER)

        assertEquals(unmoved.toSet(), result.occurrences.filter { it.taskId !in pushed }.toSet())
    }

    @Test
    fun `AC-24 hard afternoon the push raises no signal so nothing else reaches the helper`() {
        val result = Planner.pushRestOfDay(hardAfternoon(), Actor.USER)

        assertEquals(emptyList(), result.signals)
    }

    @Test
    fun `AC-24 hard afternoon the evening dose not done by 22 00 is Missed and stays at 20 00 on Tuesday`() {
        val input = hardAfternoon()
        val pushed = Planner.pushRestOfDay(input, Actor.USER)

        val night = Planner.replan(input.after(pushed, Now(tuesday15, at(22))))

        val dose = night.occurrences.single { it.taskId == eveningMedicine && it.date == tuesday15 }
        assertEquals(Occurrence(eveningMedicine, tuesday15, at(20), status = OccurrenceStatus.MISSED), dose)
        assertEquals(emptyList(), night.movesOf(eveningMedicine), "an Anchored dose is never moved")
        assertEquals(emptyList(), night.signals)
    }

    // ================================================================ a task that keeps sliding
    //
    // Weekly vacuuming (Household, Normal, energy 2) on Saturdays at 10:00, with
    // cancel near next repeat 2 days. Saturday 19 December's occurrence already
    // slid twice (move count 2); the next one is Saturday 26 at 10:00. Sunday
    // 08:00-13:00 is busy for a family visit. Teeth brushing (Daily care,
    // Anchored) is on Saturday evening at 21:00.

    private val vacuuming = TaskId("Vacuuming")
    private val teeth = TaskId("Teeth brushing")
    private val nextVacuuming = Occurrence(vacuuming, saturday26, at(10))

    private fun vacuumingTask(
        title: String = "Vacuuming",
        energy: Int = 2,
    ): Task =
        Task.create(
            id = vacuuming,
            title = title,
            date = saturday19,
            type = TaskType.HOUSEHOLD,
            timeMode = TimeMode.FIXED_TIME,
            time = at(10),
            duration = 30.minutes,
            energy = Energy(energy),
            repeat = RepeatRule.Weekdays(setOf(DayOfWeek.SATURDAY)),
            cancelNearNextRepeat = CancelNearNextRepeat.Days(2),
        )

    /** Saturday 19 at 22:00: the day ends, and neither vacuuming (10:00) nor teeth brushing (21:00) is done. */
    private fun keepsSliding(): PlanInput {
        val scenario = PlanScenario(Now(saturday19, at(22)), eightPointsSixTasks)
        scenario.busy(BusyBlock(setOf(DayOfWeek.SUNDAY), at(8), at(13), energy = 0))
        val slidTwice = Occurrence(vacuuming, saturday19, at(10), moveCount = 2)
        scenario.series(vacuumingTask(), listOf(slidTwice, nextVacuuming))
        scenario.task(teeth, saturday19, TaskType.DAILY_CARE, at(21))
        return scenario.input()
    }

    /** The occurrence of vacuuming before the next one on Saturday 26, whatever its status. */
    private fun PlanResult.slidingVacuuming(): Occurrence =
        occurrences.singleOrNull {
            it.taskId == vacuuming && it.date != saturday26 && it.status != OccurrenceStatus.MOVED
        } ?: error("Expected one Vacuuming occurrence before Saturday 26 in $occurrences")

    /** After step 3: the question was asked, and the user made vacuuming smaller. */
    private fun madeSmaller(step1: PlanResult): PlanInput {
        val input = keepsSliding()
        val smaller = input.tasks.map { if (it.id == vacuuming) vacuumingTask("Vacuum the living room", 1) else it }
        return input
            .after(step1, Now(saturday19, at(22, 5)))
            .copy(tasks = smaller, keepsSlidingAsked = setOf(vacuuming))
    }

    @Test
    fun `AC-24 keeps sliding step 1 vacuuming not done when Saturday ends moves to Monday at 10 00`() {
        val result = Planner.replan(keepsSliding())

        val moved = result.slidingVacuuming()
        assertEquals(Slot(monday21, at(10)), Slot(moved.date, moved.time))
        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        val from = Slot(saturday19, at(10))
        val move = Move(vacuuming, from, Slot(monday21, at(10)), MoveReason.Automatic, Actor.PLANNER)
        assertEquals(listOf(move), result.moves)
    }

    @Test
    fun `AC-24 AC-11 keeps sliding step 1 vacuuming stays on Saturday until the day ends`() {
        listOf(at(11), at(21, 59)).forEach { time ->
            val before = keepsSliding().copy(now = Now(saturday19, time))

            assertEquals(emptyList(), Planner.replan(before).moves, "at $time")
        }
    }

    @Test
    fun `AC-24 keeps sliding step 2 the move to Monday is its third and signals keeps sliding`() {
        val result = Planner.replan(keepsSliding())

        assertEquals(3, result.slidingVacuuming().moveCount)
        assertEquals(listOf(Signal(SignalKind.KEEPS_SLIDING, vacuuming, monday21)), result.signals)
    }

    @Test
    fun `AC-24 keeps sliding step 3 making it smaller leaves it on Monday at 10 00 and moves nothing`() {
        val step1 = Planner.replan(keepsSliding())
        val input = madeSmaller(step1)

        val result = Planner.replan(input)

        assertEquals(emptyList(), result.moves)
        assertEquals(emptyList(), result.signals)
        assertEquals(step1.slidingVacuuming(), result.slidingVacuuming())
    }

    @Test
    fun `AC-24 keeps sliding step 4 teeth brushing not done at 22 00 is Missed stays and raises no signal`() {
        // It is Missed in the same run at 22:00 that moves vacuuming, and stays so after step 3.
        val step1 = Planner.replan(keepsSliding())
        val step3 = Planner.replan(madeSmaller(step1))

        listOf(step1, step3).forEach { result ->
            assertEquals(Occurrence(teeth, saturday19, at(21), status = OccurrenceStatus.MISSED), result.only(teeth))
            assertEquals(emptyList(), result.movesOf(teeth), "it does not move")
            assertEquals(emptyList(), result.signals.filter { it.taskId == teeth }, "nobody is alerted")
        }
    }

    /**
     * Runs the planner when each of [days] ends (22:00) in turn, starting from step 3.
     * [extraBusy] adds busy time from the start, for the variant of step 5.
     */
    private fun slideOn(
        vararg days: LocalDate,
        extraBusy: List<BusyBlock> = emptyList(),
    ): List<PlanResult> {
        val step1 = Planner.replan(keepsSliding())
        var input = madeSmaller(step1).let { it.copy(busy = it.busy + extraBusy) }
        return days.map { day ->
            Planner.replan(input.copy(now = Now(day, at(22)))).also { input = input.after(it) }
        }
    }

    @Test
    fun `AC-24 keeps sliding step 5 the smaller task slides to Tuesday then Wednesday at 10 00 asking no more`() {
        val (monday, tuesday) = slideOn(monday21, tuesday22)

        assertEquals(Slot(tuesday22, at(10)), monday.slidingVacuuming().let { Slot(it.date, it.time) })
        assertEquals(Slot(wednesday23, at(10)), tuesday.slidingVacuuming().let { Slot(it.date, it.time) })
        assertEquals(emptyList(), monday.signals + tuesday.signals, "the question is asked once per task")
    }

    private fun assertCancelledNearSaturday(wednesday: PlanResult) {
        val cancelled = wednesday.slidingVacuuming()
        assertEquals(OccurrenceStatus.CANCELLED, cancelled.status, "not cancelled: $cancelled")
        assertEquals(wednesday23, cancelled.date, "a cancelled occurrence is not moved")
        val move = wednesday.movesOf(vacuuming).single()
        assertEquals(MoveTarget.Cancelled, move.to)
        assertEquals(MoveReason.NearNextRepeat(saturday26), move.reason, "Cancelled, next one is on Saturday")
    }

    /**
     * Step 5 as written. Not done when Wednesday ends, the next morning outside the
     * cancel window would be Saturday 26 or later (not allowed). AC-10: at the end of
     * the day a missed fixed-time occurrence only goes to later days, and the only
     * fitting slots before Saturday are Thursday and Friday, within 2 days: Cancelled.
     */
    @Test
    fun `AC-24 keeps sliding step 5 past Wednesday the next spot is within 2 days of Saturday so it is Cancelled`() {
        assertCancelledNearSaturday(slideOn(monday21, tuesday22, wednesday23).last())
    }

    @Test
    fun `AC-24 keeps sliding step 5 with the rest of Wednesday taken it is Cancelled as next Saturday is near`() {
        // Variant of step 5 with the rest of Wednesday also busy (Wednesday 12-22),
        // so the only fitting slots left before Saturday 26 are Thursday and Friday, within 2 days.
        val restOfWednesday = BusyBlock(setOf(DayOfWeek.WEDNESDAY), at(12), at(22), energy = 0)

        val results = slideOn(monday21, tuesday22, wednesday23, extraBusy = listOf(restOfWednesday))

        assertCancelledNearSaturday(results.last())
    }

    @Test
    fun `AC-24 keeps sliding step 5 the next vacuuming on Saturday stays as it was`() {
        val wednesday = slideOn(monday21, tuesday22, wednesday23).last()

        assertEquals(nextVacuuming, wednesday.occurrences.single { it.taskId == vacuuming && it.date == saturday26 })
    }

    // ================================================================ priority and the waiting list
    //
    // The user with PTSD, a full week from Tuesday 15 December. Each day is
    // filled with Anchored tasks:
    // - Wednesday 16: 6 points in 3 tasks, plus the housing form (High, energy 1,
    //   done by Friday 18);
    // - Thursday 17: Laundry (Normal, energy 2) and 5 tasks of 1 point, so
    //   6 tasks and no room for one more;
    // - Friday 18: 6 tasks of 1 point, full;
    // - Monday 21: Shopping (Normal, energy 2) and 4 points in 2 tasks;
    // - every other day to 5 January: 6 points in 3 tasks.
    // Sort old photos (Low, energy 3) is on Tuesday and fits nowhere: every day
    // holds at least 6 points or 6 tasks. Laundry fits on Saturday (6 + 2 = 8).

    private val form = TaskId("Fill in the housing form")
    private val photos = TaskId("Sort old photos")

    private fun PlanScenario.fill(
        day: LocalDate,
        count: Int,
        energy: Int,
    ) = repeat(count) { anchored("Anchored $it on $day", day, energy = energy) }

    private fun fullWeek(): PlanInput {
        val scenario = PlanScenario(Now(tuesday15, at(22)), eightPointsSixTasks)
        scenario.task(photos, tuesday15, TaskType.OTHER, priority = Priority.LOW, energy = 3)
        scenario.task(form, wednesday16, TaskType.OTHER, priority = Priority.HIGH, energy = 1, doneBy = friday18)
        scenario.task(laundry, thursday17, TaskType.HOUSEHOLD)
        scenario.task(shopping, monday21, TaskType.HOUSEHOLD)
        generateSequence(wednesday16) { it.plus(1, DateTimeUnit.DAY) }
            .takeWhile { it <= LocalDate(2027, 1, 5) }
            .forEach { day ->
                when (day) {
                    thursday17 -> scenario.fill(day, count = 5, energy = 1)
                    friday18 -> scenario.fill(day, count = 6, energy = 1)
                    monday21 -> scenario.fill(day, count = 2, energy = 2)
                    else -> scenario.fill(day, count = 3, energy = 2)
                }
            }
        return scenario.input()
    }

    /** Tuesday 22:00, then Wednesday 22:00 from there. */
    private fun throughWednesday(): Pair<PlanResult, PlanResult> {
        val input = fullWeek()
        val tuesday = Planner.replan(input)
        val wednesday = Planner.replan(input.after(tuesday, Now(wednesday16, at(22))))
        return tuesday to wednesday
    }

    private fun Occurrence.done(): Occurrence = copy(status = OccurrenceStatus.DONE)

    private fun Occurrence.skipped(): Occurrence = copy(status = OccurrenceStatus.SKIPPED)

    /**
     * Sunday 20 at 10:00, from the state after Wednesday: every task on an
     * earlier day was done, and the user [skipsShopping] planned for Monday.
     */
    private fun sunday(skipsShopping: Boolean): PlanInput {
        val (_, wednesday) = throughWednesday()
        val sunday = Now(sunday20, at(10))
        val occurrences =
            wednesday.occurrences
                .map { if (it.status == OccurrenceStatus.PLANNED && it.date < sunday20) it.done() else it }
                .map { if (it.taskId == shopping && skipsShopping) it.skipped() else it }
        return fullWeek().copy(now = sunday, occurrences = occurrences)
    }

    @Test
    fun `AC-24 waiting list step 4 Sort old photos undone on Tuesday finds no room in 14 days and waits`() {
        val (tuesday, _) = throughWednesday()

        val waiting = tuesday.only(photos)
        assertEquals(OccurrenceStatus.WAITING, waiting.status)
        assertEquals(LocalDateTime(tuesday15, at(22)), waiting.waitingSince)
        val move = tuesday.movesOf(photos).single()
        assertEquals(MoveTarget.Waiting, move.to)
        assertEquals(MoveReason.Automatic, move.reason)
    }

    @Test
    fun `AC-24 waiting list step 4 entering the waiting list signals the helper note and morning note`() {
        val (tuesday, _) = throughWednesday()

        assertEquals(listOf(Signal(SignalKind.ENTERED_WAITING_LIST, photos, tuesday15)), tuesday.signals)
    }

    @Test
    fun `AC-24 waiting list step 1 and 2 the High form undone on Wednesday goes on Thursday`() {
        val (_, wednesday) = throughWednesday()

        val placed = wednesday.only(form)
        assertEquals(thursday17, placed.date)
        assertEquals(OccurrenceStatus.PLANNED, placed.status)
        assertEquals(1, placed.moveCount)
        val move = wednesday.movesOf(form).single()
        val from = Slot(wednesday16, null)
        assertEquals(Move(form, from, Slot(thursday17, null), MoveReason.Automatic, Actor.PLANNER), move)
    }

    @Test
    fun `AC-24 waiting list step 2 Laundry is moved from Thursday to make room for the form`() {
        val (_, wednesday) = throughWednesday()

        val move = wednesday.movesOf(laundry).single()
        assertEquals(Slot(thursday17, null), move.from)
        assertEquals(MoveReason.MadeRoomFor(form), move.reason)
        assertEquals(Actor.PLANNER, move.actor)
    }

    @Test
    fun `AC-24 waiting list step 3 Laundry finds room on Saturday`() {
        val (_, wednesday) = throughWednesday()

        val moved = wednesday.only(laundry)
        assertEquals(saturday19, moved.date)
        assertEquals(OccurrenceStatus.PLANNED, moved.status)
        assertEquals(Slot(saturday19, null), wednesday.movesOf(laundry).single().to)
    }

    @Test
    fun `AC-24 waiting list steps 1 to 3 the form fits in time so no Done by at risk and photos keep waiting`() {
        val (tuesday, wednesday) = throughWednesday()

        assertEquals(emptyList(), wednesday.signals)
        assertEquals(tuesday.only(photos), wednesday.only(photos), "still waiting since Tuesday 22 00")
    }

    @Test
    fun `AC-24 waiting list step 5 without the skip Sort old photos still finds no room on Sunday`() {
        val result = Planner.replan(sunday(skipsShopping = false))

        assertEquals(OccurrenceStatus.WAITING, result.only(photos).status)
        assertEquals(emptyList(), result.movesOf(photos))
    }

    @Test
    fun `AC-24 waiting list step 5 skipping shopping frees room and Sort old photos is placed on Monday`() {
        val result = Planner.replan(sunday(skipsShopping = true))

        val placed = result.only(photos)
        assertEquals(monday21, placed.date)
        assertEquals(OccurrenceStatus.PLANNED, placed.status)
        assertEquals(Slot(monday21, null), result.movesOf(photos).single().to)
    }
}
