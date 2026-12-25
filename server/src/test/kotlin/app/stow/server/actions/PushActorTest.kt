package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.api.TaskDto
import app.stow.domain.Priority
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.PlanReadTestSupport.moveHistory
import app.stow.server.testing.PlanReadTestSupport.pushPreview
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * T-15 push moves name who pushed (AC-20, AC-21; spec 001 "Answered
 * questions" item 14, answer 5, owner 2026-12-23): a push move is recorded
 * with the person who pushed (the user, or a helper with permission) as
 * actor, not the planner, in the move history and in the change feed.
 *
 * Contract assumed here (for the implementer):
 * - `PushRestOfToday` sent by the user through `POST /api/actions` stores
 *   every move of that push with actor `USER`; sent by a helper with
 *   PUSH_DAY through `POST /api/helper/actions`, with actor `HELPER` (as
 *   before). The planner gets the actor passed in
 *   (`Planner.pushRestOfDay(input, actor)`, see the planner's PushActorTest).
 * - Reading taken (answer 8): a task moved aside to make room during a push
 *   keeps reason `MadeRoomFor(<pushed task>)` and is stored with the one who
 *   pushed as actor too, as that move happens only because they pushed.
 * - `GET /api/push-preview` shows the moves exactly as the user's push would
 *   store them, so with actor `USER`.
 * - Re-planning after a batch or by the scheduler still stores actor
 *   `PLANNER`, also for the room it makes.
 * - Anchored tasks get no move.
 *
 * "D" is Tuesday 15 December 2026 (see [app.stow.server.testing.PlanServerTest]).
 */
class PushActorTest : HelperServerTest() {
    private companion object {
        val PUSH = setOf(Permission.SEE_PLAN, Permission.PUSH_DAY)
        val FOUR_A_DAY = settings(tasksPerDay = 4)

        /**
         * D+1 holds 3 Anchored tasks and the Low task "low", so it is full; D+2
         * is full of Anchored tasks; D+3 is empty. The High task "high" is open
         * on D, so when pushed its nearest slot is D+3, 3 days away, and it may
         * move "low" aside.
         */
        val ROOM_NEEDED: List<TaskDto> =
            (1..3).map { planTask("a1-$it", date = day(1), anchored = true) } +
                planTask("low", date = day(1), priority = Priority.LOW) +
                (1..4).map { planTask("a2-$it", date = day(2), anchored = true) } +
                planTask("high", priority = Priority.HIGH)
    }

    private suspend fun ApplicationTestBuilder.userWithRoomNeeded(): User {
        clock.setTo(at(D, time(14)))
        return signedIn(FOUR_A_DAY, *ROOM_NEEDED.toTypedArray())
    }

    private suspend fun ApplicationTestBuilder.userPushes(user: User) {
        postActions(user.token, Action.PushRestOfToday("push", D)).results() shouldContainExactly
            listOf(applied("push"))
    }

    // ---- the user pushes ----

    @Test
    fun `AC-21 a push by the user is stored in the move history with the user as actor`() =
        withServer {
            val alice = withDayToPush()

            userPushes(alice)

            listOf("p1", "p2").forEach { id ->
                withClue(id) {
                    movesOf(alice.id, id).map { it.reason to it.actor } shouldBe
                        listOf(MoveReasonDto.Push to ActorDto.USER)
                }
            }
        }

    @Test
    fun `AC-21 the task move history route names the user on a push move`() =
        withServer {
            val alice = withDayToPush()

            userPushes(alice)

            moveHistory(alice.token, "p1").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.Push to ActorDto.USER)
        }

    @Test
    fun `AC-21 the change feed names the user on every move of the push`() =
        withServer {
            val alice = withDayToPush()

            userPushes(alice)

            val pushMoves = snapshot(alice.token).feed.moves.filter { it.reason == MoveReasonDto.Push }
            pushMoves.map { it.taskId }.toSet() shouldBe setOf("p1", "p2")
            pushMoves.map { it.actor }.toSet() shouldBe setOf(ActorDto.USER)
        }

    @Test
    fun `AC-20 AC-21 the push preview shows the moves with the user as actor`() =
        withServer {
            val alice = withDayToPush()

            val preview = pushPreview(alice.token)

            preview.moves.shouldNotBeEmpty()
            preview.moves.map { it.reason to it.actor }.toSet() shouldBe setOf(MoveReasonDto.Push to ActorDto.USER)
        }

    @Test
    fun `AC-21 a task moved aside to make room during the user's push names the user`() =
        withServer {
            val alice = userWithRoomNeeded()

            userPushes(alice)

            withClue("precondition: room was made") { occurrence(alice.id, "high", D).date shouldBe day(1) }
            movesOf(alice.id, "low").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.MadeRoomFor("high") to ActorDto.USER)
            movesOf(alice.id, "high").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.Push to ActorDto.USER)
        }

    @Test
    fun `AC-20 a push by the user stores no move for an Anchored task`() =
        withServer {
            val alice = withDayToPush()

            userPushes(alice)

            listOf("x", "y").forEach { id ->
                withClue(id) {
                    movesOf(alice.id, id).shouldBeEmpty()
                    occurrence(alice.id, id, D).date shouldBe D
                }
            }
        }

    // ---- a helper pushes ----

    @Test
    fun `AC-21 a task moved aside to make room during a helper's push names the helper`() =
        withServer {
            val alice = userWithRoomNeeded()
            val helper = helperOf(alice, PUSH)

            postAsHelper(helper, Action.PushRestOfToday("push", D)).results() shouldContainExactly
                listOf(applied("push"))

            movesOf(alice.id, "high").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.Push to ActorDto.HELPER)
            movesOf(alice.id, "low").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.MadeRoomFor("high") to ActorDto.HELPER)
        }

    // ---- automatic re-planning ----

    @Test
    fun `AC-21 automatic re-planning after a push still names the planner and the push keeps the user`() =
        withServer {
            val alice = withDayToPush()
            userPushes(alice)
            clock.setTo(at(D, time(14, 5)))
            postActions(alice.token, add("add-late", planTask("late"))).results() shouldContainExactly
                listOf(applied("add-late"))

            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, plan)

            movesOf(alice.id, "late").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.Automatic to ActorDto.PLANNER)
            movesOf(alice.id, "p1").map { it.actor } shouldBe listOf(ActorDto.USER)
        }

    @Test
    fun `AC-21 room made by automatic re-planning still names the planner`() =
        withServer {
            val alice = userWithRoomNeeded()

            clock.setTo(at(D, time(22, 30)))
            tick(alice.token, FOUR_A_DAY)

            movesOf(alice.id, "low").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.MadeRoomFor("high") to ActorDto.PLANNER)
            movesOf(alice.id, "high").map { it.reason to it.actor } shouldBe
                listOf(MoveReasonDto.Automatic to ActorDto.PLANNER)
        }
}
