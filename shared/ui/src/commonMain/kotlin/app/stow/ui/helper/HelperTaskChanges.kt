package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperTaskDto
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.forTaskForm
import app.stow.client.helper.formOccurrenceId
import app.stow.client.sync.ShownPlan
import app.stow.client.views.FormSave
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.TaskForms
import app.stow.domain.helper.HelperAction
import app.stow.ui.newTaskId
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_form_cancel_near_follow
import app.stow.ui.resources.helper_form_title
import app.stow.ui.resources.helper_send_gone
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.task_form_helper_no_alerts_self
import app.stow.ui.task.FieldEdits
import app.stow.ui.task.FormCore
import app.stow.ui.task.TaskFormActions
import app.stow.ui.task.TaskFormFields
import app.stow.ui.task.TaskFormLook
import app.stow.ui.task.TaskFormState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.StringResource

/** The buttons of an opened task that open something in its place. */
internal enum class TaskButton { MOVE, EDIT, DELETE }

/** The task the helper is asked about before it is deleted. */
internal data class Deletion(
    val taskId: String,
    val title: String,
    val repeats: Boolean,
)

/**
 * The helper adds, edits and deletes tasks (slice 005 AC-27, AC-30): the phone's form over the helper's plan, and the
 * question before a task is deleted. One of the two is open at a time. It stays open with what was typed until the
 * server has done what it asks for ([onDone]), and [problem] says why that did not happen.
 */
@Stable
internal class HelperTaskChanges private constructor(
    private val core: FormCore,
    private val page: PageNow,
    scope: CoroutineScope,
    private val onDone: () -> Unit,
) : TaskFormActions,
    TaskFormFields by FieldEdits(core) {
    constructor(page: PageNow, scope: CoroutineScope, onDone: () -> Unit) :
        this(FormCore({ page.shown()?.plan?.forTaskForm() }, page.now), page, scope, onDone)

    val form: StateFlow<TaskFormState> = core.shown.asStateFlow()
    var look by mutableStateOf(LOOK)
        private set
    var deletion by mutableStateOf<Deletion?>(null)
        private set
    private val sender = SheetSender(page, scope)
    var problem: StringResource? by sender::problem
        private set

    /** The button that opened what was closed without being done, until the focus is back on it (AC-44). */
    var returnsTo: TaskButton? = null

    /** What was added last waits for the user to approve it (AC-13), until that has been said. */
    var isProposed by mutableStateOf(false)

    /** The task being edited, and the time of it that "only this time" means, if any. */
    private var asked: Pair<String, LocalDate?>? = null

    /** The form as it was when it opened. */
    private var opened: TaskForm? = null

    fun openAdd() {
        close()
        returnsTo = null
        openForm(TaskForms.add(core.current(), core.now(), newTaskId()), LOOK)
    }

    /** Edits [task]; one that repeats first asks whether only the time of [repeatDate], if it has one in the plan. */
    fun openEdit(
        task: HelperTaskDto,
        repeatDate: LocalDate?,
    ) {
        close()
        returnsTo = TaskButton.EDIT
        asked = task.id to repeatDate
        if (task.repeat != RepeatRuleDto.None && repeatDate != null) {
            core.shown.value = TaskFormState(askScopeFor = formOccurrenceId(task.id, repeatDate))
        } else {
            chooseScope(FormScope.SERIES)
        }
    }

    override fun chooseScope(scope: FormScope) {
        val (taskId, repeatDate) = asked ?: return
        val plan = core.current()
        if (scope == FormScope.ONCE && repeatDate != null) {
            // Another day or time is a move here, unlike in the form for the whole task.
            val look = LOOK.copy(dayAndTime = page.mayMove(taskId))
            openForm(TaskForms.editOnce(plan, formOccurrenceId(taskId, repeatDate), core.now()), look)
        } else {
            // A helper never unanchors a task (AC-32).
            val form = TaskForms.editTask(plan, taskId)
            openForm(form, LOOK.copy(anchored = form?.anchored == false))
        }
    }

    /** Opens [form]; closes when it is null, as its task has just left the plan. */
    private fun openForm(
        form: TaskForm?,
        look: TaskFormLook,
    ) {
        if (form == null) return close()
        this.look = look
        opened = form
        core.open(form)
    }

    fun askToDelete(
        taskId: String,
        title: String,
        repeats: Boolean,
    ) {
        close()
        returnsTo = TaskButton.DELETE
        deletion = Deletion(taskId, title, repeats)
    }

    override fun save() {
        // What is typed but not added is saved too, as on the phone. It keeps its id when this has to be sent again.
        addSubtask()
        val plan = core.current()
        val form = core.shown.value.form ?: return
        when (val result = form.onto(plan, opened, look).save(plan, core.now())) {
            is FormSave.Invalid -> {
                problem = null
                core.shown.value = core.shown.value.copy(problems = result.problems)
            }

            // It has become Anchored since the form opened.
            is FormSave.AskUnanchor -> {
                problem = Res.string.helper_send_not_allowed
            }

            is FormSave.Send -> {
                val moves = result.actions.any { it is Action.MoveByHand }
                when {
                    form.isGoneFrom(plan) -> problem = Res.string.helper_send_gone
                    moves && !page.mayMove(form.taskId) -> problem = Res.string.helper_send_not_allowed
                    result.actions.isEmpty() -> closeAsDone()
                    else -> send(result.actions)
                }
            }
        }
    }

    /** Never asked: see [save]. */
    override fun answerUnanchor(yes: Boolean) = Unit

    /** Closes what is open; nothing more is sent. */
    override fun close() {
        sender.startOver()
        asked = null
        opened = null
        deletion = null
        isProposed = false
        core.close()
    }

    private fun closeAsDone() {
        close()
        returnsTo = null
        onDone()
    }

    /** Sends [actions] for what is open, unless some are on their way, and closes it when they are done. */
    fun send(actions: List<Action>) {
        sender.send(actions) { result ->
            closeAsDone()
            isProposed = result == HelperSendResult.Proposed
        }
    }

    private companion object {
        val LOOK =
            TaskFormLook(
                private = false,
                titleLabel = Res.string.helper_form_title,
                cancelNearFollow = Res.string.helper_form_cancel_near_follow,
                noAlerts = Res.string.task_form_helper_no_alerts_self,
            )
    }
}

/** Whether the task, or the one time of it the form is for, has left [plan]. */
private fun TaskForm.isGoneFrom(plan: ShownPlan): Boolean =
    when (scope) {
        FormScope.ADD -> false
        FormScope.SERIES -> plan.tasks.none { it.id == taskId }
        FormScope.ONCE -> plan.occurrences.none { it.taskId == taskId && it.repeatDate == repeatDate }
    }

/** Whether the helper may move [taskId] by hand now. */
private fun PageNow.mayMove(taskId: String): Boolean {
    val shown = shown() ?: return false
    val task = shown.plan.tasks.find { it.id == taskId }
    return HelperActions.allows(HelperAction.MOVE_BY_HAND, shown.connection, task)
}

/** The form with what the helper has not chosen in it, since it was [opened], as it is in [plan] now. */
private fun TaskForm.onto(
    plan: ShownPlan,
    opened: TaskForm?,
    look: TaskFormLook,
): TaskForm {
    val task = plan.tasks.find { it.id == taskId } ?: return this
    val subtasks = if (subtasks == opened?.subtasks) task.subtasks else subtasks
    return when (scope) {
        // A new task that is there already: only the answer that it was added got lost.
        FormScope.ADD, FormScope.SERIES -> {
            val anchored = task.anchored || (look.anchored && anchored)
            copy(scope = FormScope.SERIES, anchored = anchored, subtasks = subtasks)
        }

        FormScope.ONCE -> {
            val now = plan.occurrences.find { it.taskId == taskId && it.repeatDate == repeatDate }
            val isMoved = day != opened?.day || time != opened?.time
            val placed = if (now == null || isMoved) this else copy(day = now.date, time = now.time)
            placed.copy(subtasks = subtasks)
        }
    }
}
