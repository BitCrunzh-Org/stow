package app.stow.server.helper

import app.stow.api.OccurrenceDto
import app.stow.api.helper.HandledTaskDto
import app.stow.domain.OccurrenceStatus
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.HelperHandledTable
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insertIgnore
import org.jetbrains.exposed.v1.jdbc.select

/** Why a task is in Attention besides an alert. The names are stored. */
internal enum class HandledKind { WAITING, SLIDING }

/** One time of a task that the helper has marked Handled as [kind]. */
internal data class Handled(
    val kind: HandledKind,
    val time: HandledTaskDto,
)

internal val OccurrenceDto.named: HandledTaskDto
    get() = HandledTaskDto(taskId, repeatDate)

/** The waiting and sliding tasks marked Handled (AC-23), inside the caller's transaction. */
internal object HelperHandledRows {
    /** What is marked in the connection of [userId] and [helperId] there is now. */
    fun between(
        userId: Long,
        helperId: Long,
    ): Set<Handled> =
        HelperHandledTable
            .join(HelperConnectionsTable, JoinType.INNER, HelperHandledTable.connectionId, HelperConnectionsTable.id)
            .select(HelperHandledTable.columns)
            .where { (HelperConnectionsTable.accountId eq userId) and (HelperConnectionsTable.helperId eq helperId) }
            .map {
                Handled(
                    HandledKind.valueOf(it[HelperHandledTable.kind]),
                    HandledTaskDto(it[HelperHandledTable.taskId], it[HelperHandledTable.repeatDate]),
                )
            }.toSet()

    /** Marks [occurrences] as [kind]; one that is marked already stays so. */
    fun insert(
        connectionId: Long,
        kind: HandledKind,
        occurrences: List<OccurrenceDto>,
    ) {
        occurrences.forEach { occurrence ->
            HelperHandledTable.insertIgnore {
                it[HelperHandledTable.connectionId] = connectionId
                it[HelperHandledTable.kind] = kind.name
                it[taskId] = occurrence.taskId
                it[repeatDate] = occurrence.repeatDate
            }
        }
    }

    /**
     * Unmarks every waiting one that no longer waits in [occurrences], which are all the user has, so that it is
     * not Handled if it goes to the waiting list anew.
     */
    fun forgetNoLongerWaiting(
        connectionId: Long,
        occurrences: List<OccurrenceDto>,
    ) {
        val waiting = occurrences.filter { it.status == OccurrenceStatus.WAITING }.map { it.named }.toSet()
        HelperHandledTable
            .select(HelperHandledTable.taskId, HelperHandledTable.repeatDate)
            .where {
                (HelperHandledTable.connectionId eq connectionId) and
                    (HelperHandledTable.kind eq HandledKind.WAITING.name)
            }.map { HandledTaskDto(it[HelperHandledTable.taskId], it[HelperHandledTable.repeatDate]) }
            .filter { it !in waiting }
            .forEach { gone ->
                HelperHandledTable.deleteWhere {
                    (HelperHandledTable.connectionId eq connectionId) and
                        (kind eq HandledKind.WAITING.name) and
                        (taskId eq gone.taskId) and
                        (repeatDate eq gone.repeatDate)
                }
            }
    }
}
