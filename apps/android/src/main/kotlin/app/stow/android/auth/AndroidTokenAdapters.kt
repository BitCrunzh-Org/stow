package app.stow.android.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val PROVIDER = "AndroidKeyStore"
private const val KEY_ALIAS = "stow.session"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val KEY_BITS = 256
private const val PREFS_FILE = "stow.session"

/**
 * [TokenCipher] over an AES key made inside the Android Keystore, so its bytes never reach the app (AC-8).
 * The Keystore picks every IV. No user authentication: background sync needs the token on a locked phone.
 */
internal class KeystoreTokenCipher : TokenCipher {
    override fun encrypt(plaintext: ByteArray): SealedToken {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val ciphertext = cipher.doFinal(plaintext)
        return SealedToken(iv = cipher.iv, ciphertext = ciphertext)
    }

    // 128 is the GCM tag length in bits, written out so the AC-8 shell check can see it.
    @Suppress("MagicNumber")
    override fun decrypt(sealed: SealedToken): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, existingKey() ?: error("no token key"), GCMParameterSpec(128, sealed.iv))
        return cipher.doFinal(sealed.ciphertext)
    }

    private fun existingKey(): SecretKey? {
        val keyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun key(): SecretKey = existingKey() ?: generateKey()

    private fun generateKey(): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER)
        val spec =
            KeyGenParameterSpec
                .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_BITS)
                .build()
        generator.init(spec)
        return generator.generateKey()
    }
}

/** [TokenPrefs] in the app's own private `SharedPreferences` file; backups are off for the whole app (AC-44). */
internal class PrivateTokenPrefs(
    context: Context,
) : TokenPrefs {
    private val prefs = context.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE)

    override fun get(key: String): String? = prefs.getString(key, null)

    override fun put(
        key: String,
        value: String,
    ) {
        val _ = prefs.edit().putString(key, value).commit()
    }

    override fun remove(key: String) {
        val _ = prefs.edit().remove(key).commit()
    }
}
