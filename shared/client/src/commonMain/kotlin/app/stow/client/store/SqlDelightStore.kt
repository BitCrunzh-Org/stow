package app.stow.client.store

import app.cash.sqldelight.db.SqlDriver
import app.stow.api.Action
import app.stow.api.ChangeFeed
import app.stow.api.EntityKind
import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.ViewSettingsDto
import app.stow.client.store.db.StowDatabase
import app.stow.client.store.db.StowQueries
import kotlinx.datetime.LocalDate
import kotlin.time.Instant

/**
 * [LocalStore] on SQLDelight. The server copy keeps each DTO as [StowJson]
 * text. The driver must have the schema made (see [DriverFactory]). Nothing
 * here logs: task text never goes to logs (design §8).
 */
@Suppress("TooManyFunctions") // implements LocalStore
class SqlDelightStore(
    driver: SqlDriver,
) : LocalStore {
    private val queries: StowQueries = StowDatabase(driver).stowQueries

    override suspend fun serverCopy(): ServerCopy =
        queries.transactionWithResult {
            ServerCopy(
                tasks = queries.allTasks().executeAsList().map { decode<TaskDto>(it) },
                occurrences = queries.allOccurrences().executeAsList().map { decode<OccurrenceDto>(it) },
                moves = queries.allMoves().executeAsList().map { decode<MoveDto>(it) },
                settings = queries.planSettings().executeAsOneOrNull()?.let { decode<PlanSettingsDto>(it) },
                viewSettings = queries.viewSettings().executeAsOneOrNull()?.let { decode<ViewSettingsDto>(it) },
            )
        }

    override suspend fun syncState(): SyncState {
        val row = queries.syncState().executeAsOneOrNull() ?: return SyncState(null, null, null)
        return SyncState(
            cursor = row.feed_cursor,
            lastPullAt = row.last_pull_at?.let { Instant.parse(it) },
            accountEmail = row.account_email,
        )
    }

    override suspend fun applyFeed(
        feed: ChangeFeed,
        kind: FeedKind,
        pulledAt: Instant,
    ) {
        queries.transaction {
            if (kind == FeedKind.SNAPSHOT) {
                queries.deleteAllTasks()
                queries.deleteAllOccurrences()
                queries.deleteAllMoves()
                queries.deletePlanSettings()
                queries.deleteViewSettings()
            }
            feed.tasks.forEach { queries.putTask(it.id, StowJson.encodeToString(it)) }
            feed.occurrences.forEach { queries.putOccurrence(it.id, StowJson.encodeToString(it)) }
            feed.moves.forEach { queries.putMove(it.id, StowJson.encodeToString(it)) }
            feed.settings?.let { queries.putPlanSettings(StowJson.encodeToString(it)) }
            feed.viewSettings?.let { queries.putViewSettings(StowJson.encodeToString(it)) }
            if (kind == FeedKind.CHANGES) applyTombstones(feed)
            queries.deleteAllApplied()
            queries.setPulled(feed.cursor, pulledAt.toString())
        }
    }

    private fun applyTombstones(feed: ChangeFeed) {
        feed.tombstones.forEach { tombstone ->
            when (tombstone.kind) {
                EntityKind.TASK -> queries.deleteTask(tombstone.id)

                EntityKind.OCCURRENCE -> queries.deleteOccurrence(tombstone.id)

                // Move ids are numbers sent as text; one that is not a number names nothing stored.
                EntityKind.MOVE -> tombstone.id.toLongOrNull()?.let { queries.deleteMove(it) }

                // Always the plan settings: view settings are never deleted, so they get no tombstone (T-36).
                EntityKind.SETTINGS -> queries.deletePlanSettings()
            }
        }
    }

    override suspend fun setAccountEmail(email: String) {
        queries.setAccountEmail(email)
    }

    override suspend fun addPending(
        action: Action,
        notBefore: Instant,
        madeAt: Instant,
    ) {
        queries.addPending(
            action.clientActionId,
            StowJson.encodeToString(action),
            notBefore.toString(),
            madeAt.toString(),
        )
    }

    override suspend fun pendingActions(): List<PendingAction> = queries.pendingActions(::pendingAction).executeAsList()

    override suspend fun deletePending(clientActionId: String) {
        queries.deletePending(clientActionId)
    }

    override suspend fun markApplied(clientActionId: String) {
        queries.markApplied(clientActionId)
    }

    override suspend fun appliedActions(): List<PendingAction> = queries.appliedActions(::pendingAction).executeAsList()

    override suspend fun recordAttempt(
        clientActionId: String,
        nextTry: Instant,
    ) {
        queries.recordAttempt(nextTry.toString(), clientActionId)
    }

    override suspend fun rejectPending(
        clientActionId: String,
        reason: RejectReason,
        actionKind: ActionKind,
        taskId: String?,
        taskTitle: String?,
    ) {
        queries.transaction {
            if (queries.countPending(clientActionId).executeAsOne() > 0) {
                queries.addNotice(reason.name, actionKind.name, taskId, taskTitle)
                queries.deletePending(clientActionId)
            }
        }
    }

    override suspend fun addNotice(
        reason: RejectReason,
        actionKind: ActionKind,
        taskId: String?,
        taskTitle: String?,
    ): Long =
        queries.transactionWithResult {
            queries.addNotice(reason.name, actionKind.name, taskId, taskTitle)
            queries.lastNoticeId().executeAsOne()
        }

    override suspend fun notices(): List<Notice> =
        queries.notices().executeAsList().map {
            Notice(
                id = it.id,
                reason = RejectReason.valueOf(it.reason),
                actionKind = ActionKind.valueOf(it.action_kind),
                taskId = it.task_id,
                taskTitle = it.task_title,
            )
        }

    override suspend fun dismissNotice(id: Long) {
        queries.dismissNotice(id)
    }

    override suspend fun snooze(
        taskId: String,
        repeatDate: LocalDate,
        until: Instant,
    ) {
        queries.putSnooze(taskId, repeatDate.toString(), until.toString())
    }

    override suspend fun snoozes(): List<LocalSnooze> =
        queries.snoozes().executeAsList().map {
            LocalSnooze(
                taskId = it.task_id,
                repeatDate = LocalDate.parse(it.repeat_date),
                until = Instant.parse(it.snoozed_until),
            )
        }

    override suspend fun clearSnooze(
        taskId: String,
        repeatDate: LocalDate,
    ) {
        queries.clearSnooze(taskId, repeatDate.toString())
    }

    override suspend fun wipe() {
        queries.transaction {
            queries.deleteAllTasks()
            queries.deleteAllOccurrences()
            queries.deleteAllMoves()
            queries.deletePlanSettings()
            queries.deleteViewSettings()
            queries.clearSyncState()
            queries.deleteAllPending()
            queries.deleteAllNotices()
            queries.deleteAllSnoozes()
        }
    }
}

private fun pendingAction(
    seq: Long,
    actionJson: String,
    notBefore: String,
    madeAt: String,
    attempts: Long,
) = PendingAction(
    seq = seq,
    action = decode<Action>(actionJson),
    notBefore = Instant.parse(notBefore),
    attempts = attempts.toInt(),
    madeAt = Instant.parse(madeAt),
)

private inline fun <reified T> decode(json: String): T = StowJson.decodeFromString<T>(json)
