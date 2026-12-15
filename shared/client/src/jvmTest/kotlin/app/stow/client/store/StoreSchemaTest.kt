package app.stow.client.store

import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-3 schema checks (AC-8, AC-12). The session token is never written to the
 * SQLite store, so no SQLDelight file of `shared/client` names a token, and
 * the store code does not touch the token store. Static scans of the main
 * source sets, with the scanner tested on samples so a broken scanner cannot
 * pass silently.
 */
class StoreSchemaTest {
    private fun repoRoot(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        return generateSequence(start) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/client").isDirectory }
            ?: error("No repository root with settings.gradle.kts above $start")
    }

    private fun mainSourceSets(): List<File> =
        File(repoRoot(), "shared/client/src")
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.endsWith("Test") }

    private fun sqlFiles(): List<File> =
        mainSourceSets().flatMap { dir ->
            dir.walkTopDown().filter { it.isFile && (it.extension == "sq" || it.extension == "sqm") }.toList()
        }

    private fun storeSources(): List<File> =
        mainSourceSets().flatMap { dir ->
            File(dir, "kotlin/app/stow/client/store")
                .walkTopDown()
                .filter { it.isFile && it.extension == "kt" }
                .toList()
        }

    /** SQL without `--` line comments and block comments. */
    private fun withoutComments(sql: String): String =
        sql.replace(Regex("""/\*.*?\*/""", RegexOption.DOT_MATCHES_ALL), " ").replace(Regex("--[^\n]*"), " ")

    private val tokenWord = Regex("token", RegexOption.IGNORE_CASE)

    private val tokenStoreUse = Regex("""app\.stow\.client\.auth|\bTokenStore\b|SecureTokenStore""")

    @Test
    fun `AC-12 the store schema is written in SQLDelight files`() {
        assertTrue(
            sqlFiles().isNotEmpty(),
            "shared/client should have SQLDelight .sq files, so the scan below proves something",
        )
    }

    @Test
    fun `AC-8 no table or column in the SQLite store holds a token`() {
        val found =
            sqlFiles().flatMap { file ->
                withoutComments(file.readText())
                    .lines()
                    .filter { tokenWord.containsMatchIn(it) }
                    .map { "${file.relativeTo(repoRoot())}: ${it.trim()}" }
            }

        assertTrue(found.isEmpty(), "the session token must never be written to SQLite:\n" + found.joinToString("\n"))
    }

    @Test
    fun `AC-8 the store code does not use the token store`() {
        val sources = storeSources()
        assertTrue(sources.isNotEmpty(), "shared/client should have main sources in app.stow.client.store")

        val found = sources.filter { tokenStoreUse.containsMatchIn(it.readText()) }.map { it.relativeTo(repoRoot()) }

        assertTrue(found.isEmpty(), "the store must not read or write the session token: $found")
    }

    @Test
    fun `AC-8 the token scanner finds tokens in columns and ignores comments`() {
        assertTrue(tokenWord.containsMatchIn(withoutComments("  session_token TEXT NOT NULL,")))
        assertTrue(tokenWord.containsMatchIn(withoutComments("CREATE TABLE auth_Token (value TEXT);")))
        assertFalse(tokenWord.containsMatchIn(withoutComments("-- the token lives in the Keychain, not here")))
        assertFalse(tokenWord.containsMatchIn(withoutComments("/* no token\n here */ cursor INTEGER")))
        assertTrue(tokenStoreUse.containsMatchIn("import app.stow.client.auth.TokenStore"))
        assertFalse(tokenStoreUse.containsMatchIn("import app.stow.api.ChangeFeed"))
    }
}
