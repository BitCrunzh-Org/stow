package app.stow.ui.task

import app.stow.api.Action
import app.stow.api.TaskDto
import app.stow.client.sync.ShownPlan
import app.stow.client.views.NextTask
import app.stow.client.views.TodayModel
import app.stow.client.views.TodayRow
import app.stow.domain.Now
import app.stow.ui.next.NextProblem
import app.stow.ui.next.PostponeOutcome
import app.stow.ui.next.PostponeSheet
import app.stow.ui.next.Postponer
import app.stow.ui.next.SnoozeKeeper
import app.stow.ui.next.UndoOffer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalTime

/**
 * The task the sheet is open for (AC-37): [anchored] and [private] are the task's when the sheet opened;
 * [subtasks] the occurrence's subtasks with their ticks (spec 006 AC-9), read again after each tick;
 * [addedBy] the nickname of the helper who added the task, null for the user's own (spec 005 AC-41).
 */
data class TaskSheet(
    val row: TodayRow,
    val anchored: Boolean,
    val private: Boolean,
    val subtasks: List<SubtaskTick> = emptyList(),
    val addedBy: String? = null,
)

/**
 * What the task sheet shows (AC-37, AC-39): [sheet] is null while no task sheet is open; the Postpone sheet,
 * the Undo bar and a refused choice's [problem] are the Next view's; [askDone] while "Er hele opgaven færdig?"
 * shows (spec 006 AC-11).
 */
data class TaskSheetState(
    val sheet: TaskSheet? = null,
    val postpone: PostponeSheet? = null,
    val undo: UndoOffer? = null,
    val problem: NextProblem? = null,
    val askDone: Boolean = false,
)

/** The Postpone sheet opened from the task sheet; the choices follow the [Postponer] rules (AC-24). */
interface TaskSheetPostpone {
    fun openPostpone()

    fun closePostpone()

    suspend fun later(minutes: Int)

    suspend fun pickTime(time: LocalTime)

    suspend fun anotherDay()

    suspend fun skip()
}

/** The task sheet's changes to the task itself (AC-37); each sends nothing when the task is already so. */
interface TaskSheetChanges {
    suspend fun anchor()

    suspend fun unanchor()

    suspend fun makePrivate()

    suspend fun makeShared()

    suspend fun delete()
}

/**
 * The task sheet's state holder (plan 003 `task`; AC-37, AC-39) over the shown [plan] at [now]; actions go
 * to [enqueue] and Undo to [cancel]. Edit goes to [openEdit] with the occurrence and History to [openHistory]
 * with the task; both close the sheet. Only Done, Skip and Delete get the Undo bar. Nothing here moves an
 * Anchored task: the Postpone sheet follows the [Postponer] rules.
 */
class TaskSheetFlow private constructor(
    private val core: TaskSheetCore,
    private val openEdit: (String) -> Unit,
    private val openHistory: suspend (String) -> Unit,
) : TaskSheetPostpone by TaskSheetPostponeOf(core),
    TaskSheetChanges by TaskSheetChangesOf(core),
    TaskSheetSubtasks by TaskSheetSubtasksOf(core) {
    @Suppress("LongParameterList") // the API the tests pin: the views' flow parameters plus Edit and History
    constructor(
        plan: StateFlow<ShownPlan?>,
        now: () -> Now,
        enqueue: suspend (Action) -> Action,
        cancel: suspend (String) -> Boolean,
        snoozes: SnoozeKeeper,
        openEdit: (occurrenceId: String) -> Unit,
        openHistory: suspend (taskId: String) -> Unit,
    ) : this(TaskSheetCore(plan, now, enqueue, cancel, snoozes), openEdit, openHistory)

    val state: StateFlow<TaskSheetState> = core.shown.asStateFlow()

    /** Opens the sheet for a tapped [row]; nothing opens when that time of the task is not in the plan. */
    fun open(row: TodayRow) {
        val task =
            core.plan.value?.let { current ->
                current.occurrences
                    .firstOrNull { it.id == row.occurrenceId }
                    ?.let { occurrence -> current.tasks.firstOrNull { it.id == occurrence.taskId } }
            } ?: return
        val subtasks = SubtaskTicking.ticksOf(core.plan.value, row)
        val sheet = TaskSheet(row, task.anchored, task.private, subtasks, task.addedBy)
        core.shown.update { it.copy(sheet = sheet, postpone = null, problem = null, askDone = false) }
    }

    /**
     * Opens the sheet for the occurrence [occurrenceId] on any day of the shown plan, as a tap on its row would
     * (a tapped reminder; spec 004 AC-15). Returns whether it was in the plan; when not, nothing opens.
     */
    fun openOccurrence(occurrenceId: String): Boolean {
        val row = core.plan.value?.let { TodayModel.row(it, occurrenceId) } ?: return false
        open(row)
        return true
    }

    /** Closes the sheet; nothing is sent. */
    fun close() {
        core.shown.update { it.copy(sheet = null, askDone = false) }
    }

    /** Done on that time of the task, with Undo (AC-39). */
    suspend fun done() {
        core.lock.withLock {
            val row =
                core.shown.value.sheet
                    ?.row ?: return
            core.send(NextTask.done(row), held = true)
        }
    }

    /** Hands over to the edit sheet for that time of the task (AC-37). */
    fun edit() {
        val row =
            core.shown.value.sheet
                ?.row ?: return
        close()
        openEdit(row.occurrenceId)
    }

    /** Hands over to the task's move history (AC-38). */
    suspend fun history() {
        val row =
            core.shown.value.sheet
                ?.row ?: return
        close()
        openHistory(row.taskId)
    }

    /** Takes the offered action back while its hold lasts; the bar goes either way. */
    suspend fun undo() {
        core.lock.withLock {
            val offer = core.shown.value.undo ?: return
            core.cancel(offer.clientActionId)
            core.shown.update { it.copy(undo = null) }
        }
    }

    /** The Undo bar's time is over: it goes, and the action stays queued. */
    fun undoGone() {
        core.shown.update { it.copy(undo = null) }
    }
}

/** What the parts of [TaskSheetFlow] share; callers take turns through [lock]. */
internal class TaskSheetCore(
    val plan: StateFlow<ShownPlan?>,
    val now: () -> Now,
    val enqueue: suspend (Action) -> Action,
    val cancel: suspend (String) -> Boolean,
    snoozes: SnoozeKeeper,
) {
    val shown = MutableStateFlow(TaskSheetState())
    val lock = Mutex()
    val postponer = Postponer(plan, now, enqueue, snoozes)

    /** The open sheet's task as the plan shows it now; null without a sheet or when the task is gone. */
    fun openTask(): TaskDto? {
        val taskId =
            shown.value.sheet
                ?.row
                ?.taskId ?: return null
        return plan.value?.tasks?.firstOrNull { it.id == taskId }
    }

    /** Sends [action] and closes the sheets; a [held] action (Done, Skip, Delete) gets the Undo bar. */
    suspend fun send(
        action: Action,
        held: Boolean,
    ) {
        val queued = enqueue(action)
        val offer = if (held) UndoOffer(queued.clientActionId) else null
        shown.update {
            it.copy(sheet = null, postpone = null, undo = offer ?: it.undo, problem = null, askDone = false)
        }
    }
}

/** The Postpone sheet's choices for the open task, by the [Postponer] rules. */
internal class TaskSheetPostponeOf(
    private val core: TaskSheetCore,
) : TaskSheetPostpone {
    override fun openPostpone() {
        val row =
            core.shown.value.sheet
                ?.row ?: return
        val sheet = core.postponer.open(row) ?: return
        core.shown.update { it.copy(sheet = null, postpone = sheet, problem = null) }
    }

    override fun closePostpone() {
        core.shown.update { it.copy(postpone = null, problem = null) }
    }

    override suspend fun later(minutes: Int) = settle { later(it, minutes) }

    override suspend fun pickTime(time: LocalTime) = settle { pickTime(it, time) }

    override suspend fun anotherDay() = settle { anotherDay(it) }

    override suspend fun skip() = settle { skip(it) }

    private suspend fun settle(choose: suspend Postponer.(PostponeSheet?) -> PostponeOutcome) {
        core.lock.withLock {
            when (val outcome = core.postponer.choose(core.shown.value.postpone)) {
                PostponeOutcome.Ignored -> {
                    Unit
                }

                PostponeOutcome.TimePassed -> {
                    core.shown.update { it.copy(problem = NextProblem.TIME_PASSED) }
                }

                is PostponeOutcome.Made -> {
                    core.shown.update {
                        it.copy(sheet = null, postpone = null, undo = outcome.undo ?: it.undo, problem = null)
                    }
                }
            }
        }
    }
}

/** Anchor, Unanchor, Make private, Make shared and Delete on the open task. */
internal class TaskSheetChangesOf(
    private val core: TaskSheetCore,
) : TaskSheetChanges {
    override suspend fun anchor() {
        change { if (it.anchored) null else Action.EditTask("", it.copy(anchored = true)) }
    }

    override suspend fun unanchor() {
        change { if (it.anchored) Action.Unanchor("", it.id) else null }
    }

    override suspend fun makePrivate() {
        change { if (it.private) null else Action.EditTask("", it.copy(private = true)) }
    }

    override suspend fun makeShared() {
        change { if (it.private) Action.EditTask("", it.copy(private = false)) else null }
    }

    override suspend fun delete() {
        core.lock.withLock {
            val task = core.openTask() ?: return
            core.send(Action.DeleteTask("", task.id), held = true)
        }
    }

    /** Sends what [actionFor] gives for the open task, without Undo; null sends nothing. */
    private suspend fun change(actionFor: (TaskDto) -> Action?) {
        core.lock.withLock {
            val action = core.openTask()?.let(actionFor) ?: return
            core.send(action, held = false)
        }
    }
}
