package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.SessionResponse
import app.stow.server.auth.SessionCookie
import app.stow.server.auth.SessionStore
import app.stow.server.auth.SignIn
import app.stow.server.auth.SignIn.NicknameInput
import app.stow.server.auth.sessionToken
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
 *
 * `POST /auth/sign-out` ends the session of the bearer token or cookie at
 * once, clears the cookie and answers `204`, also when there is no session.
 *
 * No address, token or nickname is ever logged.
 */
fun Route.authSessionRoutes(
    signIn: SignIn,
    sessions: SessionStore,
) {
    post(Routes.AUTH_SESSION) {
        val body = readJsonObject(call)
        val token = body?.string("token")
        if (body == null || token == null) {
            call.respond(HttpStatusCode.BadRequest, invalidRequest)
            return@post
        }
        when (val result = withContext(Dispatchers.IO) { signIn.redeem(token, nicknameOf(body)) }) {
            is SignIn.Result.SignedIn -> {
                call.response.headers.append(HttpHeaders.SetCookie, SessionCookie.set(result.token))
                call.respond(SessionResponse(result.token, result.account))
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
        signOut(call, sessions)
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
) {
    val tokens = listOfNotNull(call.request.sessionToken(), call.request.cookies[SessionCookie.NAME])
    withContext(Dispatchers.IO) { tokens.distinct().forEach(sessions::end) }
    call.response.headers.append(HttpHeaders.SetCookie, SessionCookie.clear)
    call.respond(HttpStatusCode.NoContent)
}
