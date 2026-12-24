package app.stow.server.routes

import app.stow.server.auth.accountId
import app.stow.server.helper.ConnectionSide
import app.stow.server.helper.HelperConnections
import app.stow.server.helper.HelperEndNotes
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Names the end note that has been shown. */
private const val ENDED = "ended"

/**
 * `DELETE /connection` (spec 005 AC-16), under `/api/helpers` for the user and
 * `/api/helper` for the helper; [side] says which. It ends the signed-in
 * account's own connection on that side, also a waiting or paused one: `204`,
 * also when there is none. Any body is ignored.
 *
 * With `?ended=<id>` it only confirms that the account has been shown that end
 * note, and never ends a connection: `204`, or `400` for an id that is not a
 * number.
 *
 * It must be outside `helperGate` and `helperPauseGate`, as a helper can leave
 * at any time, and inside `authenticate(SESSION_AUTH)`.
 */
fun Route.endConnectionRoute(
    side: ConnectionSide,
    connections: HelperConnections,
    notes: HelperEndNotes,
) {
    delete("/connection") {
        val query = call.request.queryParameters
        val me = call.accountId
        if (ENDED in query) {
            val noteId = query[ENDED]?.toLongOrNull()
            if (noteId == null) {
                call.respondInvalidRequest()
                return@delete
            }
            withContext(Dispatchers.IO) { notes.confirm(noteId, me, side) }
        } else {
            withContext(Dispatchers.IO) {
                val connection =
                    when (side) {
                        ConnectionSide.USER -> connections.ofUser(me)
                        ConnectionSide.HELPER -> connections.ofHelper(me)
                    }
                connection?.let { connections.end(it.id, endedBy = me) }
            }
        }
        call.respond(HttpStatusCode.NoContent)
    }
}
