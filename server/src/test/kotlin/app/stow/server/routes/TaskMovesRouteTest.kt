package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.RepeatRuleDto
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanReadTestSupport.getTaskMoves
import app.stow.server.testing.PlanReadTestSupport.moveHistory
import app.stow.server.testing.PlanReadTestSupport.stored
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SessionTestSupport.signOut
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory
import kotlin.test.Test

/**
 * T-9 (AC-21, with AC-13; Tasks "Undo and move history"; design §8):
 * `GET /api/tasks/{id}/moves`, a task's full move history.
 *
 * Scenarios are told in the user's time (Copenhagen, waking hours 08:00 to
 * 22:00); "D" is Tuesday 15 December 2026 (see [PlanServerTest]).
 *
 * Contract assumed here (for the implementer):
 * - `GET /api/tasks/{id}/moves`, inside `authenticate(SESSION_AUTH)`: without
 *   a valid session `401 {"result":"unauthorized"}`, as every `/api` route.
 * - For a task of the signed-in account: `200` JSON in the shared `StowJson`
 *   format, `{"moves": [MoveDto…]}`: every stored move of that task, across
 *   all its occurrences (planner, push, by-hand and undo moves alike), oldest
 *   first, each exactly as `PlanStore.moves` reads it (id, task, old day and
 *   time, target, reason, actor, `madeAt`). A task that never moved has
 *   `{"moves": []}`.
 * - A task id the account does not have (another account's task, no such
 *   task, a deleted task), a blank id and an id over 64 characters all get
 *   `404 {"result":"not_found"}`, the same fixed body, which never repeats
 *   the id.
 * - Reading the history saves nothing, and no task title or note appears in
 *   logs or error bodies (design §8.6).
 */
class TaskMovesRouteTest : PlanServerTest() {
    private val notFound = HttpStatusCode.NotFound to """{"result":"not_found"}"""

    /** The status and the body, with a JSON body written compactly so spacing does not matter. */
    private suspend fun HttpResponse.statusAndBody(): Pair<HttpStatusCode, String> {
        val body = bodyAsText()
        return status to runCatching { Json.parseToJsonElement(body).toString() }.getOrDefault(body)
    }

    /**
     * Task "t" repeats every 7 days from D. Its D+7 occurrence is moved by
     * hand to D+9; at the end of D (22:30) the planner moves its D
     * occurrence on; at 14:00 on D+1 the user pushes the rest of the day and
     * then undoes that push. Task "other" is open on D and moves too.
     */
    private suspend fun ApplicationTestBuilder.withMovedTask(): User {
        clock.setTo(at(D, time(9)))
        val alice = signedIn(plan, planTask("t", repeat = RepeatRuleDto.EveryNDays(7)), planTask("other"))
        withClue("setup: hand move") {
            postActions(alice.token, Action.MoveByHand("h1", "t", day(7), day(9), null)).results() shouldContainExactly
                listOf(applied("h1"))
        }
        clock.setTo(at(D, time(22, 30)))
        tick(alice.token, plan)
        clock.setTo(at(day(1), time(14)))
        withClue("setup: push") {
            postActions(alice.token, Action.PushRestOfToday("h2", day(1))).results() shouldContainExactly
                listOf(applied("h2"))
        }
        val push = movesOf(alice.id, "t").last()
        withClue("setup: undo") {
            postActions(alice.token, Action.UndoMoves("h3", listOf(push.id))).results() shouldContainExactly
                listOf(applied("h3"))
        }
        return alice
    }

    // ---- The full history ----

    @Test
    fun `AC-21 the history holds every move of the task across its occurrences, oldest first`() =
        withServer {
            val alice = withMovedTask()

            val history = moveHistory(alice.token, "t")

            history shouldContainExactly movesOf(alice.id, "t")
            history.map { it.reason } shouldContainExactly
                listOf(MoveReasonDto.ByHand, MoveReasonDto.Automatic, MoveReasonDto.Push, MoveReasonDto.Undo)
        }

    @Test
    fun `AC-21 each move shows the old day, the new day, why and who made it`() =
        withServer {
            val alice = withMovedTask()

            val history = moveHistory(alice.token, "t")
            withClue("precondition: four moves") { history.size shouldBe 4 }
            val byHand = history[0]
            val automatic = history[1]
            val push = history[2]
            val undo = history[3]

            byHand.copy(id = 0) shouldBe
                MoveDto(
                    id = 0,
                    taskId = "t",
                    fromDate = day(7),
                    fromTime = null,
                    to = MoveTargetDto.Slot(day(9), null),
                    reason = MoveReasonDto.ByHand,
                    actor = ActorDto.USER,
                    madeAt = kotlinInstant(at(D, time(9))),
                )
            withClue("automatic move") {
                (automatic.fromDate to automatic.fromTime) shouldBe (D to null)
                automatic.to shouldBe MoveTargetDto.Slot(day(1), null)
                automatic.actor shouldBe ActorDto.PLANNER
                automatic.madeAt shouldBe kotlinInstant(at(D, time(22, 30)))
            }
            withClue("push move") {
                push.fromDate shouldBe day(1)
                push.madeAt shouldBe kotlinInstant(at(day(1), time(14)))
            }
            withClue("undo move") {
                val pushedTo = push.to as MoveTargetDto.Slot
                (undo.fromDate to undo.fromTime) shouldBe (pushedTo.date to pushedTo.time)
                undo.to shouldBe MoveTargetDto.Slot(day(1), null)
                undo.actor shouldBe ActorDto.USER
                occurrence(alice.id, "t", D).date shouldBe day(1)
            }
        }

    @Test
    fun `AC-21 the history holds only that task's moves`() =
        withServer {
            val alice = withMovedTask()
            withClue("precondition: other moved too") { movesOf(alice.id, "other").shouldNotBeEmpty() }

            moveHistory(alice.token, "other") shouldContainExactly movesOf(alice.id, "other")
            moveHistory(alice.token, "t").map { it.taskId }.toSet() shouldBe setOf("t")
        }

    @Test
    fun `AC-21 a task that never moved has an empty history`() =
        withServer {
            val alice = signedIn(plan, planTask("still", date = day(3)))

            moveHistory(alice.token, "still").shouldBeEmpty()
        }

    @Test
    fun `AC-21 a task id of 64 characters is found`() =
        withServer {
            val id = "k".repeat(64)
            val alice = signedIn(plan, planTask(id, date = day(2)))
            postActions(alice.token, Action.MoveByHand("c1", id, day(2), day(4), null))

            moveHistory(alice.token, id) shouldContainExactly movesOf(alice.id, id)
            moveHistory(alice.token, id).map { it.reason } shouldContainExactly listOf(MoveReasonDto.ByHand)
        }

    @Test
    fun `AC-21 reading the history saves nothing`() =
        withServer {
            val alice = withMovedTask()
            val before = stored(alice.id)

            repeat(2) { moveHistory(alice.token, "t") }

            stored(alice.id) shouldBe before
        }

    // ---- AC-13: own data only ----

    @Test
    fun `AC-21 another account's task, a missing task and a deleted task get the same 404`() =
        withServer {
            val alice = signedIn(plan, planTask("gone", date = day(2)), planTask("mine", date = day(2)))
            postActions(alice.token, Action.MoveByHand("c1", "gone", day(2), day(4), null))
            postActions(alice.token, delete("c2", "gone"))
            val bob = signedIn(plan, planTask("bobs", date = day(2)), email = "bob@example.test")
            postActions(bob.token, Action.MoveByHand("b1", "bobs", day(2), day(5), null))

            val answers =
                listOf("bobs", "never-was", "gone").map { id ->
                    withClue(id) { getTaskMoves(alice.token, id).statusAndBody() }
                }

            answers.toSet() shouldBe setOf(notFound)
            withClue("bob still sees his own") { moveHistory(bob.token, "bobs").shouldNotBeEmpty() }
        }

    @Test
    fun `AC-21 with the same task id in two accounts, each sees only their own moves`() =
        withServer {
            val alice = signedIn(plan, planTask("same", date = day(2)))
            val bob = signedIn(plan, planTask("same", date = day(2)), email = "bob@example.test")
            postActions(bob.token, Action.MoveByHand("b1", "same", day(2), day(5), null))
            postActions(bob.token, Action.MoveByHand("b2", "same", day(2), day(6), null))

            moveHistory(alice.token, "same").shouldBeEmpty()
            moveHistory(bob.token, "same") shouldContainExactly movesOf(bob.id, "same")
        }

    @Test
    fun `AC-21 a blank task id or one over 64 characters gets the same 404`() =
        withServer {
            val alice = signedIn(plan, planTask("a".repeat(64), date = day(2)))

            val answers =
                listOf("%20", "%20%20%20", "%09", "a".repeat(65), "b".repeat(300)).map { id ->
                    withClue(id) { getTaskMoves(alice.token, id).statusAndBody() }
                }

            answers.toSet() shouldBe setOf(notFound)
        }

    // ---- AC-13: a session is needed ----

    @Test
    fun `AC-21 the move history without a valid session gets the same 401 as every api route`() =
        withServer {
            val alice = signedIn(plan, planTask("t", date = day(2)))
            postActions(alice.token, Action.MoveByHand("c1", "t", day(2), day(4), null))
            val signedOut = signIn("gone@example.test", clock)
            signOut(bearer = signedOut)
            val reference = client.get("/api/me").let { it.status to it.bodyAsText() }

            val answers =
                listOf(
                    getTaskMoves(null, "t"),
                    getTaskMoves(null, "never-was"),
                    getTaskMoves("garbage", "t"),
                    getTaskMoves("A".repeat(43), "t"),
                    getTaskMoves(signedOut, "t"),
                ).map { it.status to it.bodyAsText() }

            reference.first shouldBe HttpStatusCode.Unauthorized
            answers.toSet() shouldBe setOf(reference)
        }

    // ---- Design §8: no task text in logs or error bodies ----

    @Test
    fun `AC-21 reading move histories logs no task text and the 404 body holds none`() {
        val title = "Secret-Title-H9"
        val note = "Secret-Note-H9"
        LogCapture().use { logs ->
            withServer {
                val alice = signedIn(plan, planTask("t", date = day(2), title = title, note = note))
                postActions(alice.token, Action.MoveByHand("c1", "t", day(2), day(4), null))
                val bob = signedIn(plan, planTask("u", date = day(2), title = title, note = note), email = "b@x.test")

                moveHistory(alice.token, "t").shouldNotBeEmpty()
                val refused = getTaskMoves(bob.token, "t")
                refused.status shouldBe HttpStatusCode.NotFound
                val body = refused.bodyAsText()
                listOf(title, note).forEach { marker -> withClue(marker) { body shouldNotContain marker } }
                Json.parseToJsonElement(body) shouldBe JsonObject(mapOf("result" to JsonPrimitive("not_found")))
            }
            LoggerFactory.getLogger(TaskMovesRouteTest::class.java).error("capture-probe-H9")

            val text = logs.text()
            text shouldContain "capture-probe-H9"
            listOf(title, note).forEach { marker -> withClue(marker) { text shouldNotContain marker } }
        }
    }
}
