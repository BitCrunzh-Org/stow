package app.stow.server.actions

import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.Test

/**
 * T-38 (spec 003 AC-52; ADR-0016): the pictogram of a task through
 * `POST /api/actions`.
 *
 * Contract assumed here (for the implementer):
 * - `TaskDto.pictogram` (`String?`, default null, last field) is stored by
 *   `AddTask` and `EditTask` in a nullable column added by migration V10,
 *   and `TaskStore.get` gives it back exactly as sent. `EditTask` with
 *   `pictogram = null` clears it ("Fjern billede"). Task JSON without the
 *   field (an older app) is stored as no pictogram.
 * - The server checks only the format `[a-z0-9_]{1,64}`, not that the name
 *   is in the bundled set. An `AddTask` or `EditTask` with another format is
 *   invalid: the whole request gets `400 {"result":"invalid_actions"}` and
 *   nothing in it is applied, as for other values `AddTask` refuses.
 * - The pictogram belongs to the task, so the planner never changes it.
 *
 * Scenarios: "D" is Tuesday 15 December 2026, 09:00 in Copenhagen unless a
 * test says otherwise; the plan settings of [PlanServerTest].
 */
class TaskPictogramActionsTest : PlanServerTest() {
    /** "teeth": open for the day on D, with the Mulberry pictogram `brush_teeth`. */
    private val teeth = planTask("teeth").copy(pictogram = "brush_teeth")

    /** "laundry": open for the day on D, no pictogram. */
    private val laundry = planTask("laundry")

    private suspend fun HttpResponse.shouldBeInvalidActions() {
        status shouldBe HttpStatusCode.BadRequest
        StowJson.decodeFromString(ResultResponse.serializer(), bodyAsText()).result shouldBe "invalid_actions"
    }

    /** The action JSON of [action] with its task's pictogram set to [value], as a client could send it. */
    private fun withPictogram(
        action: JsonObject,
        value: JsonElement,
    ): JsonObject {
        val task = (action.getValue("task") as JsonObject).with("pictogram", value)
        return action.with("task", task)
    }

    // ---- AddTask and EditTask store the pictogram ----

    @Test
    fun `AC-52 AddTask stores the pictogram of the task`() =
        withServer {
            val alice = signedIn(plan)

            postActions(alice.token, add("a1", teeth)).results() shouldContainExactly listOf(applied("a1"))

            tasks.get(alice.id, "teeth") shouldBe teeth
            tasks.get(alice.id, "teeth")?.pictogram shouldBe "brush_teeth"
        }

    @Test
    fun `AC-52 AddTask without a pictogram stores none`() =
        withServer {
            val alice = signedIn(plan)

            postActions(alice.token, add("a1", laundry)).results() shouldContainExactly listOf(applied("a1"))

            tasks.get(alice.id, "laundry")?.pictogram.shouldBeNull()
        }

    @Test
    fun `AC-52 a pictogram name of 64 characters is stored whole`() =
        withServer {
            val alice = signedIn(plan)
            val long = planTask("long").copy(pictogram = "a_1".repeat(21) + "z")

            postActions(alice.token, add("a1", long)).results() shouldContainExactly listOf(applied("a1"))

            tasks.get(alice.id, "long") shouldBe long
        }

    @Test
    fun `AC-52 the server stores a well-formed name it does not know from the bundled set`() =
        withServer {
            val alice = signedIn(plan)
            val unknown = planTask("unknown").copy(pictogram = "not_in_the_app_yet_42")

            postActions(alice.token, add("a1", unknown)).results() shouldContainExactly listOf(applied("a1"))

            tasks.get(alice.id, "unknown") shouldBe unknown
        }

    @Test
    fun `AC-52 a task added by an older app without the field has no pictogram`() =
        withServer {
            val alice = signedIn(plan)
            val json = actionJson(add("a1", laundry))
            val task = JsonObject(json.getValue("task") as JsonObject - "pictogram")
            val old = json.with("task", task)

            postActionsBody(alice.token, batchJson(listOf(old))).results() shouldContainExactly listOf(applied("a1"))

            tasks.get(alice.id, "laundry") shouldBe laundry
            tasks.get(alice.id, "laundry")?.pictogram.shouldBeNull()
        }

    @Test
    fun `AC-52 EditTask sets a pictogram on a task that had none`() =
        withServer {
            val alice = signedIn(plan, laundry)
            val edited = laundry.copy(pictogram = "washing_machine")

            postActions(alice.token, edit("e1", edited)).results() shouldContainExactly listOf(applied("e1"))

            tasks.get(alice.id, "laundry") shouldBe edited
        }

    @Test
    fun `AC-52 EditTask changes the pictogram`() =
        withServer {
            val alice = signedIn(plan, teeth)
            val edited = teeth.copy(pictogram = "toothbrush")

            postActions(alice.token, edit("e1", edited)).results() shouldContainExactly listOf(applied("e1"))

            tasks.get(alice.id, "teeth") shouldBe edited
        }

    @Test
    fun `AC-52 EditTask without a pictogram clears it as Fjern billede does`() =
        withServer {
            val alice = signedIn(plan, teeth)
            val cleared = teeth.copy(pictogram = null)

            postActions(alice.token, edit("e1", cleared)).results() shouldContainExactly listOf(applied("e1"))

            tasks.get(alice.id, "teeth") shouldBe cleared
            tasks.get(alice.id, "teeth")?.pictogram.shouldBeNull()
        }

    @Test
    fun `AC-52 an edit of other fields keeps the pictogram sent with the task`() =
        withServer {
            val alice = signedIn(plan, teeth)
            val renamed = teeth.copy(title = "Børste tænder", energy = 2)

            postActions(alice.token, edit("e1", renamed)).results() shouldContainExactly listOf(applied("e1"))

            tasks.get(alice.id, "teeth")?.pictogram shouldBe "brush_teeth"
        }

    // ---- the format is checked ----

    @Test
    fun `AC-52 AddTask with a pictogram name in another format gets 400 and nothing in the request is applied`() =
        withServer {
            val alice = signedIn(plan)
            val valid = actionJson(add("a1", laundry))

            badNames.forEach { name ->
                val bad = withPictogram(actionJson(add("a2", planTask("bad"))), JsonPrimitive(name))

                withClue("pictogram '$name'") {
                    postActionsBody(alice.token, batchJson(listOf(valid, bad))).shouldBeInvalidActions()
                    tasks.get(alice.id, "laundry").shouldBeNull()
                    tasks.get(alice.id, "bad").shouldBeNull()
                }
            }
            postActions(alice.token, add("a1", laundry)).results() shouldContainExactly listOf(applied("a1"))
        }

    @Test
    fun `AC-52 EditTask with a pictogram name in another format gets 400 and the task keeps its pictogram`() =
        withServer {
            val alice = signedIn(plan, teeth)
            val bad = withPictogram(actionJson(edit("e1", teeth)), JsonPrimitive("Brush-Teeth"))

            postActionsBody(alice.token, batchJson(listOf(bad))).shouldBeInvalidActions()

            tasks.get(alice.id, "teeth") shouldBe teeth
        }

    @Test
    fun `AC-52 a pictogram that is not text gets 400`() =
        withServer {
            val alice = signedIn(plan)
            val bad = withPictogram(actionJson(add("a1", laundry)), JsonPrimitive(42))

            postActionsBody(alice.token, batchJson(listOf(bad))).status shouldBe HttpStatusCode.BadRequest

            tasks.get(alice.id, "laundry").shouldBeNull()
        }

    // ---- the planner leaves it alone ----

    @Test
    fun `AC-52 a task moved by the planner keeps its pictogram`() =
        withServer {
            // 22:30: D has ended with "teeth" not done, so it is re-planned to a later day.
            val alice = signedIn(plan, teeth)
            clock.setTo(at(D, time(22, 30)))

            tick(alice.token, plan)

            withClue("precondition: the planner moved it") {
                occurrence(alice.id, "teeth", D).date shouldBeGreaterThan D
            }
            tasks.get(alice.id, "teeth") shouldBe teeth
        }

    private companion object {
        val badNames =
            listOf(
                "",
                "x".repeat(65),
                "Brush_teeth",
                "brush-teeth",
                "brush teeth",
                "brush_teeth\n",
                "æble",
                "../secret",
            )
    }
}
