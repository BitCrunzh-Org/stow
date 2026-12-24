package app.stow.server.helper

import app.stow.api.ResultResponse
import app.stow.api.helper.PausedResponse
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createRouteScopedPlugin
import io.ktor.server.application.install
import io.ktor.server.application.isHandled
import io.ktor.server.auth.AuthenticationChecked
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.RouteSelector
import io.ktor.server.routing.RouteSelectorEvaluation
import io.ktor.server.routing.RoutingResolveContext
import io.ktor.util.AttributeKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import java.time.Clock
import app.stow.server.auth.accountId as signedInAccountId

private val connectionKey = AttributeKey<HelperConnection>("stow.helper.connection")
private val notConnected = ResultResponse(ResultResponse.NOT_CONNECTED)

/**
 * The connection [helperGate] let this request through with. Handlers take the
 * user's account id from here and nowhere else; on a route outside the gate it
 * fails.
 */
val ApplicationCall.helperConnection: HelperConnection
    get() = checkNotNull(attributes.getOrNull(connectionKey)) { "Route is not inside helperGate" }

/**
 * The one gate in front of the routes to a user's plan for their helper (plan
 * 005 "One gate"; spec 005 AC-10, AC-15, AC-16). It must be inside
 * `authenticate(SESSION_AUTH)`.
 *
 * It looks up the connection of the signed-in helper with [connectionOf] for
 * every request, so a change by the user takes effect at once. The routes in
 * [build] run only with a connection that is settled and not paused, and find
 * it in [helperConnection]. Which permission a route needs is its own check.
 *
 * Refusals are `403`: `not_connected`, the same whether there never was a
 * connection, it waits for the user or it has ended, or `paused` with the day
 * the pause ends in the user's time zone ([zoneOf]). [seen] gets the connection
 * of each request that is let through, before it runs: the helper is active
 * (AC-12).
 */
fun Route.helperGate(
    connectionOf: (helperId: Long) -> HelperConnection?,
    zoneOf: (userId: Long) -> TimeZone,
    clock: Clock,
    seen: (HelperConnection) -> Unit = {},
    build: Route.() -> Unit,
): Route {
    val gate =
        createRouteScopedPlugin("StowHelperGate") {
            on(AuthenticationChecked) { call ->
                // Already answered: the request has no valid session.
                if (call.isHandled) return@on
                val connection = withContext(Dispatchers.IO) { connectionOf(call.signedInAccountId) }
                if (connection == null || connection.waiting) {
                    call.respond(HttpStatusCode.Forbidden, notConnected)
                } else if (!call.refusedAsPaused(connection, zoneOf, clock)) {
                    withContext(Dispatchers.IO) { seen(connection) }
                    call.attributes.put(connectionKey, connection)
                }
            }
        }
    return createChild(HelperGateSelector("helper gate")).apply {
        install(gate)
        build()
    }
}

/**
 * The gate in front of the helper's other routes, those that also work without
 * a connection (spec 005 AC-15): during a pause they give the same `403
 * paused` as [helperGate], before any body is read, and otherwise they run. It
 * gives no access: [helperConnection] fails here. Only leaving is outside both.
 */
fun Route.helperPauseGate(
    connectionOf: (helperId: Long) -> HelperConnection?,
    zoneOf: (userId: Long) -> TimeZone,
    clock: Clock,
    build: Route.() -> Unit,
): Route {
    val gate =
        createRouteScopedPlugin("StowHelperPauseGate") {
            on(AuthenticationChecked) { call ->
                // Already answered: the request has no valid session.
                if (call.isHandled) return@on
                withContext(Dispatchers.IO) { connectionOf(call.signedInAccountId) }
                    ?.let { call.refusedAsPaused(it, zoneOf, clock) }
            }
        }
    return createChild(HelperGateSelector("helper pause gate")).apply {
        install(gate)
        build()
    }
}

/** Answers [status] `paused` with the day it ends and gives true, if [connection] is paused now. */
internal suspend fun ApplicationCall.refusedAsPaused(
    connection: HelperConnection,
    zoneOf: (userId: Long) -> TimeZone,
    clock: Clock,
    status: HttpStatusCode = HttpStatusCode.Forbidden,
): Boolean {
    val pausedUntil = connection.access.pausedUntil?.takeIf { clock.now() < it } ?: return false
    val zone = withContext(Dispatchers.IO) { zoneOf(connection.userId) }
    val until = pausedUntil.toLocalDateTime(zone).date
    respond(status, PausedResponse(PausedResponse.PAUSED, until))
    return true
}

/** Matches every request without using up any of its path, so the gate [name] covers only the routes inside it. */
private class HelperGateSelector(
    private val name: String,
) : RouteSelector() {
    override suspend fun evaluate(
        context: RoutingResolveContext,
        segmentIndex: Int,
    ): RouteSelectorEvaluation = RouteSelectorEvaluation.Transparent

    override fun toString(): String = "($name)"
}
