package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.helper.HandledRequest
import app.stow.server.helper.HandledResult
import app.stow.server.helper.HelperHandled
import app.stow.server.helper.helperConnection
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val notAllowed = ResultResponse(ResultResponse.NOT_ALLOWED)
private val notConnected = ResultResponse(ResultResponse.NOT_CONNECTED)

/**
 * `POST /api/helper/handled` with a [HandledRequest] (spec 005 AC-23, AC-36):
 *
 * - `204` when it is marked, and also when there was nothing to mark, so the
 *   answer says nothing about what the helper cannot see (AC-17).
 * - `400 invalid_request` for any other body, or one that names nothing.
 * - `403 not_allowed`, and nothing is marked, without a permission it needs.
 *
 * Must be inside `helperGate`, which gives the connection.
 */
fun Route.helperHandledRoute(handled: HelperHandled) {
    post("/handled") {
        val request = readBody(call, HandledRequest.serializer())
        if (request == null || request == HandledRequest()) {
            call.respondInvalidRequest()
            return@post
        }
        val connection = call.helperConnection
        when (withContext(Dispatchers.IO) { handled.mark(connection, request) }) {
            HandledResult.DONE -> call.respond(HttpStatusCode.NoContent)
            HandledResult.NOT_ALLOWED -> call.respond(HttpStatusCode.Forbidden, notAllowed)
            HandledResult.NOT_CONNECTED -> call.respond(HttpStatusCode.Forbidden, notConnected)
        }
    }
}
