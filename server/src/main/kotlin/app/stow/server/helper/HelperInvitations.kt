package app.stow.server.helper

import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.auth.Tokens
import app.stow.server.db.HelperInvitationsTable
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.vendors.ForUpdateOption
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/** What [HelperInvitations.create] did. */
sealed interface CreateInvitationResult {
    /**
     * The only place the raw [token] and [code] exist. Not a data class, so
     * neither shows when it is printed (AC-45).
     */
    class Created(
        val token: String,
        val code: String,
        val expiresAt: Instant,
    ) : CreateInvitationResult

    data class Refused(
        val reason: ConnectRefusal,
    ) : CreateInvitationResult
}

/** A user's invitation that can still be used. */
data class OpenInvitation(
    val permissions: Set<Permission>,
    val expiresAt: Instant,
)

/** What [HelperInvitations.redeem] did. */
sealed interface RedeemInvitationResult {
    /** The code is right; the helper can now answer with [HelperConnections.connect]. */
    data class Offered(
        val invitationId: Long,
        val userId: Long,
        val permissions: Set<Permission>,
    ) : RedeemInvitationResult

    /** The invitation can be used, but the code is not right. */
    data object WrongCode : RedeemInvitationResult

    /** Expired, used, cancelled, replaced, ended by wrong codes or unknown; always the same answer. */
    data object NotValid : RedeemInvitationResult

    /** The code is right, but these two cannot be connected. The invitation is not used up. */
    data class Refused(
        val reason: ConnectRefusal,
    ) : RedeemInvitationResult
}

/**
 * Invitations from a user to a helper (spec 005 AC-6, AC-7): a link token as
 * for sign-in ([Tokens]) and a 6-digit code, both needed. Only hashes are
 * stored, and neither is ever logged. A user has at most one invitation; it
 * lasts [VALIDITY] by [clock], and [MAX_WRONG_CODES] wrong codes end it.
 */
class HelperInvitations(
    private val database: Database,
    private val clock: Clock,
) {
    /** Makes a new invitation from [userId] that offers [permissions]. It replaces an open one. */
    fun create(
        userId: Long,
        permissions: Set<Permission> = PermissionPreset.SUPPORT.permissions,
    ): CreateInvitationResult {
        val token = Tokens.newToken()
        val code = newCode()
        val now = clock.now()
        return changing(database) {
            lockAccounts(userId)
            if (hasHelper(userId)) {
                CreateInvitationResult.Refused(ConnectRefusal.USER_HAS_HELPER)
            } else {
                HelperInvitationsTable.deleteWhere { accountId eq userId }
                HelperInvitationsTable.insert {
                    it[accountId] = userId
                    it[tokenHash] = Tokens.hash(token)
                    it[codeHash] = codeHash(token, code)
                    it[HelperInvitationsTable.permissions] = permissions.toStored()
                    it[wrongCodes] = 0
                    it[createdAt] = now
                    it[expiresAt] = now + VALIDITY
                }
                CreateInvitationResult.Created(token, code, now + VALIDITY)
            }
        }
    }

    /** The invitation of [userId] that can still be used, or null. */
    fun open(userId: Long): OpenInvitation? {
        val now = clock.now()
        return transaction(database) {
            HelperInvitationsTable
                .selectAll()
                .where {
                    (HelperInvitationsTable.accountId eq userId) and (HelperInvitationsTable.expiresAt greater now)
                }.singleOrNull()
                ?.let {
                    OpenInvitation(
                        storedPermissions(it[HelperInvitationsTable.permissions]),
                        it[HelperInvitationsTable.expiresAt],
                    )
                }
        }
    }

    /** Cancels the invitation of [userId]; nothing happens when there is none. */
    fun cancel(userId: Long) {
        changing(database) { HelperInvitationsTable.deleteWhere { accountId eq userId } }
    }

    /**
     * [helperId] opens the invitation with [token] by typing [code]. The first
     * helper to do so gets the offer, and from then on it is for them only;
     * they may type the code again, for example after a reload, until they have
     * answered or the invitation ends.
     */
    fun redeem(
        token: String,
        code: String,
        helperId: Long,
    ): RedeemInvitationResult {
        if (!Tokens.isWellFormed(token)) return RedeemInvitationResult.NotValid
        val hash = Tokens.hash(token)
        val now = clock.now()
        return changing(database) {
            val invitation = lockInvitation(hash, helperId, now)
            when {
                invitation == null -> RedeemInvitationResult.NotValid
                !isCode(invitation, token, code) -> countWrongCode(invitation)
                else -> offer(invitation, helperId)
            }
        }
    }

    /** The invitation with [tokenHash] if [helperId] can use it, with both accounts and its own row locked. */
    private fun lockInvitation(
        tokenHash: ByteArray,
        helperId: Long,
        now: Instant,
    ): ResultRow? {
        val userId =
            HelperInvitationsTable
                .select(HelperInvitationsTable.accountId)
                .where { HelperInvitationsTable.tokenHash eq tokenHash }
                .singleOrNull()
                ?.get(HelperInvitationsTable.accountId)
        return if (userId != null && lockAccounts(userId, helperId)) {
            HelperInvitationsTable
                .selectAll()
                .where { HelperInvitationsTable.tokenHash eq tokenHash }
                .forUpdate(ForUpdateOption.ForUpdate)
                .singleOrNull()
                ?.takeIf { it[HelperInvitationsTable.expiresAt] > now }
                ?.takeIf { it[HelperInvitationsTable.helperId] in setOf(null, helperId) }
        } else {
            null
        }
    }

    private fun isCode(
        invitation: ResultRow,
        token: String,
        code: String,
    ): Boolean = MessageDigest.isEqual(invitation[HelperInvitationsTable.codeHash], codeHash(token, code))

    private fun countWrongCode(invitation: ResultRow): RedeemInvitationResult {
        val id = invitation[HelperInvitationsTable.id]
        val wrong = invitation[HelperInvitationsTable.wrongCodes] + 1
        return if (wrong < MAX_WRONG_CODES) {
            HelperInvitationsTable.update({ HelperInvitationsTable.id eq id }) { it[wrongCodes] = wrong }
            RedeemInvitationResult.WrongCode
        } else {
            HelperInvitationsTable.deleteWhere { HelperInvitationsTable.id eq id }
            RedeemInvitationResult.NotValid
        }
    }

    private fun offer(
        invitation: ResultRow,
        helperId: Long,
    ): RedeemInvitationResult {
        val id = invitation[HelperInvitationsTable.id]
        val userId = invitation[HelperInvitationsTable.accountId]
        val refusal = refusal(userId, helperId)
        return if (refusal != null) {
            RedeemInvitationResult.Refused(refusal)
        } else {
            HelperInvitationsTable.update({ HelperInvitationsTable.id eq id }) {
                it[HelperInvitationsTable.helperId] = helperId
            }
            RedeemInvitationResult.Offered(
                id,
                userId,
                storedPermissions(invitation[HelperInvitationsTable.permissions]),
            )
        }
    }

    companion object {
        /** How long an invitation can be opened and answered (AC-6). */
        val VALIDITY: Duration = 48.hours

        /** The wrong code that ends the invitation (AC-7). */
        const val MAX_WRONG_CODES = 5

        private const val CODE_DIGITS = 6
        private const val CODES = 1_000_000
        private val random = SecureRandom()

        private fun newCode(): String = random.nextInt(CODES).toString().padStart(CODE_DIGITS, '0')

        /** The code's hash with the secret, never stored token as salt, so it cannot be found by trying all codes. */
        private fun codeHash(
            token: String,
            code: String,
        ): ByteArray = Tokens.hash(token + code)
    }
}
