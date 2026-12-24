package app.stow.server.store

import app.stow.api.ActionResult
import app.stow.api.RejectReason
import app.stow.server.db.AppliedActions
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import kotlin.time.Instant

/**
 * The stored result of every action an account sent, by its client action id
 * (AC-14, ADR-0007), so an action sent again gets the same result and is not
 * applied twice. Both functions must run inside the caller's transaction.
 */
class AppliedActionStore {
    /** The result stored for [clientActionId] of [accountId], or null when that id is unused. */
    fun findInTransaction(
        accountId: Long,
        clientActionId: String,
    ): ActionResult? =
        AppliedActions
            .selectAll()
            .where { (AppliedActions.accountId eq accountId) and (AppliedActions.clientActionId eq clientActionId) }
            .singleOrNull()
            ?.let { row ->
                val reason = row[AppliedActions.rejectReason]
                when (row[AppliedActions.outcome]) {
                    APPLIED -> ActionResult.Applied(clientActionId)
                    PROPOSED -> ActionResult.Proposed(clientActionId)
                    else -> ActionResult.Rejected(clientActionId, RejectReason.valueOf(checkNotNull(reason)))
                }
            }

    /** Stores [result] for [accountId]; its client action id must be unused for that account. */
    fun recordInTransaction(
        accountId: Long,
        result: ActionResult,
        now: Instant,
    ) {
        AppliedActions.insert {
            it[AppliedActions.accountId] = accountId
            it[clientActionId] = result.clientActionId
            it[outcome] =
                when (result) {
                    is ActionResult.Applied -> APPLIED
                    is ActionResult.Proposed -> PROPOSED
                    is ActionResult.Rejected -> REJECTED
                }
            it[rejectReason] = (result as? ActionResult.Rejected)?.reason?.name
            it[appliedAt] = now
        }
    }

    private companion object {
        const val APPLIED = "APPLIED"
        const val REJECTED = "REJECTED"
        const val PROPOSED = "PROPOSED"
    }
}
