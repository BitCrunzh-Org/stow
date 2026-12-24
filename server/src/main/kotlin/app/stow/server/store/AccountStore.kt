package app.stow.server.store

import app.stow.api.AccountDto
import app.stow.server.db.Accounts
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update

/**
 * The signed-in user's own account (AC-10, AC-13). Every call is scoped by the
 * account id of the session, never by anything the client sends.
 */
class AccountStore(
    private val database: Database,
) {
    /** The account with [accountId], or null when it does not exist. */
    fun get(accountId: Long): AccountDto? = transaction(database) { read(accountId) }

    /**
     * Sets the nickname of [accountId] to [nickname], which must already be
     * normalised with `Nicknames.normalise`, and returns the changed account.
     */
    fun changeNickname(
        accountId: Long,
        nickname: String,
    ): AccountDto? =
        transaction(database) {
            Accounts.update({ Accounts.id eq accountId }) { it[Accounts.nickname] = nickname }
            read(accountId)
        }

    /**
     * Locks the account row of [accountId] until the caller's transaction
     * ends, so the actions of one account are applied one at a time even when
     * two requests race (AC-14). False when the account does not exist.
     */
    fun lockInTransaction(accountId: Long): Boolean =
        Accounts
            .selectAll()
            .where { Accounts.id eq accountId }
            .forUpdate(ForUpdateOption.ForUpdate)
            .toList()
            .isNotEmpty()

    private fun read(accountId: Long): AccountDto? =
        Accounts
            .selectAll()
            .where { Accounts.id eq accountId }
            .singleOrNull()
            ?.let { AccountDto(it[Accounts.email], it[Accounts.nickname]) }
}

/** The nickname of [accountId] now; the account must exist. Inside the caller's transaction. */
internal fun storedNickname(accountId: Long): String =
    Accounts
        .select(Accounts.nickname)
        .where { Accounts.id eq accountId }
        .single()[Accounts.nickname]
