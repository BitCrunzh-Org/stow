package app.stow.server.routes

import app.stow.server.auth.accountId
import app.stow.server.helper.HelperActivity
import app.stow.server.helper.HelperSentAlerts
import io.ktor.server.application.ApplicationCall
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
    get("/activity") { call.respondPage(activity::of) }
}

/**
 * `GET /api/helpers/alerts` (spec 005 AC-40): the alerts helpers were sent about
 * the signed-in user's own plan, as they read then and with how they went. It
 * pages, refuses and needs no connection as [helperActivityRoute].
 *
 * Must be inside `authenticate(SESSION_AUTH)`.
 */
fun Route.helperSentAlertsRoute(alerts: HelperSentAlerts) {
    get("/alerts") { call.respondPage(alerts::of) }
}

/** Answers with what [page] gives for the signed-in user and the `before` they send. */
private suspend inline fun <reified T : Any> ApplicationCall.respondPage(crossinline page: (Long, Long?) -> T) {
    val sent = request.queryParameters["before"]
    val before = sent?.toLongOrNull()
    if (sent != null && before == null) {
        respondInvalidRequest()
    } else {
        respond(withContext(Dispatchers.IO) { page(accountId, before) })
    }
}
