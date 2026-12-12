package app.stow.server.testing

import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import java.io.File

/**
 * Files in the repository, found from the test's working directory (Gradle
 * runs the server tests in `server/`). Used by the T-12 tests (AC-24) that
 * pin the contents of `infra/`.
 */
object RepoFiles {
    val root: File by lazy {
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "CLAUDE.md").isFile }
            ?: error("No repository root above ${System.getProperty("user.dir")}")
    }

    fun file(path: String): File = File(root, path)

    /** The text of [path], failing with a readable message when it does not exist. */
    fun read(path: String): String {
        val file = file(path)
        withClue("$path must exist in the repository") { file.isFile shouldBe true }
        return file.readText()
    }

    /**
     * Every `STOW_…` environment variable named in the server's main source set
     * (Kotlin and resources, such as `logback.xml`): the variables a deployment
     * may need to set.
     */
    fun serverEnvironmentVariables(): Set<String> {
        val pattern = Regex("""\bSTOW_[A-Z][A-Z0-9_]*\b""")
        return file("server/src/main")
            .walkTopDown()
            .filter { it.isFile && it.extension in setOf("kt", "xml", "conf", "properties") }
            .flatMap { file -> pattern.findAll(file.readText()).map { it.value } }
            .toSortedSet()
    }
}
