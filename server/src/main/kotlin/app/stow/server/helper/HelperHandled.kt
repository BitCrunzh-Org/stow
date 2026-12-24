package app.stow.server.helper

import app.stow.api.OccurrenceDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HandledTaskDto
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.TaskStore
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Clock

/** Marks what a helper has in Attention Handled (spec 005 AC-23, AC-36). It changes nothing of the user's. */
class HelperHandled(
    private val database: Database,
    private val tasks: TaskStore,
    private val clock: Clock,
) {
    /**
     * Marks all that [request] names in one transaction, if the helper of
     * [connection] may see all of it now. What is not theirs to mark (unknown,
     * private, no longer waiting) is passed over without a word (AC-17).
     */
    fun mark(
        connection: HelperConnection,
        request: HandledRequest,
    ): HelperOwnResult = changingOwn(database, clock, connection, request::mayBeMarkedWith) { markAllowed(it, request) }

    private fun markAllowed(
        connection: HelperConnection,
        request: HandledRequest,
    ) {
        val userId = connection.userId
        val now = clock.now()
        val sharedIds =
            tasks
                .allInTransaction(userId)
                .filterNot { it.private }
                .map { it.id }
                .toSet()

        fun named(times: List<HandledTaskDto>): List<OccurrenceDto> {
            val ids = times.filter { it.taskId in sharedIds }.map { OccurrenceRows.idOf(it.taskId, it.repeatDate) }
            return OccurrenceRows.byIds(userId, ids)
        }

        HelperAlertRows.markHandled(connection.id, request.alerts, sharedIds, now)
        val waiting = named(request.waiting).filter { it.status == OccurrenceStatus.WAITING }
        HelperHandledRows.insert(connection.id, HandledKind.WAITING, waiting)
        val today = now.toLocalDateTime(storedZone(userId)).date
        val askAfterMoves = PlanSettingsRows.get(userId)?.askAfterMoves ?: 0
        val sliding = named(request.sliding).filter { it.keepsSliding(askAfterMoves, today) }
        HelperHandledRows.insert(connection.id, HandledKind.SLIDING, sliding)
    }
}

/** Whether [permissions] let the helper see all that the request names: a sliding task also as a question (AC-39). */
private fun HandledRequest.mayBeMarkedWith(permissions: Set<Permission>): Boolean {
    val seesHistory = Permission.SEE_HISTORY in permissions
    val seesSliding = seesHistory || Permission.ANSWER_SLIDING in permissions
    return listOf(
        Permission.SEE_PLAN in permissions,
        alerts.isEmpty() || Permission.GET_ALERTS in permissions,
        waiting.isEmpty() || seesHistory,
        sliding.isEmpty() || seesSliding,
    ).all { it }
}

/**
 * Whether this time of a task keeps sliding (AC-23): still to be done, [today]
 * or later, and moved as often as the user's setting says; never when that is 0.
 */
internal fun OccurrenceDto.keepsSliding(
    askAfterMoves: Int,
    today: LocalDate,
): Boolean = askAfterMoves > 0 && moveCount >= askAfterMoves && status == OccurrenceStatus.PLANNED && date >= today
