package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.helper.HelperPlan
import app.stow.server.auth.accountId
import app.stow.server.helper.HelperConnections
import app.stow.server.helper.HelperPlans
import app.stow.server.helper.refusedAsPaused
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Clock

/**
 * `GET /api/helpers/preview` (spec 005 AC-12, "See what <helper> sees"): `200`
 * with the [HelperPlan] that `GET /api/helper/plan` gives the signed-in user's
 * own helper now, made by the same code. It writes nothing, and the helper is
 * not told.
 *
 * `409 not_connected` without a settled connection, and `409 paused` with the
 * day it ends during a pause, as the helper then sees nothing of the plan.
 *
 * Must be inside `authenticate(SESSION_AUTH)`.
 */
fun Route.helperPreviewRoute(
    connections: HelperConnections,
    plans: HelperPlans,
    clock: Clock,
) {
    get("/preview") {
        val connection = withContext(Dispatchers.IO) { connections.ofUser(call.accountId) }
        if (connection == null || connection.waiting) {
            call.respond(HttpStatusCode.Conflict, ResultResponse(ResultResponse.NOT_CONNECTED))
        } else if (!call.refusedAsPaused(connection, plans::timeZoneOf, clock, HttpStatusCode.Conflict)) {
            call.respondHelperPlan(plans, connection)
        }
    }
}
