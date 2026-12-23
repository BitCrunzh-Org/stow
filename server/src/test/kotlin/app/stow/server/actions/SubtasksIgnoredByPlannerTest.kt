package app.stow.server.actions

import app.stow.api.MoveDto
import app.stow.api.OccurrenceDto
import app.stow.api.TaskDto
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.PlanTestSupport.withoutId
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.subtask
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import kotlin.test.Test

/**
 * Spec 006 T-2, AC-7: the planner ignores subtasks. They change no energy,
 * duration, slot or move, and ticking one never makes the planner run or
 * move anything.
 *
 * Scenario: a day with room for two tasks (energy 4, two tasks a day). On
 * Tuesday D there are three movable tasks of energy 2: "a", "b" and "c".
 * When D ends (22:30) undone, they are spread over the next days. Alice's
 * tasks have no subtasks; Bob has the same tasks, each with 20 subtasks,
 * some ticked. Both plans must come out the same.
 */
class SubtasksIgnoredByPlannerTest : PlanServerTest() {
    private val tight = settings(energyPerDay = 4, tasksPerDay = 2)
    private val plain = listOf(planTask("a", energy = 2), planTask("b", energy = 2), planTask("c", energy = 2))

    private fun TaskDto.withTwentySubtasks(): TaskDto = copy(subtasks = (1..20).map { subtask(it) })

    private fun OccurrenceDto.planned(): OccurrenceDto = copy(id = "", subtasksDone = emptyList())

    private fun List<OccurrenceDto>.planned(): List<OccurrenceDto> =
        map { it.planned() }.sortedWith(compareBy({ it.taskId }, { it.repeatDate }))

    private fun List<MoveDto>.made(): List<MoveDto> = map(::withoutId)

    @Test
    fun `AC-7 tasks with subtasks are planned and moved exactly like the same tasks without`() =
        withServer {
            val alice = signedIn(tight, *plain.toTypedArray())
            val bob = signedIn(tight, *plain.map { it.withTwentySubtasks() }.toTypedArray(), email = "bob@example.test")
            postActions(bob.token, mark("m1", "a", D, "s1"), mark("m2", "b", D, "s20"))
                .results() shouldContainExactly listOf(applied("m1"), applied("m2"))

            listOf(at(D, time(22, 30)), at(day(1), time(22, 30))).forEach { now ->
                clock.setTo(now)
                tick(alice.token, tight)
                tick(bob.token, tight)
            }

            withClue("precondition: the planner moved tasks") { plans.moves(alice.id).shouldNotBeEmpty() }
            plans.occurrences(bob.id).planned() shouldBe plans.occurrences(alice.id).planned()
            plans.moves(bob.id).made() shouldBe plans.moves(alice.id).made()
        }

    @Test
    fun `AC-7 ticking subtasks moves nothing and changes no occurrence's day, time or status`() =
        withServer {
            val alice = signedIn(tight, *plain.map { it.withTwentySubtasks() }.toTypedArray())
            val before = plans.occurrences(alice.id).planned()

            shouldApply(
                alice.token,
                mark("m1", "a", D, "s1"),
                mark("m2", "c", D, "s2"),
                mark("m3", "c", D, "s2", done = false),
            )

            plans.occurrences(alice.id).planned() shouldBe before
            plans.moves(alice.id).shouldBeEmpty()
        }
}
