package app.stow.client.views

import app.stow.api.Action
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.Now
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.domain.TimeMode

/**
 * Entry points of the add and edit sheets and the task sheet toggles
 * (spec 003 AC-36, AC-37, AC-48; plan 003 "views/TaskForm.kt"). Actions carry
 * `clientActionId = ""`; the queue gives the real id.
 */
object TaskForms {
    private const val DEFAULT_DURATION_MINUTES = 30
    private const val MAX_RECENT_TITLES = 5

    /** A new form with id [newTaskId]: empty title, today, the Other type's defaults (AC-36). */
    @Suppress("UnusedParameter") // part of the sheet API the tests pin; a new form takes nothing from the plan
    fun add(
        plan: ShownPlan,
        now: Now,
        newTaskId: String,
    ): TaskForm =
        TaskForm(
            scope = FormScope.ADD,
            taskId = newTaskId,
            repeatDate = null,
            title = "",
            day = now.date,
            type = TaskType.OTHER,
            timeMode = TimeMode.OPEN_FOR_DAY,
            time = null,
            preferredTime = null,
            durationMinutes = DEFAULT_DURATION_MINUTES,
            anchored = false,
            priority = Priority.NORMAL,
            energy = 1,
            restAfterMinutes = 0,
            repeat = RepeatRuleDto.None,
            cancelNearNextRepeat = CancelNearNextRepeatDto.FollowUser,
            doneBy = null,
            autoMoveOff = false,
            private = false,
            note = "",
        ).withType(TaskType.OTHER)

    /**
     * Titles used before that start with [typed] (ignoring case): each once,
     * from the task with the latest date first, at most 5, without the exact
     * typed text; none while nothing is typed (AC-36).
     */
    fun recentTitles(
        plan: ShownPlan,
        typed: String,
    ): List<String> {
        val prefix = typed.trimStart()
        if (prefix.isBlank()) return emptyList()
        return plan.tasks
            .sortedByDescending { it.date }
            .map { it.title }
            .distinctBy { it.lowercase() }
            .filter { it.startsWith(prefix, ignoreCase = true) && !it.equals(prefix, ignoreCase = true) }
            .take(MAX_RECENT_TITLES)
    }

    /** Whether Edit first asks "Only this time" or "This and all later times": the task repeats (AC-37). */
    fun editAsks(
        plan: ShownPlan,
        occurrenceId: String,
    ): Boolean = find(plan, occurrenceId)?.second?.repeat?.let { it != RepeatRuleDto.None } ?: false

    /** The series form for the task of [occurrenceId] (scope SERIES), or null when it is not in the plan. */
    @Suppress("UnusedParameter") // part of the sheet API the tests pin, like editOnce
    fun editSeries(
        plan: ShownPlan,
        occurrenceId: String,
        now: Now,
    ): TaskForm? = find(plan, occurrenceId)?.let { (_, task) -> formOf(task, FormScope.SERIES) }

    /** The series form for [taskId], also for a task without a time in the plan; null when it is not in the plan. */
    fun editTask(
        plan: ShownPlan,
        taskId: String,
    ): TaskForm? = plan.tasks.find { it.id == taskId }?.let { formOf(it, FormScope.SERIES) }

    /**
     * The "Only this time" form (scope ONCE): the values this time shows (its
     * changes, else the series), its day and time; null when it is not in the plan.
     */
    @Suppress("UnusedParameter") // part of the sheet API the tests pin, like editSeries
    fun editOnce(
        plan: ShownPlan,
        occurrenceId: String,
        now: Now,
    ): TaskForm? {
        val (occurrence, task) = find(plan, occurrenceId) ?: return null
        val overrides = occurrence.overrides
        return formOf(task, FormScope.ONCE).copy(
            repeatDate = occurrence.repeatDate,
            title = overrides?.title ?: task.title,
            energy = overrides?.energy ?: task.energy,
            durationMinutes = overrides?.durationMinutes ?: task.durationMinutes,
            note = overrides?.note ?: task.note.orEmpty(),
            day = occurrence.date,
            time = occurrence.time,
            ownReminder = overrides?.ownReminder ?: task.ownReminder,
        )
    }

    /** Anchor (`EditTask` with Anchored on) or Unanchor (`Unanchor`); null for a task not in the plan (AC-37). */
    fun anchorToggle(
        plan: ShownPlan,
        taskId: String,
    ): Action? {
        val task = plan.tasks.find { it.id == taskId } ?: return null
        return if (task.anchored) Action.Unanchor("", task.id) else Action.EditTask("", task.copy(anchored = true))
    }

    /** Make private or Make shared (`EditTask`); null for a task not in the plan (AC-37). */
    fun privateToggle(
        plan: ShownPlan,
        taskId: String,
    ): Action? {
        val task = plan.tasks.find { it.id == taskId } ?: return null
        return Action.EditTask("", task.copy(private = !task.private))
    }

    private fun find(
        plan: ShownPlan,
        occurrenceId: String,
    ): Pair<OccurrenceDto, TaskDto>? {
        val occurrence = plan.occurrences.find { it.id == occurrenceId } ?: return null
        return plan.tasks.find { it.id == occurrence.taskId }?.let { occurrence to it }
    }

    private fun formOf(
        task: TaskDto,
        scope: FormScope,
    ): TaskForm =
        TaskForm(
            scope = scope,
            taskId = task.id,
            repeatDate = null,
            title = task.title,
            day = task.date,
            type = task.type,
            timeMode = task.timeMode,
            time = task.time,
            preferredTime = task.preferredTime,
            durationMinutes = task.durationMinutes,
            anchored = task.anchored,
            priority = task.priority,
            energy = task.energy,
            restAfterMinutes = task.restAfterMinutes,
            repeat = task.repeat,
            cancelNearNextRepeat = task.cancelNearNextRepeat,
            doneBy = task.doneBy,
            autoMoveOff = task.autoMoveOff,
            private = task.private,
            note = task.note.orEmpty(),
            pictogram = task.pictogram,
            subtasks = task.subtasks,
            remindBefore = task.remindBefore,
            ownReminder = task.ownReminder,
            alertHelperAfterMinutes = task.alertHelperAfterMinutes,
            ifNotDone = task.ifNotDone,
        )
}
