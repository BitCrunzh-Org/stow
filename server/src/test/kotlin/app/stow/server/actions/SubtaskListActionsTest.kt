package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.SessionTestSupport
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.subtask
import app.stow.server.testing.SubtaskTestSupport.withRawSubtasks
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test

/**
 * Spec 006 T-2, AC-2 (and the AC-1 limits as the server enforces them):
 * `AddTask` and `EditTask` carry the subtask list and the server stores it
 * in order. An edit that drops a subtask removes it and its done marks; a
 * rename or a reorder keeps the marks. A list over 20, a bad title or
 * duplicate ids make the whole request `400 {"result":"invalid_actions"}`
 * and nothing in it is applied.
 *
 * Contract as on `SubtaskTestSupport`. Readings chosen:
 * - The server stores titles trimmed (AC-1 "1 to 80 characters (trimmed)").
 * - Two subtasks with the same id in one task are a bad list (400), as the
 *   domain refuses them.
 *
 * "D" is Tuesday 15 December 2026, 09:00 in Copenhagen; plan settings of
 * [PlanServerTest].
 */
class SubtaskListActionsTest : PlanServerTest() {
    private val laundry = planTask("laundry")
    private val withSteps = withSubtasks(laundry, "Sortere tøj", "Starte maskinen", "Hænge op")

    private suspend fun HttpResponse.shouldBeInvalidActions() {
        status shouldBe HttpStatusCode.BadRequest
        StowJson.decodeFromString(ResultResponse.serializer(), bodyAsText()).result shouldBe "invalid_actions"
    }

    private fun addWith(
        clientActionId: String,
        taskId: String,
        subtasks: List<Pair<String, String>>,
    ): JsonObject = withRawSubtasks(actionJson(add(clientActionId, planTask(taskId))), subtasks)

    // ---- the list is stored in order ----

    @Test
    fun `AC-2 AddTask stores the subtask list in the order sent`() =
        withServer {
            val alice = signedIn(plan)

            shouldApply(alice.token, add("a1", withSteps))

            val stored = tasks.get(alice.id, "laundry").shouldNotBeNull()
            stored.subtasks shouldContainExactly withSteps.subtasks
            stored shouldBe withSteps
        }

    @Test
    fun `AC-2 AddTask without subtasks stores an empty list`() =
        withServer {
            val alice = signedIn(plan)

            shouldApply(alice.token, add("a1", laundry))

            tasks
                .get(alice.id, "laundry")
                .shouldNotBeNull()
                .subtasks
                .shouldBeEmpty()
        }

    @Test
    fun `AC-2 a task added by an older app without the subtasks field has no subtasks`() =
        withServer {
            val alice = signedIn(plan)
            val json = actionJson(add("a1", laundry))
            val old = JsonObject(json + ("task" to JsonObject(json.getValue("task") as JsonObject - "subtasks")))

            postActionsBody(alice.token, batchJson(listOf(old))).results() shouldContainExactly listOf(applied("a1"))

            tasks.get(alice.id, "laundry") shouldBe laundry
        }

    @Test
    fun `AC-2 AddTask stores exactly 20 subtasks with titles of 80 characters`() =
        withServer {
            val alice = signedIn(plan)
            val full = laundry.copy(subtasks = (1..20).map { subtask(it, "æ".repeat(79) + (it % 10)) })

            shouldApply(alice.token, add("a1", full))

            tasks.get(alice.id, "laundry") shouldBe full
        }

    @Test
    fun `AC-2 a subtask title with spaces around it is stored trimmed`() =
        withServer {
            val alice = signedIn(plan)
            val padded = laundry.copy(subtasks = listOf(subtask(1, "  Sortere tøj  ")))

            shouldApply(alice.token, add("a1", padded))

            tasks
                .get(alice.id, "laundry")
                .shouldNotBeNull()
                .subtasks shouldContainExactly listOf(subtask(1, "Sortere tøj"))
        }

    @Test
    fun `AC-2 EditTask replaces the list with the one sent, in its order`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            val list = listOf(subtask(3, "Hænge op"), subtask(4, "Lægge sammen"), subtask(1, "Sortere tøj"))
            val edited = laundry.copy(subtasks = list)

            shouldApply(alice.token, edit("e1", edited))

            tasks.get(alice.id, "laundry") shouldBe edited
        }

    @Test
    fun `AC-2 EditTask with an empty list removes every subtask`() =
        withServer {
            val alice = signedIn(plan, withSteps)

            shouldApply(alice.token, edit("e1", laundry))

            tasks.get(alice.id, "laundry") shouldBe laundry
        }

    @Test
    fun `AC-2 an edit of other fields keeps the subtasks sent with the task`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            val renamed = withSteps.copy(title = "Vaske tøj", energy = 2)

            shouldApply(alice.token, edit("e1", renamed))

            tasks.get(alice.id, "laundry") shouldBe renamed
        }

    // ---- done marks across edits ----

    @Test
    fun `AC-2 an edit that drops a subtask removes its done marks and keeps the others`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            postActions(alice.token, mark("m1", "laundry", D, "s1"), mark("m2", "laundry", D, "s2"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))
            val dropped = withSteps.copy(subtasks = withSteps.subtasks.filter { it.id != "s2" })

            shouldApply(alice.token, edit("e1", dropped))

            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-2 a subtask dropped and added again with the same id starts unticked`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            shouldApply(alice.token, mark("m1", "laundry", D, "s2"))
            val dropped = withSteps.copy(subtasks = withSteps.subtasks.filter { it.id != "s2" })

            postActions(alice.token, edit("e1", dropped), edit("e2", withSteps)).results() shouldContainExactly
                listOf(applied("e1"), applied("e2"))

            occurrence(alice.id, "laundry", D).subtasksDone.shouldBeEmpty()
        }

    @Test
    fun `AC-2 an edit that renames a subtask keeps its done mark`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))
            val renamed =
                withSteps.copy(subtasks = listOf(subtask(1, "Sortere hvidt og kulørt")) + withSteps.subtasks.drop(1))

            shouldApply(alice.token, edit("e1", renamed))

            tasks.get(alice.id, "laundry") shouldBe renamed
            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactly listOf("s1")
        }

    @Test
    fun `AC-2 an edit that reorders the subtasks keeps their done marks`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            postActions(alice.token, mark("m1", "laundry", D, "s1"), mark("m2", "laundry", D, "s3"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))
            val reordered = withSteps.copy(subtasks = withSteps.subtasks.reversed())

            shouldApply(alice.token, edit("e1", reordered))

            tasks.get(alice.id, "laundry") shouldBe reordered
            occurrence(alice.id, "laundry", D).subtasksDone shouldContainExactlyInAnyOrder listOf("s1", "s3")
        }

    @Test
    fun `AC-2 DeleteTask removes the task's subtasks and their done marks`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            shouldApply(alice.token, mark("m1", "laundry", D, "s1"))
            withClue("precondition: stored") {
                SessionTestSupport.count("subtasks", "account_id = ?", alice.id) shouldBe 3
                SessionTestSupport.count("subtask_done", "account_id = ?", alice.id) shouldBe 1
            }

            shouldApply(alice.token, delete("d1", "laundry"))

            SessionTestSupport.count("subtasks", "account_id = ?", alice.id) shouldBe 0
            SessionTestSupport.count("subtask_done", "account_id = ?", alice.id) shouldBe 0
        }

    // ---- a bad list is refused and nothing is applied ----

    @Test
    fun `AC-2 AddTask with 21 subtasks gets 400 invalid_actions and nothing in the request is applied`() =
        withServer {
            val alice = signedIn(plan)
            val valid = actionJson(add("a1", laundry))
            val tooMany = addWith("a2", "bad", (1..21).map { "s$it" to "Trin $it" })

            postActionsBody(alice.token, batchJson(listOf(valid, tooMany))).shouldBeInvalidActions()

            tasks.get(alice.id, "laundry").shouldBeNull()
            tasks.get(alice.id, "bad").shouldBeNull()
        }

    @Test
    fun `AC-2 AddTask with a bad subtask title gets 400 invalid_actions and nothing in the request is applied`() =
        withServer {
            val alice = signedIn(plan)
            val valid = actionJson(add("a1", laundry))

            badTitles.forEach { title ->
                withClue("title '$title'") {
                    val bad = addWith("a2", "bad", listOf("s1" to "Godt trin", "s2" to title))
                    postActionsBody(alice.token, batchJson(listOf(valid, bad))).shouldBeInvalidActions()
                    tasks.get(alice.id, "laundry").shouldBeNull()
                    tasks.get(alice.id, "bad").shouldBeNull()
                }
            }
        }

    @Test
    fun `AC-2 AddTask with a blank subtask id or two subtasks with the same id gets 400 invalid_actions`() =
        withServer {
            val alice = signedIn(plan)

            listOf(
                listOf("" to "Trin"),
                listOf("  " to "Trin"),
                listOf("s1" to "Trin et", "s1" to "Trin to"),
            ).forEach { list ->
                withClue("list $list") {
                    postActionsBody(alice.token, batchJson(listOf(addWith("a1", "bad", list)))).shouldBeInvalidActions()
                    tasks.get(alice.id, "bad").shouldBeNull()
                }
            }
        }

    @Test
    fun `AC-2 EditTask with 21 subtasks gets 400 and the task, its list and its marks stay as they were`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            shouldApply(alice.token, mark("m1", "laundry", D, "s2"))
            val before = occurrence(alice.id, "laundry", D)
            val tooMany = withRawSubtasks(actionJson(edit("e1", laundry)), (1..21).map { "s$it" to "Trin $it" })
            val alsoDelete = actionJson(Action.DeleteTask("d1", "laundry"))

            postActionsBody(alice.token, batchJson(listOf(alsoDelete, tooMany))).shouldBeInvalidActions()

            tasks.get(alice.id, "laundry") shouldBe withSteps
            occurrence(alice.id, "laundry", D) shouldBe before
        }

    @Test
    fun `AC-2 EditTask with a bad subtask title gets 400 and the task keeps its list`() =
        withServer {
            val alice = signedIn(plan, withSteps)
            val bad = withRawSubtasks(actionJson(edit("e1", withSteps)), listOf("s1" to "x".repeat(81)))

            postActionsBody(alice.token, batchJson(listOf(bad))).shouldBeInvalidActions()

            tasks.get(alice.id, "laundry") shouldBe withSteps
        }

    private companion object {
        val badTitles = listOf("", "   ", "x".repeat(81), " " + "y".repeat(81) + " ")
    }
}
