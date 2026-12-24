package app.stow.server

import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.server.actions.ActionService
import app.stow.server.actions.PlanReads
import app.stow.server.actions.PlanWatch
import app.stow.server.auth.LinkRateLimiter
import app.stow.server.auth.OriginCheck
import app.stow.server.auth.SESSION_AUTH
import app.stow.server.auth.SessionStore
import app.stow.server.auth.SignIn
import app.stow.server.auth.SignInLinks
import app.stow.server.auth.stowSession
import app.stow.server.config.ServerConfig
import app.stow.server.db.Db
import app.stow.server.db.Migrations
import app.stow.server.helper.ConnectionSide
import app.stow.server.helper.HelperAccessTimes
import app.stow.server.helper.HelperActions
import app.stow.server.helper.HelperActivity
import app.stow.server.helper.HelperAlertSettings
import app.stow.server.helper.HelperConnections
import app.stow.server.helper.HelperEndNotes
import app.stow.server.helper.HelperHandled
import app.stow.server.helper.HelperInvitations
import app.stow.server.helper.HelperLastActive
import app.stow.server.helper.HelperOverview
import app.stow.server.helper.HelperPermissions
import app.stow.server.helper.HelperPlans
import app.stow.server.helper.HelperProposals
import app.stow.server.helper.HelperSentAlerts
import app.stow.server.helper.helperGate
import app.stow.server.helper.helperPauseGate
import app.stow.server.jobs.AlertJobs
import app.stow.server.jobs.AlertMailJobs
import app.stow.server.jobs.ReplanJobs
import app.stow.server.jobs.startScheduler
import app.stow.server.logging.RequestLog
import app.stow.server.mail.HelperAlertMail
import app.stow.server.mail.Mailer
import app.stow.server.mail.SignInMail
import app.stow.server.mail.SmtpMailer
import app.stow.server.routes.HelperWebFiles
import app.stow.server.routes.actionsRoute
import app.stow.server.routes.authLinkRoute
import app.stow.server.routes.authSessionRoutes
import app.stow.server.routes.changesRoute
import app.stow.server.routes.endConnectionRoute
import app.stow.server.routes.healthRoute
import app.stow.server.routes.helperActionsRoute
import app.stow.server.routes.helperActivityRoute
import app.stow.server.routes.helperAlertSettingsRoute
import app.stow.server.routes.helperConnectingRoutes
import app.stow.server.routes.helperHandledRoute
import app.stow.server.routes.helperPermissionRoutes
import app.stow.server.routes.helperPlanRoute
import app.stow.server.routes.helperPreviewRoute
import app.stow.server.routes.helperProposalRoutes
import app.stow.server.routes.helperPushRoute
import app.stow.server.routes.helperSentAlertsRoute
import app.stow.server.routes.helperWebRoutes
import app.stow.server.routes.meRoutes
import app.stow.server.routes.planReadRoutes
import app.stow.server.routes.signInLinkFilesRoutes
import app.stow.server.routes.userAccessTimeRoutes
import app.stow.server.routes.userConnectionRoutes
import app.stow.server.routes.userInvitationRoutes
import app.stow.server.store.AccountStore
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
import io.ktor.server.routing.Route
import io.ktor.server.routing.route
import io.ktor.server.routing.routing
import org.jetbrains.exposed.v1.jdbc.Database
import java.time.Clock
import java.time.Duration

private const val JOBS_POLLING_SECONDS = 10L

/** How often the running server checks for due jobs: re-plans, looks for alerts and emails (AC-22; spec 005 AC-35). */
val JOBS_POLLING_INTERVAL: Duration = Duration.ofSeconds(JOBS_POLLING_SECONDS)

/**
 * The Stow server application. [clock] is the only source of "now" on the
 * server (plan 002), so tests control time. [mailer] sends the sign-in
 * emails and those to helpers about alerts; tests pass a fake one.
 *
 * Start-up brings the schema up to date with [Migrations] (AC-3) before any
 * route is served. If that fails, for example because the database is not
 * reachable at start-up, the server does not start: serving the API on a
 * missing or half-migrated schema would fail every request, and the
 * container's restart policy starts it again once the database is back.
 * Once started, the server keeps running when the database goes down, and
 * `/health` reports it (AC-4).
 *
 * With a [jobsPollingInterval] the server runs a db-scheduler instance that
 * runs the due jobs, re-plans (AC-22), looks for alerts (spec 005 AC-35) and
 * emails about them (AC-37), at that interval, with [clock] as its clock, until
 * the application stops. With null no scheduler thread runs, but the jobs are
 * still kept in the database.
 */
fun Application.module(
    config: ServerConfig,
    clock: Clock,
    mailer: Mailer = SmtpMailer(config),
    jobsPollingInterval: Duration? = JOBS_POLLING_INTERVAL,
) {
    // First, so every request is logged and no exception message reaches an answer or a log (AC-23).
    install(RequestLog)
    val db = Db(config)
    val applied =
        runCatching { Migrations.migrate(db.dataSource) }
            .onFailure { db.close() }
            .getOrThrow()
    log.info("Database schema up to date ({} migrations applied)", applied)
    val helperLink = config.publicBaseUrl.trimEnd('/') + Routes.HELPER
    val mailJobs = AlertMailJobs(db.dataSource, clock, mailer, HelperAlertMail.load(), helperLink)
    val alertJobs = AlertJobs(db.dataSource, clock, mailJobs::schedule)
    val alerts = alertJobs.alerts
    val jobs = ReplanJobs(db.dataSource, clock, alerts)
    val scheduler =
        jobsPollingInterval?.let {
            startScheduler(db.dataSource, clock, listOf(jobs.task, alertJobs.task, mailJobs.task), it)
        }
    monitor.subscribe(ApplicationStopped) {
        scheduler?.stop()
        db.close()
    }

    install(ContentNegotiation) { json(StowJson) }

    val links = SignInLinks(db.database, clock)
    val sessions = SessionStore(db.database, clock)
    val origins = OriginCheck(config.publicOrigin)
    install(Authentication) { stowSession(sessions, origins) }

    routing {
        healthRoute(db)
        authLinkRoute(
            publicBaseUrl = config.publicBaseUrl,
            links = links,
            limiter = LinkRateLimiter(config.linkLimitPerAddress, config.linkLimitPerIp, clock),
            mailer = mailer,
            mail = SignInMail.load(),
        )
        authSessionRoutes(SignIn(db.database, links, sessions, clock), sessions, origins)
        signInLinkFilesRoutes(config)
        config.helperWebDir?.let { helperWebRoutes(HelperWebFiles.load(it)) }

        val accounts = AccountStore(db.database)
        val tasks = TaskStore(db.database)
        val actions = ActionService(db.database, accounts, tasks, clock, alerts, jobs::schedule)
        val feed = ChangeFeedService(db.database, tasks)
        val reads = PlanReads(db.database, tasks, clock)

        // Every /api route goes in here, so none can be reached without a session (AC-13).
        authenticate(SESSION_AUTH) {
            route("/api") {
                meRoutes(accounts)
                actionsRoute(actions)
                changesRoute(feed)
                planReadRoutes(reads)
                val plans = HelperPlans(db.database, tasks, clock)
                val stores = ConnectionStores(db.database, tasks, actions, clock, alerts, mailJobs)
                helperRoutes(config.publicBaseUrl, stores, plans, HelperActions(actions, tasks), clock)
            }
        }
    }
}

/** The stores behind the routes of a user and their helper; [alerts] is told when what the helper may do changes. */
private class ConnectionStores(
    database: Database,
    tasks: TaskStore,
    actions: ActionService,
    clock: Clock,
    alerts: PlanWatch,
    mailJobs: AlertMailJobs,
) {
    val invitations = HelperInvitations(database, clock)
    val connections = HelperConnections(database, clock, alerts)
    val permissions = HelperPermissions(database, clock, alerts)
    val accessTimes = HelperAccessTimes(database, clock, alerts)
    val notes = HelperEndNotes(database)
    val activity = HelperActivity(database)
    val sentAlerts = HelperSentAlerts(database)
    val lastActive = HelperLastActive(database, clock)
    val handled = HelperHandled(database, tasks, clock)
    val proposals = HelperProposals(database, tasks, actions)
    val alertSettings = HelperAlertSettings(database, clock, mailJobs::schedule)
    val overview = HelperOverview(AccountStore(database), invitations, connections, notes, clock)
}

/** The routes of a user and their helper (spec 005): `/api/helpers` for the user, `/api/helper` for the helper. */
private fun Route.helperRoutes(
    publicBaseUrl: String,
    stores: ConnectionStores,
    plans: HelperPlans,
    actions: HelperActions,
    clock: Clock,
) {
    val connections = stores.connections
    val permissions = stores.permissions
    val notes = stores.notes
    val overview = stores.overview
    route("/helpers") {
        userInvitationRoutes(publicBaseUrl, stores.invitations, overview)
        userConnectionRoutes(permissions, overview)
        userAccessTimeRoutes(stores.accessTimes, overview)
        endConnectionRoute(ConnectionSide.USER, connections, notes)
        helperPreviewRoute(connections, plans, clock)
        helperActivityRoute(stores.activity)
        helperSentAlertsRoute(stores.sentAlerts)
        helperProposalRoutes(stores.proposals, overview)
    }
    route("/helper") {
        // Outside both gates: a helper can leave at any time, also during a pause (AC-16).
        endConnectionRoute(ConnectionSide.HELPER, connections, notes)
        // Only what a helper needs before there is a connection (AC-7, AC-8).
        helperPauseGate(connections::ofHelper, plans::timeZoneOf, clock) {
            helperConnectingRoutes(stores.invitations, connections, overview)
        }
        // Every route to a user's plan for their helper goes behind this gate (spec 005 AC-10).
        helperGate(connections::ofHelper, plans::timeZoneOf, clock, stores.lastActive::seen) {
            helperPlanRoute(plans)
            helperPushRoute(plans)
            helperActionsRoute(actions)
            helperHandledRoute(stores.handled)
            helperAlertSettingsRoute(stores.alertSettings)
            helperPermissionRoutes(permissions, overview)
        }
    }
}
