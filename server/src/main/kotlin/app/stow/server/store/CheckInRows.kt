package app.stow.server.store

import app.stow.api.CheckInDto
import app.stow.api.EntityKind
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.server.db.CheckIns
import kotlinx.datetime.LocalDate
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/**
 * The answered and dismissed check-ins of one account (spec 004 AC-17 to
 * AC-20), one row per kind, task and day. Every function must run inside the
 * caller's transaction and is scoped by account id.
 *
 * The first answer or dismissal for a key is kept; a later one changes
 * nothing. Every stored row is logged in [ChangeLogRows] as kind `SETTINGS`
 * under the id `check_in:<row id>`, apart from the settings' ids, so the
 * change feed can send only the new ones. They are never deleted, so they
 * never get a tombstone.
 */
internal object CheckInRows {
    /** The change-log id prefix of a check-in row. */
    const val ENTITY_PREFIX = "check_in:"

    /** The stored task id of a check-in about no task. */
    private const val NO_TASK = ""

    /** Every check-in of [accountId], oldest first. */
    fun all(accountId: Long): List<CheckInDto> =
        CheckIns
            .selectAll()
            .where { CheckIns.accountId eq accountId }
            .orderBy(CheckIns.id, SortOrder.ASC)
            .map(::toDto)

    /** The check-ins of [accountId] with the change-log [entityIds] (`check_in:<row id>`), oldest first. */
    fun byEntityIds(
        accountId: Long,
        entityIds: List<String>,
    ): List<CheckInDto> {
        val ids = entityIds.mapNotNull { it.removePrefix(ENTITY_PREFIX).toLongOrNull() }
        if (ids.isEmpty()) return emptyList()
        return CheckIns
            .selectAll()
            .where { (CheckIns.accountId eq accountId) and (CheckIns.id inList ids) }
            .orderBy(CheckIns.id, SortOrder.ASC)
            .map(::toDto)
    }

    /** Whether the question of [kind] about [taskId] on [date] has been answered or dismissed. */
    fun has(
        accountId: Long,
        kind: CheckInKind,
        taskId: String?,
        date: LocalDate,
    ): Boolean =
        !CheckIns
            .selectAll()
            .where {
                (CheckIns.accountId eq accountId) and
                    (CheckIns.kind eq kind.name) and
                    (CheckIns.taskId eq (taskId ?: NO_TASK)) and
                    (CheckIns.checkDate eq date)
            }.empty()

    /** Stores [checkIn] for [accountId] unless a check-in with its key is already stored; then false. */
    fun putIfAbsent(
        accountId: Long,
        checkIn: CheckInDto,
        now: Instant,
    ): Boolean {
        val taskId = checkIn.taskId ?: NO_TASK
        if (has(accountId, checkIn.kind, checkIn.taskId, checkIn.date)) return false
        val id =
            CheckIns.insert {
                it[CheckIns.accountId] = accountId
                it[kind] = checkIn.kind.name
                it[CheckIns.taskId] = taskId
                it[checkDate] = checkIn.date
                it[answer] = checkIn.answer?.name
                it[createdAt] = now
            } get CheckIns.id
        ChangeLogRows.record(accountId, EntityKind.SETTINGS, listOf("$ENTITY_PREFIX$id"), deleted = false, now)
        return true
    }

    private fun toDto(row: ResultRow): CheckInDto =
        CheckInDto(
            kind = CheckInKind.valueOf(row[CheckIns.kind]),
            taskId = row[CheckIns.taskId].takeIf { it != NO_TASK },
            date = row[CheckIns.checkDate],
            answer = row[CheckIns.answer]?.let(CheckInAnswer::valueOf),
        )
}
