package app.stow.server.logging

import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.subtask
import app.stow.server.testing.SubtaskTestSupport.withRawSubtasks
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlin.test.Test

/**
 * Spec 006 T-2, AC-13 (logs) and privacy rule 1 (design §8): subtask titles
 * are task content. No log line holds one, when a list is stored, changed,
 * ticked, read back in the change feed or sent in a request that is refused;
 * a refused request's answer does not echo it.
 *
 * What a log may hold is checked on every event that reaches the Logback root
 * logger (see `LogCapture`), as in `TaskPictogramPrivateLogsTest`. There is no
 * helper serializer yet (slice 005), so dropping a private task's subtasks
 * for helpers is not tested here.
 */
class SubtaskPrivateLogsTest : PlanServerTest() {
    private companion object {
        const val FIRST = "Subtaskmarker Qx47 kontakt laegen"
        const val RENAMED = "Subtaskmarker Wv93 ring til psykiater"
        const val BAD = "SubBadMarker Jk18 z"
        val MARKERS =
            listOf(FIRST, RENAMED, "Subtaskmarker", "SubBadMarker", "Qx47", "Wv93", "Jk18", "laegen", "psykiater")
    }

    private val privateTask =
        planTask("p").copy(private = true, subtasks = listOf(subtask(1, FIRST), subtask(2, "Trin 2")))

    /** An `AddTask` whose second subtask title is 81 characters long and holds [BAD]. */
    private fun badAdd() =
        withRawSubtasks(
            actionJson(add("a9", planTask("bad"))),
            listOf("s1" to "Trin", "s2" to BAD + "y".repeat(81 - BAD.length)),
        )

    @Test
    fun `AC-13 no log line holds a subtask title`() {
        LogCapture().use { logs ->
            withServer {
                val alice = signedIn(plan, privateTask)
                val before = snapshot(alice.token)

                postActions(
                    alice.token,
                    edit("e1", privateTask.copy(subtasks = listOf(subtask(1, RENAMED), subtask(2, "Trin 2")))),
                    mark("m1", "p", D, "s1"),
                    mark("m2", "p", D, "s9"),
                ).results().map { it.clientActionId } shouldContainExactly listOf("e1", "m1", "m2")
                withClue("the feed carries the subtask") {
                    val titles =
                        changesSince(alice.token, before.cursor)
                            .feed.tasks
                            .flatMap { it.subtasks }
                            .map { it.title }
                    titles shouldContainExactly listOf(RENAMED, "Trin 2")
                }
                snapshot(alice.token)
                postActionsBody(alice.token, batchJson(listOf(badAdd()))).status shouldBe HttpStatusCode.BadRequest
            }
            val captured = logs.text()
            withClue("the server logged its requests") { captured shouldContain "/api/actions" }
            MARKERS.forEach { marker -> withClue("log holds $marker") { captured shouldNotContain marker } }
        }
    }

    @Test
    fun `AC-13 a refused request does not echo a subtask title in the answer`() =
        withServer {
            val alice = signedIn(plan)

            val response = postActionsBody(alice.token, batchJson(listOf(badAdd())))

            response.status shouldBe HttpStatusCode.BadRequest
            val body = response.bodyAsText()
            MARKERS.forEach { marker -> withClue("answer holds $marker") { body shouldNotContain marker } }
        }

    @Test
    fun `AC-13 the answer to a MarkSubtask never holds a subtask title`() =
        withServer {
            val alice = signedIn(plan, privateTask)

            val response = postActions(alice.token, mark("m1", "p", D, "s1"), mark("m2", "p", D, "s9"))

            response.status shouldBe HttpStatusCode.OK
            val body = response.bodyAsText()
            MARKERS.forEach { marker -> withClue("answer holds $marker") { body shouldNotContain marker } }
            withClue("the tick was applied") { body shouldContain "m1" }
        }
}
