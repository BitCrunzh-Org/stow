package app.stow.server.store

import app.stow.api.EntityKind
import app.stow.api.OccurrenceDto
import app.stow.server.db.SubtaskDone
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll

/**
 * The subtask done marks of one account (spec 006 AC-3, AC-4): one row per
 * ticked subtask of one occurrence, named by task and repeat date as the
 * occurrence is, so a moved occurrence keeps its marks and each repeat has
 * its own. Every function must run inside the caller's transaction and is
 * scoped by account id. A change to a mark is logged as a change to its
 * occurrence in [ChangeLogRows], so the change feed carries it (AC-5).
 */
internal object SubtaskDoneRows {
    /**
     * Applies [tick] (a `TICKED` or `UNTICKED` entry for [occurrence]) and
     * records it; false when the mark already was so, and then nothing is
     * written.
     */
    fun mark(
        accountId: Long,
        occurrence: OccurrenceDto,
        tick: SubtaskHistoryEntry,
    ): Boolean {
        val taskId = occurrence.taskId
        val repeatDate = occurrence.repeatDate
        val done = tick.change == SubtaskChange.TICKED
        val key = {
            (SubtaskDone.accountId eq accountId) and (SubtaskDone.taskId eq taskId) and
                (SubtaskDone.repeatDate eq repeatDate) and (SubtaskDone.subtaskId eq tick.subtaskId)
        }
        if (SubtaskDone.selectAll().where(key).empty() != done) return false
        if (done) {
            SubtaskDone.insert {
                it[SubtaskDone.accountId] = accountId
                it[SubtaskDone.taskId] = taskId
                it[SubtaskDone.repeatDate] = repeatDate
                it[SubtaskDone.subtaskId] = tick.subtaskId
            }
        } else {
            SubtaskDone.deleteWhere { key() }
        }
        SubtaskHistoryRows.record(accountId, taskId, listOf(tick))
        ChangeLogRows.record(accountId, EntityKind.OCCURRENCE, listOf(occurrence.id), deleted = false, tick.madeAt)
        return true
    }

    /** The repeat dates of [taskId] on which any of [subtaskIds] is ticked. */
    fun datesWith(
        accountId: Long,
        taskId: String,
        subtaskIds: List<String>,
    ): List<LocalDate> =
        if (subtaskIds.isEmpty()) {
            emptyList()
        } else {
            SubtaskDone
                .select(SubtaskDone.repeatDate)
                .where {
                    (SubtaskDone.accountId eq accountId) and (SubtaskDone.taskId eq taskId) and
                        (SubtaskDone.subtaskId inList subtaskIds)
                }.map { it[SubtaskDone.repeatDate] }
                .distinct()
        }

    /** Removes every mark of [subtaskIds] of [taskId], on every repeat date. */
    fun clear(
        accountId: Long,
        taskId: String,
        subtaskIds: List<String>,
    ) {
        if (subtaskIds.isEmpty()) return
        SubtaskDone.deleteWhere {
            (SubtaskDone.accountId eq accountId) and (SubtaskDone.taskId eq taskId) and
                (SubtaskDone.subtaskId inList subtaskIds)
        }
    }

    /** [occurrences] of [accountId], each with the ids of its ticked subtasks (spec 006 AC-5). */
    fun attachTo(
        accountId: Long,
        occurrences: List<OccurrenceDto>,
    ): List<OccurrenceDto> {
        val taskIds = occurrences.map { it.taskId }.distinct()
        if (taskIds.isEmpty()) return occurrences
        val marks =
            SubtaskDone
                .selectAll()
                .where { (SubtaskDone.accountId eq accountId) and (SubtaskDone.taskId inList taskIds) }
                .orderBy(SubtaskDone.subtaskId, SortOrder.ASC)
                .groupBy({ it[SubtaskDone.taskId] to it[SubtaskDone.repeatDate] }, { it[SubtaskDone.subtaskId] })
        return occurrences.map { it.copy(subtasksDone = marks[it.taskId to it.repeatDate].orEmpty()) }
    }
}
