package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.helper.InvitationResponse
import app.stow.api.helper.InviteHelperRequest
import app.stow.api.helper.PauseRequest
import app.stow.api.helper.PermissionsRequest
import app.stow.api.helper.SettleRequest
import app.stow.api.helper.SetupRequest
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.auth.accountId
import app.stow.server.helper.ConnectRefusal
import app.stow.server.helper.CreateInvitationResult
import app.stow.server.helper.HelperAccessTimes
import app.stow.server.helper.HelperInvitations
import app.stow.server.helper.HelperOverview
import app.stow.server.helper.HelperPermissions
import app.stow.server.helper.PauseResult
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val notFound = ResultResponse(ResultResponse.NOT_FOUND)
private val notConnected = ResultResponse(ResultResponse.NOT_CONNECTED)

/**
 * The user's helper and invitation (spec 005 AC-6, AC-9), under `/api/helpers`:
 *
 * - `GET` gives [HelperOverview.forUser].
 * - `POST /invitation` makes a new invitation, which replaces an open one:
 *   `200` with the link and the code, or `409 user_has_helper`.
 * - `DELETE /invitation` cancels it: `204`, also when there is none.
 *
 * The link is `<publicBaseUrl>/helper#invitation=<token>`: browsers send
 * nothing after `#` to servers or in `Referer` (AC-5). Neither the link nor the
 * code is ever logged, and they are never sent again.
 *
 * Each route is about the signed-in account's own connection only. Must be
 * inside `authenticate(SESSION_AUTH)`.
 */
fun Route.userInvitationRoutes(
    publicBaseUrl: String,
    invitations: HelperInvitations,
    overview: HelperOverview,
) {
    val linkBase = publicBaseUrl.trimEnd('/') + Routes.HELPER + "#invitation="
    get { call.respondOverview(overview) }

    post("/invitation") {
        val body = readBody(call, InviteHelperRequest.serializer())
        val named = body?.permissions
        val offered = if (named == null) PermissionPreset.SUPPORT.permissions else named.chosen()
        if (body == null || offered == null) {
            call.respondInvalidRequest()
            return@post
        }
        when (val result = withContext(Dispatchers.IO) { invitations.create(call.accountId, offered) }) {
            is CreateInvitationResult.Created -> {
                call.respond(InvitationResponse(linkBase + result.token, result.code, result.expiresAt))
            }

            is CreateInvitationResult.Refused -> {
                call.respondRefusal(result.reason)
            }
        }
    }

    delete("/invitation") {
        withContext(Dispatchers.IO) { invitations.cancel(call.accountId) }
        call.respond(HttpStatusCode.NoContent)
    }
}

/**
 * What the user's helper may do (spec 005 AC-8, AC-11), under `/api/helpers`.
 * Both answer as `GET /api/helpers`:
 *
 * - `PATCH /connection` sets the permissions, from the helper's next request
 *   on; `409 not_connected` without a settled connection.
 * - `POST /requests/{id}` approves, with the permissions the helper then gets,
 *   or declines what the helper asked for; `404 not_found` for any id that is
 *   not the user's open request.
 *
 * Must be inside `authenticate(SESSION_AUTH)`.
 */
fun Route.userConnectionRoutes(
    permissions: HelperPermissions,
    overview: HelperOverview,
) {
    patch("/connection") {
        val chosen = readBody(call, PermissionsRequest.serializer())?.permissions?.chosen()
        if (chosen == null) {
            call.respondInvalidRequest()
        } else if (withContext(Dispatchers.IO) { permissions.change(call.accountId, chosen) }) {
            call.respondOverview(overview)
        } else {
            call.respond(HttpStatusCode.Conflict, notConnected)
        }
    }

    post("/requests/{id}") {
        val body = readBody(call, SettleRequest.serializer())
        val chosen = body?.permissions?.chosen()
        // Approving must name the permissions, and declining must not.
        if (body == null || body.approve != (chosen != null) || body.approve != (body.permissions != null)) {
            call.respondInvalidRequest()
            return@post
        }
        val requestId = call.parameters["id"]?.toLongOrNull()
        val settled =
            requestId != null &&
                withContext(Dispatchers.IO) { permissions.settle(call.accountId, requestId, chosen) }
        if (settled) call.respondOverview(overview) else call.respond(HttpStatusCode.NotFound, notFound)
    }
}

/**
 * What the user's helper may do for a while (spec 005 AC-14, AC-15), under
 * `/api/helpers`. Both answer as `GET /api/helpers`, or `409 not_connected`
 * without a settled connection:
 *
 * - `POST /setup` gives setup rights for 24 hours, or ends them ("Setup done").
 * - `POST /pause` pauses the helper until the chosen day starts where the user
 *   is, or resumes with null; `400` unless the day is later than today there.
 *
 * Must be inside `authenticate(SESSION_AUTH)`.
 */
fun Route.userAccessTimeRoutes(
    times: HelperAccessTimes,
    overview: HelperOverview,
) {
    post("/setup") {
        val active = readBody(call, SetupRequest.serializer())?.active
        if (active == null) {
            call.respondInvalidRequest()
        } else if (withContext(Dispatchers.IO) { times.setup(call.accountId, active) }) {
            call.respondOverview(overview)
        } else {
            call.respond(HttpStatusCode.Conflict, notConnected)
        }
    }

    post("/pause") {
        val body = readBody(call, PauseRequest.serializer())
        if (body == null) {
            call.respondInvalidRequest()
            return@post
        }
        when (withContext(Dispatchers.IO) { times.pause(call.accountId, body.until) }) {
            PauseResult.DONE -> call.respondOverview(overview)
            PauseResult.NOT_CONNECTED -> call.respond(HttpStatusCode.Conflict, notConnected)
            PauseResult.INVALID_DAY -> call.respondInvalidRequest()
        }
    }
}

internal suspend fun ApplicationCall.respondOverview(overview: HelperOverview) =
    respond(withContext(Dispatchers.IO) { overview.forUser(accountId) })

/**
 * The permissions a request names, or null when "See the plan" is not among
 * them: it cannot be switched off on its own (spec 005 OQ-5 no. 1).
 */
internal fun List<Permission>.chosen(): Set<Permission>? = toSet().takeIf { Permission.SEE_PLAN in it }

internal suspend fun ApplicationCall.respondInvalidRequest() =
    respond(HttpStatusCode.BadRequest, ResultResponse(ResultResponse.INVALID_REQUEST))

/** `409` with why two accounts cannot be connected; it names nobody (spec 005 AC-9). */
internal suspend fun ApplicationCall.respondRefusal(reason: ConnectRefusal) {
    val result =
        when (reason) {
            ConnectRefusal.OWN_HELPER -> ResultResponse.OWN_HELPER
            ConnectRefusal.USER_HAS_HELPER -> ResultResponse.USER_HAS_HELPER
            ConnectRefusal.HELPER_HAS_USER -> ResultResponse.HELPER_HAS_USER
        }
    respond(HttpStatusCode.Conflict, ResultResponse(result))
}
