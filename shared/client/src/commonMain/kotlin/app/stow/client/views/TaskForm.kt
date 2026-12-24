package app.stow.client.views

import app.stow.api.Action
import app.stow.api.CancelNearNextRepeatDto
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
import app.stow.api.toDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.IfNotDone
import app.stow.domain.Now
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.domain.RemindBefore
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.TypeDefaults
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus

/** What a task form saves to: a new task, the whole series, or only this one time (AC-36, AC-37, AC-48). */
enum class FormScope { ADD, SERIES, ONCE }

/** The day chips of the add sheet (AC-36). */
enum class DayChip { TODAY, TOMORROW, PICK }

/** Why a form cannot be saved; keys for the app's strings. */
enum class FormProblem { TITLE_MISSING, TITLE_TOO_LONG, DAY_MISSING, NOTE_TOO_LONG }

/** The result of saving a form. */
sealed class FormSave {
    /** Send these actions (none when nothing changed). */
    data class Send(
        val actions: List<Action>,
    ) : FormSave()

    /** The form has [problems] and nothing is sent. */
    data class Invalid(
        val problems: Set<FormProblem>,
    ) : FormSave()

    /**
     * "Only this time" moves an Anchored task: first ask whether to unanchor
     * it. [title] is the title the task shows; [edit] is the change for this
     * time (if any), [move] the move that needs the task unanchored;
     * [subtasks] the subtask change for the whole task (if any), sent with
     * either answer since it moves nothing (spec 006 AC-8).
     */
    data class AskUnanchor(
        val taskId: String,
        val title: String,
        val edit: Action.EditOccurrence?,
        val move: Action.MoveByHand,
        val subtasks: Action.EditTask? = null,
    ) : FormSave() {
        /** The actions to send: with [unanchor] the task is unanchored and moved, else only the changes are sent. */
        fun answer(unanchor: Boolean): List<Action> =
            if (unanchor) {
                listOfNotNull(edit, subtasks) + Action.Unanchor("", taskId) + move
            } else {
                listOfNotNull(edit, subtasks)
            }
    }
}

/**
 * The fields of the add and edit sheets (plan 003 "views/TaskForm.kt").
 * [preferredTime] null means "taken from the time" as in `Task.create`;
 * [day] null means "Pick a day" was tapped and no day picked yet;
 * [repeatDate] is set for [FormScope.ONCE] only; [pictogram] is the
 * Mulberry name of the task's picture (AC-52), saved with ADD and SERIES;
 * [subtasks] is the task's ordered list (spec 006 AC-8), saved for the whole
 * task in every scope; [remindBefore] is when a task with a fixed time
 * reminds and [ownReminder] the own reminder of a task open for the day
 * (spec 004 AC-1, AC-2). [alertHelperAfterMinutes] is how long after its time the
 * helper is told, null for off, and [ifNotDone] what happens when the task is not
 * done; [helperFields] says when they show (spec 005 AC-42).
 */
@Suppress("LongParameterList") // one property per task field the sheet shows
data class TaskForm(
    val scope: FormScope,
    val taskId: String,
    val repeatDate: LocalDate?,
    val title: String,
    val day: LocalDate?,
    val type: TaskType,
    val timeMode: TimeMode,
    val time: LocalTime?,
    val preferredTime: PreferredTime?,
    val durationMinutes: Int,
    val anchored: Boolean,
    val priority: Priority,
    val energy: Int,
    val restAfterMinutes: Int,
    val repeat: RepeatRuleDto,
    val cancelNearNextRepeat: CancelNearNextRepeatDto,
    val doneBy: LocalDate?,
    val autoMoveOff: Boolean,
    val private: Boolean,
    val note: String,
    val pictogram: String? = null,
    val subtasks: List<SubtaskDto> = emptyList(),
    val remindBefore: RemindBefore = RemindBefore.AT_TIME,
    val ownReminder: LocalTime? = null,
    val alertHelperAfterMinutes: Int? = null,
    val ifNotDone: IfNotDone = IfNotDone.NOTHING,
) {
    /**
     * The form with [type] and its defaults; the time is dropped when the type is open for the day. An If not done
     * that is not the default of the type before was chosen, so it stays (spec 005 AC-42).
     */
    fun withType(type: TaskType): TaskForm {
        val defaults = TypeDefaults.of(type)
        return copy(
            type = type,
            anchored = defaults.anchored,
            energy = defaults.energy.value,
            timeMode = defaults.timeMode,
            repeat = defaults.repeat.toDto(),
            time = if (defaults.timeMode == TimeMode.OPEN_FOR_DAY) null else time,
            ifNotDone = if (ifNotDone == TypeDefaults.of(this.type).ifNotDone) defaults.ifNotDone else ifNotDone,
        )
    }

    /** The form after tapping [chip]; "Pick a day" clears the day until one is picked. */
    fun withDayChip(
        chip: DayChip,
        now: Now,
    ): TaskForm =
        when (chip) {
            DayChip.TODAY -> copy(day = now.date)
            DayChip.TOMORROW -> copy(day = now.date.plus(1, DateTimeUnit.DAY))
            DayChip.PICK -> copy(day = null)
        }

    /** The chip that shows as chosen for [day]. */
    fun dayChip(now: Now): DayChip =
        when (day) {
            now.date -> DayChip.TODAY
            now.date.plus(1, DateTimeUnit.DAY) -> DayChip.TOMORROW
            else -> DayChip.PICK
        }

    /** What keeps the form from being saved, by the server's `AddTask` limits; empty when it can be saved. */
    fun problems(): Set<FormProblem> =
        buildSet {
            titleProblem(savedTitle)?.let(::add)
            if (day == null) add(FormProblem.DAY_MISSING)
            if (savedNote?.let(::fitsText) == false) add(FormProblem.NOTE_TOO_LONG)
        }

    /** The actions saving the form sends, or why it cannot be saved. [plan] is the shown plan at [now]. */
    @Suppress("UnusedParameter") // part of the sheet API the tests pin; no save rule depends on the time yet
    fun save(
        plan: ShownPlan,
        now: Now,
    ): FormSave {
        val problems = problems()
        if (problems.isNotEmpty()) return FormSave.Invalid(problems)
        return when (scope) {
            FormScope.ADD -> TaskFormSaves.add(this, plan)
            FormScope.SERIES -> TaskFormSaves.series(this, plan)
            FormScope.ONCE -> TaskFormSaves.once(this, plan)
        }
    }

    /** The title as saved: without surrounding spaces. */
    internal val savedTitle: String get() = title.trim()

    /** The note as saved: none when blank. */
    internal val savedNote: String? get() = note.takeIf { it.isNotBlank() }
}

/** What is wrong with [title] as it would be saved, without surrounding spaces; null when it can be. */
fun titleProblem(title: String): FormProblem? =
    when {
        title.isEmpty() -> FormProblem.TITLE_MISSING
        !fitsText(title) -> FormProblem.TITLE_TOO_LONG
        else -> null
    }

/** The most UTF-8 bytes the server keeps in a title or note. */
private const val MAX_TEXT_BYTES = 65_535

private fun fitsText(text: String): Boolean = text.encodeToByteArray().size <= MAX_TEXT_BYTES
