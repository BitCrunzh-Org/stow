package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changeLogSeqs
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.getChanges
import app.stow.server.testing.ChangeFeedTestSupport.isEmpty
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SessionTestSupport.signOut
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.slf4j.LoggerFactory
import kotlin.test.Test

/**
 * T-8 (AC-13, AC-19; ADR-0007; design §8.3, §8.5, §8.6): the change feed as
 * a route: sessions, accounts kept apart, the per-account sequence, refused
 * cursors and logs. The contract is described on `ChangeFeedTest`.
 */
class ChangesRouteTest : PlanServerTest() {
    // ---- AC-13: a session is needed ----

    @Test
    fun `AC-19 the change feed without a valid session gets the same 401 as every api route`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val cursor = snapshot(alice.token).cursor
            val signedOut = signIn("gone@example.test", clock)
            signOut(bearer = signedOut)
            val reference = client.get("/api/me").let { it.status to it.bodyAsText() }

            val answers =
                listOf(
                    getChanges(null),
                    getChanges(null, cursor),
                    getChanges("garbage"),
                    getChanges("A".repeat(43), cursor),
                    getChanges(signedOut),
                ).map { it.status to it.bodyAsText() }

            reference.first shouldBe HttpStatusCode.Unauthorized
            answers.toSet() shouldBe setOf(reference)
            answers.first().second shouldNotContain "Task a"
        }

    // ---- AC-19 with AC-13: accounts are kept apart ----

    @Test
    fun `AC-19 the full plan holds nothing of another account`() =
        withServer {
            val alice = signedIn(plan, planTask("a"), planTask("shared-id"))
            val bobsTasks = arrayOf(planTask("b"), planTask("shared-id", title = "Bob's own"))
            val bob = signedIn(plan, *bobsTasks, email = "bob@example.test")

            val feed = snapshot(alice.token).feed

            feed.tasks.map { it.id } shouldContainExactlyInAnyOrder listOf("a", "shared-id")
            feed.tasks.map { it.title } shouldContainExactlyInAnyOrder listOf("Task a", "Task shared-id")
            feed.occurrences.map { it.taskId }.toSet() shouldBe setOf("a", "shared-id")
            withClue("bob's account is set up") { snapshot(bob.token).feed.tasks.shouldHaveSize(2) }
        }

    @Test
    fun `AC-19 another account's changes never show up and never move this account's cursor`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val bob = signedIn(plan, planTask("b"), planTask("x"), email = "bob@example.test")
            val aliceBefore = snapshot(alice.token)

            postActions(
                bob.token,
                add("b1", planTask("c", date = day(2))),
                edit("b2", planTask("b", title = "Bob edits")),
                Action.MarkDone("b3", "b", D),
                delete("b4", "x"),
                Action.UpdatePlanSettings("b5", plan.copy(gracePeriodMinutes = 30)),
            )
            val aliceAfter = changesSince(alice.token, aliceBefore.cursor)

            withClue(aliceAfter.feed) { aliceAfter.feed.isEmpty() shouldBe true }
            aliceAfter.cursor shouldBe aliceBefore.cursor
        }

    @Test
    fun `AC-19 each account's change sequence counts on without gaps whatever other accounts do`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val bob = signedIn(plan, planTask("b"), email = "bob@example.test")

            repeat(3) { round ->
                postActions(alice.token, add("a$round", planTask("a$round", date = day(round + 1))))
                postActions(bob.token, add("b$round", planTask("b$round", date = day(round + 1))))
                postActions(bob.token, Action.MarkDone("bd$round", "b$round", day(round + 1)))
            }

            listOf("alice" to alice.id, "bob" to bob.id).forEach { (name, id) ->
                val seqs = changeLogSeqs(id)
                withClue(name) {
                    seqs.isEmpty() shouldBe false
                    seqs shouldContainExactly (seqs.first()..seqs.last()).toList()
                }
            }
        }

    @Test
    fun `AC-19 a client pulling while batches are being applied never skips a change`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val start = snapshot(alice.token)
            val ids = (1..8).map { "t$it" }
            val seen = mutableSetOf<String>()

            val results =
                coroutineScope {
                    val writers =
                        ids.map { id ->
                            async { postActions(alice.token, add("add-$id", planTask(id, date = day(2)))).results() }
                        }
                    var cursor = start.cursor
                    while (writers.any { !it.isCompleted }) {
                        val pull = changesSince(alice.token, cursor)
                        seen += pull.feed.tasks.map { it.id }
                        cursor = pull.cursor
                    }
                    val last = changesSince(alice.token, cursor)
                    seen += last.feed.tasks.map { it.id }
                    writers.awaitAll()
                }

            results.flatten() shouldContainExactlyInAnyOrder ids.map<String, ActionResult> { applied("add-$it") }
            seen shouldBe ids.toSet()
            val seqs = changeLogSeqs(alice.id)
            seqs shouldContainExactly (seqs.first()..seqs.last()).toList()
        }

    // ---- AC-19: a cursor the server did not give is refused ----

    @Test
    fun `AC-19 a since that is not a cursor of this account gets a fixed 400`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val bob = signedIn(plan, planTask("b"), email = "bob@example.test")
            repeat(20) { postActions(bob.token, add("b$it", planTask("b$it", date = day(1)))) }
            val aliceCursor = snapshot(alice.token).feed.cursor
            val bobCursor = snapshot(bob.token).feed.cursor
            withClue("precondition: bob's cursor is past alice's") { (bobCursor > aliceCursor) shouldBe true }

            val refused =
                listOf(
                    "abc",
                    "-1",
                    "1.5",
                    "0x10",
                    "99999999999999999999",
                    "Secret-Title-C8",
                    (aliceCursor + 1_000).toString(),
                    bobCursor.toString(),
                )
            refused.forEach { since ->
                val response = getChanges(alice.token, since)
                withClue(since) {
                    response.status shouldBe HttpStatusCode.BadRequest
                    response.json() shouldBe buildJsonObject { put("result", JsonPrimitive("invalid_cursor")) }
                }
            }
            withClue("alice's feed still works") {
                changesSince(alice.token, aliceCursor.toString()).feed.isEmpty() shouldBe true
            }
        }

    // ---- AC-19 with design §8.5, §8.6: no task text in logs ----

    @Test
    fun `AC-19 pulling the change feed logs no task text`() {
        val title = "Secret-Title-F3"
        val note = "Secret-Note-F3"
        LogCapture().use { logs ->
            withServer {
                val alice = signedIn(plan, planTask("a", title = title, note = note))
                val start = snapshot(alice.token)
                postActions(alice.token, edit("c1", planTask("a", title = "$title-2", note = note)))
                changesSince(alice.token, start.cursor)
                postActions(alice.token, delete("c2", "a"))
                changesSince(alice.token, start.cursor)
                getChanges(alice.token, title).bodyAsText() shouldNotContain title
            }
            LoggerFactory.getLogger(ChangesRouteTest::class.java).error("capture-probe-F3")

            val text = logs.text()
            text shouldContain "capture-probe-F3"
            listOf(title, note).forEach { marker -> withClue(marker) { text shouldNotContain marker } }
        }
    }
}
