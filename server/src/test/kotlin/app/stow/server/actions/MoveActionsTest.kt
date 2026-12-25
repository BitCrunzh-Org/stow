package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.MoveDto
import app.stow.api.MoveReasonDto
import app.stow.api.MoveTargetDto
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.domain.OccurrenceStatus.PLANNED
import app.stow.domain.OccurrenceStatus.WAITING
import app.stow.planner.Actor
import app.stow.planner.Planner
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanServerTest.Companion.UNKNOWN_MOVE_ID
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plannerInput
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.PlanTestSupport.withoutId
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.comparables.shouldBeGreaterThanOrEqualTo
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.test.Test

/**
 * T-7 (AC-15, AC-16; Tasks "Push the rest of the day, manual moves and
 * history", "Expired tasks"): MoveByHand, Unanchor, PushRestOfToday,
 * UndoMoves and ReplanExpired.
 * Scenarios and the contract are described on [PlanServerTest].
 */
class MoveActionsTest : PlanServerTest() {
    // ---- MoveByHand ----

    @Test
    fun `AC-15 MoveByHand puts the task on the chosen day and logs the move as by hand by the user`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2)))

            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(4), null)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "t1", day(2))
            stored.date shouldBe day(4)
            stored.time shouldBe null
            stored.status shouldBe PLANNED
            stored.handPlaced shouldBe true
            movesOf(alice.id, "t1").map(::withoutId) shouldContainExactly
                listOf(
                    MoveDto(
                        id = 0,
                        taskId = "t1",
                        fromDate = day(2),
                        fromTime = null,
                        to = MoveTargetDto.Slot(day(4), null),
                        reason = MoveReasonDto.ByHand,
                        actor = ActorDto.USER,
                        madeAt = kotlinInstant(at(D, time(9))),
                    ),
                )
        }

    @Test
    fun `AC-15 MoveByHand moves a fixed-time task to the chosen day and time`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2), time = time(10)))

            val response = postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(3), time(15)))
            response.results() shouldContainExactly listOf(applied("c1"))

            val stored = occurrence(alice.id, "t1", day(2))
            (stored.date to stored.time) shouldBe (day(3) to time(15))
            movesOf(alice.id, "t1").single().to shouldBe MoveTargetDto.Slot(day(3), time(15))
        }

    @Test
    fun `AC-15 MoveByHand may put a task on a day over its capacity, and it stays there`() =
        withServer {
            val onePerDay = settings(tasksPerDay = 1)
            val full = planTask("a", date = day(3), anchored = true)
            val alice = signedIn(onePerDay, full, planTask("t1", date = day(2)))

            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(3), null)).results() shouldContainExactly
                listOf(applied("c1"))
            clock.setTo(at(D, time(15)))
            tick(alice.token, onePerDay)

            occurrence(alice.id, "t1", day(2)).date shouldBe day(3)
            occurrence(alice.id, "a", day(3)).date shouldBe day(3)
        }

    @Test
    fun `AC-15 MoveByHand places a waiting task on the chosen day`() =
        withServer {
            val alice = withBWaiting()

            postActions(alice.token, Action.MoveByHand("c1", "b", D, day(5), null)).results() shouldContainExactly
                listOf(applied("c1"))

            val b = occurrence(alice.id, "b", D)
            b.status shouldBe PLANNED
            b.date shouldBe day(5)
            b.handPlaced shouldBe true
            b.waitingSince shouldBe null
        }

    // ---- Unanchor ----

    @Test
    fun `AC-15 Unanchor makes the task movable and changes nothing else about it`() =
        withServer {
            val anchored = planTask("a", date = day(2), anchored = true, title = "Tandlæge")
            val alice = signedIn(plan, anchored)

            postActions(alice.token, Action.Unanchor("c1", "a")).results() shouldContainExactly listOf(applied("c1"))

            tasks.get(alice.id, "a") shouldBe anchored.copy(anchored = false)
        }

    @Test
    fun `AC-15 after Unanchor the task can be moved by hand in the same batch`() =
        withServer {
            val alice = signedIn(plan, planTask("a", date = day(2), anchored = true))

            val response =
                postActions(
                    alice.token,
                    Action.Unanchor("c1", "a"),
                    Action.MoveByHand("c2", "a", day(2), day(4), null),
                )

            response.results() shouldContainExactly listOf(applied("c1"), applied("c2"))
            occurrence(alice.id, "a", day(2)).date shouldBe day(4)
        }

    // ---- PushRestOfToday ----

    @Test
    fun `AC-15 PushRestOfToday places every movable task left today from tomorrow on, as the planner does`() =
        withServer {
            val alice = withDayToPush()
            val input = plannerInput(alice.id, at(D, time(14)))
            val expected = Planner.pushRestOfDay(input, Actor.USER).occurrences.associateBy { it.taskId.value }

            postActions(alice.token, Action.PushRestOfToday("c1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            listOf("p1", "p2", "x", "y", "z", "o").forEach { id ->
                withClue(id) {
                    val stored = occurrencesOf(alice.id, id).single()
                    val planned = expected.getValue(id)
                    Triple(stored.date, stored.time, stored.status) shouldBe
                        Triple(planned.date, planned.time, planned.status)
                }
            }
            occurrencesOf(alice.id, "p1").single().date shouldBeGreaterThan D
            occurrencesOf(alice.id, "p2").single().date shouldBeGreaterThan D
        }

    @Test
    fun `AC-15 each pushed task's move is logged with reason push from its old slot`() =
        withServer {
            val alice = withDayToPush()

            postActions(alice.token, Action.PushRestOfToday("c1", D))

            listOf("p1" to null, "p2" to time(16)).forEach { (id, oldTime) ->
                withClue(id) {
                    val move = movesOf(alice.id, id).single()
                    val now = occurrencesOf(alice.id, id).single()
                    move.reason shouldBe MoveReasonDto.Push
                    (move.fromDate to move.fromTime) shouldBe (D to oldTime)
                    move.to shouldBe MoveTargetDto.Slot(now.date, now.time)
                    move.madeAt shouldBe kotlinInstant(at(D, time(14)))
                }
            }
            listOf("x", "y", "z", "o").forEach { id -> withClue(id) { movesOf(alice.id, id).shouldBeEmpty() } }
        }

    // ---- UndoMoves ----

    @Test
    fun `AC-15 UndoMoves puts a hand-moved task back on its old day and logs the undo by the user`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2)))
            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(4), null))
            val handMove = movesOf(alice.id, "t1").single()

            postActions(alice.token, Action.UndoMoves("c2", listOf(handMove.id))).results() shouldContainExactly
                listOf(applied("c2"))

            val stored = occurrence(alice.id, "t1", day(2))
            (stored.date to stored.status) shouldBe (day(2) to PLANNED)
            val undo = movesOf(alice.id, "t1").last()
            withoutId(undo) shouldBe
                MoveDto(
                    id = 0,
                    taskId = "t1",
                    fromDate = day(4),
                    fromTime = null,
                    to = MoveTargetDto.Slot(day(2), null),
                    reason = MoveReasonDto.Undo,
                    actor = ActorDto.USER,
                    madeAt = kotlinInstant(at(D, time(9))),
                )
        }

    @Test
    fun `AC-15 one UndoMoves brings every pushed task back to today`() =
        withServer {
            val alice = withDayToPush()
            postActions(alice.token, Action.PushRestOfToday("c1", D))
            val pushMoves = plans.moves(alice.id).filter { it.reason == MoveReasonDto.Push }.map { it.id }

            postActions(alice.token, Action.UndoMoves("c2", pushMoves)).results() shouldContainExactly
                listOf(applied("c2"))

            occurrencesOf(alice.id, "p1").single().let { Triple(it.date, it.time, it.status) } shouldBe
                Triple(D, null, PLANNED)
            occurrencesOf(alice.id, "p2").single().let { Triple(it.date, it.time, it.status) } shouldBe
                Triple(D, time(16), PLANNED)
        }

    @Test
    fun `AC-15 undoing a move whose old day has passed puts the task on today`() =
        withServer {
            val alice = signedIn(plan, planTask("t1"))
            postActions(alice.token, Action.MoveByHand("c1", "t1", D, day(3), null))
            val handMove = movesOf(alice.id, "t1").single()
            clock.setTo(at(day(1), time(9)))

            postActions(alice.token, Action.UndoMoves("c2", listOf(handMove.id))).results() shouldContainExactly
                listOf(applied("c2"))

            occurrence(alice.id, "t1", D).let { Triple(it.date, it.time, it.status) } shouldBe
                Triple(day(1), null, PLANNED)
        }

    @Test
    fun `AC-16 UndoMoves of a move that does not exist is rejected and changes nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2)))
            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(4), null))
            val movesBefore = plans.moves(alice.id)

            val result = postActions(alice.token, Action.UndoMoves("c2", listOf(UNKNOWN_MOVE_ID))).results().single()

            result.shouldBeInstanceOf<ActionResult.Rejected>()
            occurrence(alice.id, "t1", day(2)).date shouldBe day(4)
            plans.moves(alice.id) shouldContainExactly movesBefore
        }

    // ---- ReplanExpired ----

    @Test
    fun `AC-15 ReplanExpired puts an expired task back in the plan`() =
        withServer {
            val alice = withEExpired()
            clock.setTo(at(day(1), time(9)))

            postActions(alice.token, Action.ReplanExpired("c1", "e", D)).results() shouldContainExactly
                listOf(applied("c1"))

            val stored = occurrence(alice.id, "e", D)
            listOf(PLANNED, WAITING) shouldContain stored.status
            if (stored.status == PLANNED) stored.date shouldBeGreaterThanOrEqualTo day(1)
        }

    @Test
    fun `AC-16 ReplanExpired of a task that is not expired is rejected NOT_APPLICABLE and changes nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2)))
            val before = occurrence(alice.id, "t1", day(2))

            postActions(alice.token, Action.ReplanExpired("c1", "t1", day(2))).results() shouldContainExactly
                listOf(rejected("c1", NOT_APPLICABLE))

            occurrence(alice.id, "t1", day(2)) shouldBe before
            movesOf(alice.id, "t1").shouldBeEmpty()
        }
}
