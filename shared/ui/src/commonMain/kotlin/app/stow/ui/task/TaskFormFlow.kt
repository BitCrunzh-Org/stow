package app.stow.ui.task

import app.stow.api.Action
import app.stow.client.sync.ShownPlan
import app.stow.client.views.DayChip
import app.stow.client.views.FormProblem
import app.stow.client.views.FormSave
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.domain.Now
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * The add and edit sheet (AC-36, AC-37 Edit, AC-48). [form] is null while no sheet is open; [askScopeFor] is
 * the occurrence id while Edit asks "Only this time" or "This and all later times"; [dayChip] the chip shown
 * as chosen; [recentTitles] the titles used before that match what is typed; [timeShown] after "Add time"
 * (or when the form has a time); [moreShown] after "More"; [problems] why the last save was refused;
 * [askUnanchor] the question before "Only this time" moves an Anchored task; [focusTitle] puts the keyboard on
 * the title after Make smaller (spec 004 AC-18); [newSubtaskText] is the text in the "Tilføj delopgave" field
 * (spec 006 AC-8), empty in a new sheet.
 */
data class TaskFormState(
    val form: TaskForm? = null,
    val askScopeFor: String? = null,
    val dayChip: DayChip = DayChip.TODAY,
    val recentTitles: List<String> = emptyList(),
    val timeShown: Boolean = false,
    val moreShown: Boolean = false,
    val problems: Set<FormProblem> = emptySet(),
    val askUnanchor: FormSave.AskUnanchor? = null,
    val focusTitle: Boolean = false,
    val newSubtaskText: String = "",
)

/** The sheet's fields as the user changes them (AC-36); the screen's [TaskFormActions] report the same. */
interface TaskFormFields : SubtaskFields {
    fun title(text: String)

    fun pickTitle(title: String)

    fun dayChip(chip: DayChip)

    fun pickDay(date: LocalDate)

    /** A type icon: the type with its defaults. */
    fun type(type: TaskType)

    fun showTime()

    /** A picked [time] fixes the task at it; null makes it open for the day again. */
    fun time(time: LocalTime?)

    fun showMore()

    /** A field under More changed: [form] is the whole form with it. */
    fun change(form: TaskForm)
}

/** What the add and edit sheet reports (AC-36, AC-37, AC-48); [TaskFormFlow] does the work. */
interface TaskFormActions : TaskFormFields {
    /** The answer to the Edit question. */
    fun chooseScope(scope: FormScope)

    fun save()

    fun answerUnanchor(yes: Boolean)

    fun close()
}

/**
 * The add and edit sheet's state holder (AC-36, AC-37, AC-48) over T-14's [TaskForms] and [TaskForm]:
 * the forms and the actions a save sends come from there; this keeps what the sheet shows and sends the
 * actions to [enqueue] in order. [newTaskId] gives the id of each new task.
 */
class TaskFormFlow private constructor(
    private val core: FormCore,
    private val enqueue: suspend (Action) -> Action,
    private val newTaskId: () -> String,
) : TaskFormFields by FieldEdits(core) {
    constructor(
        plan: StateFlow<ShownPlan?>,
        now: () -> Now,
        enqueue: suspend (Action) -> Action,
        newTaskId: () -> String,
    ) : this(FormCore({ plan.value }, now), enqueue, newTaskId)

    val state: StateFlow<TaskFormState> = core.shown.asStateFlow()

    /** The plus button: an empty form on Today with the Other type's defaults. */
    fun openAdd() {
        core.smaller = false
        core.open(TaskForms.add(core.current(), core.now(), newTaskId()))
    }

    /** An empty calendar slot (AC-26): the add form on [day], fixed at [time]. */
    fun openAddAt(
        day: LocalDate,
        time: LocalTime,
    ) {
        val form = TaskForms.add(core.current(), core.now(), newTaskId())
        core.smaller = false
        core.open(form.copy(day = day, timeMode = TimeMode.FIXED_TIME, time = time))
    }

    /** Edit on [occurrenceId]: a repeating task first asks for the scope, any other opens its fields. */
    fun openEdit(occurrenceId: String) = edit(occurrenceId, smaller = false)

    /**
     * Make smaller (spec 004 AC-18): Edit on [occurrenceId] as [openEdit] does, opened with one energy point
     * less (never below 1) and the keyboard on the title. Nothing is sent until the user saves.
     */
    fun openSmaller(occurrenceId: String) = edit(occurrenceId, smaller = true)

    private fun edit(
        occurrenceId: String,
        smaller: Boolean,
    ) {
        val plan = core.current()
        core.smaller = smaller
        if (TaskForms.editAsks(plan, occurrenceId)) {
            core.shown.value = TaskFormState(askScopeFor = occurrenceId)
        } else {
            TaskForms.editSeries(plan, occurrenceId, core.now())?.let(core::open) ?: core.close()
        }
    }

    /** The answer to the Edit question: "Only this time" ([FormScope.ONCE]) or "This and all later times". */
    fun chooseScope(scope: FormScope) {
        val occurrenceId = core.shown.value.askScopeFor ?: return
        val form =
            when (scope) {
                FormScope.ONCE -> TaskForms.editOnce(core.current(), occurrenceId, core.now())
                else -> TaskForms.editSeries(core.current(), occurrenceId, core.now())
            }
        if (form == null) core.close() else core.open(form)
    }

    /**
     * Sends the form's actions and closes, or keeps the sheet open with why it cannot be saved. Text left in
     * the "Tilføj delopgave" field is saved as the last subtask when it could have been added (spec 006 AC-8).
     */
    suspend fun save() {
        val shown = core.shown.value
        val form = shown.form?.withPendingSubtask(shown.newSubtaskText) ?: return
        when (val result = form.save(core.current(), core.now())) {
            is FormSave.Send -> {
                core.close()
                result.actions.forEach { enqueue(it) }
            }

            is FormSave.Invalid -> {
                core.shown.value = core.shown.value.copy(problems = result.problems)
            }

            is FormSave.AskUnanchor -> {
                core.shown.value = core.shown.value.copy(askUnanchor = result)
            }
        }
    }

    /** The answer to the unanchor question: yes unanchors and moves the task, no sends only the other changes. */
    suspend fun answerUnanchor(yes: Boolean) {
        val ask = core.shown.value.askUnanchor ?: return
        core.close()
        ask.answer(yes).forEach { enqueue(it) }
    }

    /** Closes the sheet or the question; nothing is sent. */
    fun close() = core.close()
}

/** The shown sheet and the plan and time it works from, for [TaskFormFlow], the helper's form and [FieldEdits]. */
internal class FormCore(
    private val plan: () -> ShownPlan?,
    val now: () -> Now,
) {
    val shown = MutableStateFlow(TaskFormState())

    /** True while the form being opened is Make smaller's (spec 004 AC-18), also across the Edit question. */
    var smaller = false

    fun current(): ShownPlan = plan() ?: EMPTY_PLAN

    fun open(form: TaskForm) {
        val opened = if (smaller) form.copy(energy = (form.energy - 1).coerceAtLeast(LIGHTEST)) else form
        shown.value =
            TaskFormState(
                form = opened,
                dayChip = opened.dayChip(now()),
                timeShown = opened.time != null,
                focusTitle = smaller,
            )
        smaller = false
    }

    fun close() {
        smaller = false
        shown.value = TaskFormState()
    }

    /** The open form changed to [form]: the chosen chip follows it and the last save's problems go. */
    fun update(form: TaskForm) {
        shown.value = shown.value.copy(form = form, dayChip = form.dayChip(now()), problems = emptySet())
    }

    private companion object {
        /** Before the plan is loaded: no tasks. */
        val EMPTY_PLAN = ShownPlan(emptyList(), emptyList(), emptyList(), null)

        /** The lightest energy a task can have. */
        const val LIGHTEST = 1
    }
}

/** The field changes of the open form onto [core]; nothing happens while no form is open. */
internal class FieldEdits(
    private val core: FormCore,
) : TaskFormFields,
    SubtaskFields by SubtaskEdits(core) {
    override fun title(text: String) {
        val form = core.shown.value.form ?: return
        core.update(form.copy(title = text))
        if (form.scope == FormScope.ADD) {
            core.shown.value = core.shown.value.copy(recentTitles = TaskForms.recentTitles(core.current(), text))
        }
    }

    override fun pickTitle(title: String) {
        val form = core.shown.value.form ?: return
        core.update(form.copy(title = title))
        core.shown.value = core.shown.value.copy(recentTitles = emptyList())
    }

    override fun dayChip(chip: DayChip) = edit { it.withDayChip(chip, core.now()) }

    override fun pickDay(date: LocalDate) = edit { it.copy(day = date) }

    override fun type(type: TaskType) = edit { it.withType(type) }

    override fun showTime() {
        core.shown.value = core.shown.value.copy(timeShown = true)
    }

    override fun time(time: LocalTime?) {
        edit {
            if (time == null) {
                it.copy(timeMode = TimeMode.OPEN_FOR_DAY, time = null)
            } else {
                it.copy(timeMode = TimeMode.FIXED_TIME, time = time)
            }
        }
        core.shown.value = core.shown.value.copy(timeShown = time != null)
    }

    override fun showMore() {
        core.shown.value = core.shown.value.copy(moreShown = true)
    }

    override fun change(form: TaskForm) {
        if (core.shown.value.form != null) core.update(form)
    }

    private fun edit(change: (TaskForm) -> TaskForm) {
        core.shown.value.form
            ?.let { core.update(change(it)) }
    }
}
