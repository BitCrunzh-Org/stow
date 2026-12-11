package app.stow.server

import app.stow.server.config.ServerConfig
import app.stow.server.db.Db
import app.stow.server.routes.healthRoute
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import java.time.Clock

/**
 * The Stow server application. [clock] is the only source of "now" on the
 * server (plan 002), so tests control time; it is used by the slices that
 * follow T-1.
 */
@Suppress("UnusedParameter") // clock: used from T-4 on (plan 002).
fun Application.module(
    config: ServerConfig,
    clock: Clock,
) {
    val db = Db(config)
    monitor.subscribe(ApplicationStopped) { db.close() }

    install(ContentNegotiation) { json() }

    routing {
        healthRoute(db)
    }
}
