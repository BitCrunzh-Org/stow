package app.stow.server.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Secret tokens for sign-in links and sessions (ADR-0009): 256 random bits
 * from [SecureRandom], written as 43 base64url characters. Only their SHA-256
 * hash is ever stored.
 */
internal object Tokens {
    private const val TOKEN_BYTES = 32
    private val format = Regex("[A-Za-z0-9_-]{43}")
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val random = SecureRandom()

    fun newToken(): String = encoder.encodeToString(ByteArray(TOKEN_BYTES).also(random::nextBytes))

    /** Whether [token] can be a token at all; anything else is rejected without a database lookup. */
    fun isWellFormed(token: String): Boolean = format.matches(token)

    /** The SHA-256 hash of the token's UTF-8 text, as stored. */
    fun hash(token: String): ByteArray = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
}
