package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.server.auth.Nicknames
import app.stow.server.auth.accountId
import app.stow.server.store.AccountStore
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.patch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val invalidNickname = ResultResponse(ResultResponse.INVALID_NICKNAME)
private val unauthorized = ResultResponse(ResultResponse.UNAUTHORIZED)

/**
 * `GET /api/me` and `PATCH /api/me` (AC-10): the signed-in user's own email
 * and nickname, and changing the nickname with `{"nickname": "..."}`. Only
 * the nickname can change; other keys are ignored. An unusable or missing
 * nickname gets `400 invalid_nickname` and changes nothing.
 *
 * Must be inside `authenticate(SESSION_AUTH)`, which gives the account id.
 */
fun Route.meRoutes(accounts: AccountStore) {
    get("/me") {
        val account = withContext(Dispatchers.IO) { accounts.get(call.accountId) }
        if (account == null) {
            call.respond(HttpStatusCode.Unauthorized, unauthorized)
        } else {
            call.respond(account)
        }
    }

    patch("/me") {
        val nickname = readJsonObject(call)?.string("nickname")?.let(Nicknames::normalise)
        if (nickname == null) {
            call.respond(HttpStatusCode.BadRequest, invalidNickname)
            return@patch
        }
        val account = withContext(Dispatchers.IO) { accounts.changeNickname(call.accountId, nickname) }
        if (account == null) {
            call.respond(HttpStatusCode.Unauthorized, unauthorized)
        } else {
            call.respond(account)
        }
    }
}
