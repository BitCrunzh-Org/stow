package app.stow.android.auth

/** One AES-GCM result: the IV the cipher picked and the ciphertext with its tag (slice 003 AC-8). */
class SealedToken(
    val iv: ByteArray,
    val ciphertext: ByteArray,
)

/** Encrypts the session token with a key that never leaves the Android Keystore. */
interface TokenCipher {
    /** Encrypts [plaintext] under a fresh IV. */
    fun encrypt(plaintext: ByteArray): SealedToken

    /** Decrypts [sealed]; throws when the key is gone or the value was changed. */
    fun decrypt(sealed: SealedToken): ByteArray
}

/** Strings in the app's private preferences. */
interface TokenPrefs {
    fun get(key: String): String?

    fun put(
        key: String,
        value: String,
    )

    fun remove(key: String)
}
