package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.MoveReasonDto
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.RejectReason.TOO_LATE
import app.stow.domain.OccurrenceStatus.DONE
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.LogCapture
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanServerTest.Companion.UNKNOWN_MOVE_ID
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.types.shouldBeInstanceOf
import org.slf4j.LoggerFactory
import kotlin.test.Test

/**
 * T-7 (AC-13, AC-14 for the plan actions; design §8.5, §8.6): only the
 * user's own plan, idempotency of the nine plan actions, and no task text
 * in logs.
 * Scenarios and the contract are described on [PlanServerTest].
 */
class PlanActionRepeatsTest : PlanServerTest() {
    // ---- AC-13: only the user's own plan ----

    @Test
    fun `AC-13 plan actions on another account's task are rejected exactly like a missing task and touch nothing`() =
        withServer {
            val alice = signedIn(plan, planTask("a1"), planTask("a2", date = day(2)))
            postActions(alice.token, Action.MoveByHand("a-move", "a2", day(2), day(4), null))
            val aliceMove = movesOf(alice.id, "a2").single().id
            val aliceBefore = Triple(plans.occurrences(alice.id), plans.moves(alice.id), tasks.get(alice.id, "a1"))
            val bob = signedIn(plan, email = "bob@example.test")

            fun actionsOn(
                prefix: String,
                taskId: String,
                moveId: Long,
            ) = listOf(
                Action.MarkDone("$prefix-1", taskId, D),
                Action.MarkSkipped("$prefix-2", taskId, D),
                Action.PostponeReminder("$prefix-3", taskId, D, 15),
                Action.MoveByHand("$prefix-4", taskId, D, day(5), null),
                Action.Unanchor("$prefix-5", taskId),
                Action.ReplanExpired("$prefix-6", taskId, D),
                Action.UndoMoves("$prefix-7", listOf(moveId)),
            )
            val onAlices = postActions(bob.token, *actionsOn("x", "a1", aliceMove).toTypedArray()).results()
            val onMissing = postActions(bob.token, *actionsOn("y", "missing", UNKNOWN_MOVE_ID).toTypedArray()).results()
            postActions(bob.token, Action.PushRestOfToday("x-8", D)).results() shouldContainExactly
                listOf(applied("x-8"))

            onAlices.dropLast(1) shouldContainExactly (1..6).map { rejected("x-$it", TASK_NOT_FOUND) }
            onMissing.dropLast(1) shouldContainExactly (1..6).map { rejected("y-$it", TASK_NOT_FOUND) }
            onAlices.last().shouldBeInstanceOf<ActionResult.Rejected>().reason shouldBe
                onMissing.last().shouldBeInstanceOf<ActionResult.Rejected>().reason
            Triple(plans.occurrences(alice.id), plans.moves(alice.id), tasks.get(alice.id, "a1")) shouldBe aliceBefore
        }

    // ---- AC-14: idempotency of the plan actions ----

    @Test
    fun `AC-14 every plan action sent again with the same id gets the same result and changes nothing`() =
        withServer {
            val alice =
                signedIn(
                    plan,
                    planTask("d"),
                    planTask("s"),
                    planTask("f", time = time(9)),
                    planTask("m", date = day(2)),
                    planTask("u", date = day(2), anchored = true),
                    planTask("h", date = day(2)),
                    planTask("n", date = day(3)),
                )
            postActions(alice.token, Action.MoveByHand("setup-move", "h", day(2), day(5), null))
            val handMove = movesOf(alice.id, "h").single().id
            val batch =
                listOf(
                    Action.MarkDone("c1", "d", D),
                    Action.MarkSkipped("c2", "s", D),
                    Action.PostponeReminder("c3", "f", D, 30),
                    Action.MoveByHand("c4", "m", day(2), day(3), null),
                    Action.Unanchor("c5", "u"),
                    Action.PushRestOfToday("c6", D),
                    Action.UndoMoves("c7", listOf(handMove)),
                    Action.ReplanExpired("c8", "n", day(3)),
                    Action.UpdatePlanSettings("c9", settings(tasksPerDay = 9)),
                )
            val first = postActions(alice.token, *batch.toTypedArray()).results()
            val snapshot = snapshotOf(alice)

            val again = postActions(alice.token, *batch.toTypedArray()).results()

            again shouldContainExactly first
            snapshotOf(alice) shouldBe snapshot
        }

    private fun snapshotOf(user: User) =
        listOf(
            plans.occurrences(user.id).sortedWith(compareBy({ it.taskId }, { it.repeatDate })),
            plans.moves(user.id),
            listOf(plans.settings(user.id)),
            listOf("d", "s", "f", "m", "u", "h", "n").map { tasks.get(user.id, it) },
        )

    @Test
    fun `AC-14 a repeated MoveByHand does not undo a later move`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2)))
            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(3), null))
            postActions(alice.token, Action.MoveByHand("c2", "t1", day(2), day(6), null))

            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(3), null)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "t1", day(2)).date shouldBe day(6)
            movesOf(alice.id, "t1").filter { it.reason == MoveReasonDto.ByHand } shouldHaveSize 2
        }

    @Test
    fun `AC-14 a repeated PushRestOfToday does not push tasks added after the first push`() =
        withServer {
            val alice = withDayToPush()
            postActions(alice.token, Action.PushRestOfToday("c1", D))
            postActions(alice.token, add("c2", planTask("p3")))

            postActions(alice.token, Action.PushRestOfToday("c1", D)).results() shouldContainExactly
                listOf(applied("c1"))

            occurrence(alice.id, "p3", D).date shouldBe D
            movesOf(alice.id, "p3").shouldBeEmpty()
        }

    @Test
    fun `AC-14 a repeated UndoMoves does not undo the move made after it`() =
        withServer {
            val alice = signedIn(plan, planTask("t1", date = day(2)))
            postActions(alice.token, Action.MoveByHand("c1", "t1", day(2), day(4), null))
            val handMove = movesOf(alice.id, "t1").single().id
            postActions(alice.token, Action.UndoMoves("c2", listOf(handMove)))
            postActions(alice.token, Action.MoveByHand("c3", "t1", day(2), day(4), null))

            postActions(alice.token, Action.UndoMoves("c2", listOf(handMove))).results() shouldContainExactly
                listOf(applied("c2"))

            occurrence(alice.id, "t1", day(2)).date shouldBe day(4)
        }

    @Test
    fun `AC-14 a repeated UpdatePlanSettings does not overwrite newer settings`() =
        withServer {
            val alice = signedIn(plan)
            val newer = settings(tasksPerDay = 4)
            postActions(alice.token, Action.UpdatePlanSettings("c1", settings(tasksPerDay = 3)))
            postActions(alice.token, Action.UpdatePlanSettings("c2", newer))

            val response = postActions(alice.token, Action.UpdatePlanSettings("c1", settings(tasksPerDay = 3)))
            response.results() shouldContainExactly listOf(applied("c1"))

            plans.settings(alice.id) shouldBe newer
        }

    @Test
    fun `AC-14 a repeated MarkDone that was too late stays rejected TOO_LATE`() =
        withServer {
            val alice = signedIn(plan, dailyAnchored)
            clock.setTo(at(day(8), time(9)))
            postActions(alice.token, Action.MarkDone("c1", "r", D)).results() shouldContainExactly
                listOf(rejected("c1", TOO_LATE))

            postActions(alice.token, Action.MarkDone("c1", "r", D)).results() shouldContainExactly
                listOf(rejected("c1", TOO_LATE))

            occurrence(alice.id, "r", D).status shouldNotBe DONE
        }

    // ---- Privacy (design §8.5, §8.6) ----

    @Test
    fun `AC-15 the plan actions and re-planning log no task title or note`() {
        val title = "Plan-Title-Marker-Q7"
        val note = "Plan-Note-Marker-W2"
        LogCapture().use { logs ->
            withServer {
                val alice =
                    signedIn(
                        plan,
                        planTask("t1", title = title, note = note),
                        planTask("t2", time = time(10), title = "$title-2", note = note),
                        planTask("t3", anchored = true, title = "$title-3", note = note),
                    )
                postActions(
                    alice.token,
                    Action.MarkDone("c1", "t1", D),
                    Action.PostponeReminder("c2", "t2", D, 15),
                    Action.MoveByHand("c3", "t3", D, day(2), null),
                    Action.MarkSkipped("c4", "t1", day(9)),
                    Action.PushRestOfToday("c5", D),
                    Action.UndoMoves("c6", listOf(UNKNOWN_MOVE_ID)),
                    Action.ReplanExpired("c7", "t1", D),
                    Action.Unanchor("c8", "t3"),
                    edit("c9", planTask("t1", title = "$title-4", note = note)),
                )
                clock.setTo(at(D, time(22, 30)))
                tick(alice.token, plan)
            }
            LoggerFactory.getLogger(PlanActionRepeatsTest::class.java).error("capture-probe-P7")

            val text = logs.text()
            text shouldContain "capture-probe-P7"
            listOf(title, note).forEach { marker -> withClue(marker) { text shouldNotContain marker } }
        }
    }
}
