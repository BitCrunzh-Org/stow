package app.stow.server.helper

import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.server.db.HelperProposalsTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/** A task that waits for the user's answer, whole as the helper sent it. */
internal class StoredProposal(
    val id: Long,
    val madeAt: Instant,
    val task: TaskDto,
)

/** The tasks that wait for the user's answer (spec 005 AC-13), inside the caller's transaction. */
internal object HelperProposalRows {
    /** Those of [connectionId], oldest first. */
    fun of(connectionId: Long): List<StoredProposal> =
        HelperProposalsTable
            .selectAll()
            .where { HelperProposalsTable.connectionId eq connectionId }
            .orderBy(HelperProposalsTable.id)
            .map { it.toProposal() }

    fun find(
        connectionId: Long,
        id: Long,
    ): StoredProposal? =
        HelperProposalsTable
            .selectAll()
            .where { (HelperProposalsTable.connectionId eq connectionId) and (HelperProposalsTable.id eq id) }
            .singleOrNull()
            ?.toProposal()

    /** Whether a task with the id [taskId] waits in [connectionId]. */
    fun has(
        connectionId: Long,
        taskId: String,
    ): Boolean =
        !HelperProposalsTable
            .select(HelperProposalsTable.id)
            .where { (HelperProposalsTable.connectionId eq connectionId) and (HelperProposalsTable.taskId eq taskId) }
            .empty()

    /** Stores [task], whose id must not wait in [connectionId] already. */
    fun insert(
        connectionId: Long,
        task: TaskDto,
        at: Instant,
    ) {
        HelperProposalsTable.insert {
            it[HelperProposalsTable.connectionId] = connectionId
            it[taskId] = task.id
            it[title] = task.title
            it[note] = task.note
            it[HelperProposalsTable.task] = StowJson.encodeToString(TaskDto.serializer(), task.withoutLongTexts())
            it[madeAt] = at
        }
    }

    /** False when [connectionId] has no such proposal. */
    fun delete(
        connectionId: Long,
        id: Long,
    ): Boolean =
        HelperProposalsTable.deleteWhere {
            (HelperProposalsTable.connectionId eq connectionId) and (HelperProposalsTable.id eq id)
        } > 0

    /**
     * What is left once the title and note have columns of their own. Subtask titles are trimmed, as in a stored
     * task, so that the rest always fits its column. A name in [TaskDto.addedBy] is not the helper's to write.
     */
    private fun TaskDto.withoutLongTexts(): TaskDto =
        copy(title = "", note = null, addedBy = null, subtasks = subtasks.map { it.copy(title = it.title.trim()) })

    private fun ResultRow.toProposal(): StoredProposal {
        val rest = StowJson.decodeFromString(TaskDto.serializer(), this[HelperProposalsTable.task])
        return StoredProposal(
            id = this[HelperProposalsTable.id],
            madeAt = this[HelperProposalsTable.madeAt],
            task = rest.copy(title = this[HelperProposalsTable.title], note = this[HelperProposalsTable.note]),
        )
    }
}
