package app.stow.server.store

import app.stow.api.ActorDto
import app.stow.server.db.SubtaskHistory
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/** What happened to a subtask (spec 006 AC-6). */
enum class SubtaskChange { ADDED, RENAMED, REMOVED, TICKED, UNTICKED }

/**
 * One subtask change of a task (spec 006 AC-6): which subtask, what changed,
 * who made it and when. [repeatDate] is the occurrence of a tick or untick
 * and null for a change to the list. It holds no title.
 */
data class SubtaskHistoryEntry(
    val subtaskId: String,
    val change: SubtaskChange,
    val actor: ActorDto,
    val repeatDate: LocalDate?,
    val madeAt: Instant,
)

/**
 * The subtask history of one account's tasks (spec 006 AC-6). Every function
 * must run inside the caller's transaction and is scoped by account id. Rows
 * go with their task.
 */
internal object SubtaskHistoryRows {
    fun record(
        accountId: Long,
        taskId: String,
        entries: List<SubtaskHistoryEntry>,
    ) {
        if (entries.isEmpty()) return
        SubtaskHistory.batchInsert(entries, shouldReturnGeneratedValues = false) { entry ->
            this[SubtaskHistory.accountId] = accountId
            this[SubtaskHistory.taskId] = taskId
            this[SubtaskHistory.subtaskId] = entry.subtaskId
            this[SubtaskHistory.changeKind] = entry.change.name
            this[SubtaskHistory.actor] = entry.actor.name
            this[SubtaskHistory.repeatDate] = entry.repeatDate
            this[SubtaskHistory.madeAt] = entry.madeAt
        }
    }

    /** The subtask changes of [taskId], oldest first. */
    fun ofTask(
        accountId: Long,
        taskId: String,
    ): List<SubtaskHistoryEntry> =
        SubtaskHistory
            .selectAll()
            .where { (SubtaskHistory.accountId eq accountId) and (SubtaskHistory.taskId eq taskId) }
            .orderBy(SubtaskHistory.id, SortOrder.ASC)
            .map { row ->
                SubtaskHistoryEntry(
                    subtaskId = row[SubtaskHistory.subtaskId],
                    change = SubtaskChange.valueOf(row[SubtaskHistory.changeKind]),
                    actor = ActorDto.valueOf(row[SubtaskHistory.actor]),
                    repeatDate = row[SubtaskHistory.repeatDate],
                    madeAt = row[SubtaskHistory.madeAt],
                )
            }
}
