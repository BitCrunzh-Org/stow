package app.stow.server.store

import app.stow.api.ActorDto
import app.stow.api.SubtaskDto
import app.stow.server.db.Subtasks
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Instant

/**
 * The subtask lists of one account's tasks (spec 006 AC-1, AC-2). Every
 * function must run inside the caller's transaction and is scoped by account
 * id. Titles are stored trimmed and are never logged. Each change to a list
 * is recorded in [SubtaskHistoryRows]; the caller logs the task itself.
 */
internal object SubtaskRows {
    /** The subtasks of [taskId] in order; empty when the account has no such task. */
    fun ofTask(
        accountId: Long,
        taskId: String,
    ): List<SubtaskDto> =
        Subtasks
            .selectAll()
            .where { (Subtasks.accountId eq accountId) and (Subtasks.taskId eq taskId) }
            .orderBy(Subtasks.position, SortOrder.ASC)
            .map { SubtaskDto(id = it[Subtasks.id], title = it[Subtasks.title]) }

    /** The subtasks of every task of [accountId] that has any, each list in order. */
    fun ofAccount(accountId: Long): Map<String, List<SubtaskDto>> =
        Subtasks
            .selectAll()
            .where { Subtasks.accountId eq accountId }
            .orderBy(Subtasks.taskId to SortOrder.ASC, Subtasks.position to SortOrder.ASC)
            .groupBy({ it[Subtasks.taskId] }, { SubtaskDto(id = it[Subtasks.id], title = it[Subtasks.title]) })

    /** Stores [subtasks] as the list of the new task [taskId]: each is added by [actor]. */
    fun add(
        accountId: Long,
        taskId: String,
        subtasks: List<SubtaskDto>,
        actor: ActorDto,
        now: Instant,
    ) {
        val list = subtasks.map { it.trimmed() }
        insert(accountId, taskId, list.withIndex().toList())
        SubtaskHistoryRows.record(accountId, taskId, list.map { entry(it.id, SubtaskChange.ADDED, actor, now) })
    }

    /**
     * Makes [subtasks] the list of [taskId]: a subtask it drops is removed
     * with its done marks, one it renames or moves keeps its marks. Returns
     * the repeat dates whose marks changed. Adding, renaming and removing are
     * recorded as made by [actor]; a reorder alone is no subtask change.
     */
    fun replace(
        accountId: Long,
        taskId: String,
        subtasks: List<SubtaskDto>,
        actor: ActorDto,
        now: Instant,
    ): List<LocalDate> {
        val before = ofTask(accountId, taskId)
        val after = subtasks.map { it.trimmed() }
        val afterIds = after.map { it.id }.toSet()
        val dropped = before.map { it.id }.filter { it !in afterIds }
        val changedDates = SubtaskDoneRows.datesWith(accountId, taskId, dropped)
        SubtaskDoneRows.clear(accountId, taskId, dropped)
        if (dropped.isNotEmpty()) {
            Subtasks.deleteWhere {
                (Subtasks.accountId eq accountId) and (Subtasks.taskId eq taskId) and (Subtasks.id inList dropped)
            }
        }
        val beforeById = before.withIndex().associateBy { it.value.id }
        val (kept, added) = after.withIndex().partition { it.value.id in beforeById }
        insert(accountId, taskId, added)
        kept
            .filter { beforeById.getValue(it.value.id).let { old -> old.index != it.index || old.value != it.value } }
            .forEach { (position, subtask) -> update(accountId, taskId, subtask, position) }
        val renamed = kept.filter { beforeById.getValue(it.value.id).value.title != it.value.title }
        val history =
            renamed.map { entry(it.value.id, SubtaskChange.RENAMED, actor, now) } +
                added.map { entry(it.value.id, SubtaskChange.ADDED, actor, now) } +
                dropped.map { entry(it, SubtaskChange.REMOVED, actor, now) }
        SubtaskHistoryRows.record(accountId, taskId, history)
        return changedDates
    }

    private fun insert(
        accountId: Long,
        taskId: String,
        subtasks: List<IndexedValue<SubtaskDto>>,
    ) {
        Subtasks.batchInsert(subtasks, shouldReturnGeneratedValues = false) { (position, subtask) ->
            this[Subtasks.accountId] = accountId
            this[Subtasks.taskId] = taskId
            this[Subtasks.id] = subtask.id
            this[Subtasks.title] = subtask.title
            this[Subtasks.position] = position.toShort()
        }
    }

    private fun update(
        accountId: Long,
        taskId: String,
        subtask: SubtaskDto,
        position: Int,
    ) {
        Subtasks.update({
            (Subtasks.accountId eq accountId) and (Subtasks.taskId eq taskId) and (Subtasks.id eq subtask.id)
        }) {
            it[title] = subtask.title
            it[Subtasks.position] = position.toShort()
        }
    }

    private fun SubtaskDto.trimmed(): SubtaskDto = copy(title = title.trim())

    private fun entry(
        subtaskId: String,
        change: SubtaskChange,
        actor: ActorDto,
        now: Instant,
    ): SubtaskHistoryEntry = SubtaskHistoryEntry(subtaskId, change, actor, repeatDate = null, madeAt = now)
}
