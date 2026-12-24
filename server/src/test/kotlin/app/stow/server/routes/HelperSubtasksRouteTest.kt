package app.stow.server.routes

import app.stow.api.ActorDto.HELPER
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.RepeatRuleDto
import app.stow.api.helper.HelperActivityKind
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.store.SubtaskChange
import app.stow.server.store.SubtaskChange.ADDED
import app.stow.server.store.SubtaskChange.REMOVED
import app.stow.server.store.SubtaskChange.RENAMED
import app.stow.server.store.SubtaskChange.TICKED
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.HelperProposalsServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.subtask
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import kotlin.test.Test

/**
 * Spec 005 T-29 (AC-47, with AC-10, AC-13, AC-17, AC-19, AC-30 and AC-40; spec 006 AC-3a and AC-6): a helper sees,
 * edits and ticks the subtasks of shared tasks. Ticking follows every preset in `HelperActionsRouteTest`, its Activity
 * is in `HelperActivityRouteTest`, and that nothing private is told in `HelperPrivateMarkerTest`.
 *
 * Contract assumed here (for the implementer), in `app.stow.api.helper`:
 * - `HelperTaskDto` gains `subtasks: List<SubtaskDto> = emptyList()`, in the task's order, also in a proposal
 * - `HelperOccurrenceDto`, `HelperWaitingDto` and `HelperExpiredDto` gain `subtasksDone: List<String> = emptyList()`,
 *   the ids ticked for that time, as `OccurrenceDto` has them
 *
 * Readings:
 * - The list a helper sends in `EditTask` is now the task's list, as from the phone. Until T-29 the server kept the
 *   stored one, as the helper could not see it.
 * - Activity says "edited" for a changed list, as for every other field; the history of the subtasks says which.
 * - "Ask me first" holds only new tasks back (AC-13). So an edit of subtasks is applied at once like every other edit,
 *   and a new task waits with its subtasks.
 */
class HelperSubtasksRouteTest : HelperProposalsServerTest() {
    private companion object {
        val ALL = Permission.entries.toSet()
        val CO_PLANNER = PermissionPreset.CO_PLANNER.permissions
        val MARKS_ONLY = setOf(Permission.SEE_PLAN, Permission.MARK)
    }

    /** Which subtasks of [taskId] a helper has changed, and how. */
    private fun changedByHelper(
        user: User,
        taskId: String,
    ): List<Pair<String, SubtaskChange>> =
        tasks.subtaskHistory(user.id, taskId).filter { it.actor == HELPER }.map { it.subtaskId to it.change }

    @Test
    fun `AC-47 the helper gets the subtasks in order with the ticks of each time wherever the task is`() =
        withServer {
            val daily = withSubtasks(planTask("s", repeat = RepeatRuleDto.Daily), "Sortere", "Vaske")
            val others = listOf("w", "x").map { withSubtasks(planTask(it), "Et trin") }
            val user = signedIn(plan, daily, planTask("without"), *others.toTypedArray())
            shouldApply(user.token, mark("1", "s", D, "s2"), mark("2", "w", D, "s1"), mark("3", "x", D, "s1"))
            putOnWaitingList("w")
            putOnExpiredList("x", day(-1))

            val seen = helperPlan(helperOf(user))

            seen.tasks.associate { it.id to it.subtasks } shouldBe
                (others + daily + planTask("without")).associate { it.id to it.subtasks }
            val times = seen.occurrences.filter { it.taskId == "s" }.associate { it.repeatDate to it.subtasksDone }
            (times[D] to times[day(1)]) shouldBe (listOf("s2") to emptyList())
            seen.waiting?.map { it.subtasksDone } shouldBe listOf(listOf("s1"))
            seen.expired.map { it.subtasksDone } shouldBe listOf(listOf("s1"))
        }

    @Test
    fun `AC-19 AC-47 the subtasks go with a task made private and come back with their ticks`() =
        withServer {
            val task = withSubtasks(planTask("s"), "Sortere", "Vaske")
            val user = signedIn(plan, task)
            shouldApply(user.token, mark("tick", "s", D, "s2"))
            val helper = helperOf(user)
            val before = helperPlan(helper)

            shouldApply(user.token, edit("hide", task.copy(private = true)))
            val hidden = getPlan(helper).bodyAsText()
            listOf("Sortere", "Vaske", "s2").forEach { hidden shouldNotContain it }

            shouldApply(user.token, edit("show", task))
            val after = helperPlan(helper)
            after.tasks shouldBe before.tasks
            after.occurrences.map { it.subtasksDone } shouldBe listOf(listOf("s2"))
        }

    @Test
    fun `AC-47 AC-40 a helper adds renames and removes subtasks and is told as the one who did it`() =
        withServer {
            val task = withSubtasks(planTask("s"), "Sortere", "Vaske", "Tørre")
            val user = signedIn(plan, task)
            shouldApply(user.token, mark("1", "s", D, "s1"), mark("2", "s", D, "s2"))
            val helper = helperOf(user, CO_PLANNER)
            val wanted = listOf(subtask(3, "Tørre"), subtask(1, "Sortere tøj"), subtask(4, "Folde"))

            postAsHelper(helper, edit("a", task.copy(subtasks = wanted))).results() shouldContainExactly
                listOf(applied("a"))

            tasks.get(user.id, "s") shouldBe task.copy(subtasks = wanted)
            withClue("a renamed one keeps its tick and the tick of a removed one is gone") {
                occurrence(user.id, "s", D).subtasksDone shouldBe listOf("s1")
            }
            changedByHelper(user, "s") shouldContainExactlyInAnyOrder
                listOf("s1" to RENAMED, "s2" to REMOVED, "s4" to ADDED)
            activityOf(user).map { it.kind to it.title } shouldBe listOf(HelperActivityKind.EDITED to "Task s")
            val seen = helperPlan(helper)
            seen.tasks.single().subtasks shouldBe wanted
            seen.occurrences.single().subtasksDone shouldBe listOf("s1")
        }

    @Test
    fun `AC-47 AC-30 changing subtasks follows the right to edit that task and ticking the right to mark`() =
        withServer {
            val theirs = withSubtasks(planTask("theirs"), "Et")
            val own = withSubtasks(planTask("own"), "Et")
            val more = listOf(subtask(1, "Et"), subtask(2, "To"))
            val user = signedIn(plan, theirs)
            val helper = helperOf(user, SUPPORT)

            postAsHelper(
                helper,
                add("add", own),
                edit("own", own.copy(subtasks = more)),
                edit("theirs", theirs.copy(subtasks = more)),
                mark("tick", "own", D, "s1"),
            ).results() shouldContainExactly
                listOf(applied("add"), applied("own"), rejected("theirs", NOT_ALLOWED), rejected("tick", NOT_ALLOWED))
            tasks.get(user.id, "theirs") shouldBe theirs
            changedByHelper(user, "own") shouldBe listOf("s1" to ADDED, "s2" to ADDED)
            occurrence(user.id, "own", D).subtasksDone shouldBe emptyList()

            allow(MARKS_ONLY)
            postAsHelper(helper, mark("ticks", "theirs", D, "s1"), edit("edits", theirs.copy(subtasks = more)))
                .results() shouldContainExactly listOf(applied("ticks"), rejected("edits", NOT_ALLOWED))
            changedByHelper(user, "theirs") shouldBe listOf("s1" to TICKED)
            helperPlan(helper).occurrences.single { it.taskId == "theirs" }.subtasksDone shouldBe listOf("s1")
        }

    @Test
    fun `AC-13 AC-47 a new task waits with its subtasks but changing and ticking those of another does not`() =
        withServer {
            val shared = withSubtasks(planTask("s"), "Et")
            val (alma, bo) = almaWhoIsAskedFirst(shared)
            allow(ALL)
            val wished = withSubtasks(planTask("h"), "Købe ind", "Lave mad")
            propose(bo, wished)

            val more = shared.copy(subtasks = shared.subtasks + subtask(2, "To"))
            postAsHelper(bo.token, edit("edit", more), mark("tick", "s", D, "s2")).results() shouldContainExactly
                listOf(applied("edit"), applied("tick"))
            tasks.get(alma.id, "s") shouldBe more

            val waiting = waitingFor(alma).getValue("h")
            waiting.task.subtasks shouldBe wished.subtasks
            helperPlan(bo.token).proposals.map { it.task.subtasks } shouldBe listOf(wished.subtasks)
            answer(alma, waiting.id, approve = true)
            tasks.get(alma.id, "h")?.subtasks shouldBe wished.subtasks
            changedByHelper(alma, "h") shouldBe listOf("s1" to ADDED, "s2" to ADDED)
        }
}
