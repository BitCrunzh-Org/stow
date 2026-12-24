package app.stow.server.testing

import app.stow.api.StowJson
import app.stow.api.helper.SentAlertDto
import app.stow.api.helper.SentAlertsResponse
import app.stow.server.testing.PlanTestSupport.at
import app.stow.server.testing.PlanTestSupport.tick
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * Base for the tests of what the user can see about their helper (spec 005 T-19, first part; AC-12, AC-40, AC-41,
 * with AC-10, AC-15 to AC-17, AC-19 and AC-45). Alma is the user and Bo the helper, as in [HelperAlertsServerTest].
 *
 * Contract assumed here (for the implementer).
 *
 * In `app.stow.api`; both are left out of the JSON when null (`EncodeDefault.Mode.NEVER`), and an older app ignores
 * them:
 *
 *     // TaskDto, between `pictogram` and `subtasks`: the nickname of the helper who added the task
 *     val addedBy: String? = null
 *     // MoveDto, last: the nickname of the helper who made the move; null unless `actor` is HELPER
 *     val movedBy: String? = null
 *
 * In `app.stow.api.helper`:
 *
 *     // ConnectedHelperDto, last, left out when null as `setupUntil` is
 *     val lastActive: LocalDate? = null
 *     @Serializable data class SentAlertsResponse(val alerts: List<SentAlertDto>, val next: Long? = null)
 *     @Serializable data class SentAlertDto(
 *         val alert: HelperAlertDto,           // just what the helper gets, so the same code can write the sentence
 *         val nickname: String?,               // the helper's when it was made; null only when it was made before
 *                                              // V22 and its connection had ended by then
 *         val handledAt: Instant? = null,      // when the helper marked it Handled
 *     )
 *     // HelperActivityKind, new: MOVED_TO_WAITING, MOVED_CANCELLED, MOVED_EXPIRED; see `HelperActivityRouteTest`
 *
 * Routes, both the user's own, inside `authenticate(SESSION_AUTH)`; neither changes anything:
 *
 *     Routes.HELPERS_PREVIEW  GET /api/helpers/preview -> 200 with the `HelperPlan` that GET /api/helper/plan gives the
 *         helper at that moment, from the same serializer
 *         409 {"result": "paused", "until": "<day>"} (`PausedResponse`) during a pause
 *         409 not_connected without a settled connection
 *     Routes.HELPERS_ALERTS   GET /api/helpers/alerts -> 200 with `SentAlertsResponse`, newest first, 50 at most;
 *         `next` and `?before=<id>` as for the activity, and 400 invalid_request when that is not a number
 *         It needs no connection.
 *
 * Migration V22 (`V22__helper_...`): the names on tasks, moves and alerts, and the last active day on the connection.
 * What it does to the rows there are is on `HelperTransparencyMigrationTest`.
 *
 * Readings (where the spec leaves it open, the smallest one):
 * 1. During a pause the helper sees nothing of the plan, so the preview has no plan either: the refusal says until
 *    when. It is 409, as the user's other helper routes refuse, with the body the helper gets.
 * 2. An alert is only ever made with an access that shows it (AC-35), and it is in Attention from then on. So every
 *    stored alert was sent, whether an email went or not, and also when the task is private or gone by now.
 * 3. The names on tasks, moves and alerts are those of then, as in the activity: a new nickname, the end of the
 *    connection or a deleted helper account does not change them. Nor does an edit by anyone.
 * 4. `addedBy` and `movedBy` go to the user only, in the change feed and in `GET /api/tasks/{id}/moves`. An `addedBy`
 *    in what a phone or a helper sends is ignored, also in a proposal, so nobody can sign with another name. The stores
 *    (`TaskStore`) need not give it: only the feed fills it in.
 * 5. A push by a helper is theirs, as `actor` says; what the planner moves aside for it is not.
 * 6. The helper is active when a request comes through `helperGate`: the page asked for the plan, also when the answer
 *    is 304, or did something. The day is the one it is then where the user is. It is stored as a day only, when it is
 *    another than the stored one, and it goes with the connection. A paused or waiting helper is refused, so that does
 *    not count; nor does anything the user does.
 * 7. Activity and alerts are kept for as long as the user's account.
 */
abstract class HelperTransparencyServerTest : HelperProposalsServerTest() {
    companion object {
        const val PREVIEW = "/api/helpers/preview"
        const val SENT_ALERTS = "/api/helpers/alerts"
        const val HANDLED = "/api/helper/handled"
    }

    protected suspend fun ApplicationTestBuilder.sent(
        by: User,
        query: String = "",
    ): SentAlertsResponse {
        val answer = read(SENT_ALERTS + query, by)
        withClue("GET $SENT_ALERTS$query") { answer.status shouldBe HttpStatusCode.OK }
        return StowJson.decodeFromString(SentAlertsResponse.serializer(), answer.bodyAsText())
    }

    protected suspend fun ApplicationTestBuilder.sentAlerts(by: User): List<SentAlertDto> = sent(by).alerts

    /** Moves the clock on to each of [times] on [date] and has the server look then. */
    protected suspend fun ApplicationTestBuilder.lookAt(
        alma: User,
        date: LocalDate,
        vararg times: LocalTime,
    ) = times.forEach {
        clock.setTo(at(date, it))
        tick(alma.token, plan)
    }
}
