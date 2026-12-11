package app.stow.server.auth

import app.stow.api.AccountDto
import app.stow.server.db.Accounts
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.exceptions.ExposedSQLException
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import kotlin.time.Instant

/**
 * Using a sign-in link (AC-7, AC-8): finds or creates the account for the
 * link's address and starts a session.
 */
class SignIn(
    private val database: Database,
    private val links: SignInLinks,
    private val sessions: SessionStore,
    private val clock: Clock,
) {
    /** What [redeem] did. */
    sealed interface Result {
        /** A session started for [account]; [token] is the raw session token. */
        data class SignedIn(
            val token: String,
            val account: AccountDto,
        ) : Result

        /** The link is unknown, garbled, expired or used. */
        data object InvalidToken : Result

        /** The address has no account yet and no nickname was sent. The link is not used up. */
        data object NicknameRequired : Result

        /** The address has no account yet and the nickname is not usable. The link is not used up. */
        data object InvalidNickname : Result
    }

    /** The nickname sent with a link: none, or the raw text (null when it was not a string). */
    sealed interface NicknameInput {
        data object Missing : NicknameInput

        data class Given(
            val raw: String?,
        ) : NicknameInput
    }

    /**
     * Uses the link with [token]. The link is checked first; [nickname] only
     * matters when the address has no account yet, and is ignored otherwise.
     *
     * Using up the link, creating the account and starting the session happen
     * in one transaction: of two requests racing with one link only one gets a
     * session, and when two links for a new address race, the unique address
     * makes the loser roll back and try again, so it signs in to the account
     * the winner created.
     */
    fun redeem(
        token: String,
        nickname: NicknameInput,
    ): Result {
        val email = links.peek(token) ?: return Result.InvalidToken
        return try {
            attempt(token, email, nickname)
        } catch (ignored: ExposedSQLException) {
            attempt(token, email, nickname)
        }
    }

    private fun attempt(
        token: String,
        email: String,
        nickname: NicknameInput,
    ): Result =
        transaction(database) {
            val existing = accountByEmail(email)
            val newNickname =
                when {
                    existing != null -> null
                    nickname !is NicknameInput.Given -> return@transaction Result.NicknameRequired
                    else -> nickname.raw?.let(Nicknames::normalise) ?: return@transaction Result.InvalidNickname
                }
            if (links.consumeInTransaction(token) != email) return@transaction Result.InvalidToken
            val (accountId, account) = existing ?: createAccount(email, checkNotNull(newNickname))
            Result.SignedIn(sessions.startInTransaction(accountId), account)
        }

    private fun accountByEmail(email: String): Pair<Long, AccountDto>? =
        Accounts
            .selectAll()
            .where { Accounts.email eq email }
            .singleOrNull()
            ?.toAccount()

    private fun createAccount(
        email: String,
        nickname: String,
    ): Pair<Long, AccountDto> {
        val instant = clock.instant()
        val id =
            Accounts.insert {
                it[Accounts.email] = email
                it[Accounts.nickname] = nickname
                it[createdAt] = Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
            } get Accounts.id
        return id to AccountDto(email, nickname)
    }

    private fun ResultRow.toAccount(): Pair<Long, AccountDto> =
        this[Accounts.id] to AccountDto(this[Accounts.email], this[Accounts.nickname])
}
