package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.SessionResponse
import app.stow.api.WebSessionResponse
import app.stow.server.auth.OriginCheck
import app.stow.server.auth.SessionCookie
import app.stow.server.auth.SessionStore
import app.stow.server.auth.SignIn
import app.stow.server.auth.SignIn.NicknameInput
import app.stow.server.auth.respondWrongOrigin
import app.stow.server.auth.sessionCredential
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

private val invalidRequest = ResultResponse(ResultResponse.INVALID_REQUEST)
private val invalidToken = ResultResponse(ResultResponse.INVALID_TOKEN)
private val nicknameRequired = ResultResponse(ResultResponse.NICKNAME_REQUIRED)
private val invalidNickname = ResultResponse(ResultResponse.INVALID_NICKNAME)

/**
 * `POST /auth/session` with `{"token": "<link token>", "nickname": "..."}`
 * (AC-7, AC-8; ADR-0009).
 *
 * - A valid link for an address with an account starts a session; any
 *   nickname sent is ignored. A valid link for a new address with a usable
 *   nickname first creates the account. Both get `200` with the session token
 *   and the account, and the session cookie is set.
 * - A valid link for a new address without a nickname gets
 *   `400 nickname_required`, with an unusable one `400 invalid_nickname`; the
 *   link is not used up, so the app can ask and send it again.
 * - An unknown, garbled, expired or used link gets the same
 *   `401 invalid_token`, checked before the nickname.
 * - A body that is not JSON or has no `token` string gets `400`.
 * - With `"web": true` the answer holds the account only; the session token is
 *   in the cookie alone (slice 005 AC-4). Such a request must carry this
 *   server's own `Origin`. Any sign-in from another origin gets `403`, because
 *   its answer sets the cookie; the link is not used up (slice 005 AC-5).
 *
 * `POST /auth/sign-out` ends the session of the bearer token or cookie at
 * once, clears the cookie and answers `204`, also when there is no session.
 * Without a bearer token it gets `403` from another origin, and with the cookie
 * also when it names no origin.
 *
 * No address, token or nickname is ever logged.
 */
fun Route.authSessionRoutes(
    signIn: SignIn,
    sessions: SessionStore,
    origins: OriginCheck,
) {
    post(Routes.AUTH_SESSION) {
        val body = readJsonObject(call)
        val token = body?.string("token")
        if (body == null || token == null) {
            call.respond(HttpStatusCode.BadRequest, invalidRequest)
            return@post
        }
        val web = body.flag("web")
        if (origins.isForeign(call.request) || (web && !origins.isOwn(call.request))) {
            call.respondWrongOrigin()
            return@post
        }
        when (val result = withContext(Dispatchers.IO) { signIn.redeem(token, nicknameOf(body)) }) {
            is SignIn.Result.SignedIn -> {
                call.response.headers.append(HttpHeaders.SetCookie, SessionCookie.set(result.token))
                if (web) {
                    call.respond(WebSessionResponse(result.account))
                } else {
                    call.respond(SessionResponse(result.token, result.account))
                }
            }

            SignIn.Result.InvalidToken -> {
                call.respond(HttpStatusCode.Unauthorized, invalidToken)
            }

            SignIn.Result.NicknameRequired -> {
                call.respond(HttpStatusCode.BadRequest, nicknameRequired)
            }

            SignIn.Result.InvalidNickname -> {
                call.respond(HttpStatusCode.BadRequest, invalidNickname)
            }
        }
    }

    post(Routes.AUTH_SIGN_OUT) {
        signOut(call, sessions, origins)
    }
}

/** The nickname field: missing (or JSON null), or its text (null when it is not a string). */
private fun nicknameOf(body: JsonObject): NicknameInput =
    when (body["nickname"]) {
        null, JsonNull -> NicknameInput.Missing
        else -> NicknameInput.Given(body.string("nickname"))
    }

private suspend fun signOut(
    call: ApplicationCall,
    sessions: SessionStore,
    origins: OriginCheck,
) {
    val credential = call.request.sessionCredential()
    val refused =
        when (credential?.fromCookie) {
            true -> !origins.isOwn(call.request)
            false -> false
            null -> origins.isForeign(call.request)
        }
    if (refused) {
        call.respondWrongOrigin()
        return
    }
    val tokens = listOfNotNull(credential?.token, call.request.cookies[SessionCookie.NAME])
    withContext(Dispatchers.IO) { tokens.distinct().forEach(sessions::end) }
    call.response.headers.append(HttpHeaders.SetCookie, SessionCookie.clear)
    call.respond(HttpStatusCode.NoContent)
}
