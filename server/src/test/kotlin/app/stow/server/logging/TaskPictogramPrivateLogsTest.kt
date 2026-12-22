package app.stow.server.logging

import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.planTask
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test

/**
 * T-38 (spec 003 AC-52 "is task content: it never appears in notifications,
 * logs or emails"; ADR-0016; design §8): the pictogram name is task content.
 * No log line holds it, when it is stored, changed, read back in the change
 * feed, or sent in a request that is refused; a refused request's answer
 * does not echo it.
 *
 * What a log may hold is checked on every event that reaches the Logback root
 * logger (see `LogCapture`). There is no helper serializer yet (helpers are a
 * later phase), so dropping a private task's pictogram for helpers is not
 * tested here.
 */
class TaskPictogramPrivateLogsTest : PlanServerTest() {
    private companion object {
        const val PICTOGRAM = "pictomarker_qm58_tandlaege"
        const val CHANGED = "pictomarker_hv27_kort"
        const val BAD = "PictoBadMarker Zr64"
        val MARKERS = listOf(PICTOGRAM, CHANGED, BAD, "pictomarker", "PictoBadMarker", "qm58", "hv27", "Zr64")
    }

    private val privateTask = planTask("p").copy(private = true, pictogram = PICTOGRAM)

    private fun badAdd(): JsonObject {
        val json = actionJson(add("a9", planTask("bad")))
        val task = (json.getValue("task") as JsonObject).with("pictogram", JsonPrimitive(BAD))
        return json.with("task", task)
    }

    @Test
    fun `AC-52 no log line holds the pictogram of a task`() {
        LogCapture().use { logs ->
            withServer {
                val alice = signedIn(plan, privateTask)
                val before = snapshot(alice.token)

                postActions(alice.token, edit("e1", privateTask.copy(pictogram = CHANGED)))
                    .results() shouldContainExactly listOf(applied("e1"))
                withClue("the feed carries the pictogram") {
                    changesSince(alice.token, before.cursor).feed.tasks.map { it.pictogram } shouldContainExactly
                        listOf(CHANGED)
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
    fun `AC-52 a refused request does not echo the pictogram in the answer`() =
        withServer {
            val alice = signedIn(plan)

            val response = postActionsBody(alice.token, batchJson(listOf(badAdd())))

            response.status shouldBe HttpStatusCode.BadRequest
            val body = response.bodyAsText()
            MARKERS.forEach { marker -> withClue("answer holds $marker") { body shouldNotContain marker } }
        }
}
