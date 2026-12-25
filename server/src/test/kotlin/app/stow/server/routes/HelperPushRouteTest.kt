package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActorDto
import app.stow.api.MoveReasonDto
import app.stow.api.RejectReason
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.RejectReason.NOT_APPLICABLE
import app.stow.api.StowJson
import app.stow.api.helper.HelperActivityKind
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.HelperPushTaskDto
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.accountIdOf
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.HelperWebTestSupport.send
import app.stow.server.testing.PlanReadTestSupport.stored
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.occurrence
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.signIn
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlin.test.Test

/**
 * Spec 005 T-12, second part: a helper pushes the rest of the user's day,
 * sees first what it does, and takes it back (AC-34; also AC-10, AC-17,
 * AC-31, AC-32, AC-40).
 *
 * Contract assumed here (for the implementer):
 * - `GET /api/helper/push-preview`, behind `helperGate`, `no-store`; without
 *   PUSH_DAY `403 {"result":"not_allowed"}`. In `app.stow.api.helper`:
 *
 *       data class HelperPushPreview(
 *           val moving: List<HelperPushTaskDto>,   // the shared tasks a push would move
 *           val privateMoving: Int,                // how many private ones it would move as well
 *           val staying: List<HelperPushTaskDto>,  // the shared Anchored tasks left today; nothing about private ones
 *       )
 *       // title: with the one for this time only, if it has one; time: before the push
 *       data class HelperPushTaskDto(
 *           val taskId: String, val repeatDate: LocalDate, val title: String, val time: LocalTime?,
 *       )
 *
 *   It says nothing about where any task goes. Before plan settings it is empty.
 * - `Action.UndoMoves(clientActionId, moveIds: List<Long> = emptyList(), pushActionId: String? = null)`
 *   names either moves or a whole push, the latter by the `clientActionId` the
 *   same account sent its `PushRestOfToday` with. So a helper never gets the
 *   id of a private move. It needs PUSH_DAY, as pushing does, and not MOVE_TASKS.
 * - It puts back everything that push moved, private tasks too, for as long as
 *   it is the day that was pushed. A task that is Anchored by now stays where it
 *   is without a word. `NOT_APPLICABLE` when nothing is put back, and for every
 *   id that is no push of this account, all alike.
 * - A move with reason Push made for a helper has the actor `HELPER`, and so
 *   has its undo; for the user it is `USER` (spec 001 T-15, #26 answer 5).
 * - Activity: DAY_PUSHED and PUSH_UNDONE, one entry each, with the day that was
 *   pushed as `day`, how many it moved or put back, private ones too, as `count`,
 *   and no title. A push that moves nothing has none.
 */
class HelperPushRouteTest : HelperServerTest() {
    private companion object {
        val PUSH = setOf(Permission.SEE_PLAN, Permission.PUSH_DAY)
        val ALL = Permission.entries.toSet()
        val PRIVATE = planTask("p", time = time(16, 40), title = "Hemmelig psykolog").copy(private = true)
        val EMPTY = HelperPushPreview(emptyList(), privateMoving = 0, staying = emptyList())
    }

    /** At 14:00: "s1", "s2" and private "p" can move today, "a" and private "q" are Anchored, "o" is another day. */
    private suspend fun ApplicationTestBuilder.userWithDayToPush(): User {
        clock.setTo(at(D, time(14)))
        val user =
            signedIn(
                plan,
                planTask("s1"),
                planTask("s2", time = time(16)),
                PRIVATE,
                planTask("a", time = time(20), anchored = true),
                planTask("q", time = time(21, 10), anchored = true, title = "Hemmelig medicin").copy(private = true),
                planTask("o", date = day(3)),
            )
        shouldApply(user.token, Action.EditOccurrence("once", "s1", D, title = "Kun i dag"))
        return user
    }

    private suspend fun ApplicationTestBuilder.getPreview(helper: String): HttpResponse =
        send(HttpMethod.Get, HELPER_PUSH_PREVIEW, bearer = helper)

    private fun undoPush(
        id: String,
        pushId: String,
    ): Action = Action.UndoMoves(id, pushActionId = pushId)

    /** Sends [action] as the helper; the reason it was refused, or null when it was applied. */
    private suspend fun ApplicationTestBuilder.refusalOf(
        helper: String,
        action: Action,
    ): RejectReason? = (postAsHelper(helper, action).results().single() as? ActionResult.Rejected)?.reason

    private fun daysOf(
        user: User,
        vararg taskIds: String,
    ): List<LocalDate> = taskIds.map { occurrence(user.id, it, D).date }

    /** The user's list of what the helper did, newest first, as kind and count; checks that nothing is named. */
    private suspend fun ApplicationTestBuilder.listed(user: User): List<Pair<HelperActivityKind, Int?>> =
        activityOf(user).map {
            (it.title to it.day) shouldBe (null to D)
            it.kind to it.count
        }

    @Test
    fun `AC-34 the preview names the shared tasks and only counts the private ones and changes nothing`() =
        withServer {
            val user = userWithDayToPush()
            val helper = helperOf(user, PUSH)
            val before = stored(user.id)

            val answer = getPreview(helper)

            answer.status shouldBe HttpStatusCode.OK
            answer.headers[HttpHeaders.CacheControl] shouldBe "no-store"
            val body = answer.bodyAsText()
            val preview = StowJson.decodeFromString(HelperPushPreview.serializer(), body)
            preview.copy(moving = preview.moving.sortedBy { it.taskId }) shouldBe
                HelperPushPreview(
                    moving =
                        listOf(
                            HelperPushTaskDto("s1", D, "Kun i dag", null),
                            HelperPushTaskDto("s2", D, "Task s2", time(16)),
                        ),
                    privateMoving = 1,
                    staying = listOf(HelperPushTaskDto("a", D, "Task a", time(20))),
                )
            withClue("the answer holds nothing else") {
                StowJson.parseToJsonElement(body) shouldBe
                    StowJson.encodeToJsonElement(HelperPushPreview.serializer(), preview)
            }
            stored(user.id) shouldBe before
        }

    @Test
    fun `AC-10 AC-33 AC-34 the preview needs the right to push and nothing works before the plan settings`() =
        withServer {
            val user = signIn("alice@example.test", clock).let { User(it, accountIdOf("alice@example.test")) }
            val helper = helperOf(user, ALL)
            withClue("before the user has plan settings") {
                val preview = getPreview(helper).bodyAsText()
                StowJson.decodeFromString(HelperPushPreview.serializer(), preview) shouldBe EMPTY
                refusalOf(helper, Action.UpdatePlanSettings("settings", plan)) shouldBe NOT_APPLICABLE
                refusalOf(helper, Action.PushRestOfToday("early", D)) shouldBe NOT_APPLICABLE
            }

            execute("UPDATE helper_connections SET setup_until = '2026-12-15 12:00:00'")
            (PermissionPreset.entries.map { it.permissions } + setOf(ALL - Permission.PUSH_DAY)).forEach {
                allow(it)
                val answer = getPreview(helper)
                withClue(it) {
                    (answer.status to answer.bodyAsText()) shouldBe
                        (HttpStatusCode.Forbidden to """{"result":"not_allowed"}""")
                }
            }
        }

    @Test
    fun `AC-34 undo of a push by the helper brings back all of it and private tasks too and nothing else`() =
        withServer {
            val user = userWithDayToPush()
            val helper = helperOf(user, PUSH)
            val before = stored(user.id).occurrences.associate { it.id to listOf(it.date, it.time, it.status) }

            postAsHelper(helper, Action.PushRestOfToday("push", D)).results() shouldContainExactly
                listOf(applied("push"))

            daysOf(user, "s1", "s2", "p").filter { it <= D }.shouldBeEmpty()
            withClue("Anchored tasks stay") { daysOf(user, "a", "q") shouldBe listOf(D, D) }
            listOf("s1", "s2", "p").forEach { id ->
                movesOf(user.id, id).map { it.reason to it.actor } shouldBe
                    listOf(MoveReasonDto.Push to ActorDto.HELPER)
            }
            clock.setTo(at(D, time(14, 5)))
            shouldApply(user.token, add("later", planTask("n")))
            postAsHelper(helper, Action.PushRestOfToday("second", D)).results() shouldContainExactly
                listOf(applied("second"))

            postAsHelper(helper, undoPush("undo", "push")).results() shouldContainExactly listOf(applied("undo"))

            val after = stored(user.id)
            val back = after.occurrences.filter { it.id in before }
            back.associate { it.id to listOf(it.date, it.time, it.status) } shouldBe before
            withClue("the other push stays") { daysOf(user, "n").single() shouldBeGreaterThan D }
            movesOf(user.id, "p").last().let { it.reason to it.actor } shouldBe (MoveReasonDto.Undo to ActorDto.HELPER)
            val listed =
                listOf(
                    HelperActivityKind.PUSH_UNDONE to 3,
                    HelperActivityKind.DAY_PUSHED to 1,
                    HelperActivityKind.DAY_PUSHED to 3,
                )
            listed(user) shouldBe listed
            withClue("sent again") {
                refusalOf(helper, undoPush("undo", "push")) shouldBe null
                stored(user.id) shouldBe after
                refusalOf(helper, undoPush("undo-2", "push")) shouldBe NOT_APPLICABLE
                listed(user) shouldBe listed
            }
        }

    @Test
    fun `AC-32 AC-34 a task Anchored since the push stays and the helper is not told`() =
        withServer {
            val user = userWithDayToPush()
            val helper = helperOf(user, PUSH)
            refusalOf(helper, Action.PushRestOfToday("push", D)) shouldBe null
            shouldApply(
                user.token,
                edit("anchor-p", PRIVATE.copy(anchored = true)),
                edit("anchor-s2", planTask("s2", time = time(16), anchored = true)),
            )
            val anchored = daysOf(user, "p", "s2")

            postAsHelper(helper, undoPush("undo", "push")).results() shouldContainExactly listOf(applied("undo"))

            daysOf(user, "s1") shouldBe listOf(D)
            daysOf(user, "p", "s2") shouldBe anchored
            listed(user).first() shouldBe (HelperActivityKind.PUSH_UNDONE to 1)
        }

    @Test
    fun `AC-31 AC-34 the user's own push is not the helper's to undo as a whole but its shared moves are`() =
        withServer {
            val user = userWithDayToPush()
            val helper = helperOf(user, ALL)
            shouldApply(user.token, Action.PushRestOfToday("by-user", D))
            refusalOf(helper, Action.MarkDone("done", "o", day(3))) shouldBe null
            val before = stored(user.id)

            listOf("by-user", "never-used", "done").forEach { id ->
                withClue(id) { refusalOf(helper, undoPush("undo-$id", id)) shouldBe NOT_APPLICABLE }
            }

            stored(user.id) shouldBe before
            val move = movesOf(user.id, "s1").single()
            move.actor shouldBe ActorDto.USER
            refusalOf(helper, Action.UndoMoves("one", listOf(move.id))) shouldBe null
            daysOf(user, "s1", "s2", "p").map { it == D } shouldBe listOf(true, false, false)
        }

    @Test
    fun `AC-34 a push is undone only with the permission to push and on the same day`() =
        withServer {
            val user = userWithDayToPush()
            val helper = helperOf(user, PUSH)
            postAsHelper(helper, Action.PushRestOfToday("tomorrow", day(1)), Action.PushRestOfToday("push", D))
                .results() shouldContainExactly listOf(rejected("tomorrow", NOT_APPLICABLE), applied("push"))
            withClue("a push that moves nothing") {
                refusalOf(helper, Action.PushRestOfToday("empty", D)) shouldBe null
            }
            val pushed = daysOf(user, "s1", "s2", "p")

            allow(ALL - Permission.PUSH_DAY)
            listOf("push", "never-used").forEach { refusalOf(helper, undoPush("no-$it", it)) shouldBe NOT_ALLOWED }
            allow(ALL)
            clock.setTo(at(day(1), time(7)))
            refusalOf(helper, undoPush("late", "push")) shouldBe NOT_APPLICABLE

            daysOf(user, "s1", "s2", "p") shouldBe pushed
            listed(user) shouldBe listOf(HelperActivityKind.DAY_PUSHED to 3)
        }
}
