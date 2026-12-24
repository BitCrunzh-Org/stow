package app.stow.server.store

import app.stow.api.EntityKind
import app.stow.server.db.ChangeLog
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.max
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/** One entity in the change log: what it is and whether it was deleted. */
internal data class ChangedEntity(
    val kind: EntityKind,
    val id: String,
    val deleted: Boolean,
)

/**
 * The change log of one account (AC-19, ADR-0007): one row per change to a
 * task, occurrence, move, the plan settings or the view settings, numbered
 * by a sequence per account. Every function must run inside the caller's transaction.
 *
 * [record] must run after the account row is locked (as every writing
 * transaction does first), so the numbers of one account are given out one
 * transaction at a time, without gaps, and commit in their order: a client
 * that has seen a number has seen every lower one. Only ids are logged,
 * never task text.
 */
internal object ChangeLogRows {
    /** Logs a change to each of [ids] of [kind] for [accountId], deleted or not. */
    fun record(
        accountId: Long,
        kind: EntityKind,
        ids: List<String>,
        deleted: Boolean,
        at: Instant,
    ) {
        if (ids.isEmpty()) return
        val first = latestSeq(accountId, lock = true) + 1
        ChangeLog.batchInsert(ids.withIndex(), shouldReturnGeneratedValues = false) { (index, id) ->
            this[ChangeLog.accountId] = accountId
            this[ChangeLog.seq] = first + index
            this[ChangeLog.entityKind] = kind.name
            this[ChangeLog.entityId] = id
            this[ChangeLog.deleted] = deleted
            this[ChangeLog.changedAt] = at
        }
    }

    /** The highest sequence number of [accountId], or 0 before its first change. */
    fun latestSeq(
        accountId: Long,
        lock: Boolean = false,
    ): Long {
        val max = ChangeLog.seq.max()
        val query = ChangeLog.select(max).where { ChangeLog.accountId eq accountId }
        if (lock) query.forUpdate(ForUpdateOption.ForUpdate)
        return query.single()[max] ?: 0
    }

    /** Whether [accountId] has or ever had the [kind] with [id], deleted or not. */
    fun has(
        accountId: Long,
        kind: EntityKind,
        id: String,
    ): Boolean =
        !ChangeLog
            .select(ChangeLog.seq)
            .where {
                (ChangeLog.accountId eq accountId) and (ChangeLog.entityKind eq kind.name) and
                    (ChangeLog.entityId eq id)
            }.limit(1)
            .empty()

    /** Each entity changed after [seq], once, as its last change left it (deleted or not). */
    fun since(
        accountId: Long,
        seq: Long,
    ): List<ChangedEntity> =
        ChangeLog
            .selectAll()
            .where { (ChangeLog.accountId eq accountId) and (ChangeLog.seq greater seq) }
            .orderBy(ChangeLog.seq, SortOrder.ASC)
            .map { row ->
                val kind = EntityKind.valueOf(row[ChangeLog.entityKind])
                ChangedEntity(kind, row[ChangeLog.entityId], row[ChangeLog.deleted])
            }.associateBy { it.kind to it.id }
            .values
            .toList()
}
