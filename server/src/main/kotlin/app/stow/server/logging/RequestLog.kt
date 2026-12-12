package app.stow.server.logging

import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.createApplicationPlugin
import io.ktor.server.application.hooks.CallFailed
import io.ktor.server.application.hooks.CallSetup
import io.ktor.server.application.hooks.ResponseSent
import io.ktor.server.response.respondText
import io.ktor.server.routing.PathSegmentConstantRouteSelector
import io.ktor.server.routing.PathSegmentOptionalParameterRouteSelector
import io.ktor.server.routing.PathSegmentParameterRouteSelector
import io.ktor.server.routing.PathSegmentTailcardRouteSelector
import io.ktor.server.routing.PathSegmentWildcardRouteSelector
import io.ktor.server.routing.RoutingNode
import io.ktor.server.routing.RoutingRoot
import io.ktor.util.AttributeKey
import org.slf4j.LoggerFactory
import kotlin.coroutines.cancellation.CancellationException

/** The logger of the request log (AC-23). */
const val REQUEST_LOGGER = "app.stow.server.requests"

/** The route logged for a request that no route matches; its concrete path is never logged. */
const val UNMATCHED_ROUTE = "<unmatched>"

private const val NANOS_PER_MILLI = 1_000_000L
private const val INTERNAL_ERROR_BODY = """{"result":"internal_error"}"""

private val requestLog = LoggerFactory.getLogger(REQUEST_LOGGER)
private val errorLog = LoggerFactory.getLogger("app.stow.server.errors")
private val startedAt = AttributeKey<Long>("stow.request.startedAt")
private val routePattern = AttributeKey<String>("stow.request.route")

/**
 * The private request log and the fixed 500 answer (AC-23; design §8.5, §8.6).
 *
 * Every request writes one INFO line `<METHOD> <route pattern> <status> <ms>ms`:
 * the route as declared, never the concrete path, query, headers or body.
 *
 * An exception that escapes a route gets `500 {"result":"internal_error"}`.
 * Only its type is logged: exception messages may hold task text or the
 * values an SQL statement ran with.
 */
val RequestLog =
    createApplicationPlugin("StowRequestLog") {
        application.monitor.subscribe(RoutingRoot.RoutingCallStarted) { call ->
            call.attributes.put(routePattern, patternOf(call.route))
        }
        on(CallSetup) { call -> call.attributes.put(startedAt, System.nanoTime()) }
        on(CallFailed) { call, cause ->
            if (cause is CancellationException) throw cause
            errorLog.error("Unhandled {} in {} {}", cause.javaClass.name, call.request.local.method.value, call.route())
            call.respondText(INTERNAL_ERROR_BODY, ContentType.Application.Json, HttpStatusCode.InternalServerError)
        }
        on(ResponseSent) { call ->
            val started = call.attributes.getOrNull(startedAt) ?: System.nanoTime()
            val millis = (System.nanoTime() - started) / NANOS_PER_MILLI
            val status = call.response.status()?.value ?: HttpStatusCode.OK.value
            requestLog.info("{} {} {} {}ms", call.request.local.method.value, call.route(), status, millis)
        }
    }

private fun ApplicationCall.route(): String = attributes.getOrNull(routePattern) ?: UNMATCHED_ROUTE

/** The declared path of [node]: path segments only, parameters as `{name}`, no `authenticate` or method selectors. */
private fun patternOf(node: RoutingNode): String {
    val segments =
        generateSequence(node) { it.parent }
            .map { it.selector }
            .filter {
                it is PathSegmentConstantRouteSelector ||
                    it is PathSegmentParameterRouteSelector ||
                    it is PathSegmentOptionalParameterRouteSelector ||
                    it is PathSegmentWildcardRouteSelector ||
                    it is PathSegmentTailcardRouteSelector
            }.map { it.toString() }
            .toList()
            .asReversed()
    return "/" + segments.joinToString("/")
}
