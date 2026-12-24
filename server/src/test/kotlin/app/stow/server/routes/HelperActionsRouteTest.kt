package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.RejectReason
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.ReminderSettingsDto
import app.stow.api.ViewSettingsDto
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.occurrencesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SessionTestSupport.query
import app.stow.server.testing.SessionTestSupport.result
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Spec 005 T-11, first part: what a helper may do through
 * `POST /api/helper/actions` (AC-10, AC-17, AC-29 to AC-31), and that nothing
 * is given away about private tasks. The marks and Anchored tasks are in
 * `HelperActionMarksTest`.
 *
 * Contract assumed here (for the implementer):
 * - The route is behind `helperGate` and takes and gives what `/api/actions`
 *   does: `{"actions": [...]}`, one result per action, 400 and 413 alike.
 * - The connection is read again in the transaction of every action. An
 *   action the helper may not do then gets `Rejected(NOT_ALLOWED)`.
 * - Results are stored under the helper's account id, refusals too.
 */
class HelperActionsRouteTest : HelperServerTest() {
    private companion object {
        const val NEVER_USED = "no-such-id"
        val ALL = Permission.entries.toSet()

        /** The day is not full with a task for every action. */
        val ROOMY = settings(energyPerDay = 99, tasksPerDay = 60)
    }

    /** One kind of action, with the permission it [needs]; null is for the user only. */
    private class Kind(
        val name: String,
        val needs: Permission?,
        val action: (callId: String, taskId: String, moveId: Long) -> Action,
    )

    private val kinds =
        listOf(
            Kind("edit", Permission.EDIT_ALL) { c, id, _ -> edit(c, planTask(id, title = "Edited")) },
            Kind("once", Permission.EDIT_ALL) { c, id, _ -> Action.EditOccurrence(c, id, D, title = "Once") },
            Kind("delete", Permission.EDIT_ALL) { c, id, _ -> delete(c, id) },
            Kind("move", Permission.MOVE_TASKS) { c, id, _ -> Action.MoveByHand(c, id, D, day(2), null) },
            Kind("later", Permission.MOVE_TASKS) { c, id, _ -> Action.PostponeToAnotherDay(c, id, D) },
            Kind("expired", Permission.MOVE_TASKS) { c, id, _ -> Action.ReplanExpired(c, id, D) },
            Kind("undo", Permission.MOVE_TASKS) { c, _, move -> Action.UndoMoves(c, listOf(move)) },
            Kind("done", Permission.MARK) { c, id, _ -> Action.MarkDone(c, id, D) },
            Kind("skip", Permission.MARK) { c, id, _ -> Action.MarkSkipped(c, id, D) },
            Kind("tick", Permission.MARK) { c, id, _ -> mark(c, id, D, "s1") },
            Kind("sliding", Permission.ANSWER_SLIDING) { c, id, _ ->
                Action.AnswerCheckIn(c, CheckInKind.KEEPS_SLIDING, id, D, CheckInAnswer.KEEP)
            },
            Kind("appointment", null) { c, id, _ ->
                Action.AnswerCheckIn(c, CheckInKind.APPOINTMENT, id, D, CheckInAnswer.YES)
            },
            Kind("remind", null) { c, id, _ -> Action.PostponeReminder(c, id, D, 15) },
            Kind("unanchor", null) { c, id, _ -> Action.Unanchor(c, id) },
        )

    /** A task for each of [kinds], named after it and ready for it. */
    private suspend fun ApplicationTestBuilder.userWithTaskPerKind(private: Boolean = false): User {
        val all =
            kinds.map {
                val time = if (it.name == "remind") time(16) else null
                withSubtasks(planTask(it.name, time = time, anchored = it.name == "unanchor"), "Trin")
                    .copy(private = private)
            }
        val user = signedIn(ROOMY, *all.toTypedArray(), planTask("shared"))
        shouldApply(
            user.token,
            Action.MoveByHand("setup-undo", "undo", D, day(1), null),
            Action.MoveByHand("setup-shared", "shared", D, day(1), null),
        )
        execute("UPDATE occurrences SET status = 'EXPIRED' WHERE task_id = 'expired'")
        return user
    }

    private fun moveOf(
        user: User,
        taskId: String,
    ): Long = movesOf(user.id, taskId).first().id

    private fun storedOf(
        user: User,
        taskId: String,
    ) = listOf(tasks.get(user.id, taskId), occurrencesOf(user.id, taskId), movesOf(user.id, taskId))

    /** Grows with every change to a user's tasks, plan, settings and answers. */
    private fun changes(): Int = count("change_log")

    private fun allow(permissions: Set<Permission>) =
        execute("UPDATE helper_connections SET permissions = '${permissions.joinToString(",") { it.name }}'")

    private fun reasonOf(result: ActionResult): RejectReason? = (result as? ActionResult.Rejected)?.reason

    @Test
    fun `AC-10 AC-29 every action follows the preset and one that is not allowed changes nothing`() {
        PermissionPreset.entries.forEach { preset ->
            freshDatabase()
            withServer {
                val user = userWithTaskPerKind()
                val helper = helperOf(user, preset.permissions)
                val move = moveOf(user, "undo")
                val actions = kinds.map { it.action(it.name, it.name, move) } + add("add", planTask("add"))
                val needs = kinds.associate { it.name to it.needs } + ("add" to Permission.ADD_TASKS)
                val (allowed, refused) = needs.keys.partition { needs[it] in preset.permissions }
                val before = needs.keys.associateWith { storedOf(user, it) }
                val changesBefore = changes()

                withClue(preset) {
                    postAsHelper(helper, *actions.toTypedArray()).results() shouldContainExactly
                        needs.keys.map { if (it in allowed) applied(it) else rejected(it, NOT_ALLOWED) }
                    refused.forEach { withClue(it) { storedOf(user, it) shouldBe before[it] } }
                    // The answer about a sliding task is not part of the task.
                    (allowed - "sliding").forEach { withClue(it) { storedOf(user, it) shouldNotBe before[it] } }
                    if (allowed.isEmpty()) changes() shouldBe changesBefore
                    withClue("the helper has no tasks of their own") {
                        plans.occurrences(accountIdOf(HELPER_EMAIL)) shouldBe emptyList()
                    }
                }
            }
        }
    }

    @Test
    fun `AC-17 an action on a private task gets the answer of an unknown id whatever the permissions`() =
        withServer {
            val user = userWithTaskPerKind(private = true)
            val helper = helperOf(user, ALL)
            // One the helper added and one that is Anchored, both private now.
            val own = planTask("own")
            postAsHelper(helper, add("own", own)).results() shouldContainExactly listOf(applied("own"))
            shouldApply(user.token, edit("hide", own.copy(private = true)))
            val onOwn =
                listOf(
                    Kind("own", null) { c, id, _ -> edit(c, planTask(id)) },
                    Kind("own", null) { c, id, _ -> edit(c, planTask(id).copy(private = true)) },
                    Kind("own", null) { c, id, _ -> delete(c, id) },
                    Kind("unanchor", null) { c, id, _ -> Action.MoveByHand(c, id, D, day(2), null) },
                    Kind("undo", null) { c, _, move -> Action.UndoMoves(c, listOf(moveOf(user, "shared"), move)) },
                )
            val before = changes()

            (PermissionPreset.entries.map { it.permissions } + setOf(ALL)).forEachIndexed { round, permissions ->
                allow(permissions)
                (kinds + onOwn).forEachIndexed { index, kind ->
                    val private = kind.action("p-$round-$index", kind.name, moveOf(user, "undo"))
                    val unknown = kind.action("u-$round-$index", NEVER_USED, UNKNOWN_MOVE_ID)
                    val (toPrivate, toUnknown) = postAsHelper(helper, private, unknown).results()
                    withClue("${kind.name} no. $index with $permissions") {
                        reasonOf(toPrivate) shouldNotBe null
                        reasonOf(toPrivate) shouldBe reasonOf(toUnknown)
                        if (permissions == ALL && kind.name in setOf("edit", "delete", "move", "undo", "done")) {
                            reasonOf(toUnknown) shouldBe TASK_NOT_FOUND
                        }
                    }
                }
            }
            changes() shouldBe before
        }

    @Test
    fun `AC-17 adding with an id that was used before never tells whether that task is private or gone`() =
        withServer {
            val hidden = planTask("p", title = "Hidden").copy(private = true)
            val user = signedIn(plan, hidden, planTask("s"), planTask("g"))
            shouldApply(user.token, delete("gone", "g"))
            val helper = helperOf(user, ALL)
            val before = changes()

            listOf("p", "s", "g").forEach { id ->
                postAsHelper(helper, add("again-$id", planTask(id))).results() shouldContainExactly
                    listOf(rejected("again-$id", NOT_APPLICABLE))
            }

            changes() shouldBe before
            tasks.get(user.id, "p")?.title shouldBe "Hidden"
            allow(SEE_ONLY)
            listOf("p", NEVER_USED).forEach { id ->
                postAsHelper(helper, add("may-not-$id", planTask(id))).results() shouldContainExactly
                    listOf(rejected("may-not-$id", NOT_ALLOWED))
            }
        }

    @Test
    fun `AC-30 a helper can never make a task private`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user, ALL)
            val before = changes()
            val hidden = planTask("n").copy(private = true)

            postAsHelper(helper, add("a", hidden), edit("b", hidden.copy(id = "s"))).results() shouldContainExactly
                listOf(rejected("a", NOT_ALLOWED), rejected("b", NOT_ALLOWED))

            changes() shouldBe before
        }

    @Test
    fun `AC-29 sending an action again applies it once and ids never meet those of the user's phone`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user)
            val add = add("same", planTask("h"))
            postAsHelper(helper, add).results() shouldContainExactly listOf(rejected("same", NOT_ALLOWED))
            allow(ALL)

            withClue("a refusal is kept as for the phone and a new id is applied") {
                postAsHelper(helper, add, add("setup-0", planTask("h"))).results() shouldContainExactly
                    listOf(rejected("same", NOT_ALLOWED), applied("setup-0"))
            }
            shouldApply(user.token, delete("same", "h"))
            val before = changes()
            repeat(2) {
                postAsHelper(helper, add("setup-0", planTask("h"))).results() shouldContainExactly
                    listOf(applied("setup-0"))
            }

            tasks.get(user.id, "h") shouldBe null
            changes() shouldBe before
            val bad = send(HttpMethod.Post, HELPER_ACTIONS, """{"actions":[{}]}""", bearer = helper)
            (bad.status to bad.result()) shouldBe (HttpStatusCode.BadRequest to "invalid_actions")
        }

    @Test
    fun `AC-10 AC-11 a permission taken away a pause and an ending count in the middle of a batch`() {
        mapOf(
            "permission" to "UPDATE helper_connections SET permissions = 'SEE_PLAN'",
            "pause" to "UPDATE helper_connections SET paused_until = '2026-12-22'",
            "ending" to "DELETE FROM helper_connections",
        ).forEach { (what, change) ->
            freshDatabase()
            withServer {
                val user = signedIn(plan, planTask("one"), planTask("two"))
                val helper = helperOf(user, ALL)
                // The change comes as soon as the first action has its result.
                execute("CREATE TRIGGER in_the_middle AFTER INSERT ON applied_actions FOR EACH ROW $change")

                withClue(what) {
                    val first = edit("a", planTask("one", title = "New"))
                    val second = edit("b", planTask("two", title = "New"))
                    postAsHelper(helper, first, second).results() shouldContainExactly
                        listOf(applied("a"), rejected("b", NOT_ALLOWED))
                    listOf("one", "two").map { tasks.get(user.id, it)?.title } shouldBe listOf("New", "Task two")
                }
            }
        }
    }

    @Test
    fun `AC-14 setup rights let a helper add and edit but not delete and end by themselves`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user)
            execute("UPDATE helper_connections SET setup_until = '2026-12-15 12:00:00'")

            postAsHelper(helper, add("a", planTask("h")), edit("b", planTask("s", title = "New")), delete("c", "s"))
                .results() shouldContainExactly listOf(applied("a"), applied("b"), rejected("c", NOT_ALLOWED))
            clock.setTo(at(D, time(13)))

            postAsHelper(helper, edit("d", planTask("s"))).results() shouldContainExactly
                listOf(rejected("d", NOT_ALLOWED))
        }

    @Test
    fun `AC-29 the user's plan is re-planned after a helper's action as after their own`() =
        withServer {
            val user = signedIn(plan, planTask("b"))
            val helper = helperOf(user, PermissionPreset.SUPPORT.permissions)
            execute("DELETE FROM scheduled_tasks")
            clock.setTo(at(D, time(22, 30)))

            postAsHelper(helper, add("refused", planTask("x").copy(private = true)))
            withClue("nothing was applied") { occurrence(user.id, "b", D).date shouldBe D }
            postAsHelper(helper, add("a", planTask("h", date = day(3)))).results() shouldContainExactly
                listOf(applied("a"))

            occurrence(user.id, "b", D).date shouldBe day(1)
            movesOf(user.id, "b").map { it.actor } shouldBe listOf(ActorDto.PLANNER)
            withClue("the next re-plan is the user's") {
                query("SELECT task_instance FROM scheduled_tasks") { it.getString(1) } shouldBe listOf("${user.id}")
            }
        }

    /** Until T-12, which replaces this test with the rules of AC-33 and AC-34. */
    @Test
    fun `AC-33 AC-34 settings and push by a helper change nothing yet`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user, ALL)
            val before = changes()

            val answers =
                postAsHelper(
                    helper,
                    Action.UpdatePlanSettings("a", ROOMY),
                    Action.UpdateViewSettings("b", ViewSettingsDto()),
                    Action.UpdateReminderSettings("c", ReminderSettingsDto()),
                    Action.PushRestOfToday("d", D),
                ).results()

            answers shouldContainExactly listOf("a", "b", "c", "d").map { rejected(it, NOT_ALLOWED) }
            changes() shouldBe before
        }
}
