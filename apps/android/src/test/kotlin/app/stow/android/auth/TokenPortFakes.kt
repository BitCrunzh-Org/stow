package app.stow.android.auth

import java.security.UnrecoverableKeyException
import javax.crypto.AEADBadTagException

/**
 * Fakes for the two ports of [KeystoreTokenStore] (slice 003 T-5, Android half). The real app backs them with
 * the Android Keystore (`AES/GCM/NoPadding`) and the app's private `SharedPreferences`; Android unit tests run
 * against a stubbed `android.jar` and Robolectric is not in the library table, so the store itself is plain
 * Kotlin and is tested over these fakes.
 *
 * [FakeCipher] behaves like AES-GCM in the ways the store can see: every [TokenCipher.encrypt] picks a new
 * 12-byte IV, the ciphertext depends on the key and the IV, and [TokenCipher.decrypt] checks a tag and throws
 * [AEADBadTagException] on a wrong key, IV or ciphertext. It keeps no memory of what it encrypted, so a value
 * can only be read back when the store kept the IV next to the ciphertext.
 */
internal class FakeCipher(
    private var key: Byte = KEY,
) : TokenCipher {
    private var counter = 0

    /** Set when the Keystore key is gone (app data cleared, reinstall, lock screen removed). */
    var keyLost = false

    /** Set when the Keystore refuses to encrypt. */
    var failEncrypt = false

    /** The IVs handed to [decrypt], in order. */
    val decryptedIvs = mutableListOf<List<Byte>>()

    /** The IVs made by [encrypt], in order. */
    val madeIvs = mutableListOf<List<Byte>>()

    /** A new key under the same alias, as after a reinstall. */
    fun replaceKey() {
        key = (key + 1).toByte()
    }

    override fun encrypt(plaintext: ByteArray): SealedToken {
        if (failEncrypt) throw IllegalStateException("keystore unavailable")
        counter += 1
        val iv = ByteArray(IV_BYTES) { (counter * 31 + it * 7).toByte() }
        madeIvs += iv.toList()
        val body = ByteArray(plaintext.size) { (plaintext[it].toInt() xor stream(iv, it)).toByte() }
        return SealedToken(iv = iv, ciphertext = body + tag(iv, body))
    }

    override fun decrypt(sealed: SealedToken): ByteArray {
        if (keyLost) throw UnrecoverableKeyException("key is gone")
        decryptedIvs += sealed.iv.toList()
        val ciphertext = sealed.ciphertext
        if (sealed.iv.size != IV_BYTES || ciphertext.size < TAG_BYTES) throw AEADBadTagException("too short")
        val body = ciphertext.copyOfRange(0, ciphertext.size - TAG_BYTES)
        val tag = ciphertext.copyOfRange(ciphertext.size - TAG_BYTES, ciphertext.size)
        if (!tag.contentEquals(tag(sealed.iv, body))) throw AEADBadTagException("mac check failed")
        return ByteArray(body.size) { (body[it].toInt() xor stream(sealed.iv, it)).toByte() }
    }

    private fun stream(
        iv: ByteArray,
        index: Int,
    ): Int = (key.toInt() * 13 + iv[index % IV_BYTES].toInt() * 17 + index * 5 + 0x5A) and 0xFF

    private fun tag(
        iv: ByteArray,
        body: ByteArray,
    ): ByteArray {
        var h = key.toInt() * 131 + 7
        for (b in iv + body) {
            h = h * 31 + b.toInt()
        }
        return ByteArray(TAG_BYTES) { ((h ushr (it % 4 * 8)) + it * 11).toByte() }
    }

    private companion object {
        const val KEY: Byte = 42
        const val IV_BYTES = 12
        const val TAG_BYTES = 16
    }
}

/** App-private preferences in memory; [entries] is what would be on disk. */
internal class FakePrefs : TokenPrefs {
    val entries = linkedMapOf<String, String>()

    override fun get(key: String): String? = entries[key]

    override fun put(
        key: String,
        value: String,
    ) {
        entries[key] = value
    }

    override fun remove(key: String) {
        entries.remove(key)
    }

    /** Changes one character of every stored value, as a tampered or corrupted file would. */
    fun tamper() {
        for ((key, value) in entries.entries.toList()) {
            val middle = value.length / 2
            val swapped = if (value[middle] == 'A') 'B' else 'A'
            entries[key] = value.substring(0, middle) + swapped + value.substring(middle + 1)
        }
    }
}
