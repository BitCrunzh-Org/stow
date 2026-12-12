package app.stow.server.routes

import app.stow.api.MovesResponse
import app.stow.api.PushPreviewResponse
import app.stow.api.ResultResponse
import app.stow.server.actions.PlanReads
import app.stow.server.auth.accountId
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val notFound = ResultResponse(ResultResponse.NOT_FOUND)

/** The longest task id a client may choose (AC-14). */
private const val MAX_TASK_ID_LENGTH = 64

/**
 * `GET /api/push-preview` (AC-20): what pushing the rest of today would do at
 * the server clock's "now", without saving anything: the moves and changed
 * occurrences a push would store, and the Anchored occurrences that stay.
 *
 * `GET /api/tasks/{id}/moves` (AC-21): every move of the task, oldest first.
 * A task the account does not have gets `404 not_found`, a fixed body that
 * never repeats the id.
 *
 * Must be inside `authenticate(SESSION_AUTH)`, which gives the account id.
 */
fun Route.planReadRoutes(reads: PlanReads) {
    get("/push-preview") {
        val preview = withContext(Dispatchers.IO) { reads.pushPreview(call.accountId) }
        call.respond(PushPreviewResponse(preview.moves, preview.occurrences, preview.staying))
    }

    get("/tasks/{id}/moves") {
        val id = call.parameters["id"].orEmpty()
        val moves =
            if (id.isBlank() || id.length > MAX_TASK_ID_LENGTH) {
                null
            } else {
                withContext(Dispatchers.IO) { reads.moves(call.accountId, id) }
            }
        if (moves == null) {
            call.respond(HttpStatusCode.NotFound, notFound)
        } else {
            call.respond(MovesResponse(moves))
        }
    }
}
