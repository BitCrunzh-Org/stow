package app.stow.server.auth

import app.stow.server.db.Sessions
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * Sessions (AC-8, ADR-0009), kept in `sessions` so every server instance sees
 * the same ones. A session token is like a link token ([Tokens]); only its
 * SHA-256 hash is stored. A session ends after [IDLE_LIMIT] without use, and
 * each use moves its last use to now by [clock].
 */
class SessionStore(
    private val database: Database,
    private val clock: Clock,
) {
    /**
     * Starts a session for [accountId] inside the caller's open transaction on
     * this database and returns its raw token, which is never stored or logged.
     */
    fun startInTransaction(accountId: Long): String {
        val token = Tokens.newToken()
        val now = now()
        Sessions.insert {
            it[tokenHash] = Tokens.hash(token)
            it[Sessions.accountId] = accountId
            it[createdAt] = now
            it[lastUsedAt] = now
        }
        return token
    }

    /**
     * The account of the session with [token], or null when there is no such
     * session or it was last used more than [IDLE_LIMIT] ago. An accepted use
     * moves the last use to now. A session found too old is deleted, so it
     * stays ended.
     */
    fun authenticate(token: String): Long? {
        if (!Tokens.isWellFormed(token)) return null
        val hash = Tokens.hash(token)
        val now = now()
        return transaction(database) {
            val row =
                Sessions
                    .selectAll()
                    .where { Sessions.tokenHash eq hash }
                    .forUpdate()
                    .singleOrNull()
            when {
                row == null -> {
                    null
                }

                now - row[Sessions.lastUsedAt] > IDLE_LIMIT -> {
                    Sessions.deleteWhere { Sessions.id eq row[Sessions.id] }
                    null
                }

                else -> {
                    Sessions.update({ Sessions.id eq row[Sessions.id] }) { it[lastUsedAt] = now }
                    row[Sessions.accountId]
                }
            }
        }
    }

    /** Ends the session with [token] at once; nothing happens when there is none. */
    fun end(token: String) {
        if (!Tokens.isWellFormed(token)) return
        val hash = Tokens.hash(token)
        transaction(database) { Sessions.deleteWhere { Sessions.tokenHash eq hash } }
    }

    private fun now(): Instant {
        val instant = clock.instant()
        return Instant.fromEpochSeconds(instant.epochSecond, instant.nano)
    }

    companion object {
        /** A session ends after this long without use (owner answer to #46). */
        val IDLE_LIMIT: Duration = 90.days
    }
}
