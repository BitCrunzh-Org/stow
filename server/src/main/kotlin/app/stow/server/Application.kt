package app.stow.server

import app.stow.server.config.ServerConfig
import app.stow.server.db.Db
import app.stow.server.db.Migrations
import app.stow.server.routes.healthRoute
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import java.time.Clock

/**
 * The Stow server application. [clock] is the only source of "now" on the
 * server (plan 002), so tests control time; it is used by the slices that
 * follow T-1.
 *
 * Start-up brings the schema up to date with [Migrations] (AC-3) before any
 * route is served. If that fails, for example because the database is not
 * reachable at start-up, the server does not start: serving the API on a
 * missing or half-migrated schema would fail every request, and the
 * container's restart policy starts it again once the database is back.
 * Once started, the server keeps running when the database goes down, and
 * `/health` reports it (AC-4).
 */
@Suppress("UnusedParameter") // clock: used from T-4 on (plan 002).
fun Application.module(
    config: ServerConfig,
    clock: Clock,
) {
    val db = Db(config)
    val applied =
        runCatching { Migrations.migrate(db.dataSource) }
            .onFailure { db.close() }
            .getOrThrow()
    log.info("Database schema up to date ({} migrations applied)", applied)
    monitor.subscribe(ApplicationStopped) { db.close() }

    install(ContentNegotiation) { json() }

    routing {
        healthRoute(db)
    }
}
