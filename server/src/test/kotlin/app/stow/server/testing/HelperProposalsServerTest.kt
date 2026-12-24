package app.stow.server.testing

import app.stow.api.ActionResult
import app.stow.api.StowJson
import app.stow.api.TaskDto
import app.stow.api.helper.HelperProposalsResponse
import app.stow.api.helper.ProposalDto
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.results
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder

/**
 * Base for the tests of "Ask me first" on the server (spec 005 T-16, first part; AC-13, with AC-10, AC-15, AC-16,
 * AC-17 and AC-45). Alma is the user and Bo the helper, as in [HelperAlertsServerTest].
 *
 * Contract assumed here (for the implementer).
 *
 * In `app.stow.api`: `ActionResult.Proposed(clientActionId: String)`, `@SerialName("proposed")`: the task waits for the
 * user. Only a helper gets it, for an `AddTask`. It is stored in `applied_actions` like the other results.
 *
 * In `app.stow.api.helper`, all `@Serializable`:
 *
 *     data class AskFirstRequest(val active: Boolean)          // no default, as SetupRequest
 *     data class AnswerProposalRequest(val approve: Boolean)   // no default
 *     data class HelperProposalsResponse(val proposals: List<ProposalDto>)          // the user's, oldest first
 *     data class ProposalDto(val id: Long, val nickname: String, val madeAt: Instant, val task: TaskDto)
 *     data class HelperProposalDto(val id: Long, val madeAt: Instant, val task: HelperTaskDto)   // the helper's own
 *     // ConnectedHelperDto, last: val askFirst: Boolean = false, left out of the JSON when false (as setupUntil)
 *     // HelperPlan, last: val askFirst: Boolean = false, val proposals: List<HelperProposalDto> = emptyList()
 *
 * Routes, all the user's; there is no new helper route:
 *
 *     Routes.HELPERS_ASK_FIRST  POST /api/helpers/ask-first {"active": true|false} -> 200 as GET /api/helpers
 *         400 invalid_request; 409 not_connected without a settled connection. Also during a pause.
 *     Routes.HELPERS_PROPOSALS  GET /api/helpers/proposals -> 200; an empty list without a connection
 *     Routes.HELPERS_PROPOSAL   POST /api/helpers/proposals/{id} {"approve": true|false} -> 200 with the proposals that
 *         are left; 400 invalid_request; 404 not_found for any id that is not one of the user's waiting proposals
 *
 * Migration V21 (`V21__helper_...`): `helper_connections.ask_first`, false for those there are, and the table
 * `helper_proposals`, whose rows go with their connection.
 *
 * Readings (where the spec leaves it open):
 * 1. The choice belongs to the connection: a later one, also with the same helper, starts with it off. Changing it
 *    leaves waiting proposals as they are.
 * 2. The helper learns the choice from the plan, which their page asks for every minute and builds the form from.
 * 3. While it is on, an add that would have been applied is a proposal instead, also with setup rights only. One that
 *    would have been refused is refused with the same reason. Everything else the helper does is applied at once.
 * 4. The id of a task that waits is in use: adding with it again under a new action id is `NOT_APPLICABLE`.
 * 5. An approved task is added at the moment of approval, exactly as if the helper had added it then: same marks,
 *    Activity, planning, alerts and jobs. Activity says nothing of a proposal that waits or was declined.
 * 6. An answered proposal is gone, so a second answer gets `404 not_found`, like an unknown id and one of another user.
 * 7. The user can answer whatever has happened to the helper's permissions since, and during a pause. When the
 *    connection ends the proposals are dropped.
 * 8. The change feed says nothing about helpers today, so it says nothing of proposals: the phone gets them from the
 *    `GET` alone.
 */
abstract class HelperProposalsServerTest : HelperAlertsServerTest() {
    companion object {
        const val ASK_FIRST = "/api/helpers/ask-first"
        const val PROPOSALS = "/api/helpers/proposals"
        const val PROPOSALS_TABLE = "helper_proposals"
        const val ASKS_FIRST = """, "askFirst": true"""

        fun proposed(clientActionId: String): ActionResult = ActionResult.Proposed(clientActionId)
    }

    protected suspend fun ApplicationTestBuilder.askFirst(
        by: User,
        active: Boolean = true,
    ): HttpResponse = post(ASK_FIRST, by, """{"active": $active}""")

    /** Alma with [tasks] in her plan, who has asked to be asked first, and Bo, who may do what Support may. */
    protected suspend fun ApplicationTestBuilder.almaWhoIsAskedFirst(vararg tasks: TaskDto): Pair<User, User> {
        val alma = almaWith(plan, *tasks)
        val bo = helperFor(alma)
        askFirst(alma).ok()
        return alma to bo
    }

    /** [helper] adds [tasks] under the action ids `add-<task id>`, and each of them waits. */
    protected suspend fun ApplicationTestBuilder.propose(
        helper: User,
        vararg tasks: TaskDto,
    ) {
        val adds = tasks.map { add("add-${it.id}", it) }
        postAsHelper(helper.token, *adds.toTypedArray()).results() shouldContainExactly
            adds.map { proposed(it.clientActionId) }
    }

    protected suspend fun HttpResponse.proposals(): List<ProposalDto> {
        withClue(bodyAsText()) { status shouldBe HttpStatusCode.OK }
        return StowJson.decodeFromString(HelperProposalsResponse.serializer(), bodyAsText()).proposals
    }

    /** What waits for [user], by the id of the task. */
    protected suspend fun ApplicationTestBuilder.waitingFor(user: User): Map<String, ProposalDto> =
        read(PROPOSALS, user).proposals().associateBy { it.task.id }

    protected suspend fun ApplicationTestBuilder.answer(
        by: User,
        proposalId: Any,
        approve: Boolean,
    ): HttpResponse = post("$PROPOSALS/$proposalId", by, """{"approve": $approve}""")

    /** The ids of the tasks [helper] sees as "Waiting for approval". */
    protected suspend fun ApplicationTestBuilder.waitingSeenBy(helper: User): List<String> =
        helperPlan(helper.token).proposals.map { it.task.id }
}
