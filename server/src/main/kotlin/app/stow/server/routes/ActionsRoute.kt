package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActionsResponse
import app.stow.api.ResultResponse
import app.stow.server.actions.ActionBatch
import app.stow.server.actions.ActionService
import app.stow.server.auth.accountId
import app.stow.server.helper.HelperActions
import app.stow.server.helper.helperConnection
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val invalidActions = ResultResponse(ResultResponse.INVALID_ACTIONS)
private val tooLarge = ResultResponse(ResultResponse.TOO_LARGE)
private val unauthorized = ResultResponse(ResultResponse.UNAUTHORIZED)
private val notConnected = ResultResponse(ResultResponse.NOT_CONNECTED)

/**
 * `POST /api/actions` with `{"actions": [...]}` (AC-13 … AC-16; ADR-0007).
 *
 * - `200` with [ActionsResponse]; see [ActionService] for order and
 *   idempotency.
 * - Over [ActionBatch.MAX_ACTIONS] actions or [ActionBatch.MAX_BODY_BYTES]
 *   bytes gets `413 too_large`; any body [ActionBatch] refuses gets
 *   `400 invalid_actions`. Both are fixed bodies, never with task text, and
 *   nothing is applied.
 *
 * Must be inside `authenticate(SESSION_AUTH)`, which gives the account id.
 */
fun Route.actionsRoute(service: ActionService) {
    post("/actions") {
        call.answerActions(HttpStatusCode.Unauthorized to unauthorized) { service.apply(call.accountId, it) }
    }
}

/**
 * `POST /api/helper/actions` (spec 005 AC-29): the same body and answers as
 * [actionsRoute], for the plan of the user the helper is connected to. What
 * the helper may not do is a result of its own; see [HelperActions].
 *
 * Must be inside `helperGate`, which gives the connection.
 */
fun Route.helperActionsRoute(actions: HelperActions) {
    post("/actions") {
        val connection = call.helperConnection
        call.answerActions(HttpStatusCode.Forbidden to notConnected) { actions.apply(connection, it) }
    }
}

/** Reads the batch, runs [apply] on it and answers; with [gone] when that gives null, as an account is gone. */
private suspend fun ApplicationCall.answerActions(
    gone: Pair<HttpStatusCode, ResultResponse>,
    apply: (List<Action>) -> List<ActionResult>?,
) {
    val body = readBoundedBody(this, ActionBatch.MAX_BODY_BYTES)
    val batch = if (body == null) ActionBatch.Parsed.TooLarge else ActionBatch.parse(body)
    when (batch) {
        ActionBatch.Parsed.TooLarge -> {
            respond(HttpStatusCode.PayloadTooLarge, tooLarge)
        }

        ActionBatch.Parsed.Invalid -> {
            respond(HttpStatusCode.BadRequest, invalidActions)
        }

        is ActionBatch.Parsed.Valid -> {
            val results = withContext(Dispatchers.IO) { apply(batch.actions) }
            if (results == null) {
                respond(gone.first, gone.second)
            } else {
                respond(ActionsResponse(results))
            }
        }
    }
}
