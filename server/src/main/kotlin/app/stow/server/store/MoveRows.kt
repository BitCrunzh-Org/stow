package app.stow.server.store

import app.stow.api.ActorDto
import app.stow.api.EntityKind
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.server.db.Moves
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll

/** The push an account sent, by the client action id it chose. */
internal class PushId(
    val sentBy: Long,
    val clientActionId: String,
)

/**
 * The move history of one account (AC-17, AC-21). Every function must run
 * inside the caller's transaction and is scoped by account id. Every write is
 * logged in [ChangeLogRows] (AC-19).
 */
internal object MoveRows {
    /** Every move of [accountId], oldest first. */
    fun all(accountId: Long): List<MoveDto> =
        Moves
            .selectAll()
            .where { Moves.accountId eq accountId }
            .orderBy(Moves.id, SortOrder.ASC)
            .map { it.toMoveDto() }

    /** The moves of [accountId] among [ids], oldest first; ids the account does not have are left out. */
    fun byIds(
        accountId: Long,
        ids: List<Long>,
    ): List<MoveDto> =
        Moves
            .selectAll()
            .where { (Moves.accountId eq accountId) and (Moves.id inList ids) }
            .orderBy(Moves.id, SortOrder.ASC)
            .map { it.toMoveDto() }

    /** Every move of [accountId] made by [push], oldest first; none when that is no push of its sender. */
    fun ofPush(
        accountId: Long,
        push: PushId,
    ): List<MoveDto> =
        Moves
            .selectAll()
            .where {
                (Moves.accountId eq accountId) and (Moves.pushedBy eq push.sentBy) and
                    (Moves.pushActionId eq push.clientActionId)
            }.orderBy(Moves.id, SortOrder.ASC)
            .map { it.toMoveDto() }

    /**
     * Stores [moves], made by [push] if any, in order; their ids are ignored, the database gives new ones. Those
     * with the actor HELPER get the nickname [helperId] has now, whatever name is on them (spec 005 AC-41).
     */
    fun insert(
        accountId: Long,
        moves: List<MoveDto>,
        helperId: Long?,
        push: PushId? = null,
    ) {
        val helperName = helperId?.takeIf { moves.any(::isByHelper) }?.let(::storedNickname)
        val ids =
            moves.map { move ->
                Moves.insert {
                    it[Moves.accountId] = accountId
                    it[taskId] = move.taskId
                    it[fromDate] = move.fromDate
                    it[fromTime] = move.fromTime
                    it[toKind] = toKindOf(move.to)
                    it[toDate] = (move.to as? MoveTargetDto.Slot)?.date
                    it[toTime] = (move.to as? MoveTargetDto.Slot)?.time
                    it[reason] = reasonCodeOf(move.reason)
                    it[reasonDate] = (move.reason as? MoveReasonDto.NearNextRepeat)?.nextDate
                    it[reasonTaskId] = (move.reason as? MoveReasonDto.MadeRoomFor)?.taskId
                    it[actor] = move.actor.name
                    it[movedByName] = helperName.takeIf { isByHelper(move) }
                    it[madeAt] = move.madeAt
                    it[pushedBy] = push?.sentBy
                    it[pushActionId] = push?.clientActionId
                }[Moves.id]
            }
        val at = moves.firstOrNull()?.madeAt ?: return
        ChangeLogRows.record(accountId, EntityKind.MOVE, ids.map(Long::toString), deleted = false, at)
    }

    /** Every move of [taskId] of [accountId], across its occurrences, oldest first (AC-21). */
    fun ofTask(
        accountId: Long,
        taskId: String,
    ): List<MoveDto> =
        Moves
            .selectAll()
            .where { (Moves.accountId eq accountId) and (Moves.taskId eq taskId) }
            .orderBy(Moves.id, SortOrder.ASC)
            .map { it.toMoveDto() }

    /** The ids of the moves of [taskId], oldest first. */
    fun idsOfTask(
        accountId: Long,
        taskId: String,
    ): List<Long> =
        Moves
            .select(Moves.id)
            .where { (Moves.accountId eq accountId) and (Moves.taskId eq taskId) }
            .orderBy(Moves.id, SortOrder.ASC)
            .map { it[Moves.id] }

    private fun ResultRow.toMoveDto(): MoveDto =
        MoveDto(
            id = this[Moves.id],
            taskId = this[Moves.taskId],
            fromDate = this[Moves.fromDate],
            fromTime = this[Moves.fromTime],
            to =
                when (val kind = this[Moves.toKind]) {
                    SLOT -> MoveTargetDto.Slot(checkNotNull(this[Moves.toDate]), this[Moves.toTime])
                    WAITING -> MoveTargetDto.Waiting
                    CANCELLED -> MoveTargetDto.Cancelled
                    EXPIRED -> MoveTargetDto.Expired
                    else -> error("Unknown move target $kind")
                },
            reason = reasonOf(this),
            actor = ActorDto.valueOf(this[Moves.actor]),
            madeAt = this[Moves.madeAt],
            movedBy = this[Moves.movedByName],
        )

    private const val SLOT = "SLOT"
    private const val WAITING = "WAITING"
    private const val CANCELLED = "CANCELLED"
    private const val EXPIRED = "EXPIRED"
    private const val NEAR_NEXT_REPEAT = "NEAR_NEXT_REPEAT"
    private const val MADE_ROOM_FOR = "MADE_ROOM_FOR"

    /** The reasons that carry no value, by their stored code. */
    private val plainReasons: Map<String, MoveReasonDto> =
        mapOf(
            "AUTOMATIC" to MoveReasonDto.Automatic,
            "PUSH" to MoveReasonDto.Push,
            "BY_HAND" to MoveReasonDto.ByHand,
            "UNDO" to MoveReasonDto.Undo,
            "NEXT_REPEAT_ARRIVED" to MoveReasonDto.NextRepeatArrived,
            "DONE_BY_PASSED" to MoveReasonDto.DoneByPassed,
            "POSTPONED" to MoveReasonDto.Postponed,
        )

    private fun toKindOf(to: MoveTargetDto): String =
        when (to) {
            is MoveTargetDto.Slot -> SLOT
            MoveTargetDto.Waiting -> WAITING
            MoveTargetDto.Cancelled -> CANCELLED
            MoveTargetDto.Expired -> EXPIRED
        }

    private fun reasonCodeOf(reason: MoveReasonDto): String =
        when (reason) {
            is MoveReasonDto.NearNextRepeat -> NEAR_NEXT_REPEAT
            is MoveReasonDto.MadeRoomFor -> MADE_ROOM_FOR
            else -> plainReasons.entries.first { it.value == reason }.key
        }

    private fun reasonOf(row: ResultRow): MoveReasonDto =
        when (val code = row[Moves.reason]) {
            NEAR_NEXT_REPEAT -> MoveReasonDto.NearNextRepeat(checkNotNull(row[Moves.reasonDate]))
            MADE_ROOM_FOR -> MoveReasonDto.MadeRoomFor(checkNotNull(row[Moves.reasonTaskId]))
            else -> plainReasons[code] ?: error("Unknown move reason $code")
        }
}

private fun isByHelper(move: MoveDto): Boolean = move.actor == ActorDto.HELPER
