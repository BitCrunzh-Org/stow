package app.stow.server.helper

import app.stow.api.Action
import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.helper.HelperActivityKind
import app.stow.server.actions.dayOf
import app.stow.server.store.MoveRows
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PushId
import app.stow.server.store.TaskStore

/** The part of [HelperActivityWatch] about pushing the day and undoing moves. */
internal class HelperMovesWatch(
    private val userId: Long,
    private val helperId: Long,
    private val tasks: TaskStore,
) {
    /** How many the push moved, private ones too; a push moves each at most once. None when nothing moved. */
    fun pushed(action: Action.PushRestOfToday): Outcome =
        {
            val moved = MoveRows.ofPush(userId, PushId(helperId, action.clientActionId)).size
            if (moved == 0) {
                emptyList()
            } else {
                listOf(HelperDid(HelperActivityKind.DAY_PUSHED, day = action.date, count = moved))
            }
        }

    fun undone(action: Action.UndoMoves): Outcome =
        when (val push = action.pushActionId) {
            null -> movesUndone(MoveRows.byIds(userId, action.moveIds))
            else -> pushUndone(MoveRows.ofPush(userId, PushId(helperId, push)))
        }

    /** One entry for each time of a task that is put back, however many of its moves are undone. */
    private fun movesUndone(moves: List<MoveDto>): Outcome {
        val titles = moves.map { it.taskId }.toSet().associateWith(::titleOf)
        val putBack = putBack(moves)
        return {
            putBack().map { (before, after) ->
                val title = before.overrides?.title ?: titles.getValue(before.taskId)
                HelperDid(HelperActivityKind.MOVE_UNDONE, title, after?.date)
            }
        }
    }

    /** One entry for the whole push, which names no task, as private ones may be among them. */
    private fun pushUndone(moves: List<MoveDto>): Outcome {
        val putBack = putBack(moves)
        return {
            val day = dayOf(userId, moves.first().madeAt)
            listOf(HelperDid(HelperActivityKind.PUSH_UNDONE, day = day, count = putBack().size))
        }
    }

    /** Asked after the undo: each time of a task in [moves] that it changed, as it was and as it is. */
    private fun putBack(moves: List<MoveDto>): () -> List<Pair<OccurrenceDto, OccurrenceDto?>> {
        val taskIds = moves.map { it.taskId }.toSet()
        val before = OccurrenceRows.all(userId).filter { it.taskId in taskIds }
        return {
            val after = OccurrenceRows.byIds(userId, before.map { it.id }).associateBy { it.id }
            before.map { it to after[it.id] }.filter { (was, now) -> was != now }
        }
    }

    private fun titleOf(taskId: String): String = checkNotNull(tasks.getInTransaction(userId, taskId)).title
}
