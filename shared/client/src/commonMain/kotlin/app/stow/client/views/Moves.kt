package app.stow.client.views

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.AppViewDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.client.sync.ShownPlan
import app.stow.domain.OccurrenceStatus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.time.Instant

/** A string key per `MoveReasonDto`; the app turns it into plain words (AC-38). */
enum class MoveReasonKey {
    AUTOMATIC,
    PUSH,
    BY_HAND,
    UNDO,
    NEXT_REPEAT_ARRIVED,
    DONE_BY_PASSED,
    NEAR_NEXT_REPEAT,
    POSTPONED,
    MADE_ROOM_FOR,
}

/**
 * Why a move was made: its [key], the next day for Near next repeat, and the
 * shown title of the task room was made for (null when it is not in the plan).
 */
data class MoveWhy(
    val key: MoveReasonKey,
    val nextDate: LocalDate? = null,
    val madeRoomFor: String? = null,
)

/** The mark on a task the planner moved (AC-34): where it came from, why, and its Undo. */
data class MovedMark(
    val moveId: Long,
    val fromDate: LocalDate,
    val fromTime: LocalTime?,
    val why: MoveWhy,
    val undo: Action.UndoMoves,
)

/** One move in a task's history (AC-38). */
data class HistoryRow(
    val moveId: Long,
    val fromDate: LocalDate,
    val fromTime: LocalTime?,
    val to: MoveTargetDto,
    val why: MoveWhy,
    val actor: ActorDto,
    val undo: Action.UndoMoves,
    /** The nickname of the helper who made the move, as it was then; null for others or when not known. */
    val movedBy: String? = null,
)

/** The order of moves: when made, then id, so it is deterministic. */
internal object MoveOrder {
    val oldestFirst: Comparator<MoveDto> = oldestFirst({ it.madeAt }, { it.id })

    /** The same order for another type of move, such as the helper's. */
    fun <T> oldestFirst(
        madeAt: (T) -> Instant,
        id: (T) -> Long,
    ): Comparator<T> = compareBy<T> { madeAt(it) }.thenBy { id(it) }
}

/**
 * Moved marks and move history (plan 003 "views/Moves.kt"; spec 003 AC-34,
 * AC-38): pure, no I/O. Actions carry `clientActionId = ""`.
 */
object Moves {
    /**
     * The moved marks [view] shows, keyed by occurrence id; empty while that
     * view's Moved mark detail is off. A Planned occurrence is marked when its
     * task's latest move to a slot on the occurrence's date was the planner's.
     */
    fun marks(
        plan: ShownPlan,
        view: AppViewDto,
    ): Map<String, MovedMark> {
        if (!markOn(plan, view)) return emptyMap()
        return plan.occurrences
            .filter { it.status == OccurrenceStatus.PLANNED }
            .mapNotNull { occurrence -> markOf(occurrence, plan)?.let { occurrence.id to it } }
            .toMap()
    }

    /**
     * The moves of task [taskId], newest first: [serverMoves] from
     * `GET /api/tasks/{id}/moves` when online, the local copy's when null.
     */
    fun history(
        plan: ShownPlan,
        taskId: String,
        serverMoves: List<MoveDto>?,
    ): List<HistoryRow> =
        (serverMoves ?: plan.moves)
            .filter { it.taskId == taskId }
            .sortedWith(MoveOrder.oldestFirst.reversed())
            .map {
                HistoryRow(it.id, it.fromDate, it.fromTime, it.to, whyOf(it, plan), it.actor, undoOf(it), it.movedBy)
            }

    /** The mark of [occurrence] when its task's latest move to a slot on its date was the planner's. */
    private fun markOf(
        occurrence: OccurrenceDto,
        plan: ShownPlan,
    ): MovedMark? =
        plan.moves
            .filter { it.taskId == occurrence.taskId && (it.to as? MoveTargetDto.Slot)?.date == occurrence.date }
            .maxWithOrNull(MoveOrder.oldestFirst)
            ?.takeIf { it.actor == ActorDto.PLANNER }
            ?.let { MovedMark(it.id, it.fromDate, it.fromTime, whyOf(it, plan), undoOf(it)) }

    private fun markOn(
        plan: ShownPlan,
        view: AppViewDto,
    ): Boolean {
        val settings = plan.viewSettings ?: return false
        return when (view) {
            AppViewDto.NEXT -> settings.next.movedMark
            AppViewDto.TODAY -> settings.today.movedMark
            AppViewDto.WEEK -> settings.week.movedMark
        }
    }

    private fun undoOf(move: MoveDto): Action.UndoMoves = Action.UndoMoves("", listOf(move.id))

    private fun whyOf(
        move: MoveDto,
        plan: ShownPlan,
    ): MoveWhy =
        when (val reason = move.reason) {
            MoveReasonDto.Automatic -> {
                MoveWhy(MoveReasonKey.AUTOMATIC)
            }

            MoveReasonDto.Push -> {
                MoveWhy(MoveReasonKey.PUSH)
            }

            MoveReasonDto.ByHand -> {
                MoveWhy(MoveReasonKey.BY_HAND)
            }

            MoveReasonDto.Undo -> {
                MoveWhy(MoveReasonKey.UNDO)
            }

            MoveReasonDto.NextRepeatArrived -> {
                MoveWhy(MoveReasonKey.NEXT_REPEAT_ARRIVED)
            }

            MoveReasonDto.DoneByPassed -> {
                MoveWhy(MoveReasonKey.DONE_BY_PASSED)
            }

            MoveReasonDto.Postponed -> {
                MoveWhy(MoveReasonKey.POSTPONED)
            }

            is MoveReasonDto.NearNextRepeat -> {
                MoveWhy(MoveReasonKey.NEAR_NEXT_REPEAT, nextDate = reason.nextDate)
            }

            is MoveReasonDto.MadeRoomFor -> {
                val roomFor = plan.tasks.firstOrNull { it.id == reason.taskId }
                MoveWhy(MoveReasonKey.MADE_ROOM_FOR, madeRoomFor = roomFor?.title)
            }
        }
}
