package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.OccurrenceDto
import app.stow.api.RepeatRuleDto
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanReadTestSupport.Preview
import app.stow.server.testing.PlanReadTestSupport.getPushPreview
import app.stow.server.testing.PlanReadTestSupport.pushPreview
import app.stow.server.testing.PlanReadTestSupport.stored
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.busyAllDayEnergy
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.PlanTestSupport.withoutId
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SessionTestSupport.signOut
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import org.slf4j.LoggerFactory
import kotlin.test.Test

/**
 * T-9 (AC-20, with AC-13; Tasks "Push the rest of the day, manual moves and
 * history"; design §8): `GET /api/push-preview`, what pushing the rest of
 * today would do, without saving anything.
 *
 * Scenarios are told in the user's time (Copenhagen, waking hours 08:00 to
 * 22:00); "D" is Tuesday 15 December 2026 (see [PlanServerTest]).
 *
 * Contract assumed here (for the implementer):
 * - `GET /api/push-preview`, inside `authenticate(SESSION_AUTH)`: without a
 *   valid session `401 {"result":"unauthorized"}`, as every `/api` route.
 *   No query parameters; "today" and "now" are the server clock in the
 *   user's time zone, as for the `PushRestOfToday` action.
 * - The answer is `200` JSON in the shared `StowJson` format, one object:
 *   `{"moves": [MoveDto…], "occurrences": [OccurrenceDto…], "staying": [OccurrenceDto…]}`.
 *   - `moves`: exactly the moves a `PushRestOfToday` sent at the same moment
 *     would store, in the order it would store them, each with the same
 *     task, from, to, reason, actor and `madeAt` (= now). Their `id` is not
 *     pinned, since nothing is stored.
 *   - `occurrences`: exactly the occurrences that push would change, each in
 *     the state it would store (any order).
 *   - `staying`: the Anchored occurrences still Planned on today, which the
 *     push leaves where they are (any order), as currently stored.
 * - Nothing is saved: tasks, occurrences, moves, signals, plan settings,
 *   change-log rows and applied actions stay exactly as they were, however
 *   often the preview is asked, also when "now" has moved on since the last
 *   stored re-plan. In particular the preview does not store occurrences the
 *   look-ahead window would add.
 * - Before the account has plan settings, a push changes nothing, so the
 *   preview is `200` with three empty lists.
 * - Only the signed-in account's plan is read (AC-13).
 * - No task title or note appears in logs (design §8.6).
 */
class PushPreviewRouteTest : PlanServerTest() {
    /** What the push action stores now, compared with what was stored [before] it. */
    private data class Pushed(
        val newMoves: List<MoveDto>,
        val changedOccurrences: List<OccurrenceDto>,
    )

    private suspend fun ApplicationTestBuilder.pushNow(
        user: User,
        today: LocalDate,
    ): Pushed {
        val before = stored(user.id)
        withClue("the real push") {
            postActions(user.token, Action.PushRestOfToday("push-now", today)).results() shouldContainExactly
                listOf(applied("push-now"))
        }
        val after = stored(user.id)
        return Pushed(
            newMoves = after.moves.drop(before.moves.size),
            changedOccurrences = after.occurrences.filter { it !in before.occurrences },
        )
    }

    // ---- The preview is what a push at the same moment does ----

    @Test
    fun `AC-20 the preview shows exactly the moves a push at the same moment then stores`() =
        withServer {
            val alice = withDayToPush()

            val preview = pushPreview(alice.token)
            val pushed = pushNow(alice, D)

            withClue("precondition: the push moved something") { pushed.newMoves.shouldNotBeEmpty() }
            preview.moves.map(::withoutId) shouldContainExactly pushed.newMoves.map(::withoutId)
        }

    @Test
    fun `AC-20 the preview lists the occurrences a push would change, each in the state the push stores`() =
        withServer {
            val alice = withDayToPush()

            val preview = pushPreview(alice.token)
            val pushed = pushNow(alice, D)

            preview.occurrences shouldContainExactlyInAnyOrder pushed.changedOccurrences
            preview.occurrences.map { it.taskId } shouldContainExactlyInAnyOrder listOf("p1", "p2")
        }

    @Test
    fun `AC-20 the preview's moves are push moves from today, made at the moment of the preview`() =
        withServer {
            val alice = withDayToPush()

            val preview = pushPreview(alice.token)

            preview.moves.map { it.taskId } shouldContainExactlyInAnyOrder listOf("p1", "p2")
            preview.moves.forEach { move ->
                withClue(move) {
                    move.reason shouldBe MoveReasonDto.Push
                    move.fromDate shouldBe D
                    move.madeAt shouldBe kotlinInstant(at(D, time(14)))
                    val target = preview.occurrences.single { it.taskId == move.taskId }
                    move.to shouldBe MoveTargetDto.Slot(target.date, target.time)
                }
            }
        }

    @Test
    fun `AC-20 a push that leaves a task waiting shows that in the preview, as the push then stores it`() =
        withServer {
            // Busy time uses every day's energy except on D+1, which holds one task: "a" fits there, "b" nowhere.
            clock.setTo(at(D, time(14)))
            val tight = settings(energyPerDay = 10, tasksPerDay = 1, busy = busyAllDayEnergy(10, day(1)))
            val alice = signedIn(tight, planTask("a"), planTask("b"))

            val preview = pushPreview(alice.token)
            val pushed = pushNow(alice, D)

            withClue("precondition: the push sent a task to the waiting list") {
                pushed.newMoves.map { it.to } shouldContainExactlyInAnyOrder
                    listOf(MoveTargetDto.Slot(day(1), null), MoveTargetDto.Waiting)
            }
            preview.moves.map(::withoutId) shouldContainExactly pushed.newMoves.map(::withoutId)
            preview.occurrences shouldContainExactlyInAnyOrder pushed.changedOccurrences
            preview.occurrences.map { it.status } shouldContainExactlyInAnyOrder listOf(PLANNED, WAITING)
        }

    // ---- Anchored tasks stay ----

    @Test
    fun `AC-20 the preview lists the Anchored tasks left today as staying, and nothing else`() =
        withServer {
            val alice = withDayToPush()
            val storedNow = plans.occurrences(alice.id)

            val preview = pushPreview(alice.token)

            preview.staying shouldContainExactlyInAnyOrder storedNow.filter { it.taskId in setOf("x", "y") }
        }

    @Test
    fun `AC-20 Anchored tasks never appear as moved in the preview`() =
        withServer {
            clock.setTo(at(D, time(14)))
            val anchored = setOf("a-open", "a-morning", "a-evening", "a-daily")
            val alice =
                signedIn(
                    plan,
                    planTask("a-open", anchored = true),
                    planTask("a-morning", time = time(10), anchored = true),
                    planTask("a-evening", time = time(20), anchored = true),
                    planTask("a-daily", anchored = true, repeat = RepeatRuleDto.Daily),
                    planTask("m"),
                )

            val preview = pushPreview(alice.token)

            preview.moves.filter { it.taskId in anchored }.shouldBeEmpty()
            preview.occurrences.filter { it.taskId in anchored }.shouldBeEmpty()
            preview.moves.map { it.taskId } shouldContainExactly listOf("m")
            val plannedToday =
                plans.occurrences(alice.id).filter { it.taskId in anchored && it.date == D && it.status == PLANNED }
            preview.staying shouldContainExactlyInAnyOrder plannedToday
        }

    // ---- Nothing is saved ----

    @Test
    fun `AC-20 a preview saves nothing, however often it is asked`() =
        withServer {
            val alice = withDayToPush()
            val before = stored(alice.id)

            val previews = List(3) { pushPreview(alice.token) }

            stored(alice.id) shouldBe before
            previews.toSet().size shouldBe 1
        }

    @Test
    fun `AC-20 a preview saves nothing when now has moved on to a later day since the last re-plan`() =
        withServer {
            val alice =
                signedIn(
                    plan,
                    planTask("r", repeat = RepeatRuleDto.Daily),
                    planTask("a", time = time(10), anchored = true, repeat = RepeatRuleDto.Daily),
                    planTask("t", date = day(2)),
                )
            val before = stored(alice.id)
            clock.setTo(at(day(2), time(14)))

            repeat(2) { pushPreview(alice.token) }

            stored(alice.id) shouldBe before
        }

    @Test
    fun `AC-20 after a push, the preview has nothing left to move and still shows the Anchored tasks`() =
        withServer {
            val alice = withDayToPush()
            pushNow(alice, D)

            val preview = pushPreview(alice.token)

            preview.moves.shouldBeEmpty()
            preview.occurrences.shouldBeEmpty()
            preview.staying.map { it.taskId } shouldContainExactlyInAnyOrder listOf("x", "y")
        }

    @Test
    fun `AC-20 with nothing left today the preview is empty`() =
        withServer {
            val alice = signedIn(plan, planTask("later", date = day(2)))

            pushPreview(alice.token) shouldBe Preview(emptyList(), emptyList(), emptyList())
        }

    @Test
    fun `AC-20 before any plan settings the preview is empty, as a push would change nothing`() =
        withServer {
            val token = signIn("new@example.test", clock)
            postActions(token, add("c1", planTask("t")))

            pushPreview(token) shouldBe Preview(emptyList(), emptyList(), emptyList())
        }

    // ---- AC-13: own data only, and a session is needed ----

    @Test
    fun `AC-20 the preview holds nothing of another account and leaves it unchanged`() =
        withServer {
            clock.setTo(at(D, time(14)))
            val alice = signedIn(plan, planTask("p"), planTask("anchor", anchored = true))
            val bob =
                signedIn(
                    plan,
                    planTask("b1"),
                    planTask("p"),
                    planTask("b-anchor", anchored = true),
                    email = "bob@example.test",
                )
            val bobBefore = stored(bob.id)

            val preview = pushPreview(alice.token)
            withClue("bob's plan") { stored(bob.id) shouldBe bobBefore }
            val pushed = pushNow(alice, D)

            preview.moves.map { it.taskId } shouldContainExactly listOf("p")
            preview.moves.map(::withoutId) shouldContainExactly pushed.newMoves.map(::withoutId)
            preview.occurrences shouldContainExactlyInAnyOrder pushed.changedOccurrences
            preview.staying.map { it.taskId } shouldContainExactly listOf("anchor")
        }

    @Test
    fun `AC-20 the push preview without a valid session gets the same 401 as every api route`() =
        withServer {
            val alice = withDayToPush()
            val before = stored(alice.id)
            val signedOut = signIn("gone@example.test", clock)
            signOut(bearer = signedOut)
            val reference = client.get("/api/me").let { it.status to it.bodyAsText() }

            val answers =
                listOf(
                    getPushPreview(null),
                    getPushPreview("garbage"),
                    getPushPreview("A".repeat(43)),
                    getPushPreview(signedOut),
                ).map { it.status to it.bodyAsText() }

            reference.first shouldBe HttpStatusCode.Unauthorized
            answers.toSet() shouldBe setOf(reference)
            stored(alice.id) shouldBe before
        }

    // ---- Design §8: no task text in logs ----

    @Test
    fun `AC-20 asking for the push preview logs no task text`() {
        val title = "Secret-Title-P9"
        val note = "Secret-Note-P9"
        LogCapture().use { logs ->
            withServer {
                clock.setTo(at(D, time(14)))
                val alice =
                    signedIn(
                        plan,
                        planTask("t", title = title, note = note),
                        planTask("a", anchored = true, title = "$title-anchored", note = note),
                    )
                pushPreview(alice.token).moves.shouldNotBeEmpty()
                getPushPreview(null).bodyAsText() shouldNotContain title
            }
            LoggerFactory.getLogger(PushPreviewRouteTest::class.java).error("capture-probe-P9")

            val text = logs.text()
            text shouldContain "capture-probe-P9"
            listOf(title, note).forEach { marker -> withClue(marker) { text shouldNotContain marker } }
        }
    }
}
