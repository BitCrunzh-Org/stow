package app.stow.ui.task

import app.stow.client.views.DayChip
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.pictogram.PictogramCategory

/** Test tags of the add and edit sheet (AC-36, AC-37, AC-48). */
object TaskFormTags {
    const val HEADING = "task-form-heading"
    const val TITLE = "task-form-title"
    const val ADD_TIME = "task-form-add-time"
    const val TIME = "task-form-time"
    const val CLEAR_TIME = "task-form-clear-time"
    const val MORE = "task-form-more"
    const val PREFERRED_TIME = "task-form-preferred-time"
    const val DURATION = "task-form-duration"
    const val ANCHORED = "task-form-anchored"
    const val PRIORITY = "task-form-priority"
    const val ENERGY = "task-form-energy"
    const val REST_AFTER = "task-form-rest-after"
    const val REPEAT = "task-form-repeat"
    const val CANCEL_NEAR_NEXT_REPEAT = "task-form-cancel-near-next-repeat"
    const val DONE_BY = "task-form-done-by"
    const val AUTO_MOVE = "task-form-auto-move"
    const val PRIVATE = "task-form-private"
    const val NOTE = "task-form-note"
    const val PICTOGRAM = "task-form-pictogram"
    const val PICTOGRAM_PICKER = "task-form-pictogram-picker"
    const val PICTOGRAM_SEARCH = "task-form-pictogram-search"
    const val PICTOGRAM_CLEAR = "task-form-pictogram-clear"
    const val SAVE = "task-form-save"
    const val CLOSE = "task-form-close"
    const val PROBLEM = "task-form-problem"
    const val SCOPE_QUESTION = "task-form-scope-question"
    const val ONLY_THIS_TIME = "task-form-only-this-time"
    const val ALL_LATER_TIMES = "task-form-all-later-times"
    const val UNANCHOR_QUESTION = "task-form-unanchor-question"
    const val UNANCHOR_YES = "task-form-unanchor-yes"
    const val UNANCHOR_NO = "task-form-unanchor-no"

    /** The "Påmindelse" choices of a task with a time, by their heading (spec 004 AC-2). */
    const val REMIND_BEFORE = "task-form-remind-before"

    /** The own reminder's time button of a task open for the day. */
    const val OWN_REMINDER = "task-form-own-reminder"

    /** The "Fjern påmindelse" button. */
    const val OWN_REMINDER_CLEAR = "task-form-own-reminder-clear"

    /** The alert when the task is late, by its heading (spec 005 AC-42). */
    const val ALERT_HELPER = "task-form-alert-helper"

    /** Why the alert is suggested. */
    const val ALERT_SUGGESTED = "task-form-alert-suggested"

    /** The If not done choices, by their heading. */
    const val IF_NOT_DONE = "task-form-if-not-done"

    /** The line that the helper is told nothing of a private task. */
    const val HELPER_PRIVATE = "task-form-helper-private"

    /** The line that the helper may not get alerts. */
    const val HELPER_NO_ALERTS = "task-form-helper-no-alerts"

    /** The "Delopgaver" section under More, by its heading (spec 006 AC-8). */
    const val SUBTASKS = "task-form-subtasks"

    /** The "Tilføj delopgave" field. */
    const val SUBTASK_NEW = "task-form-subtask-new"

    /** The button that adds the typed subtask. */
    const val SUBTASK_ADD = "task-form-subtask-add"

    /** "Gælder alle gange" on "Only this time". */
    const val SUBTASKS_ALL_TIMES = "task-form-subtasks-all-times"

    /** A title used before, offered while typing. */
    fun recent(title: String) = "task-form-recent-$title"

    fun day(chip: DayChip) = "task-form-day-${chip.name}"

    fun type(type: TaskType) = "task-form-type-${type.name}"

    fun priority(priority: Priority) = "task-form-priority-${priority.name}"

    fun energy(points: Int) = "task-form-energy-$points"

    fun repeat(kind: RepeatKind) = "task-form-repeat-${kind.name}"

    /** A pictogram to pick in the picker, by the name the task stores. */
    fun symbol(id: String) = "task-form-symbol-$id"

    /** A subtask's title field, by the subtask's id. */
    fun subtask(id: String) = "task-form-subtask-$id"

    /** A subtask's remove button, by the subtask's id. */
    fun subtaskRemove(id: String) = "task-form-subtask-remove-$id"

    /** A category choice of the pictogram picker. */
    fun symbolCategory(category: PictogramCategory) = "task-form-symbol-category-${category.name}"
}

/** The Repeats choices of *Tasks* "Task fields": none, daily, chosen weekdays, every N days, monthly, yearly. */
enum class RepeatKind { NONE, DAILY, WEEKDAYS, EVERY_N_DAYS, MONTHLY, YEARLY }
