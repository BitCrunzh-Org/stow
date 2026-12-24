package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.helper.AnswerOfferRequest
import app.stow.api.helper.OfferResponse
import app.stow.api.helper.OpenInvitationRequest
import app.stow.api.helper.PermissionsRequest
import app.stow.server.auth.accountId
import app.stow.server.helper.ConnectResult
import app.stow.server.helper.HelperConnections
import app.stow.server.helper.HelperInvitations
import app.stow.server.helper.HelperOverview
import app.stow.server.helper.HelperPermissions
import app.stow.server.helper.RedeemInvitationResult
import app.stow.server.helper.helperConnection
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val wrongCode = ResultResponse(ResultResponse.WRONG_CODE)
private val invalidInvitation = ResultResponse(ResultResponse.INVALID_INVITATION)
private val notConnected = ResultResponse(ResultResponse.NOT_CONNECTED)

/**
 * What a helper needs before there is a connection (spec 005 AC-7 to AC-9),
 * under `/api/helper`, outside `helperGate` but inside `helperPauseGate`. None
 * of it touches the plan.
 *
 * - `POST /invitation` with the link's token and the code: `200` with who
 *   invites and what they offer. `400 wrong_code` says nothing about the user;
 *   an invitation that cannot be used always gets the same
 *   `404 invalid_invitation`.
 * - `POST /answer` accepts that offer, or asks for other permissions and then
 *   waits for the user: `200` as `GET /connection`, or
 *   `404 invalid_invitation` when this helper has no such offer.
 * - `GET /connection` gives [HelperOverview.forHelper].
 *
 * Both `POST`s give `409` when the two cannot be connected. Neither the token
 * nor the code is ever logged. Must be inside `authenticate(SESSION_AUTH)`.
 */
fun Route.helperConnectingRoutes(
    invitations: HelperInvitations,
    connections: HelperConnections,
    overview: HelperOverview,
) {
    post("/invitation") {
        val body = readBody(call, OpenInvitationRequest.serializer())
        if (body == null) {
            call.respondInvalidRequest()
            return@post
        }
        val result = withContext(Dispatchers.IO) { invitations.redeem(body.token, body.code, call.accountId) }
        when (result) {
            is RedeemInvitationResult.Offered -> {
                val nickname = withContext(Dispatchers.IO) { overview.nicknameOf(result.userId) }
                call.respond(OfferResponse(result.invitationId, nickname, result.permissions.sorted()))
            }

            RedeemInvitationResult.WrongCode -> {
                call.respond(HttpStatusCode.BadRequest, wrongCode)
            }

            RedeemInvitationResult.NotValid -> {
                call.respond(HttpStatusCode.NotFound, invalidInvitation)
            }

            is RedeemInvitationResult.Refused -> {
                call.respondRefusal(result.reason)
            }
        }
    }

    post("/answer") {
        val body = readBody(call, AnswerOfferRequest.serializer())
        val asked = body?.permissions?.chosen()
        // A list that cannot be asked for is refused, never taken as accepting.
        if (body == null || (body.permissions != null && asked == null)) {
            call.respondInvalidRequest()
            return@post
        }
        val result =
            withContext(Dispatchers.IO) { connections.connect(body.invitationId, call.accountId, asked) }
        when (result) {
            is ConnectResult.Connected -> call.respondConnection(overview)
            ConnectResult.NotValid -> call.respond(HttpStatusCode.NotFound, invalidInvitation)
            is ConnectResult.Refused -> call.respondRefusal(result.reason)
        }
    }

    get("/connection") { call.respondConnection(overview) }
}

/**
 * What a connected helper can do about their permissions (spec 005 AC-11),
 * under `/api/helper`. Neither route changes what the helper may do.
 *
 * - `POST /requests` asks the user for a set of permissions, in place of an
 *   open request: `200` as `GET /connection`.
 * - `POST /connection/seen` says which permissions the helper has been shown:
 *   `204`. Only what differs from these is told as a change after that.
 *
 * Must be inside `helperGate`, which gives the connection.
 */
fun Route.helperPermissionRoutes(
    permissions: HelperPermissions,
    overview: HelperOverview,
) {
    post("/requests") {
        val asked = readBody(call, PermissionsRequest.serializer())?.permissions?.chosen()
        if (asked == null) {
            call.respondInvalidRequest()
        } else if (withContext(Dispatchers.IO) { permissions.ask(call.helperConnection.id, asked) }) {
            call.respondConnection(overview)
        } else {
            // It ended after the gate had let this request through.
            call.respond(HttpStatusCode.Forbidden, notConnected)
        }
    }

    post("/connection/seen") {
        val seen = readBody(call, PermissionsRequest.serializer())?.permissions?.chosen()
        if (seen == null) {
            call.respondInvalidRequest()
            return@post
        }
        withContext(Dispatchers.IO) { permissions.shown(call.helperConnection.id, seen) }
        call.respond(HttpStatusCode.NoContent)
    }
}

/** `no-store` keeps who the helper helps out of the browser's cache (spec 005 AC-5). */
private suspend fun ApplicationCall.respondConnection(overview: HelperOverview) {
    response.header(HttpHeaders.CacheControl, "no-store")
    respond(withContext(Dispatchers.IO) { overview.forHelper(accountId) })
}
