package app.stow.android.auth

import app.stow.client.auth.TokenStore
import java.util.Base64

private const val TOKEN_KEY = "session"
private const val SEPARATOR = '.'

/**
 * The session token as AES-GCM ciphertext in app-private preferences, with the key in the Android Keystore
 * (slice 003 AC-8, AC-44). Plain Kotlin so it can be unit tested over fakes of its ports.
 *
 * A stored value that cannot be read (key lost or replaced, tampered, unreadable) means signed out: [get]
 * removes it and returns null. Nothing is logged.
 */
class KeystoreTokenStore(
    private val cipher: TokenCipher,
    private val prefs: TokenPrefs,
) : TokenStore {
    override suspend fun get(): String? {
        val stored = prefs.get(TOKEN_KEY) ?: return null
        val token = runCatching { String(cipher.decrypt(decode(stored)), Charsets.UTF_8) }.getOrNull()
        if (token == null) prefs.remove(TOKEN_KEY)
        return token
    }

    override suspend fun set(token: String) {
        // Encrypt first: when encryption fails, nothing is written.
        val sealed = cipher.encrypt(token.toByteArray(Charsets.UTF_8))
        prefs.put(TOKEN_KEY, encode(sealed))
    }

    override suspend fun clear() {
        prefs.remove(TOKEN_KEY)
    }

    private fun encode(sealed: SealedToken): String {
        val encoder = Base64.getEncoder()
        return encoder.encodeToString(sealed.iv) + SEPARATOR + encoder.encodeToString(sealed.ciphertext)
    }

    private fun decode(stored: String): SealedToken {
        val parts = stored.split(SEPARATOR)
        require(parts.size == 2 && parts.all { it.isNotEmpty() }) { "not a sealed token" }
        val decoder = Base64.getDecoder()
        return SealedToken(iv = decoder.decode(parts[0]), ciphertext = decoder.decode(parts[1]))
    }
}
