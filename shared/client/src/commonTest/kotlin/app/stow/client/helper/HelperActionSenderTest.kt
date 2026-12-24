package app.stow.client.helper

import app.stow.api.Action
import app.stow.api.ActionsRequest
import app.stow.api.RejectReason
import app.stow.api.Routes
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.HelperPushTaskDto
import app.stow.client.helper.HelperPlanFixtures.TODAY
import app.stow.client.helper.HelperPlanFixtures.TOMORROW
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

/**
 * Slice 005 T-13, second part (AC-21, AC-29): sending what the helper does. T-14 uses the same sender.
 *
 * API chosen here: `Routes.HELPER_ACTIONS` = "/api/helper/actions" and, in `app.stow.client.helper`:
 * - `class HelperActionSender(api: HelperApi, session: HelperSession, plan: HelperPlanHolder)` with
 *   `suspend fun send(actions: List<Action>): HelperSendResult`. The actions have `clientActionId = ""`, as those
 *   of `TaskForm.save` do, and the sender gives the ids. They go in one request, in order, and [HelperPlanHolder]
 *   asks again after every answer or missing one.
 * - `sealed interface HelperSendResult`: `Done` (all applied), `Refused(reason: RejectReason)` (the first reason),
 *   `NoAnswer` (nobody knows whether it arrived) and `NoAccess` (paused, not connected or not signed in)
 * - T-14: `suspend fun pushPreview(): HelperPreviewResult` on the sender: `Routes.HELPER_PUSH_PREVIEW` =
 *   "/api/helper/push-preview", asked inside `whileSignedInAs`. `sealed interface HelperPreviewResult`:
 *   `Preview(preview: HelperPushPreview)`, `NoAnswer` and `NoAccess`, after which the plan is asked for again.
 *
 * Readings:
 * - The server keeps a result under its id, refusals too. So only the very same actions sent again after
 *   `NoAnswer` have the same ids; after a change, a refusal or `Done` they get new ones. With an old id the server
 *   would answer for the old content.
 * - T-14: an action that has a `clientActionId` keeps it, so that a push can be undone by the id it was sent with.
 *   Its caller gives a new one for each push, and the same again only after `NoAnswer`.
 * - The same actions sent while they are on their way, as by a double tap, are one request with one answer.
 * - T-16: `HelperSendResult` gains `data object Proposed`: the server has taken it all, and a task that was added
 *   waits for the user to approve it (AC-13). Only the server's answer says so, never `askFirst` of the plan held.
 *   Of several actions a refusal is told first, then `Proposed`, then `Done`. Its ids are used up, as after `Done`.
 */
class HelperActionSenderTest {
    private val done = Action.MarkDone("", "a", TODAY)
    private val move = Action.MoveByHand("", "a", TODAY, TOMORROW, null)

    private fun add(id: String) =
        HelperPlanFixtures.plan(listOf(HelperPlanFixtures.task(id))).forTaskForm().run {
            Action.AddTask("", tasks.single())
        }

    private fun edit(title: String) = Action.EditOccurrence("", "a", TODAY, title = title)

    private val ConnectingPage.requests get() = server.sent.filter { it.url.encodedPath == Routes.HELPER_ACTIONS }

    private fun page(test: suspend ConnectingPage.() -> Unit) =
        connectingPage {
            open(ConnectionState.CONNECTED)
            test()
        }

    @Test
    fun `AC-29 AC-21 actions go in one request with their own ids and the plan is asked for at once`() =
        page {
            base.plan = HelperPlanFixtures.plan(listOf(HelperPlanFixtures.task("new")))

            assertEquals(HelperSendResult.Done, sender.send(listOf(edit("New"), move)))
            test.runCurrent()

            val sent = server.body<ActionsRequest>(server.sent.indexOf(requests.single())).actions
            val ids = sent.map { it.clientActionId }
            assertTrue(ids.none { it.isBlank() } && ids.toSet().size == 2, "$ids")
            assertEquals(listOf(edit("New").copy(ids[0]), move.copy(ids[1])), sent)
            assertEquals(base.plan, assertIs<HelperPlanState.Shown>(plan.state.value).plan)
        }

    @Test
    fun `AC-29 the same actions tried again after a lost answer are applied once`() =
        page {
            server.loseAnswer = true
            assertEquals(HelperSendResult.NoAnswer, sender.send(listOf(edit("New"))))

            assertEquals(HelperSendResult.Done, sender.send(listOf(edit("New"))))

            assertEquals(1, server.appliedActions.size)
        }

    @Test
    fun `AC-29 a change made after a lost answer is not taken for the one that was lost`() =
        page {
            server.loseAnswer = true
            sender.send(listOf(edit("New")))

            assertEquals(HelperSendResult.Done, sender.send(listOf(edit("Newer"))))

            assertEquals("Newer", assertIs<Action.EditOccurrence>(server.appliedActions.last()).title)
        }

    @Test
    fun `AC-29 a refusal has its reason and the same action can be done when it is allowed again`() =
        page {
            server.refuseAction = { if (it is Action.MoveByHand) RejectReason.NOT_ALLOWED else null }
            assertEquals(HelperSendResult.Refused(RejectReason.NOT_ALLOWED), sender.send(listOf(edit("New"), move)))
            server.refuseAction = { null }

            assertEquals(HelperSendResult.Done, sender.send(listOf(move)))
            repeat(2) { assertEquals(HelperSendResult.Done, sender.send(listOf(done))) }

            // Done twice, as when the user undid it in between.
            val kinds = server.appliedActions.map { it::class }
            assertEquals(listOf(edit("")::class, move::class, done::class, done::class), kinds)
        }

    @Test
    fun `AC-29 a double tap sends once and both get the answer`() =
        page {
            server.gate = CompletableDeferred()
            val taps = List(2) { test.async { sender.send(listOf(done)) } }
            test.runCurrent()
            assertTrue(taps.none { it.isCompleted }, "done before the server has said so")

            server.gate?.complete(Unit)

            assertEquals(List(2) { HelperSendResult.Done }, taps.map { it.await() })
            assertEquals(1, requests.size)
        }

    @Test
    fun `AC-15 AC-5 during a pause and after signing out there is no access`() =
        page {
            server.pausedUntil = TOMORROW
            assertEquals(HelperSendResult.NoAccess, sender.send(listOf(done)))
            test.runCurrent()
            assertEquals<HelperPlanState>(HelperPlanState.Paused(TOMORROW), plan.state.value)

            session.signOut()
            val before = requests.size
            assertEquals(HelperSendResult.NoAccess, sender.send(listOf(done)))
            assertEquals(before, requests.size)
        }

    @Test
    fun `AC-13 AC-29 a task that waits for approval is told as that and tried again it waits once`() =
        page {
            server.asksFirst = true
            server.loseAnswer = true
            assertEquals(HelperSendResult.NoAnswer, sender.send(listOf(add("new"))))

            assertEquals(HelperSendResult.Proposed, sender.send(listOf(add("new"))))
            test.runCurrent()

            val shown = assertIs<HelperPlanState.Shown>(plan.state.value).plan
            assertEquals(listOf("new"), shown.proposals.map { it.task.id })
            assertEquals(emptyList(), server.appliedActions)
        }

    @Test
    fun `AC-13 the answer decides and only what is added waits`() =
        page {
            base.plan = HelperPlanFixtures.plan().copy(askFirst = true)
            plan.reload()
            test.runCurrent()
            assertEquals(HelperSendResult.Done, sender.send(listOf(add("switched off meanwhile"))))

            server.asksFirst = true
            assertEquals(HelperSendResult.Done, sender.send(listOf(edit("New"), move)))
            assertEquals(HelperSendResult.Proposed, sender.send(listOf(add("first"), done)))
            server.refuseAction = { if (it is Action.MoveByHand) RejectReason.NOT_ALLOWED else null }
            val refused = HelperSendResult.Refused(RejectReason.NOT_ALLOWED)
            assertEquals(refused, sender.send(listOf(add("second"), move)))
        }

    @Test
    fun `AC-34 a push keeps the id it was given so it can be undone by it`() =
        page {
            server.loseAnswer = true
            val push = Action.PushRestOfToday("push-1", TODAY)
            assertEquals(HelperSendResult.NoAnswer, sender.send(listOf(push)))
            sender.send(listOf(done))
            assertEquals(HelperSendResult.Done, sender.send(listOf(push)))

            sender.send(listOf(Action.UndoMoves("", pushActionId = "push-1")))

            val (pushed, _, undo) = server.appliedActions
            assertEquals<Action>(push, pushed)
            assertEquals(3, server.appliedActions.size, "the push was done twice")
            assertEquals("push-1", assertIs<Action.UndoMoves>(undo).pushActionId)
            assertTrue(undo.clientActionId.isNotBlank() && undo.clientActionId != "push-1")
        }

    @Test
    fun `AC-34 the preview of a push comes from the server and lost rights show at once`() =
        page {
            val task = HelperPushTaskDto("a", TODAY, "Title a", null)
            val preview = HelperPushPreview(listOf(task), privateMoving = 2, staying = emptyList())
            server.pushPreview = preview
            assertEquals<HelperPreviewResult>(HelperPreviewResult.Preview(preview), sender.pushPreview())

            base.offline = true
            assertEquals<HelperPreviewResult>(HelperPreviewResult.NoAnswer, sender.pushPreview())
            base.offline = false

            server.pushPreview = null
            base.plan = HelperPlanFixtures.plan().copy(permissions = emptyList())
            assertEquals<HelperPreviewResult>(HelperPreviewResult.NoAccess, sender.pushPreview())
            test.runCurrent()
            assertEquals(base.plan, assertIs<HelperPlanState.Shown>(plan.state.value).plan)
        }
}
