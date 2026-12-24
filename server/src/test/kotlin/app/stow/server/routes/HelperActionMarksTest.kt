package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActorDto.HELPER
import app.stow.api.ActorDto.USER
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.domain.OccurrenceStatus
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.PlanReadTestSupport.moveHistory
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.subtask
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Spec 005 T-11, first part: who added a task and who moved it (AC-29,
 * AC-30), what an edit by a helper keeps, and Anchored tasks (AC-32).
 *
 * Contract assumed here (for the implementer), beyond `HelperActionsRouteTest`:
 * - `HelperTaskDto` gains `addedByHelper: Boolean = false`: the helper who
 *   gets the plan added this task. Like `TaskFacts.addedByHelper` it is about
 *   this helper, by account, so not true for a helper who comes after.
 * - `ActorDto` gains `HELPER`, on the moves a helper makes and on the
 *   subtasks they tick.
 */
class HelperActionMarksTest : HelperServerTest() {
    private companion object {
        val ALL = Permission.entries.toSet()
        val SUPPORT = PermissionPreset.SUPPORT.permissions
        val CO_PLANNER = PermissionPreset.CO_PLANNER.permissions
    }

    private fun allow(permissions: Set<Permission>) =
        execute("UPDATE helper_connections SET permissions = '${permissions.joinToString(",") { it.name }}'")

    /** The ids of the tasks the plan marks as added by the helper who reads it. */
    private suspend fun ApplicationTestBuilder.markedFor(helper: String): List<String> =
        helperPlan(helper).tasks.filter { it.addedByHelper }.map { it.id }

    /** The helper may edit [mine] and may neither edit nor delete [others]. */
    private suspend fun ApplicationTestBuilder.shouldEditOnly(
        helper: String,
        round: String,
        mine: List<String>,
        others: List<String>,
    ) {
        val actions =
            mine.map { edit("$round-$it", planTask(it, title = round)) } +
                others.flatMap { listOf(edit("$round-$it", planTask(it, title = round)), delete("$round-x-$it", it)) }
        withClue(round) {
            postAsHelper(helper, *actions.toTypedArray()).results() shouldContainExactly
                mine.map { applied("$round-$it") } +
                others.flatMap { listOf("$round-$it", "$round-x-$it") }.map { rejected(it, NOT_ALLOWED) }
            markedFor(helper) shouldContainExactly mine
        }
    }

    @Test
    fun `AC-30 a task stays with the one who added it whoever edits it`() =
        withServer {
            val user = signedIn(plan, planTask("u"))
            val helper = helperOf(user, SUPPORT)
            postAsHelper(helper, add("a", planTask("h"))).results() shouldContainExactly listOf(applied("a"))
            shouldEditOnly(helper, "at first", mine = listOf("h"), others = listOf("u"))

            shouldApply(user.token, edit("by-user", planTask("h", title = "By the user")))
            allow(CO_PLANNER)
            postAsHelper(helper, edit("by-helper", planTask("u"))).results() shouldContainExactly
                listOf(applied("by-helper"))
            allow(SUPPORT)

            shouldEditOnly(helper, "after edits", mine = listOf("h"), others = listOf("u"))
            postAsHelper(helper, delete("own", "h")).results() shouldContainExactly listOf(applied("own"))
            tasks.get(user.id, "h") shouldBe null
        }

    @Test
    fun `AC-30 a new helper does not take over the tasks of the one before`() =
        withServer {
            val user = signedIn(plan)
            val first = helperOf(user, SUPPORT)
            postAsHelper(first, add("a", planTask("h1"))).results() shouldContainExactly listOf(applied("a"))
            connections.end(checkNotNull(connections.ofUser(user.id)).id)

            val second = helperOf(user, SUPPORT, email = "second@example.test")
            postAsHelper(second, add("a", planTask("h2"))).results() shouldContainExactly listOf(applied("a"))
            shouldEditOnly(second, "second", mine = listOf("h2"), others = listOf("h1"))
            connections.end(checkNotNull(connections.ofUser(user.id)).id)

            connect(user, SUPPORT)
            shouldEditOnly(first, "first again", mine = listOf("h1"), others = listOf("h2"))
        }

    @Test
    fun `AC-29 moves by a helper have the helper as actor for the user and the helper`() =
        withServer {
            val user = signedIn(plan, planTask("m"), planTask("p"))
            val helper = helperOf(user, CO_PLANNER)
            shouldApply(user.token, Action.MoveByHand("by-user", "m", D, day(1), null))

            postAsHelper(helper, Action.MoveByHand("a", "m", D, day(2), null), Action.PostponeToAnotherDay("b", "p", D))
                .results() shouldContainExactly listOf(applied("a"), applied("b"))
            val last = movesOf(user.id, "m").last().id
            postAsHelper(helper, Action.UndoMoves("c", listOf(last))).results() shouldContainExactly
                listOf(applied("c"))

            occurrence(user.id, "m", D).date shouldBe day(1)
            moveHistory(user.token, "m").map { it.actor } shouldBe listOf(USER, HELPER, HELPER)
            moveHistory(user.token, "p").map { it.actor } shouldBe listOf(HELPER)
            val seen = checkNotNull(helperPlan(helper).moves).groupBy({ it.taskId }, { it.actor })
            seen shouldBe mapOf("m" to listOf(USER, HELPER, HELPER), "p" to listOf(HELPER))
        }

    @Test
    fun `AC-34 another day for a daily task skips it so the helper needs to be allowed to mark`() =
        withServer {
            val user = signedIn(plan, planTask("r", repeat = RepeatRuleDto.Daily))
            val helper = helperOf(user, CO_PLANNER)

            postAsHelper(helper, Action.PostponeToAnotherDay("a", "r", D)).results() shouldContainExactly
                listOf(rejected("a", NOT_ALLOWED))
            occurrence(user.id, "r", D).status shouldBe OccurrenceStatus.PLANNED
            allow(ALL)
            postAsHelper(helper, Action.PostponeToAnotherDay("b", "r", D)).results() shouldContainExactly
                listOf(applied("b"))
            occurrence(user.id, "r", D).status shouldBe OccurrenceStatus.SKIPPED
        }

    /** The helper's page has no subtasks before T-29, so its edits come without them. */
    @Test
    fun `AC-29 an edit by a helper keeps the subtasks and ticks the helper cannot see`() =
        withServer {
            val task = withSubtasks(planTask("s", note = "Old"), "One", "Two")
            val user = signedIn(plan, task)
            val helper = helperOf(user, ALL)
            postAsHelper(helper, mark("tick", "s", D, "s1")).results() shouldContainExactly listOf(applied("tick"))
            tasks.subtaskHistory(user.id, "s").last().actor shouldBe HELPER

            val edited = task.copy(title = "New", note = null, energy = 3, subtasks = emptyList())
            postAsHelper(helper, edit("a", edited)).results() shouldContainExactly listOf(applied("a"))
            postAsHelper(helper, edit("b", edited.copy(subtasks = listOf(subtask(9)))))

            tasks.get(user.id, "s") shouldBe edited.copy(subtasks = task.subtasks)
            occurrence(user.id, "s", D).subtasksDone shouldBe listOf("s1")
        }

    @Test
    fun `AC-32 a helper never unanchors or moves an Anchored task but may change its day and time in its form`() =
        withServer {
            val loose = planTask("a", time = time(10))
            val user = signedIn(plan, loose)
            val helper = helperOf(user, ALL)
            shouldApply(user.token, Action.MoveByHand("before", "a", D, day(1), time(10)))
            val anchored = loose.copy(anchored = true)
            shouldApply(user.token, edit("anchor", anchored))
            postAsHelper(helper, add("own", planTask("h", anchored = true))).results() shouldContainExactly
                listOf(applied("own"))
            val before = listOf("a", "h").map { tasks.get(user.id, it) to occurrencesOf(user.id, it) }
            val refused: List<Action> =
                listOf(
                    Action.Unanchor("1", "a"),
                    Action.MoveByHand("2", "a", D, day(3), time(10)),
                    Action.PostponeToAnotherDay("3", "a", D),
                    Action.UndoMoves("4", movesOf(user.id, "a").map { it.id }),
                    edit("5", loose),
                    edit("6", loose.copy(date = day(3))),
                    Action.Unanchor("7", "h"),
                    edit("8", planTask("h")),
                )

            postAsHelper(helper, *refused.toTypedArray()).results() shouldContainExactly
                refused.map { rejected(it.clientActionId, NOT_ALLOWED) }
            listOf("a", "h").map { tasks.get(user.id, it) to occurrencesOf(user.id, it) } shouldBe before

            val later: TaskDto = planTask("h", date = day(4), time = time(14), anchored = true)
            postAsHelper(helper, edit("form", later)).results() shouldContainExactly listOf(applied("form"))
            tasks.get(user.id, "h") shouldBe later
            occurrencesOf(user.id, "h").map { it.date to it.time } shouldBe listOf(day(4) to time(14))
        }
}
