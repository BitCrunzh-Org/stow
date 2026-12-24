package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.api.helper.HelperPlan
import app.stow.domain.helper.Permission
import app.stow.server.helper.HelperConnection
import app.stow.server.helper.HelperPlans
import app.stow.server.helper.helperConnection
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest

private val notAllowed = ResultResponse(ResultResponse.NOT_ALLOWED)

/**
 * `GET /api/helper/plan` (spec 005 AC-17 to AC-20): `200` with the
 * [HelperPlan] of the user the helper is connected to, or `403 not_allowed`
 * without [Permission.SEE_PLAN].
 *
 * The `ETag` is a hash of the answer itself, never of the stored plan, so a
 * change the helper may not see does not show in it. When `If-None-Match`
 * still fits, the answer is an empty `304`; the gate and the permission come
 * first. `no-store` keeps the plan out of the browser's cache (AC-5): the page
 * remembers the `ETag` itself.
 *
 * Must be inside `helperGate`, which gives the connection.
 */
fun Route.helperPlanRoute(plans: HelperPlans) {
    get("/plan") {
        call.respondHelperPlan(plans, call.helperConnection)
    }
}

/**
 * Answers with what the helper of [connection] sees now, as [helperPlanRoute] tells. The connection must be settled
 * and not paused.
 */
internal suspend fun ApplicationCall.respondHelperPlan(
    plans: HelperPlans,
    connection: HelperConnection,
) {
    val permissions = plans.permissionsNow(connection.access)
    if (Permission.SEE_PLAN !in permissions) {
        respond(HttpStatusCode.Forbidden, notAllowed)
        return
    }
    val plan = withContext(Dispatchers.IO) { plans.of(connection.userId, connection.helperId, permissions) }
    val body = StowJson.encodeToString(HelperPlan.serializer(), plan)
    val etag = etagOf(body)
    response.header(HttpHeaders.ETag, etag)
    response.header(HttpHeaders.CacheControl, "no-store")
    if (fits(request.header(HttpHeaders.IfNoneMatch), etag)) {
        respond(HttpStatusCode.NotModified)
    } else {
        respondText(body, ContentType.Application.Json)
    }
}

private fun etagOf(body: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(body.encodeToByteArray())
    return "\"${hash.toHexString()}\""
}

/** Whether [ifNoneMatch], a list of ETags, has [etag]; a proxy may have marked it weak (`W/`). */
private fun fits(
    ifNoneMatch: String?,
    etag: String,
): Boolean =
    ifNoneMatch
        .orEmpty()
        .split(",")
        .any { it.trim().removePrefix("W/") == etag }
