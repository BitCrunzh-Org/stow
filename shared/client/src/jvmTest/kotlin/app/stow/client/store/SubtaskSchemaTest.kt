package app.stow.client.store

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Spec 006 T-3 (AC-5; plan 006 "shared/client": `Stow.sq` tables `subtask`
 * and `subtask_done`, same shape as the server): the two tables are in
 * `Stow.sq`, which is changed in place; the phone store has no `.sqm`
 * migrations (the trial app starts from a new store). Static scan of the
 * main source sets.
 */
class SubtaskSchemaTest {
    private fun clientSources(): File {
        val start = File(System.getProperty("user.dir")).absoluteFile
        val root =
            generateSequence(start) { it.parentFile }
                .firstOrNull { File(it, "settings.gradle.kts").isFile && File(it, "shared/client").isDirectory }
                ?: error("No repository root with settings.gradle.kts above $start")
        return File(root, "shared/client/src")
    }

    private fun mainFiles(extension: String): List<File> =
        clientSources()
            .listFiles()
            .orEmpty()
            .filter { it.isDirectory && !it.name.endsWith("Test") }
            .flatMap { dir -> dir.walkTopDown().filter { it.isFile && it.extension == extension }.toList() }

    private fun stowSq(): String =
        mainFiles("sq").singleOrNull { it.name == "Stow.sq" }?.readText() ?: error("shared/client has no Stow.sq")

    private fun columnsOf(
        sql: String,
        table: String,
    ): List<String> {
        val body =
            Regex(
                """CREATE\s+TABLE\s+$table\s*\((.*?)\);""",
                setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
            ).find(sql)
                ?.groupValues
                ?.get(1) ?: return emptyList()
        return body
            .replace(Regex("--[^\n]*"), " ")
            .split(",")
            .map { it.trim().substringBefore(" ").lowercase() }
            .filter { it.isNotEmpty() && it != "primary" && it != "foreign" && it != "unique" && it != "check" }
    }

    @Test
    fun `AC-5 Stow sq has a subtask table with task id title and position`() {
        val columns = columnsOf(stowSq(), "subtask")

        assertTrue(
            columns.containsAll(listOf("task_id", "id", "title", "position")),
            "subtask (task_id, id, title, position) expected, found $columns",
        )
    }

    @Test
    fun `AC-4 Stow sq has a subtask_done table keyed by task repeat date and subtask`() {
        val columns = columnsOf(stowSq(), "subtask_done")

        assertTrue(
            columns.containsAll(listOf("task_id", "repeat_date", "subtask_id")),
            "subtask_done (task_id, repeat_date, subtask_id) expected, found $columns",
        )
    }

    @Test
    fun `AC-5 the phone store has no sqm migrations`() {
        val migrations = mainFiles("sqm")

        assertTrue(migrations.isEmpty(), "Stow.sq is changed in place, no .sqm migrations: $migrations")
    }
}
