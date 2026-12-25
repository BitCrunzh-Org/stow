package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.Action
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperActions
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperTaskAction
import app.stow.client.helper.HelperTaskActions
import app.stow.client.helper.HelperTaskPlace
import app.stow.client.helper.HelperTasksView
import app.stow.domain.Now
import app.stow.domain.helper.HelperAction
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_send_gone
import app.stow.ui.resources.helper_send_not_allowed
import app.stow.ui.resources.helper_send_refused
import kotlinx.coroutines.CoroutineScope
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource

/** A [task] as it was when the helper pressed Move, and the [day] and [time] chosen for it; null is its own time. */
internal data class MoveChoice(
    val task: HelperOpenedTask,
    val day: LocalDate?,
    val time: LocalTime? = null,
) {
    /** The task as it is in [plan] now; null when it has left it. */
    fun taskIn(
        plan: HelperPlan,
        now: Now,
    ): HelperOpenedTask? = HelperTasksView.opened(plan, task.task.id, task.repeatDate, now)

    /** Whether another day or time than the task had is chosen. */
    fun isMove(now: Now): Boolean = day != null && HelperTaskActions.move(task, day, time, now).isNotEmpty()
}

/**
 * The helper moves a task and undoes moves (slice 005 AC-24, AC-31). The sheet for a move stays open with what was
 * chosen until the server has moved the task, and an undo is sent from the task's history.
 */
@Stable
internal class HelperMoving(
    private val page: PageNow,
    scope: CoroutineScope,
    private val problems: PageProblems,
) {
    private val moves = SheetSender(page, scope)
    private val undos = SheetSender(page, scope)

    var choice by mutableStateOf<MoveChoice?>(null)
        private set
    val problem: StringResource? get() = moves.problem

    /** The move whose undo was sent last. */
    private var undone by mutableStateOf<Long?>(null)

    /** The sheet has been open from the opened task, until the focus is back on its Move button (AC-44). */
    var returnsFocus = false

    /** With [fromCard] it is opened from the task's card in Plan, which takes the focus back itself. */
    fun open(
        task: HelperOpenedTask,
        fromCard: Boolean = false,
    ) {
        close()
        leaveTask()
        returnsFocus = !fromCard
        choice = MoveChoice(task, (task.place as? HelperTaskPlace.InPlan)?.row?.date)
    }

    fun chooseDay(day: LocalDate) {
        moves.problem = null
        choice = choice?.copy(day = day)
    }

    fun chooseTime(time: LocalTime) {
        moves.problem = null
        choice = choice?.copy(time = time)
    }

    fun close() {
        moves.startOver()
        choice = null
    }

    fun confirm() {
        val shown = page.shown()
        val chosen = choice
        val day = chosen?.day
        if (shown == null || day == null) return
        val now = page.now()
        val task = chosen.taskIn(shown.plan, now)
        val mayMove = HelperActions.allows(HelperAction.MOVE_BY_HAND, shown.connection, task?.task)
        when {
            task == null -> {
                moves.problem = Res.string.helper_send_gone
            }

            !mayMove -> {
                moves.problem = Res.string.helper_send_not_allowed
            }

            day < now.date || HelperTaskAction.MOVE !in HelperTaskActions.allowed(task, shown.connection) -> {
                moves.problem = Res.string.helper_send_refused
            }

            else -> {
                val actions = HelperTaskActions.move(task, day, chosen.time, now)
                // It is there: only the answer that it was moved got lost.
                if (actions.isEmpty()) close() else moves.send(actions, sayLate(task)) { close() }
            }
        }
    }

    /** Undoes the move [id] of [task]. */
    fun undo(
        task: HelperOpenedTask,
        id: Long,
    ) {
        if (undos.send(listOf(Action.UndoMoves("", listOf(id))), sayLate(task)) {}) undone = id
    }

    /** Why the move [id] was not undone. */
    fun undoProblem(id: Long): StringResource? = undos.problem.takeIf { undone == id }

    /** Another task is open, or none. */
    fun leaveTask() = undos.startOver()

    private fun sayLate(task: HelperOpenedTask): (StringResource) -> Unit {
        val title = task.title
        return { problems.add(PageProblem(title, it)) }
    }
}
