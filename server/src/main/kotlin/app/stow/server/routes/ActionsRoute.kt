package app.stow.server.routes

import app.stow.api.ActionResult
import app.stow.server.actions.ActionBatch
import app.stow.server.actions.ActionService
import app.stow.server.auth.accountId
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

private val invalidActions = ResultResponse("invalid_actions")
private val tooLarge = ResultResponse("too_large")
private val unauthorized = ResultResponse("unauthorized")

/** The answer to `POST /api/actions`: one result per action, in the order sent. */
@Serializable
data class ActionsResponse(
    val results: List<ActionResult>,
)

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
        val body = readBoundedBody(call, ActionBatch.MAX_BODY_BYTES)
        val batch = if (body == null) ActionBatch.Parsed.TooLarge else ActionBatch.parse(body)
        when (batch) {
            ActionBatch.Parsed.TooLarge -> {
                call.respond(HttpStatusCode.PayloadTooLarge, tooLarge)
            }

            ActionBatch.Parsed.Invalid -> {
                call.respond(HttpStatusCode.BadRequest, invalidActions)
            }

            is ActionBatch.Parsed.Valid -> {
                val results = withContext(Dispatchers.IO) { service.apply(call.accountId, batch.actions) }
                if (results == null) {
                    call.respond(HttpStatusCode.Unauthorized, unauthorized)
                } else {
                    call.respond(ActionsResponse(results))
                }
            }
        }
    }
}
