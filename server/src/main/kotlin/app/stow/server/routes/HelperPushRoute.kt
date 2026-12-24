package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.domain.helper.Permission
import app.stow.server.helper.HelperPlans
import app.stow.server.helper.helperConnection
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val notAllowed = ResultResponse(ResultResponse.NOT_ALLOWED)

/**
 * `GET /api/helper/push-preview` (spec 005 AC-34): what pushing the rest of the
 * user's day would do now, as a [app.stow.api.helper.HelperPushPreview], or
 * `403 not_allowed` without [Permission.PUSH_DAY]. It saves nothing, and
 * `no-store` keeps it out of the browser's cache (AC-5).
 *
 * Must be inside `helperGate`, which gives the connection.
 */
fun Route.helperPushRoute(plans: HelperPlans) {
    get("/push-preview") {
        val connection = call.helperConnection
        if (Permission.PUSH_DAY !in plans.permissionsNow(connection.access)) {
            call.respond(HttpStatusCode.Forbidden, notAllowed)
            return@get
        }
        val preview = withContext(Dispatchers.IO) { plans.pushPreview(connection.userId) }
        call.response.header(HttpHeaders.CacheControl, "no-store")
        call.respond(preview)
    }
}
