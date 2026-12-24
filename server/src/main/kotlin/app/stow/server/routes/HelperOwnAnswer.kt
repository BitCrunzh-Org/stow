package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.server.helper.HelperOwnResult
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond

private val notAllowed = ResultResponse(ResultResponse.NOT_ALLOWED)
private val notConnected = ResultResponse(ResultResponse.NOT_CONNECTED)

/** `204` when [result] says it is stored, else `403` with why not. */
internal suspend fun ApplicationCall.respondOwn(result: HelperOwnResult) {
    when (result) {
        HelperOwnResult.DONE -> respond(HttpStatusCode.NoContent)
        HelperOwnResult.NOT_ALLOWED -> respond(HttpStatusCode.Forbidden, notAllowed)
        HelperOwnResult.NOT_CONNECTED -> respond(HttpStatusCode.Forbidden, notConnected)
    }
}
