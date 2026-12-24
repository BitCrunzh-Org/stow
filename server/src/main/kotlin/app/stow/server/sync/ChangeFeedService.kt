package app.stow.server.sync

import app.stow.api.ChangeFeed
import app.stow.api.EntityKind
import app.stow.api.OccurrenceDto
import app.stow.api.Tombstone
import app.stow.server.store.ChangeLogRows
import app.stow.server.store.CheckInRows
import app.stow.server.store.MoveRows
import app.stow.server.store.OccurrenceRows
import app.stow.server.store.PlanSettingsRows
import app.stow.server.store.ReminderSettingsRows
import app.stow.server.store.SignalRows
import app.stow.server.store.SubtaskDoneRows
import app.stow.server.store.TaskHelperRows
import app.stow.server.store.TaskStore
import app.stow.server.store.ViewSettingsRows
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.sql.Connection

/**
 * The change feed of one account (AC-19, ADR-0007): the full plan, or what
 * changed after a cursor. The cursor is the account's latest change-log
 * sequence number (0 before its first change).
 *
 * Each answer is read in one repeatable-read transaction, so its cursor and
 * its data are the same moment: as the sequence numbers commit in order
 * (see [ChangeLogRows]), everything up to the cursor is in it and nothing
 * after it. Lists are in a fixed order, so the same cursor gives the same
 * answer while nothing changes.
 */
class ChangeFeedService(
    private val database: Database,
    private val tasks: TaskStore,
) {
    /**
     * Every stored task (with its subtasks and the helper who added it), occurrence (with its subtask
     * done marks) and move of [accountId], its plan settings, its view and
     * reminder settings (the defaults when it never changed them), its
     * check-ins, the signals the phone needs and the cursor.
     */
    fun snapshot(accountId: Long): ChangeFeed =
        read {
            ChangeFeed(
                cursor = ChangeLogRows.latestSeq(accountId),
                tasks = TaskHelperRows.withNames(accountId, tasks.allInTransaction(accountId)).sortedBy { it.id },
                occurrences = withMarks(accountId, OccurrenceRows.all(accountId)),
                moves = MoveRows.all(accountId),
                settings = PlanSettingsRows.get(accountId),
                tombstones = emptyList(),
                viewSettings = ViewSettingsRows.get(accountId),
                reminderSettings = ReminderSettingsRows.get(accountId),
                checkIns = CheckInRows.all(accountId),
                signals = SignalRows.fed(accountId),
            )
        }

    /**
     * What changed for [accountId] after [cursor], each as it is now, and
     * deletions as tombstones; null when [cursor] is not one this account was
     * given (not a whole number from 0 to its latest sequence number).
     */
    fun since(
        accountId: Long,
        cursor: String,
    ): ChangeFeed? {
        val seq = cursor.takeIf { CURSOR.matches(it) }?.toLongOrNull() ?: return null
        return read {
            val latest = ChangeLogRows.latestSeq(accountId)
            if (seq > latest) return@read null
            val changed = ChangeLogRows.since(accountId, seq)
            val (deleted, current) = changed.partition { it.deleted }

            fun idsOf(kind: EntityKind) = current.filter { it.kind == kind }.map { it.id }
            // Plan, view and reminder settings, check-ins and signals share the kind SETTINGS and differ by id
            // (see ViewSettingsRows, CheckInRows and SignalRows).
            val settingsIds = idsOf(EntityKind.SETTINGS)
            val checkInIds = settingsIds.filter { it.startsWith(CheckInRows.ENTITY_PREFIX) }
            val signalIds = settingsIds.filter { it.startsWith(SignalRows.ENTITY_PREFIX) }
            val changedTasks = idsOf(EntityKind.TASK).sorted().mapNotNull { tasks.getInTransaction(accountId, it) }
            ChangeFeed(
                cursor = latest,
                tasks = TaskHelperRows.withNames(accountId, changedTasks),
                occurrences = withMarks(accountId, OccurrenceRows.byIds(accountId, idsOf(EntityKind.OCCURRENCE))),
                moves = MoveRows.byIds(accountId, idsOf(EntityKind.MOVE).map(String::toLong)),
                settings = if (PlanSettingsRows.ENTITY_ID in settingsIds) PlanSettingsRows.get(accountId) else null,
                tombstones =
                    deleted
                        .map { Tombstone(it.kind, it.id) }
                        .sortedWith(compareBy({ it.kind }, { it.id })),
                viewSettings = if (ViewSettingsRows.ENTITY_ID in settingsIds) ViewSettingsRows.get(accountId) else null,
                reminderSettings =
                    if (ReminderSettingsRows.ENTITY_ID in settingsIds) ReminderSettingsRows.get(accountId) else null,
                checkIns = CheckInRows.byEntityIds(accountId, checkInIds),
                signals = SignalRows.byEntityIds(accountId, signalIds),
            )
        }
    }

    /** [occurrences] in id order, each with its subtask done marks (spec 006 AC-5). */
    private fun withMarks(
        accountId: Long,
        occurrences: List<OccurrenceDto>,
    ): List<OccurrenceDto> = SubtaskDoneRows.attachTo(accountId, occurrences).sortedBy { it.id }

    private fun <T> read(block: () -> T): T {
        val isolation = Connection.TRANSACTION_REPEATABLE_READ
        return transaction(database, isolation, readOnly = true) { block() }
    }

    private companion object {
        /** At most 18 digits, so it always fits a Long; a longer one is never a cursor this server gave. */
        val CURSOR = Regex("[0-9]{1,18}")
    }
}
