package app.stow.server.helper

import app.stow.server.db.Accounts
import app.stow.server.db.HelperEndNotesTable
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction

/** Which of the two in a connection an account is. One account can be both, in two connections. */
enum class ConnectionSide {
    USER,
    HELPER,
}

/** A connection with [nickname] that has ended, which the other side has not been shown yet. */
data class EndNote(
    val id: Long,
    val nickname: String,
)

/**
 * What tells an account that the other side has ended their connection (spec
 * 005 AC-16). [HelperConnections.end] makes the notes; each is told until the
 * account's page has shown it.
 */
class HelperEndNotes(
    private val database: Database,
) {
    /** The notes for [accountId] as the [side] they had, oldest first. */
    fun of(
        accountId: Long,
        side: ConnectionSide,
    ): List<EndNote> =
        transaction(database) {
            HelperEndNotesTable
                .selectAll()
                .where {
                    (HelperEndNotesTable.accountId eq accountId) and
                        (HelperEndNotesTable.forHelper eq (side == ConnectionSide.HELPER))
                }.orderBy(HelperEndNotesTable.id)
                .map { EndNote(it[HelperEndNotesTable.id], it[HelperEndNotesTable.nickname]) }
        }

    /** [accountId] has been shown the note [noteId]; nothing happens when it is not theirs as [side]. */
    fun confirm(
        noteId: Long,
        accountId: Long,
        side: ConnectionSide,
    ) {
        changing(database) {
            HelperEndNotesTable.deleteWhere {
                (id eq noteId) and
                    (HelperEndNotesTable.accountId eq accountId) and
                    (forHelper eq (side == ConnectionSide.HELPER))
            }
        }
    }
}

/**
 * Stores for [accountId], who was the [side] of a connection, that the one with
 * [otherId] has ended. Inside the caller's transaction, with both accounts locked.
 */
internal fun insertEndNote(
    accountId: Long,
    side: ConnectionSide,
    otherId: Long,
) {
    val nickname =
        Accounts
            .select(Accounts.nickname)
            .where { Accounts.id eq otherId }
            .single()[Accounts.nickname]
    HelperEndNotesTable.insert {
        it[HelperEndNotesTable.accountId] = accountId
        it[forHelper] = side == ConnectionSide.HELPER
        it[HelperEndNotesTable.nickname] = nickname
    }
}
