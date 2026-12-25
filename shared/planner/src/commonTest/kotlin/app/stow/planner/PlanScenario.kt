package app.stow.planner

import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.Energy
import app.stow.domain.MissedTasks
import app.stow.domain.Now
import app.stow.domain.Occurrence
import app.stow.domain.OccurrenceStatus
import app.stow.domain.Priority
import app.stow.domain.RepeatRule
import app.stow.domain.Task
import app.stow.domain.TaskId
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.UserSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlin.test.assertEquals

/** The defaults for a user who chose "The same day" for missed tasks: 30 minutes after they should be done (AC-11). */
internal val sameDaySettings: UserSettings = UserSettings.DEFAULT.copy(missedTasks = MissedTasks.SAME_DAY)

/**
 * A small scenario builder for planner tests (T-7 onward), so a test reads like
 * the spec's worked examples: "Wednesday holds 3 anchored tasks and Laundry".
 *
 * Every day has the same [limit] unless [limitOn] changes one weekday. Waking
 * hours, times of day and the look-ahead come from [settings], by default
 * [UserSettings.DEFAULT] (08:00-22:00, 14 days). There is no busy time unless
 * [busy] adds some.
 * Each task made by the helpers here repeats never, so a task has exactly one
 * occurrence and the occurrence can be found by its task id; [series] adds a
 * task with any occurrences, for repeating tasks.
 */
internal class PlanScenario(
    private val now: Now,
    private val limit: DayLimit,
    private val settings: UserSettings = UserSettings.DEFAULT,
) {
    private val tasks = mutableListOf<Task>()
    private val occurrences = mutableListOf<Occurrence>()
    private val limitOverrides = mutableMapOf<DayOfWeek, DayLimit>()
    private val busyBlocks = mutableListOf<BusyBlock>()

    /** Every [day] of the week holds [dayLimit] instead of the scenario's limit. */
    fun limitOn(
        day: DayOfWeek,
        dayLimit: DayLimit,
    ) {
        limitOverrides[day] = dayLimit
    }

    /** Adds busy time, such as work or school. */
    fun busy(block: BusyBlock) {
        busyBlocks += block
    }

    /** Adds [task] with exactly the given [taskOccurrences], for example a repeating task. Returns its id. */
    fun series(
        task: Task,
        taskOccurrences: List<Occurrence>,
    ): TaskId {
        tasks += task
        occurrences += taskOccurrences
        return task.id
    }

    /**
     * A movable task of type Other, open for the day, on [on].
     * [name] is also its id. Its occurrence has [status], Planned by default,
     * and [waitingSince] when it is on the waiting list. Returns the id.
     */
    @Suppress("LongParameterList")
    fun chore(
        name: String,
        on: LocalDate,
        priority: Priority = Priority.NORMAL,
        energy: Int = 1,
        doneBy: LocalDate? = null,
        moveCount: Int = 0,
        handPlaced: Boolean = false,
        status: OccurrenceStatus = OccurrenceStatus.PLANNED,
        waitingSince: LocalDateTime? = null,
    ): TaskId {
        val task =
            Task.create(
                id = TaskId(name),
                title = name,
                date = on,
                type = TaskType.OTHER,
                anchored = false,
                priority = priority,
                energy = Energy(energy),
                doneBy = doneBy,
                repeat = RepeatRule.None,
            )
        val occurrence =
            Occurrence(
                task.id,
                on,
                null,
                status = status,
                moveCount = moveCount,
                handPlaced = handPlaced,
                waitingSince = waitingSince,
            )
        add(task, occurrence)
        return task.id
    }

    /** A movable fixed-time task of type Other at [time] on [on], with an optional [doneBy]. Returns its id. */
    @Suppress("LongParameterList")
    fun fixedChore(
        name: String,
        on: LocalDate,
        time: LocalTime,
        priority: Priority = Priority.NORMAL,
        energy: Int = 1,
        doneBy: LocalDate? = null,
    ): TaskId {
        val task =
            Task.create(
                id = TaskId(name),
                title = name,
                date = on,
                type = TaskType.OTHER,
                timeMode = TimeMode.FIXED_TIME,
                time = time,
                anchored = false,
                priority = priority,
                energy = Energy(energy),
                doneBy = doneBy,
                repeat = RepeatRule.None,
            )
        add(task, Occurrence(task.id, on, time))
        return task.id
    }

    /**
     * An Anchored task, open for the day, on [on]. It takes room but can never
     * be moved or moved aside, whatever its [priority] or [doneBy]. Returns its id.
     */
    fun anchored(
        name: String,
        on: LocalDate,
        energy: Int = 1,
        priority: Priority = Priority.LOW,
        doneBy: LocalDate? = null,
    ): TaskId {
        val task =
            Task.create(
                id = TaskId(name),
                title = name,
                date = on,
                type = TaskType.OTHER,
                anchored = true,
                priority = priority,
                energy = Energy(energy),
                doneBy = doneBy,
                repeat = RepeatRule.None,
            )
        add(task, Occurrence(task.id, on, null))
        return task.id
    }

    /** [count] Anchored tasks of energy 1 on [on], named after [prefix]. */
    fun anchoredTasks(
        prefix: String,
        on: LocalDate,
        count: Int,
    ): List<TaskId> = (1..count).map { anchored("$prefix-$it", on) }

    fun input(): PlanInput =
        PlanInput(
            now = now,
            tasks = tasks.toList(),
            occurrences = occurrences.toList(),
            limits = DayLimits(DayOfWeek.entries.associateWith { limitOverrides[it] ?: limit }),
            waking = settings.wakingHours,
            busy = busyBlocks.toList(),
            settings = settings,
        )

    fun occurrence(id: TaskId): Occurrence = occurrences.single { it.taskId == id }

    fun replan(): Replanned = Replanned(Planner.replan(input()).occurrences)

    /** The full result of [Planner.replan], including the moves. */
    fun result(): PlanResult = Planner.replan(input())

    /** The load of [date] once [replanned] is applied to this scenario's input. */
    fun loadAfter(
        replanned: Replanned,
        date: LocalDate,
    ): DayLoad = Planner.dayLoad(input().copy(occurrences = replanned.occurrences), date)

    private fun add(
        task: Task,
        occurrence: Occurrence,
    ) {
        tasks += task
        occurrences += occurrence
    }
}

/** The occurrences after [Planner.replan], looked up by task id. */
internal class Replanned(
    val occurrences: List<Occurrence>,
) {
    /**
     * The Planned occurrence of [id]. If the planner keeps an old copy with
     * status Moved next to the new Planned one, the Planned one is returned.
     */
    fun planned(id: TaskId): Occurrence =
        occurrences.singleOrNull { it.taskId == id && it.status == OccurrenceStatus.PLANNED }
            ?: error("Expected exactly one Planned occurrence of ${id.value} in $occurrences")

    /** Every occurrence of [id], whatever its status. */
    fun all(id: TaskId): List<Occurrence> = occurrences.filter { it.taskId == id }

    fun dateOf(id: TaskId): LocalDate = planned(id).date

    /** The one occurrence of a task that has exactly one, whatever its status. */
    fun only(id: TaskId): Occurrence =
        all(id).singleOrNull()
            ?: error("Expected exactly one occurrence of ${id.value} in $occurrences")

    /** Asserts that [original] is still Planned and exactly as it was: same day, time and move count. */
    fun assertUntouched(original: Occurrence) {
        assertEquals(original, planned(original.taskId), "${original.taskId.value} should not have moved")
    }
}
