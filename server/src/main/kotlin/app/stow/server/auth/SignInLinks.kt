package app.stow.server.auth

import app.stow.server.db.SignInTokens
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * One-time sign-in links (AC-6, ADR-0009), kept in `sign_in_tokens` so every
 * server instance on the database sees the same links.
 *
 * A token is 256 random bits written as 43 base64url characters ([Tokens]).
 * Only its SHA-256 hash is stored. A link works once, and only
 * for [VALIDITY] after it was made by [clock].
 */
class SignInLinks(
    private val database: Database,
    private val clock: Clock,
) {
    /**
     * Stores a new link for [email], which must already be normalised with
     * [EmailAddresses.normalise], and returns its raw token. The raw token is
     * never stored or logged; it only goes into the email.
     */
    fun create(email: String): String {
        val token = Tokens.newToken()
        val now = now()
        transaction(database) {
            SignInTokens.insert {
                it[tokenHash] = Tokens.hash(token)
                it[SignInTokens.email] = email
                it[createdAt] = now
                it[expiresAt] = now + VALIDITY
            }
        }
        return token
    }

    /**
     * The address the link with [token] was made for, or null when the token
     * is unknown, garbled, already used or expired; all of these give the
     * same null. Unlike [consume], this does not use the link up, so a sign-in
     * that still needs a nickname can send the same link again (AC-7).
     */
    fun peek(token: String): String? {
        if (!Tokens.isWellFormed(token)) return null
        val hash = Tokens.hash(token)
        val now = now()
        return transaction(database) {
            SignInTokens
                .selectAll()
                .where { usable(hash, now) }
                .singleOrNull()
                ?.get(SignInTokens.email)
        }
    }

    /**
     * Uses the link with [token] and returns the address it was made for, or
     * null when the token is unknown, garbled, already used or expired; all of
     * these give the same null. Marking the link used is one conditional
     * `UPDATE`, so of two requests racing with one token only one wins.
     */
    fun consume(token: String): String? = transaction(database) { consumeInTransaction(token) }

    /**
     * [consume] inside the caller's open transaction on this database, so the
     * link is used up only if the rest of that transaction commits.
     */
    fun consumeInTransaction(token: String): String? {
        if (!Tokens.isWellFormed(token)) return null
        val hash = Tokens.hash(token)
        val now = now()
        val claimed = SignInTokens.update({ usable(hash, now) }) { it[usedAt] = now }
        return if (claimed == 1) {
            SignInTokens
                .selectAll()
                .where { SignInTokens.tokenHash eq hash }
                .single()[SignInTokens.email]
        } else {
            null
        }
    }

    private fun usable(
        hash: ByteArray,
        now: Instant,
    ): Op<Boolean> =
        (SignInTokens.tokenHash eq hash) and
            SignInTokens.usedAt.isNull() and
            (SignInTokens.expiresAt greater now)

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }

    companion object {
        /** How long a link works after it was made (ADR-0009). */
        val VALIDITY: Duration = 15.minutes
    }
}
