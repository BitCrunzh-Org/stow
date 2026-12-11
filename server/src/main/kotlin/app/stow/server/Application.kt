package app.stow.server

import app.stow.api.StowJson
import app.stow.server.actions.ActionService
import app.stow.server.actions.PlanReads
import app.stow.server.auth.LinkRateLimiter
import app.stow.server.auth.SESSION_AUTH
import app.stow.server.auth.SessionStore
import app.stow.server.auth.SignIn
import app.stow.server.auth.SignInLinks
import app.stow.server.auth.stowSession
import app.stow.server.config.ServerConfig
import app.stow.server.db.Db
import app.stow.server.db.Migrations
import app.stow.server.mail.Mailer
import app.stow.server.mail.SignInMail
import app.stow.server.mail.SmtpMailer
import app.stow.server.routes.actionsRoute
import app.stow.server.routes.authLinkRoute
import app.stow.server.routes.authSessionRoutes
import app.stow.server.routes.changesRoute
import app.stow.server.routes.healthRoute
import app.stow.server.routes.meRoutes
import app.stow.server.routes.planReadRoutes
import app.stow.server.store.AccountStore
import app.stow.server.store.AppliedActionStore
import app.stow.server.store.TaskStore
import app.stow.server.sync.ChangeFeedService
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationStopped
import io.ktor.server.application.install
import io.ktor.server.application.log
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import java.time.Clock

/**
 * The Stow server application. [clock] is the only source of "now" on the
 * server (plan 002), so tests control time. [mailer] sends the sign-in
 * emails; tests pass a fake one.
 *
 * Start-up brings the schema up to date with [Migrations] (AC-3) before any
 * route is served. If that fails, for example because the database is not
 * reachable at start-up, the server does not start: serving the API on a
 * missing or half-migrated schema would fail every request, and the
 * container's restart policy starts it again once the database is back.
 * Once started, the server keeps running when the database goes down, and
 * `/health` reports it (AC-4).
 */
fun Application.module(
    config: ServerConfig,
    clock: Clock,
    mailer: Mailer = SmtpMailer(config),
) {
    val db = Db(config)
    val applied =
        runCatching { Migrations.migrate(db.dataSource) }
            .onFailure { db.close() }
            .getOrThrow()
    log.info("Database schema up to date ({} migrations applied)", applied)
    monitor.subscribe(ApplicationStopped) { db.close() }

    install(ContentNegotiation) { json(StowJson) }

    val links = SignInLinks(db.database, clock)
    val sessions = SessionStore(db.database, clock)
    install(Authentication) { stowSession(sessions) }

    routing {
        healthRoute(db)
        authLinkRoute(
            publicBaseUrl = config.publicBaseUrl,
            links = links,
            limiter = LinkRateLimiter(config.linkLimitPerAddress, config.linkLimitPerIp, clock),
            mailer = mailer,
            mail = SignInMail.load(),
        )
        authSessionRoutes(SignIn(db.database, links, sessions, clock), sessions)

        val accounts = AccountStore(db.database)
        val tasks = TaskStore(db.database)
        val actions = ActionService(db.database, accounts, tasks, AppliedActionStore(), clock)
        val feed = ChangeFeedService(db.database, tasks)
        val reads = PlanReads(db.database, tasks, clock)

        // Every /api route goes in here, so none can be reached without a session (AC-13).
        authenticate(SESSION_AUTH) {
            route("/api") {
                meRoutes(accounts)
                actionsRoute(actions)
                changesRoute(feed)
                planReadRoutes(reads)
            }
        }
    }
}
