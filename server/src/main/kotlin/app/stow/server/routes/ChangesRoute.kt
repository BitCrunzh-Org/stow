package app.stow.server.routes

import app.stow.api.ResultResponse
import app.stow.server.auth.accountId
import app.stow.server.sync.ChangeFeedService
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val invalidCursor = ResultResponse(ResultResponse.INVALID_CURSOR)

/**
 * `GET /api/changes` and `GET /api/changes?since=<cursor>` (AC-19,
 * ADR-0007): `200` with the account's `ChangeFeed`, the full plan without
 * `since`, else what changed after it. A `since` that is not a cursor of
 * this account gets `400 invalid_cursor`, a fixed body that never repeats
 * the value sent.
 *
 * Must be inside `authenticate(SESSION_AUTH)`, which gives the account id.
 */
fun Route.changesRoute(feed: ChangeFeedService) {
    get("/changes") {
        val since = call.request.queryParameters["since"]
        val answer =
            withContext(Dispatchers.IO) {
                if (since == null) feed.snapshot(call.accountId) else feed.since(call.accountId, since)
            }
        if (answer == null) {
            call.respond(HttpStatusCode.BadRequest, invalidCursor)
        } else {
            call.respond(answer)
        }
    }
}
