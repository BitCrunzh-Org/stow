package app.stow.server.sync

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.api.ChangeFeed
import app.stow.domain.helper.Permission
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.edit
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.HelperTransparencyServerTest
import app.stow.server.testing.PlanReadTestSupport.moveHistory
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.movesOf
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.PlanTestSupport.tick
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlin.test.Test

/**
 * Spec 005 T-19, first part: "Added by <helper>" and "Moved by <helper>" for the phone (AC-41, with AC-16; OQ-5
 * no. 7). The contract and the readings are on [HelperTransparencyServerTest].
 */
class HelperMarksFeedTest : HelperTransparencyServerTest() {
    private companion object {
        val ALL = Permission.entries.toSet()
        const val FORGED = "Mor"
    }

    private suspend fun ApplicationTestBuilder.helperApplies(
        helper: User,
        vararg actions: Action,
    ) = postAsHelper(helper.token, *actions).results() shouldContainExactly actions.map { applied(it.clientActionId) }

    private fun ChangeFeed.addedBy(): Map<String, String?> = tasks.associate { it.id to it.addedBy }

    @Test
    fun `AC-41 the feed and the history name the helper on what they added and moved and on nothing else`() =
        withServer {
            val alma = almaWith(plan, planTask("m"), planTask("p"), planTask("o"), planTask("own"))
            val bo = helperFor(alma, ALL)
            val start = snapshot(alma.token)
            clock.setTo(at(D, time(22, 30)))
            tick(alma.token, plan)
            clock.setTo(at(day(1), time(9)))
            shouldApply(alma.token, Action.MoveByHand("by-user", "o", D, day(4), null))

            helperApplies(bo, Action.MoveByHand("1", "m", D, day(5), null), Action.PostponeToAnotherDay("2", "p", D))
            helperApplies(bo, Action.UndoMoves("3", listOf(movesOf(alma.id, "m").last().id)))
            helperApplies(bo, Action.PushRestOfToday("4", day(1)), add("5", planTask("h", date = day(3))))

            val all = snapshot(alma.token).feed
            withClue("precondition") { all.moves.map { it.actor }.toSet() shouldBe ActorDto.entries.toSet() }
            all.moves.map { it.movedBy } shouldBe
                all.moves.map { move -> "Bo".takeIf { move.actor == ActorDto.HELPER } }
            all.addedBy() shouldBe mapOf("h" to "Bo", "m" to null, "o" to null, "own" to null, "p" to null)
            withClue("after a cursor") {
                val changed = changesSince(alma.token, start.cursor).feed
                changed.moves shouldBe all.moves
                changed.tasks shouldBe all.tasks.filter { it.id == "h" }
            }
            moveHistory(alma.token, "m") shouldBe all.moves.filter { it.taskId == "m" }
        }

    @Test
    fun `AC-16 AC-41 the names stay after edits an ending and a deleted account and a new helper has their own`() =
        withServer {
            val alma = almaWith(plan, planTask("s"), planTask("t"))
            val first = helperFor(alma, ALL, nickname = "Benedikte")
            helperApplies(first, add("1", planTask("h")), Action.MoveByHand("2", "s", D, day(2), null))

            shouldApply(alma.token, edit("edit", planTask("h", title = "By the user")))
            execute("UPDATE accounts SET nickname = 'Other' WHERE id = ${first.id}")
            remove(CONNECTION, alma).status shouldBe HttpStatusCode.NoContent
            withClue("after the ending") { snapshot(alma.token).feed.addedBy()["h"] shouldBe "Benedikte" }
            execute("DELETE FROM accounts WHERE id = ${first.id}")
            val second = helperFor(alma, ALL, nickname = "Ingeborg")
            helperApplies(second, add("1", planTask("i")), Action.MoveByHand("2", "t", D, day(2), null))
            helperApplies(second, edit("3", planTask("h", title = "By the second")))

            val feed = snapshot(alma.token).feed
            feed.addedBy() shouldBe mapOf("h" to "Benedikte", "i" to "Ingeborg", "s" to null, "t" to null)
            feed.moves.associate { it.taskId to it.movedBy } shouldBe mapOf("s" to "Benedikte", "t" to "Ingeborg")
            withClue("a helper is not told who helped before") {
                getPlan(second.token).bodyAsText() shouldNotContain "Benedikte"
            }
        }

    @Test
    fun `AC-13 AC-41 a name in what a phone or a helper sends is ignored`() =
        withServer {
            val alma = almaWith(plan, planTask("own").copy(addedBy = FORGED))
            val bo = helperFor(alma, ALL)
            helperApplies(bo, edit("1", planTask("own").copy(addedBy = "Bo")))
            askFirst(alma).ok()
            propose(bo, planTask("h").copy(addedBy = FORGED))

            val proposal = waitingFor(alma).getValue("h")
            (proposal.nickname to proposal.task.addedBy) shouldBe ("Bo" to null)
            answer(alma, proposal.id, approve = true).ok()

            listOf("Bo", null, FORGED).forEach { sent ->
                shouldApply(alma.token, edit("edit-$sent", planTask("h", title = "Sent $sent").copy(addedBy = sent)))
                withClue("$sent") { snapshot(alma.token).feed.addedBy() shouldBe mapOf("h" to "Bo", "own" to null) }
            }
        }
}
