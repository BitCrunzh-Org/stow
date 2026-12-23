package app.stow.client

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Slice 003 T-5, Android half (AC-8, AC-44 part): static checks of the Android Keystore token store in
 * `apps/android` that need no Android SDK, so they run in the agent sandbox as well as in CI (as
 * [AndroidShellTest]). The store's behaviour is tested in `apps/android/src/test` over fakes of its two ports;
 * these checks cover the Android adapters behind the ports, which unit tests cannot run (stubbed `android.jar`,
 * no Robolectric).
 *
 * What the tests expect in `apps/android/src/main` (package `app.stow.android.auth`):
 * - `KeystoreTokenStore(cipher: TokenCipher, prefs: TokenPrefs)`, and one class implementing each port.
 * - The `TokenCipher` adapter: an AES key made inside the `AndroidKeyStore` provider with
 *   `KeyGenerator.getInstance(KEY_ALGORITHM_AES, "AndroidKeyStore")` and a `KeyGenParameterSpec` for
 *   `PURPOSE_ENCRYPT` and `PURPOSE_DECRYPT`, `BLOCK_MODE_GCM`, `ENCRYPTION_PADDING_NONE`, read back through
 *   `KeyStore.getInstance("AndroidKeyStore")`; the cipher is `AES/GCM/NoPadding`, decrypts with a 128-bit
 *   `GCMParameterSpec` and takes the IV that the cipher picked on encrypt (`cipher.iv`). Non-exportable: no key
 *   bytes are made or read in the app (`SecretKeySpec`, `getEncoded`/`.encoded`), no randomised-IV opt-out,
 *   and no user authentication on the key (the background sync of ADR-0015 needs the token while the phone
 *   is locked; AC-8 asks for "after first unlock" on iOS, the same here).
 * - The `TokenPrefs` adapter: `getSharedPreferences(…, Context.MODE_PRIVATE)`, never a world-readable mode
 *   or external storage. Backups of those preferences are off by the manifest checks in [AndroidShellTest]
 *   (`allowBackup="false"`, data extraction rules that exclude everything); they are not repeated here.
 * - The Koin module of the Android app binds `TokenStore` to `KeystoreTokenStore` built from those two
 *   adapters; `MemoryTokenStore` is no longer used.
 * - The token store code does not touch the SQLite store (AC-8 "never written to the SQLite store").
 */
class AndroidTokenStoreShellTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/planner").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private val app by lazy { File(repoRoot(), "apps/android") }

    /** Code without comments, so a comment that names a class is not a finding. */
    private fun codeOnly(source: String): String =
        source
            .replace(Regex("""/\*[\s\S]*?\*/"""), " ")
            .replace(Regex("""(?<!:)//[^\n]*"""), " ")

    /** Main Kotlin and Java sources of the Android app, without comments, by file. */
    private val mainSources: Map<File, String> by lazy {
        File(app, "src/main")
            .walkTopDown()
            .filter { it.isFile && (it.extension == "kt" || it.extension == "java") }
            .associateWith { codeOnly(it.readText()) }
    }

    private val allCode: String by lazy { mainSources.values.joinToString("\n") }

    /** The names of the classes that implement [port] (`class Name(…) : Port`). */
    private fun implementations(port: String): Map<String, String> {
        val declaration = Regex("""\bclass\s+(\w+)[^{]*?:\s*(?:[\w.]+\s*,\s*)*$port\b""")
        val found =
            mainSources.values
                .flatMap { code -> declaration.findAll(code).map { it.groupValues[1] to code }.toList() }
                .filter { (name, _) -> name != "KeystoreTokenStore" }
                .toMap()
        if (found.isEmpty()) fail("apps/android/src/main should have a class that implements $port")
        return found
    }

    private val cipherCode: String by lazy { implementations("TokenCipher").values.joinToString("\n") }

    private val prefsCode: String by lazy { implementations("TokenPrefs").values.joinToString("\n") }

    private val storeCode: String by lazy {
        mainSources.values.firstOrNull { Regex("""\bclass\s+KeystoreTokenStore\b""").containsMatchIn(it) }
            ?: fail("apps/android/src/main should have a KeystoreTokenStore class")
    }

    private fun assertHas(
        code: String,
        pattern: String,
        what: String,
    ) {
        assertTrue(Regex(pattern).containsMatchIn(code), what)
    }

    private fun assertLacks(
        code: String,
        pattern: String,
        what: String,
    ) {
        assertFalse(Regex(pattern).containsMatchIn(code), what)
    }

    @Test
    fun `AC-8 the Android app keeps the session token in the Keystore token store`() {
        val binding = Regex("""single\s*<\s*TokenStore\s*>\s*\{\s*KeystoreTokenStore\s*\(""")
        assertTrue(
            binding.containsMatchIn(allCode),
            "the Android Koin module should bind TokenStore to KeystoreTokenStore",
        )
    }

    @Test
    fun `AC-8 the Android app no longer keeps the session in memory only`() {
        assertLacks(allCode, """\bMemoryTokenStore\b""", "the Android app should no longer use MemoryTokenStore")
    }

    @Test
    fun `AC-8 the Keystore token store is built from the Keystore cipher and the private preferences`() {
        val construction =
            Regex("""single\s*<\s*TokenStore\s*>\s*\{\s*KeystoreTokenStore\s*\(([\s\S]*?)\)\s*\}""")
                .find(allCode)
                ?.groupValues
                ?.get(1)
                ?: fail("the Android Koin module should bind TokenStore to KeystoreTokenStore(cipher, prefs)")
        for (port in listOf("TokenCipher", "TokenPrefs")) {
            val names = implementations(port).keys
            assertTrue(
                names.any { Regex("""\b$it\s*\(""").containsMatchIn(construction) },
                "KeystoreTokenStore should get the Android $port adapter (${names.joinToString()}): $construction",
            )
        }
    }

    @Test
    fun `AC-8 the token key lives in the Android Keystore`() {
        assertHas(cipherCode, "\"AndroidKeyStore\"", "the cipher should use the AndroidKeyStore provider")
        assertHas(
            cipherCode,
            """\bKeyStore\s*\.\s*getInstance\s*\(""",
            "the cipher should read its key back from the Android Keystore (KeyStore.getInstance)",
        )
    }

    @Test
    fun `AC-8 the token key is made inside the Android Keystore so it cannot be exported`() {
        assertHas(
            cipherCode,
            """\bKeyGenerator\s*\.\s*getInstance\s*\(\s*[^,()]+,\s*[^)]+\)""",
            "the key should be generated by the AndroidKeyStore provider (KeyGenerator.getInstance(alg, provider))",
        )
        assertHas(cipherCode, """\bKEY_ALGORITHM_AES\b""", "the key should be an AES key")
        assertHas(cipherCode, """\bKeyGenParameterSpec\b""", "the key should be described by a KeyGenParameterSpec")
        assertLacks(cipherCode, """\bSecretKeySpec\b""", "the app should never build a key from raw bytes")
        assertLacks(
            cipherCode,
            """\.\s*encoded\b|\bgetEncoded\s*\(""",
            "the app should never read the key's bytes",
        )
    }

    @Test
    fun `AC-8 the token key may only encrypt and decrypt with GCM and no padding`() {
        assertHas(cipherCode, """\bPURPOSE_ENCRYPT\b""", "the key should be for encryption")
        assertHas(cipherCode, """\bPURPOSE_DECRYPT\b""", "the key should be for decryption")
        assertHas(cipherCode, """\bBLOCK_MODE_GCM\b""", "the key should be limited to GCM")
        assertHas(cipherCode, """\bENCRYPTION_PADDING_NONE\b""", "the key should be limited to no padding")
        assertLacks(
            cipherCode,
            """setRandomizedEncryptionRequired\s*\(\s*false""",
            "the Keystore should pick every IV, so IVs are never reused",
        )
    }

    @Test
    fun `AC-8 the token is encrypted with AES GCM and the IV the cipher picked`() {
        assertHas(cipherCode, "\"AES/GCM/NoPadding\"", "the cipher should be AES/GCM/NoPadding")
        assertHas(cipherCode, """\bGCMParameterSpec\s*\(\s*128\b""", "decryption should use a 128-bit GCM tag")
        assertHas(
            cipherCode,
            """\.\s*iv\b|\bgetIV\s*\(""",
            "the IV should be the one the cipher picked on encrypt (cipher.iv)",
        )
    }

    @Test
    fun `AC-8 the token key needs no user authentication so a locked phone can still sync`() {
        assertLacks(
            cipherCode,
            """setUserAuthenticationRequired\s*\(\s*true""",
            "background sync needs the token without the user present",
        )
    }

    @Test
    fun `AC-8 the encrypted token is kept in app-private preferences`() {
        assertHas(prefsCode, """\bgetSharedPreferences\s*\(""", "the token should be kept in SharedPreferences")
        assertHas(prefsCode, """\bMODE_PRIVATE\b""", "the preferences should be private to the app (MODE_PRIVATE)")
        assertLacks(prefsCode, """\bMODE_WORLD_(READABLE|WRITEABLE)\b""", "no other app may read the token")
        assertLacks(
            prefsCode,
            """\bgetExternal\w*\s*\(|\bEnvironment\s*\.\s*getExternal""",
            "the token should never be written to external storage",
        )
    }

    @Test
    fun `AC-8 the token store never touches the SQLite store`() {
        val tokenCode = listOf(storeCode, cipherCode, prefsCode).joinToString("\n")
        assertLacks(
            tokenCode,
            """\bDriverFactory\b|\bSqlDriver\b|\bStowDatabase\b|\bapp\.stow\.client\.store\b|\bSQLite\w*\b""",
            "the session token must never be written to the SQLite store",
        )
    }

    @Test
    fun `AC-8 the token store code does not use android Base64 which is a stub in unit tests`() {
        assertLacks(
            storeCode,
            """\bandroid\.util\.Base64\b|\bimport\s+android\.""",
            "KeystoreTokenStore should be plain Kotlin (java.util.Base64 is fine) so its unit tests can run",
        )
    }
}
