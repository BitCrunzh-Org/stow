package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.helper.AnswerProposalRequest
import app.stow.api.helper.AskFirstRequest
import app.stow.server.auth.accountId
import app.stow.server.helper.HelperOverview
import app.stow.server.helper.HelperProposals
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Ask me first" for the user (spec 005 AC-13), under `/api/helpers`:
 *
 * - `POST /ask-first` switches it on or off and answers as `GET /api/helpers`,
 *   or `409 not_connected` without a settled connection.
 * - `GET /proposals` gives the tasks that wait for the user, oldest first;
 *   none without a connection.
 * - `POST /proposals/{id}` approves or declines one and gives those that are
 *   left; `404 not_found` for any id that does not wait for the user.
 *
 * All of them also work during a pause. Must be inside
 * `authenticate(SESSION_AUTH)`.
 */
fun Route.helperProposalRoutes(
    proposals: HelperProposals,
    overview: HelperOverview,
) {
    post("/ask-first") {
        val active = readBody(call, AskFirstRequest.serializer())?.active
        if (active == null) {
            call.respondInvalidRequest()
        } else if (withContext(Dispatchers.IO) { proposals.askFirst(call.accountId, active) }) {
            call.respondOverview(overview)
        } else {
            call.respond(HttpStatusCode.Conflict, ResultResponse(ResultResponse.NOT_CONNECTED))
        }
    }

    get("/proposals") {
        call.respond(withContext(Dispatchers.IO) { proposals.of(call.accountId) })
    }

    post("/proposals/{id}") {
        val approve = readBody(call, AnswerProposalRequest.serializer())?.approve
        if (approve == null) {
            call.respondInvalidRequest()
            return@post
        }
        val id = call.parameters["id"]?.toLongOrNull()
        val left =
            withContext(Dispatchers.IO) {
                if (id != null && proposals.answer(call.accountId, id, approve)) proposals.of(call.accountId) else null
            }
        if (left != null) {
            call.respond(left)
        } else {
            call.respond(HttpStatusCode.NotFound, ResultResponse(ResultResponse.NOT_FOUND))
        }
    }
}
