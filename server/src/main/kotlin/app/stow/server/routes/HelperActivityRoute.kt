package app.stow.server.routes

import app.stow.server.auth.accountId
import app.stow.server.helper.HelperActivity
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * `GET /api/helpers/activity` (spec 005 AC-40): what helpers changed in the
 * signed-in user's own plan, newest first, a page at a time; `?before=<id>`
 * gives the entries older than that one, and `400 invalid_request` when it is
 * not a number. It needs no connection, so it also answers during a pause and
 * after an ending.
 *
 * Must be inside `authenticate(SESSION_AUTH)`.
 */
fun Route.helperActivityRoute(activity: HelperActivity) {
    get("/activity") {
        val sent = call.request.queryParameters["before"]
        val before = sent?.toLongOrNull()
        if (sent != null && before == null) {
            call.respondInvalidRequest()
        } else {
            call.respond(withContext(Dispatchers.IO) { activity.of(call.accountId, before) })
        }
    }
}
