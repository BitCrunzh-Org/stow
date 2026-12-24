package app.stow.server.helper

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.shouldBe
import java.io.File
import kotlin.test.Test

/**
 * Slice 005 T-26 (AC-17, AC-45; design section 8): where the server makes something for `app.stow.api.helper` that
 * holds task text, read from the sources by path. A new place fails here until it is named, so that someone asks
 * what keeps private tasks out of it; `HelperPrivateMarkerTest` tests what comes out.
 */
class HelperTextSourceTest {
    private companion object {
        /** The fields that hold task text, or a part that does. */
        val TEXT = Regex("""\bval (title|note|subtasks?|overrides|task|planSettings)\b""")

        /** All but the serializer make lists for the user, and the alerts, which the serializer goes through. */
        val MADE_IN =
            mapOf(
                "HelperActivityDto" to "HelperActivityRows.kt",
                "HelperAlertDto" to "HelperAlertRows.kt",
                "ProposalDto" to "HelperProposals.kt",
            )
        const val SERIALIZER = "HelperSerializer.kt"
    }

    private val root =
        generateSequence(File(System.getProperty("user.dir")).absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").isFile && File(it, "shared/api").isDirectory }

    /** The Kotlin files under [folder] by name, without comments. */
    private fun sources(folder: String): Map<String, String> =
        File(root, folder)
            .walkTopDown()
            .filter { it.extension == "kt" }
            .associate { it.name to it.readText().replace(Regex("""/\*[\s\S]*?\*/|//[^\n]*"""), " ") }

    /** The classes in [code] with the fields between their brackets. */
    private fun classesIn(code: String): Map<String, String> =
        Regex("""\bclass (\w+)\(([\s\S]*?)\n\)""").findAll(code).associate { it.groupValues[1] to it.groupValues[2] }

    private val helperClasses by lazy {
        val files = sources("shared/api/src/commonMain/kotlin/app/stow/api/helper")
        files.values.map(::classesIn).reduce { all, more -> all + more }
    }

    @Test
    fun `AC-17 task text for a helper is put together only by the serializer`() {
        val withText = helperClasses.filterValues { TEXT.containsMatchIn(it) }.keys
        withText shouldContainAll MADE_IN.keys + listOf("HelperPlan", "HelperTaskDto", "HelperBusyDto")
        val server = sources("server/src/main/kotlin")

        withText.forEach { name ->
            val made = Regex("""(?<!\bclass )\b$name\(""")
            withClue(name) {
                server.filterValues { made.containsMatchIn(it) }.keys shouldBe setOf(MADE_IN[name] ?: SERIALIZER)
            }
        }
    }

    @Test
    fun `AC-17 nothing for a helper holds the user's own kinds of task and plan`() {
        val own = Regex("""\b(TaskDto|OccurrenceDto|BusyBlockDto|MoveDto|ChangesResponse)\b""")

        // The user's own list of what waits for their approval.
        helperClasses.filterValues { own.containsMatchIn(it) }.keys shouldBe setOf("ProposalDto")
    }
}
