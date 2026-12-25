package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.RejectReason.TASK_NOT_FOUND
import app.stow.api.RepeatRuleDto
import app.stow.api.SmallerTaskDto
import app.stow.api.StowJson
import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.HelperActivityKind
import app.stow.api.helper.HelperActivityResponse
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.delete
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.tasks
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.kotlinInstant
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.settings
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SessionTestSupport.result
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SubtaskTestSupport.mark
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import app.stow.server.testing.SubtaskTestSupport.withSubtasks
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlin.test.Test

/**
 * Spec 005 T-11, second part: the activity log (AC-40; also AC-15 to AC-17,
 * OQ-5 no. 7). That it stays out of logs is in `HelperPrivateMarkerTest`.
 *
 * Contract assumed here (for the implementer). In `app.stow.api.helper`:
 *
 *     data class HelperActivityResponse(val entries: List<HelperActivityDto>, val next: Long? = null)
 *     data class HelperActivityDto(
 *         val id: Long,
 *         val kind: HelperActivityKind,
 *         val title: String?,          // the task as shown just before the change; null when not about a task (T-12)
 *         val madeAt: Instant,
 *         val nickname: String,        // the helper's, when the change was made
 *         val day: LocalDate? = null,
 *         val subtask: String? = null, // the title of the ticked subtask
 *         val count: Int? = null,      // how many times of tasks a push moved or its undo put back (T-12)
 *     )
 *     // HelperActivityKind, and what its `day` is:
 *     //   ADDED (the task's day), EDITED (the new day, only when the edit changes it), DELETED (null),
 *     //   EDITED_ONCE, DONE, UNMARKED, SKIPPED, SUBTASK_TICKED, SUBTASK_UNTICKED (the day that time of the task
 *     //   stands on),
 *     //   MOVED (where it went, also with PostponeToAnotherDay; null only in entries from before T-19, which do not
 *     //   say more), and when it has no day after the move (T-19): MOVED_TO_WAITING, MOVED_CANCELLED (too near the
 *     //   next repeat), MOVED_EXPIRED (its Done by day has ended) (null),
 *     //   REPLANNED (null, as the planner finds the day afterwards), MOVE_UNDONE (where it is back),
 *     //   SLIDING_KEEP, SLIDING_SMALLER, SLIDING_LET_GO, SLIDING_DISMISSED (null),
 *     //   DAY_PUSHED, PUSH_UNDONE (the day that was pushed; see `HelperPushRouteTest`),
 *     //   CAPACITY_CHANGED, WAKING_HOURS_CHANGED, BUSY_TIME_CHANGED, PLAN_SETTINGS_CHANGED,
 *     //   VIEW_SETTINGS_CHANGED, REMINDER_SETTINGS_CHANGED (null; see `HelperSettingsRouteTest`),
 *     //   UNKNOWN: a kind from a newer server, never sent (see `HelperActivityTest` in shared/api)
 *
 * - `GET /api/helpers/activity` gives the caller's own list as the user, newest
 *   first, 50 entries at most. `next` is the id to ask for the rest with,
 *   `?before=<id>`, and null on the last page. A `before` that is not a number
 *   gives `400 invalid_request`. It needs no connection.
 * - Table `helper_activity` (the next free migration, V16). Each entry is
 *   written in the transaction of its action. Rows go with the user's account,
 *   and stay when the helper's is deleted.
 * - An action has one entry, but undoing moves has one for each time of a task
 *   that is put back, and plan settings one for each kind that changed. A push
 *   and the undo of a whole push have one each. An answer or tick that changes nothing has none.
 */
class HelperActivityRouteTest : HelperServerTest() {
    private companion object {
        const val ACTIVITY = "/api/helpers/activity"
        const val PAGE = 50
        val ALL = Permission.entries.toSet()
        val ROOMY = settings(energyPerDay = 99, tasksPerDay = 60)
        val LONG_TITLE = "Indkøb æøå 🛒 ".repeat(50).trim()
    }

    /** An entry without its id, time and nickname. */
    private data class Did(
        val kind: HelperActivityKind,
        val title: String?,
        val day: LocalDate? = null,
        val subtask: String? = null,
    )

    /** What the list holds after the undo in the first test, oldest first. */
    private val afterUndo =
        listOf(
            Did(HelperActivityKind.ADDED, LONG_TITLE, day(3)),
            Did(HelperActivityKind.EDITED, "Task e"),
            Did(HelperActivityKind.EDITED, "Renamed"),
            Did(HelperActivityKind.EDITED, "Task f", day(4)),
            Did(HelperActivityKind.EDITED_ONCE, "Task o", D),
            Did(HelperActivityKind.DONE, "Only today", D),
            Did(HelperActivityKind.DELETED, "Task x"),
            Did(HelperActivityKind.MOVED, "Task m", day(2)),
            Did(HelperActivityKind.MOVED, "Task l", day(1)),
            Did(HelperActivityKind.REPLANNED, "Task p"),
            Did(HelperActivityKind.DONE, "Task n", day(1)),
            Did(HelperActivityKind.SKIPPED, "Task k", D),
            // Another day for a daily task skips it this time (spec 003 AC-47).
            Did(HelperActivityKind.SKIPPED, "Task r", D),
            Did(HelperActivityKind.SUBTASK_TICKED, "Task t", D, "Find poser"),
            Did(HelperActivityKind.SUBTASK_UNTICKED, "Task t", D, "Find poser"),
            Did(HelperActivityKind.SLIDING_KEEP, "Task s1"),
            Did(HelperActivityKind.SLIDING_SMALLER, "Task s2"),
            Did(HelperActivityKind.SLIDING_LET_GO, "Task s3"),
            Did(HelperActivityKind.SLIDING_DISMISSED, "Task s4"),
            // Slice 003 T-42 (AC-39a, AC-49).
            Did(HelperActivityKind.UNMARKED, "Only today", D),
        )

    private fun HelperActivityDto.did() = Did(kind, title, day, subtask)

    private suspend fun ApplicationTestBuilder.getActivity(
        bearer: String?,
        query: String = "",
    ): HttpResponse = client.get(ACTIVITY + query) { bearer?.let { header(HttpHeaders.Authorization, "Bearer $it") } }

    private suspend fun ApplicationTestBuilder.activity(
        bearer: String,
        query: String = "",
    ): HelperActivityResponse {
        val answer = getActivity(bearer, query)
        withClue("GET $ACTIVITY$query") { answer.status shouldBe HttpStatusCode.OK }
        return StowJson.decodeFromString(HelperActivityResponse.serializer(), answer.bodyAsText())
    }

    private suspend fun ApplicationTestBuilder.did(of: User): List<Did> = activity(of.token).entries.map { it.did() }

    private suspend fun ApplicationTestBuilder.helperApplies(
        helper: String,
        vararg actions: Action,
    ) = postAsHelper(helper, *actions).results() shouldContainExactly actions.map { applied(it.clientActionId) }

    private fun sliding(
        id: String,
        taskId: String,
        answer: CheckInAnswer?,
    ): Action {
        val smaller = SmallerTaskDto("Less", 1).takeIf { answer == CheckInAnswer.SMALLER }
        return Action.AnswerCheckIn(id, CheckInKind.KEEPS_SLIDING, taskId, D, answer, smaller)
    }

    @Test
    fun `AC-40 every kind of change a helper makes is listed newest first with the title and day of then`() =
        withServer {
            val ids = listOf("e", "f", "o", "x", "m", "l", "p", "u", "v", "n", "k", "s1", "s2", "s3", "s4")
            val daily = planTask("r", repeat = RepeatRuleDto.Daily)
            val list = withSubtasks(planTask("t"), "Find poser")
            val user = signedIn(ROOMY, *ids.map { planTask(it) }.toTypedArray(), daily, list)
            shouldApply(
                user.token,
                Action.MoveByHand("by-user-1", "u", D, day(1), null),
                Action.MoveByHand("by-user-2", "v", D, day(2), null),
                Action.MoveByHand("by-user-3", "n", D, day(1), null),
            )
            execute("UPDATE occurrences SET status = 'EXPIRED' WHERE task_id = 'p'")
            askAboutSliding(user, "s1", "s2", "s3", "s4")
            val helper = helperOf(user, ALL)
            val undo = Action.UndoMoves("1", listOf("u", "v").map { movesOf(user.id, it).single().id })

            helperApplies(
                helper,
                undo,
                add("2", planTask("a", date = day(3), title = LONG_TITLE)),
                edit("3", planTask("e", title = "Renamed")),
                edit("4", planTask("e", title = "Renamed", energy = 3)),
                edit("5", planTask("f", date = day(4))),
                Action.EditOccurrence("6", "o", D, title = "Only today"),
                Action.MarkDone("7", "o", D),
                delete("8", "x"),
                Action.MoveByHand("9", "m", D, day(2), null),
                Action.PostponeToAnotherDay("10", "l", D),
                Action.ReplanExpired("11", "p", D),
                Action.MarkDone("12", "n", D),
                Action.MarkSkipped("13", "k", D),
                Action.PostponeToAnotherDay("14", "r", D),
                mark("15", "t", D, "s1"),
                mark("16", "t", D, "s1", done = false),
                sliding("17", "s1", CheckInAnswer.KEEP),
                sliding("18", "s2", CheckInAnswer.SMALLER),
                sliding("19", "s3", CheckInAnswer.LET_GO),
                sliding("20", "s4", null),
                Action.UnmarkDone("21", "o", D),
            )

            val oldestFirst = did(user).reversed()
            oldestFirst.take(2) shouldContainExactlyInAnyOrder
                listOf("u", "v").map { Did(HelperActivityKind.MOVE_UNDONE, "Task $it", D) }
            oldestFirst.drop(2) shouldContainExactly afterUndo
        }

    /** T-19: "Moved Laundry" alone would not say what became of it. */
    @Test
    fun `AC-40 a moved task that got no day is listed as waiting or cancelled or expired`() =
        withServer {
            val near = planTask("near", repeat = RepeatRuleDto.EveryNDays(2))
            val user = signedIn(plan, near, planTask("late", doneBy = D))
            val helper = helperOf(user, ALL)
            // The day has ended, but nothing has planned again yet.
            clock.setTo(at(D, time(22, 30)))

            helperApplies(
                helper,
                Action.PostponeToAnotherDay("1", "near", D),
                Action.PostponeToAnotherDay("2", "late", D),
            )

            did(user) shouldContainExactly
                listOf(
                    Did(HelperActivityKind.MOVED_EXPIRED, "Task late"),
                    Did(HelperActivityKind.MOVED_CANCELLED, "Task near"),
                )

            freshDatabase()
            clock.setTo(at(D, time(9)))
            val full = signedIn(waitingPlan, planTask("a", date = day(1), anchored = true), planTask("b"))
            helperApplies(helperOf(full, ALL), Action.PostponeToAnotherDay("1", "b", D))
            did(full) shouldContainExactly listOf(Did(HelperActivityKind.MOVED_TO_WAITING, "Task b"))
        }

    @Test
    fun `AC-40 refused and resent actions and those that change nothing are not listed`() =
        withServer {
            val hidden = planTask("p").copy(private = true)
            val user = signedIn(plan, withSubtasks(planTask("s"), "One"), hidden)
            shouldApply(user.token, mark("tick", "s", D, "s1"), sliding("answer", "s", CheckInAnswer.KEEP))
            val helper = helperOf(user, ALL)

            val refused =
                listOf(
                    add("1", planTask("n").copy(private = true)) to NOT_ALLOWED,
                    Action.MarkDone("2", "p", D) to TASK_NOT_FOUND,
                    add("3", planTask("s")) to NOT_APPLICABLE,
                    Action.ReplanExpired("4", "s", D) to NOT_APPLICABLE,
                    sliding("6", "s", CheckInAnswer.LET_GO) to NOT_APPLICABLE,
                )
            postAsHelper(helper, *refused.map { it.first }.toTypedArray()).results() shouldContainExactly
                refused.map { (action, reason) -> rejected(action.clientActionId, reason) }
            helperApplies(helper, mark("5", "s", D, "s1"))
            did(user).shouldBeEmpty()

            repeat(2) { helperApplies(helper, Action.MarkDone("7", "s", D)) }
            did(user) shouldContainExactly listOf(Did(HelperActivityKind.DONE, "Task s", D))
        }

    @Test
    fun `AC-40 what the planner moves after a helper's change is not listed as the helper's`() =
        withServer {
            val user = signedIn(plan, planTask("b"))
            val helper = helperOf(user, ALL)
            clock.setTo(at(D, time(22, 30)))

            helperApplies(helper, add("a", planTask("h", date = day(3))))

            withClue("precondition") { movesOf(user.id, "b").map { it.actor } shouldBe listOf(ActorDto.PLANNER) }
            did(user) shouldContainExactly listOf(Did(HelperActivityKind.ADDED, "Task h", day(3)))
        }

    @Test
    fun `AC-40 a change and its entry are stored together or not at all`() =
        withServer {
            val user = signedIn(plan)
            val helper = helperOf(user, ALL)
            listOf("helper_activity", "applied_actions").forEach { table ->
                val fail = "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'no'"
                execute("CREATE TRIGGER broken BEFORE INSERT ON $table FOR EACH ROW $fail")
                withClue("$table cannot be written") {
                    postAsHelper(helper, add(table, planTask(table))).status shouldBe
                        HttpStatusCode.InternalServerError
                    execute("DROP TRIGGER broken")
                    tasks.get(user.id, table) shouldBe null
                    did(user).shouldBeEmpty()
                }
            }
        }

    @Test
    fun `AC-40 the list stays as it was through renames a private task a pause an ending and a new helper`() =
        withServer {
            val user = signedIn(plan, planTask("s"), planTask("g"))
            val bo = signIn(HELPER_EMAIL, clock, "Bo")
            connect(user, ALL)
            helperApplies(bo, Action.MarkDone("1", "s", D), Action.MoveByHand("2", "g", D, day(2), null))
            val before = activity(user.token)
            before.entries.map { it.nickname } shouldBe listOf("Bo", "Bo")
            before.entries.map { it.madeAt } shouldBe List(2) { kotlinInstant(at(D, time(9))) }

            shouldApply(user.token, edit("hide", planTask("s", title = "New").copy(private = true)), delete("x", "g"))
            execute("UPDATE accounts SET nickname = 'Other' WHERE nickname = 'Bo'")
            activity(user.token) shouldBe before
            execute("UPDATE helper_connections SET paused_until = '2026-12-22'")
            withClue("during a pause") { activity(user.token) shouldBe before }
            connections.end(checkNotNull(connections.ofUser(user.id)).id)
            withClue("after the ending") { activity(user.token) shouldBe before }

            val eva = signIn("eva@example.test", clock, "Eva")
            connect(user, ALL, email = "eva@example.test")
            clock.setTo(at(D, time(10)))
            helperApplies(eva, add("1", planTask("h")))
            val now = activity(user.token).entries
            now.map { it.nickname } shouldBe listOf("Eva", "Bo", "Bo")
            now.first().madeAt shouldBe kotlinInstant(at(D, time(10)))
            now.drop(1) shouldBe before.entries
        }

    @Test
    fun `AC-40 only the user gets the list and it goes with their account but not with the helper's`() =
        withServer {
            val user = signedIn(plan, planTask("s"))
            val helper = helperOf(user, ALL)
            helperApplies(helper, Action.MarkDone("1", "s", D))

            getActivity(null).status shouldBe HttpStatusCode.Unauthorized
            withClue("the helper's own list as a user") {
                activity(helper) shouldBe HelperActivityResponse(emptyList())
                activity(helper, "?before=$UNKNOWN_MOVE_ID") shouldBe HelperActivityResponse(emptyList())
            }

            execute("DELETE FROM accounts WHERE email = '$HELPER_EMAIL'")
            did(user) shouldContainExactly listOf(Did(HelperActivityKind.DONE, "Task s", D))
            execute("DELETE FROM accounts WHERE id = ${user.id}")
            count("helper_activity") shouldBe 0
        }

    @Test
    fun `AC-40 a long list comes in pages and nothing is lost or told twice when more is added meanwhile`() =
        withServer {
            val user = signedIn(plan, withSubtasks(planTask("s"), "One"))
            val helper = helperOf(user, ALL)
            val ticks = (1..2 * PAGE).map { mark("t$it", "s", D, "s1", done = it % 2 == 1) }
            helperApplies(helper, *ticks.toTypedArray())

            val first = activity(user.token)
            first.entries.size shouldBe PAGE
            helperApplies(helper, Action.MarkDone("later", "s", D))
            val second = activity(user.token, "?before=${first.next}")
            second.next shouldBe null

            val (ticked, unticked) = HelperActivityKind.SUBTASK_TICKED to HelperActivityKind.SUBTASK_UNTICKED
            val all = first.entries + second.entries
            all.map { it.kind } shouldBe List(PAGE) { listOf(unticked, ticked) }.flatten()
            all.map { it.id }.distinct().size shouldBe 2 * PAGE
            val bad = getActivity(user.token, "?before=x")
            (bad.status to bad.result()) shouldBe (HttpStatusCode.BadRequest to "invalid_request")
        }
}
