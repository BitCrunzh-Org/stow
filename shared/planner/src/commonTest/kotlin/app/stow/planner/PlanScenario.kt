package app.stow.planner

import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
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
import app.stow.domain.UserSettings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.assertEquals

/**
 * A small scenario builder for planner tests (T-7 onward), so a test reads like
 * the spec's worked examples: "Wednesday holds 3 anchored tasks and Laundry".
 *
 * Every day has the same [limit]. Waking hours, times of day and the look-ahead
 * are the defaults from [UserSettings.DEFAULT] (08:00-22:00, 14 days).
 * Each task here repeats never, so a task has exactly one occurrence and the
 * occurrence can be found by its task id.
 */
internal class PlanScenario(
    private val now: Now,
    private val limit: DayLimit,
) {
    private val tasks = mutableListOf<Task>()
    private val occurrences = mutableListOf<Occurrence>()

    /**
     * A movable task of type Other, open for the day, planned on [on].
     * [name] is also its id. Returns the id.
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
        add(task, Occurrence(task.id, on, null, moveCount = moveCount, handPlaced = handPlaced))
        return task.id
    }

    /** A movable fixed-time task of type Other at [time] on [on]. Returns its id. */
    fun fixedChore(
        name: String,
        on: LocalDate,
        time: LocalTime,
        priority: Priority = Priority.NORMAL,
        energy: Int = 1,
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
                repeat = RepeatRule.None,
            )
        add(task, Occurrence(task.id, on, time))
        return task.id
    }

    /**
     * An Anchored task, open for the day, on [on]. It takes room but can never
     * be moved or moved aside, whatever its [priority]. Returns its id.
     */
    fun anchored(
        name: String,
        on: LocalDate,
        energy: Int = 1,
        priority: Priority = Priority.LOW,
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
            limits = DayLimits.everyDay(limit),
            waking = UserSettings.DEFAULT.wakingHours,
            busy = emptyList(),
            settings = UserSettings.DEFAULT,
        )

    fun occurrence(id: TaskId): Occurrence = occurrences.single { it.taskId == id }

    fun replan(): Replanned = Replanned(Planner.replan(input()).occurrences)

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
    private val occurrences: List<Occurrence>,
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

    /** Asserts that [original] is still Planned and exactly as it was: same day, time and move count. */
    fun assertUntouched(original: Occurrence) {
        assertEquals(original, planned(original.taskId), "${original.taskId.value} should not have moved")
    }
}
