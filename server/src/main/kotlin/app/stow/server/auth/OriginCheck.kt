package app.stow.server.auth

import app.stow.api.ResultResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.ApplicationRequest
import io.ktor.server.request.httpMethod
import io.ktor.server.response.respond

private val readingMethods = setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)
private val wrongOrigin = ResultResponse(ResultResponse.WRONG_ORIGIN)

/**
 * Tells requests from the web app's own pages from those another site makes a
 * browser send (slice 005 AC-5). [ownOrigin] comes from the server's settings,
 * never from the request's `Host`. Browsers always send `Origin` with a request
 * that may change something, and a page cannot forge it.
 */
class OriginCheck(
    private val ownOrigin: String,
) {
    /** The request names this server's own origin. */
    fun isOwn(request: ApplicationRequest): Boolean = request.headers[HttpHeaders.Origin] == ownOrigin

    /** The request names another origin (`null` included). The phone names none. */
    fun isForeign(request: ApplicationRequest): Boolean = request.headers[HttpHeaders.Origin] != null && !isOwn(request)

    /** The request only reads, or names this server's own origin: what a request with the cookie must do. */
    fun allowsCookie(request: ApplicationRequest): Boolean = request.httpMethod in readingMethods || isOwn(request)
}

/** The fixed `403` for a request that [OriginCheck] turns away; it sets no cookie. */
suspend fun ApplicationCall.respondWrongOrigin() = respond(HttpStatusCode.Forbidden, wrongOrigin)
