package app.stow.server.actions

import app.stow.api.MoveDto
import app.stow.server.store.MoveRows
import app.stow.server.store.TaskStore
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection
import java.time.Clock
import kotlin.time.Instant

/**
 * Reads of an account's plan that write nothing: the push preview (AC-20) and
 * a task's move history (AC-21). Each runs in one read-only transaction and
 * only sees the account's own rows (AC-13).
 */
class PlanReads(
    private val database: Database,
    private val tasks: TaskStore,
    private val clock: Clock,
) {
    private val runs = PlanRuns(tasks)

    /** What pushing the rest of today would do now ([PlanRuns.previewPush]); empty before plan settings. */
    internal fun pushPreview(accountId: Long): PushPreview =
        read { runs.previewPush(accountId, now()) } ?: PushPreview(emptyList(), emptyList(), emptyList(), emptyList())

    /** Every move of [taskId], oldest first, or null when the account has no such task. */
    fun moves(
        accountId: Long,
        taskId: String,
    ): List<MoveDto>? =
        read {
            if (tasks.existsInTransaction(accountId, taskId)) MoveRows.ofTask(accountId, taskId) else null
        }

    private fun <T> read(block: () -> T): T {
        val isolation = Connection.TRANSACTION_REPEATABLE_READ
        return transaction(database, isolation, readOnly = true) { block() }
    }

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }
}
