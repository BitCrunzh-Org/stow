package app.stow.server.helper

import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.SentAlertDto
import app.stow.domain.TaskId
import app.stow.domain.helper.AlertClosing
import app.stow.domain.helper.AlertEnd
import app.stow.domain.helper.AlertFacts
import app.stow.domain.helper.AlertKind
import app.stow.domain.helper.HelperAlert
import app.stow.server.db.HelperAlertsTable
import app.stow.server.db.HelperConnectionsTable
import app.stow.server.db.Tasks
import app.stow.server.store.storedNickname
import org.jetbrains.exposed.v1.core.JoinType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.less
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.andWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.time.Instant

/** An alert that waits for its email. */
internal data class UnmailedAlert(
    val id: Long,
    val madeAt: Instant,
)

/** The stored alerts (AC-35, AC-36), inside the caller's transaction. They hold task titles: never log them. */
internal object HelperAlertRows {
    /** Every alert made for [connectionId], as `AlertRules` takes them. */
    fun ofConnection(connectionId: Long): List<HelperAlert> =
        HelperAlertsTable
            .selectAll()
            .where { HelperAlertsTable.connectionId eq connectionId }
            .map {
                val open = it[HelperAlertsTable.closedAt] == null && it[HelperAlertsTable.handledAt] == null
                HelperAlert(it[HelperAlertsTable.id], it.toFacts(), open)
            }

    /**
     * The alerts made for the connection of [userId] and [helperId] there is
     * now that are not Handled, and open or closed since [closedSince], newest
     * first; those of private tasks too. Only [HelperSerializer] may give them to the helper.
     */
    fun between(
        userId: Long,
        helperId: Long,
        closedSince: Instant,
    ): List<HelperAlertDto> =
        HelperAlertsTable
            .join(
                HelperConnectionsTable,
                JoinType.INNER,
                HelperAlertsTable.connectionId,
                HelperConnectionsTable.id,
            ).select(HelperAlertsTable.columns)
            .where { (HelperConnectionsTable.accountId eq userId) and (HelperConnectionsTable.helperId eq helperId) }
            .andWhere { HelperAlertsTable.closedAt.isNull() or (HelperAlertsTable.closedAt greaterEq closedSince) }
            .andWhere { HelperAlertsTable.handledAt.isNull() }
            .orderBy(HelperAlertsTable.id, SortOrder.DESC)
            .map { it.toDto() }

    /**
     * The newest [limit] alerts ever made about the plan of [userId], or of those older than [before], for the
     * user's own list (AC-40); those of private and deleted tasks and of ended connections too.
     */
    fun sent(
        userId: Long,
        before: Long?,
        limit: Int,
    ): List<SentAlertDto> {
        val rows = HelperAlertsTable.selectAll().where { HelperAlertsTable.accountId eq userId }
        if (before != null) rows.andWhere { HelperAlertsTable.id less before }
        return rows
            .orderBy(HelperAlertsTable.id, SortOrder.DESC)
            .limit(limit)
            .map { SentAlertDto(it.toDto(), it[HelperAlertsTable.nickname], it[HelperAlertsTable.handledAt]) }
    }

    fun insert(
        connection: HelperConnection,
        facts: AlertFacts,
        title: String,
        at: Instant,
    ) {
        val helperName = storedNickname(connection.helperId)
        HelperAlertsTable.insert {
            it[accountId] = connection.userId
            it[connectionId] = connection.id
            it[kind] = facts.kind.name
            it[taskId] = facts.taskId.value
            it[repeatDate] = facts.repeatDate
            it[alertDate] = facts.date
            it[alertTime] = facts.time
            it[doneBy] = facts.doneBy
            it[HelperAlertsTable.title] = title
            it[nickname] = helperName
            it[madeAt] = at
        }
    }

    fun close(closing: AlertClosing) {
        HelperAlertsTable.update({ HelperAlertsTable.id eq closing.alert.id }) {
            it[closedAt] = closing.at
            it[endReason] = closing.end.name
        }
    }

    /** Marks those of [ids] Handled that were made for [connectionId] about one of [taskIds], once each. */
    fun markHandled(
        connectionId: Long,
        ids: List<Long>,
        taskIds: Set<String>,
        at: Instant,
    ) {
        val found =
            HelperAlertsTable
                .select(HelperAlertsTable.id, HelperAlertsTable.taskId)
                .where { (HelperAlertsTable.connectionId eq connectionId) and (HelperAlertsTable.id inList ids) }
                .andWhere { HelperAlertsTable.handledAt.isNull() }
                .filter { it[HelperAlertsTable.taskId] in taskIds }
                .map { it[HelperAlertsTable.id] }
        HelperAlertsTable.update({ HelperAlertsTable.id inList found }) { it[handledAt] = at }
    }

    /**
     * The alerts of [connectionId] that no email has told of yet: open, not
     * Handled, and about a task that is there and shared now.
     */
    fun waitingForMail(connectionId: Long): List<UnmailedAlert> =
        HelperAlertsTable
            .join(Tasks, JoinType.INNER, additionalConstraint = {
                (Tasks.accountId eq HelperAlertsTable.accountId) and (Tasks.id eq HelperAlertsTable.taskId)
            })
            .select(HelperAlertsTable.id, HelperAlertsTable.madeAt)
            .where { (HelperAlertsTable.connectionId eq connectionId) and (Tasks.isPrivate eq false) }
            .andWhere { HelperAlertsTable.closedAt.isNull() and HelperAlertsTable.handledAt.isNull() }
            .andWhere { HelperAlertsTable.mailedAt.isNull() }
            .map { UnmailedAlert(it[HelperAlertsTable.id], it[HelperAlertsTable.madeAt]) }

    /** The email about [ids] was sent [at] this moment. */
    fun markMailed(
        ids: List<Long>,
        at: Instant,
    ) {
        HelperAlertsTable.update({ HelperAlertsTable.id inList ids }) { it[mailedAt] = at }
    }

    private fun ResultRow.toFacts() =
        AlertFacts(
            kind = AlertKind.valueOf(this[HelperAlertsTable.kind]),
            taskId = TaskId(this[HelperAlertsTable.taskId]),
            repeatDate = this[HelperAlertsTable.repeatDate],
            date = this[HelperAlertsTable.alertDate],
            time = this[HelperAlertsTable.alertTime],
            doneBy = this[HelperAlertsTable.doneBy],
        )

    private fun ResultRow.toDto(): HelperAlertDto {
        val facts = toFacts()
        return HelperAlertDto(
            id = this[HelperAlertsTable.id],
            kind = facts.kind,
            taskId = facts.taskId.value,
            repeatDate = facts.repeatDate,
            date = facts.date,
            time = facts.time,
            doneBy = facts.doneBy,
            title = this[HelperAlertsTable.title],
            madeAt = this[HelperAlertsTable.madeAt],
            closedAt = this[HelperAlertsTable.closedAt],
            end = this[HelperAlertsTable.endReason]?.let(AlertEnd::valueOf),
        )
    }
}
