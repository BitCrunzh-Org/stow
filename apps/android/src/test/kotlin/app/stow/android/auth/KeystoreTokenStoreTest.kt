package app.stow.android.auth

import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.security.InvalidKeyException
import java.security.KeyStoreException
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 003 T-5, Android half (AC-8, AC-44 part): the session token is kept only as ciphertext made with a key
 * in the Android Keystore, in the app's private preferences, so it survives an app restart.
 *
 * Expected types (package `app.stow.android.auth`, `apps/android/src/main`):
 * - `class SealedToken(val iv: ByteArray, val ciphertext: ByteArray)`: one AES-GCM result (ciphertext with tag).
 * - `interface TokenCipher { fun encrypt(plaintext: ByteArray): SealedToken; fun decrypt(sealed: SealedToken):
 *   ByteArray }`: [TokenCipher.encrypt] picks a fresh IV each time; [TokenCipher.decrypt] throws when the key is
 *   gone or the value was changed.
 * - `interface TokenPrefs { fun get(key: String): String?; fun put(key: String, value: String);
 *   fun remove(key: String) }`: strings in app-private preferences.
 * - `class KeystoreTokenStore(cipher: TokenCipher, prefs: TokenPrefs) : app.stow.client.auth.TokenStore`.
 *
 * Readings chosen:
 * - How the IV and ciphertext are put into one preference string is up to the store (for example Base64 with
 *   `java.util.Base64`; `android.util.Base64` is a stub in unit tests). The tests only ask that a fresh store
 *   with a fresh cipher can read it back, which needs the IV in the stored value.
 * - A stored value that cannot be read (key lost after a reinstall or a cleared lock screen, a new key, a
 *   tampered or unreadable value) means "signed out": `get()` returns null, removes the value and throws
 *   nothing, so the app shows the sign-in screen instead of crashing.
 */
class KeystoreTokenStoreTest {
    private val prefs = FakePrefs()
    private val cipher = FakeCipher()
    private val store = KeystoreTokenStore(cipher, prefs)

    @Test
    fun `AC-8 a saved token reads back`() {
        runBlocking<Unit> {
            store.set(TOKEN)

            assertEquals(TOKEN, store.get())
        }
    }

    @Test
    fun `AC-8 a store with nothing saved reads as signed out`() {
        runBlocking<Unit> {
            assertNull(store.get())
        }
    }

    @Test
    fun `AC-8 the token is kept in the app preferences`() {
        runBlocking<Unit> {
            store.set(TOKEN)

            assertEquals(1, prefs.entries.size, "the store should keep the token as one preference value")
        }
    }

    @Test
    fun `AC-8 the stored value is not the token in plain text`() {
        runBlocking<Unit> {
            store.set(TOKEN)

            val stored = prefs.entries.values.single()
            val plainForms =
                listOf(
                    TOKEN,
                    Base64.getEncoder().encodeToString(TOKEN.toByteArray()),
                    Base64.getUrlEncoder().withoutPadding().encodeToString(TOKEN.toByteArray()),
                    TOKEN.toByteArray().joinToString("") { "%02x".format(it) },
                )
            for (plain in plainForms) {
                assertFalse(plain in stored, "the stored value should not hold the token in plain text: $stored")
            }
            assertFalse(prefs.entries.keys.any { TOKEN in it }, "the preference key should not hold the token")
        }
    }

    @Test
    fun `AC-8 the stored value holds the IV so the token is read with the IV it was encrypted with`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            val _ = store.get()

            assertEquals(cipher.madeIvs.last(), cipher.decryptedIvs.last())
        }
    }

    @Test
    fun `AC-8 a fresh store and cipher over the same preferences read the token after a restart`() {
        runBlocking<Unit> {
            store.set(TOKEN)

            val afterRestart = KeystoreTokenStore(FakeCipher(), prefs)

            assertEquals(TOKEN, afterRestart.get())
        }
    }

    @Test
    fun `AC-8 saving a new token replaces the old one with a fresh IV`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            val first = prefs.entries.values.single()
            store.set(OTHER_TOKEN)

            assertEquals(OTHER_TOKEN, store.get())
            assertEquals(1, prefs.entries.size, "the old token should not be kept next to the new one")
            assertNotEquals(first, prefs.entries.values.single())
            assertNotEquals(cipher.madeIvs[0], cipher.madeIvs[1], "every save should use a new IV")
        }
    }

    @Test
    fun `AC-8 saving the same token twice stores a different value each time`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            val first = prefs.entries.values.single()
            store.set(TOKEN)

            assertNotEquals(first, prefs.entries.values.single(), "GCM must never reuse an IV under one key")
            assertEquals(TOKEN, store.get())
        }
    }

    @Test
    fun `AC-8 clear signs out and removes the stored value`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            store.clear()

            assertNull(store.get())
            assertTrue(prefs.entries.isEmpty(), "nothing of the token should stay on disk: ${prefs.entries}")
        }
    }

    @Test
    fun `AC-8 clear with nothing saved does nothing`() {
        runBlocking<Unit> {
            store.clear()

            assertNull(store.get())
            assertTrue(prefs.entries.isEmpty())
        }
    }

    @Test
    fun `AC-8 a cleared token stays gone after a restart`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            store.clear()

            assertNull(KeystoreTokenStore(FakeCipher(), prefs).get())
        }
    }

    @Test
    fun `AC-8 a token whose Keystore key is lost reads as signed out and is removed`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            cipher.keyLost = true

            assertNull(store.get())
            assertTrue(prefs.entries.isEmpty(), "a value that can no longer be read should be removed")
        }
    }

    @Test
    fun `AC-8 a token encrypted with an earlier key reads as signed out after a reinstall`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            val reinstalled = FakeCipher().apply { replaceKey() }

            assertNull(KeystoreTokenStore(reinstalled, prefs).get())
            assertTrue(prefs.entries.isEmpty(), "a value that can no longer be read should be removed")
        }
    }

    @Test
    fun `AC-8 a tampered stored value reads as signed out and is removed`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            prefs.tamper()

            assertNull(store.get())
            assertTrue(prefs.entries.isEmpty(), "a value that can no longer be read should be removed")
        }
    }

    @Test
    fun `AC-8 an unreadable stored value reads as signed out and is removed`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            val key = prefs.entries.keys.single()
            for (garbage in listOf("", "not a sealed token", "%%%", ":")) {
                prefs.entries[key] = garbage

                assertNull(store.get(), "the stored value \"$garbage\" should read as signed out")
                assertTrue(prefs.entries.isEmpty(), "the stored value \"$garbage\" should be removed")
            }
        }
    }

    @Test
    fun `AC-8 any Keystore error while reading reads as signed out`() {
        runBlocking<Unit> {
            val errors =
                listOf(
                    KeyStoreException("keystore not ready"),
                    InvalidKeyException("key invalidated"),
                    IllegalStateException("cipher broken"),
                )
            for (error in errors) {
                val prefs = FakePrefs()
                KeystoreTokenStore(FakeCipher(), prefs).set(TOKEN)
                val failing = ThrowingCipher(error)

                assertNull(KeystoreTokenStore(failing, prefs).get(), "${error::class.simpleName} should sign out")
                assertTrue(prefs.entries.isEmpty(), "${error::class.simpleName}: the value should be removed")
            }
        }
    }

    @Test
    fun `AC-8 the user can sign in again after an unreadable token`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            prefs.tamper()
            val _ = store.get()

            store.set(OTHER_TOKEN)

            assertEquals(OTHER_TOKEN, store.get())
        }
    }

    @Test
    fun `AC-8 a failed encryption never writes the token in plain text`() {
        runBlocking<Unit> {
            cipher.failEncrypt = true

            val _ = runCatching { store.set(TOKEN) }

            assertFalse(prefs.entries.values.any { TOKEN in it }, "the token must never be stored unencrypted")
            assertTrue(prefs.entries.isEmpty(), "nothing should be stored when encryption fails")
        }
    }

    @Test
    fun `AC-8 reading an unreadable token prints nothing`() {
        runBlocking<Unit> {
            store.set(TOKEN)
            cipher.keyLost = true

            val printed = capturePrinted { runBlocking { store.get() } }

            assertEquals("", printed, "the token store should log nothing")
        }
    }

    @Test
    fun `AC-8 saving and reading the token prints nothing`() {
        runBlocking<Unit> {
            val printed =
                capturePrinted {
                    runBlocking {
                        store.set(TOKEN)
                        store.get()
                        store.clear()
                    }
                }

            assertEquals("", printed, "the token store should log nothing")
        }
    }

    private fun capturePrinted(block: () -> Unit): String {
        val out = System.out
        val err = System.err
        val buffer = ByteArrayOutputStream()
        val capture = PrintStream(buffer, true)
        System.setOut(capture)
        System.setErr(capture)
        try {
            block()
        } finally {
            System.setOut(out)
            System.setErr(err)
        }
        return buffer.toString()
    }

    /** A cipher that encrypts nothing and fails every read with [error]. */
    private class ThrowingCipher(
        private val error: Exception,
    ) : TokenCipher {
        override fun encrypt(plaintext: ByteArray): SealedToken = throw error

        override fun decrypt(sealed: SealedToken): ByteArray = throw error
    }

    private companion object {
        const val TOKEN = "s3ss10n-T0ken_abcdefghijklmnopqrstuvwxyz0123456789"
        const val OTHER_TOKEN = "an0ther-T0ken_ZYXWVUTSRQPONMLKJIHGFEDCBA9876543210"
    }
}
