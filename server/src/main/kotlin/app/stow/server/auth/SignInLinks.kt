package app.stow.server.auth

import app.stow.server.db.SignInTokens
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greater
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.util.Base64
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * One-time sign-in links (AC-6, ADR-0009), kept in `sign_in_tokens` so every
 * server instance on the database sees the same links.
 *
 * A token is 256 random bits from [SecureRandom], written as 43 base64url
 * characters. Only its SHA-256 hash is stored. A link works once, and only
 * for [VALIDITY] after it was made by [clock].
 */
class SignInLinks(
    private val database: Database,
    private val clock: Clock,
) {
    private val random = SecureRandom()

    /**
     * Stores a new link for [email], which must already be normalised with
     * [EmailAddresses.normalise], and returns its raw token. The raw token is
     * never stored or logged; it only goes into the email.
     */
    fun create(email: String): String {
        val bytes = ByteArray(TOKEN_BYTES).also(random::nextBytes)
        val token = encoder.encodeToString(bytes)
        val now = now()
        transaction(database) {
            SignInTokens.insert {
                it[tokenHash] = hash(token)
                it[SignInTokens.email] = email
                it[createdAt] = now
                it[expiresAt] = now + VALIDITY
            }
        }
        return token
    }

    /**
     * Uses the link with [token] and returns the address it was made for, or
     * null when the token is unknown, garbled, already used or expired; all of
     * these give the same null. Marking the link used is one conditional
     * `UPDATE`, so of two requests racing with one token only one wins.
     */
    fun consume(token: String): String? {
        if (!tokenFormat.matches(token)) return null
        val hash = hash(token)
        val now = now()
        return transaction(database) {
            val claimed =
                SignInTokens.update({
                    (SignInTokens.tokenHash eq hash) and
                        SignInTokens.usedAt.isNull() and
                        (SignInTokens.expiresAt greater now)
                }) { it[usedAt] = now }
            if (claimed == 1) {
                SignInTokens
                    .selectAll()
                    .where { SignInTokens.tokenHash eq hash }
                    .single()[SignInTokens.email]
            } else {
                null
            }
        }
    }

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }

    companion object {
        /** How long a link works after it was made (ADR-0009). */
        val VALIDITY: Duration = 15.minutes

        private const val TOKEN_BYTES = 32
        private val tokenFormat = Regex("[A-Za-z0-9_-]{43}")
        private val encoder = Base64.getUrlEncoder().withoutPadding()

        private fun hash(token: String): ByteArray {
            val sha256 = MessageDigest.getInstance("SHA-256")
            return sha256.digest(token.toByteArray(Charsets.UTF_8))
        }
    }
}
