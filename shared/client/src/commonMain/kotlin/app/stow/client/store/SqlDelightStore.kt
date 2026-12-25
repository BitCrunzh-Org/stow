package app.stow.client.store

import app.cash.sqldelight.db.SqlDriver
import app.stow.api.Action
import app.stow.api.ChangeFeed
import app.stow.api.CheckInDto
import app.stow.api.EntityKind
import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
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
    private val subtasks = SubtaskRows(queries)

    override suspend fun serverCopy(): ServerCopy =
        queries.transactionWithResult {
            ServerCopy(
                tasks = subtasks.withLists(queries.allTasks().executeAsList().map { decode<TaskDto>(it) }),
                occurrences =
                    subtasks.withMarks(queries.allOccurrences().executeAsList().map { decode<OccurrenceDto>(it) }),
                moves = queries.allMoves().executeAsList().map { decode<MoveDto>(it) },
                settings = queries.planSettings().executeAsOneOrNull()?.let { decode<PlanSettingsDto>(it) },
                viewSettings = queries.viewSettings().executeAsOneOrNull()?.let { decode<ViewSettingsDto>(it) },
                reminderSettings = queries.reminderSettings().executeAsOneOrNull()?.let(::decodeReminderSettings),
                checkIns = queries.allCheckIns().executeAsList().map { decode<CheckInDto>(it) },
                signals = queries.allSignals().executeAsList().map { decode<SignalDto>(it) },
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
            if (kind == FeedKind.SNAPSHOT) deleteServerCopy()
            feed.tasks.forEach { queries.putTask(it.id, StowJson.encodeToString(subtasks.putListOf(it))) }
            feed.occurrences.forEach { queries.putOccurrence(it.id, StowJson.encodeToString(subtasks.putMarksOf(it))) }
            feed.moves.forEach { queries.putMove(it.id, StowJson.encodeToString(it)) }
            feed.settings?.let { queries.putPlanSettings(StowJson.encodeToString(it)) }
            feed.viewSettings?.let { queries.putViewSettings(StowJson.encodeToString(it)) }
            putReminderData(feed)
            if (kind == FeedKind.CHANGES) applyTombstones(feed)
            subtasks.dropOrphanMarks()
            queries.deleteAllApplied()
            queries.setPulled(feed.cursor, pulledAt.toString())
        }
    }

    /**
     * Deletes the whole server copy (subtask lists and marks too), but not the
     * sync state, queue, notices or snoozes.
     */
    private fun deleteServerCopy() {
        queries.deleteAllTasks()
        queries.deleteAllOccurrences()
        queries.deleteAllMoves()
        queries.deletePlanSettings()
        queries.deleteViewSettings()
        queries.deleteReminderSettings()
        queries.deleteAllCheckIns()
        queries.deleteAllSignals()
        subtasks.deleteAll()
    }

    /**
     * Stores the feed's reminder settings, check-ins and signals (spec 004
     * AC-3, AC-18, AC-20). A check-in without a task is keyed by '' so the
     * day question is kept once per day.
     */
    private fun putReminderData(feed: ChangeFeed) {
        feed.reminderSettings?.let { queries.putReminderSettings(StowJson.encodeToString(it)) }
        feed.checkIns.forEach {
            queries.putCheckIn(it.kind.name, it.taskId.orEmpty(), it.date.toString(), StowJson.encodeToString(it))
        }
        feed.signals.forEach {
            queries.putSignal(it.kind.name, it.taskId, it.date.toString(), StowJson.encodeToString(it))
        }
    }

    private fun applyTombstones(feed: ChangeFeed) {
        feed.tombstones.forEach { tombstone ->
            when (tombstone.kind) {
                EntityKind.TASK -> {
                    queries.deleteTask(tombstone.id)
                    subtasks.deleteListOf(tombstone.id)
                }

                EntityKind.OCCURRENCE -> {
                    queries.occurrenceById(tombstone.id).executeAsOneOrNull()?.let {
                        subtasks.dropMarksOf(decode<OccurrenceDto>(it), keptBy = feed.occurrences)
                    }
                    queries.deleteOccurrence(tombstone.id)
                }

                // Move ids are numbers sent as text; one that is not a number names nothing stored.
                EntityKind.MOVE -> {
                    tombstone.id.toLongOrNull()?.let { queries.deleteMove(it) }
                }

                // Always the plan settings: view settings are never deleted, so they get no tombstone (T-36).
                EntityKind.SETTINGS -> {
                    queries.deletePlanSettings()
                }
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
            deleteServerCopy()
            queries.clearSyncState()
            queries.deleteAllPending()
            queries.deleteAllNotices()
            queries.deleteAllSnoozes()
            queries.deleteKeptPush()
        }
    }

    override suspend fun keptPush(): KeptPush? =
        queries.keptPush().executeAsOneOrNull()?.let {
            KeptPush(
                clientActionId = it.client_action_id,
                date = LocalDate.parse(it.push_date),
                lastMoveIdBefore = it.last_move_id_before,
            )
        }

    override suspend fun keepPush(push: KeptPush) {
        queries.putKeptPush(push.clientActionId, push.date.toString(), push.lastMoveIdBefore)
    }

    override suspend fun forgetPush() {
        queries.deleteKeptPush()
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

private fun decodeReminderSettings(json: String): ReminderSettingsDto = decode(json)

private inline fun <reified T> decode(json: String): T = StowJson.decodeFromString<T>(json)
