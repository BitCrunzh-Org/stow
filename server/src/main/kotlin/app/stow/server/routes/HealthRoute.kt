package app.stow.server.routes

import app.stow.server.ServerVersion
import app.stow.server.db.Db
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `GET /health` (AC-4, ADR-0010): needs no sign-in and checks the database on every call. */
fun Route.healthRoute(db: Db) {
    get("/health") {
        val reachable = withContext(Dispatchers.IO) { db.isReachable() }
        call.respond(HealthResponse(version = ServerVersion.value, databaseReachable = reachable))
    }
}
