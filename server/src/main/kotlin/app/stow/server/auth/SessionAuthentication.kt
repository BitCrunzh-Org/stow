package app.stow.server.auth

import io.ktor.http.ContentType
import io.ktor.http.CookieEncoding
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.AuthenticationConfig
import io.ktor.server.auth.AuthenticationContext
import io.ktor.server.auth.AuthenticationFailedCause
import io.ktor.server.auth.AuthenticationProvider
import io.ktor.server.auth.principal
import io.ktor.server.request.ApplicationRequest
import io.ktor.server.response.respondText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The name of the session authentication that guards every `/api` route (AC-13). */
const val SESSION_AUTH = "stow-session"

/** The account a request is signed in as; set only by [SessionAuthProvider]. */
data class SignedIn(
    val accountId: Long,
)

/** The id of the signed-in account. Only valid on routes inside `authenticate(SESSION_AUTH)`. */
val ApplicationCall.accountId: Long
    get() = checkNotNull(principal<SignedIn>()) { "Route is not inside authenticate(SESSION_AUTH)" }.accountId

/**
 * The web app's session cookie (AC-8). The `__Host-` prefix makes browsers
 * insist on Secure, `Path=/` and no Domain. SameSite=Lax, not Strict, so the
 * web app opens signed in from a link in an email, while the cookie still
 * stays off cross-site POST and PATCH.
 *
 * The headers are written by hand: the server sits behind a TLS proxy
 * (ADR-0010), so the cookie must be Secure although the connection to Ktor is
 * plain HTTP, and Ktor's cookie API refuses that.
 */
object SessionCookie {
    const val NAME = "__Host-stow_session"

    /**
     * How long a browser keeps the cookie: as long as the session may go
     * unused, so it outlives closing the browser. Every use by cookie sends it
     * again, so it runs from the last use, as the session does.
     */
    private val maxAgeSeconds: Long = SessionStore.IDLE_LIMIT.inWholeSeconds

    /** A `Set-Cookie` value that stores [token] for [SessionStore.IDLE_LIMIT]. */
    fun set(token: String): String = "$NAME=$token; Path=/; Max-Age=$maxAgeSeconds; Secure; HttpOnly; SameSite=Lax"

    /** A `Set-Cookie` value that removes the cookie. */
    val clear: String = "$NAME=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Lax"
}

/** A session token and whether it came from the [SessionCookie] rather than a bearer header. */
class SessionCredential(
    val token: String,
    val fromCookie: Boolean,
)

/**
 * The session token a request carries: `Authorization: Bearer <token>` (the
 * phone) or else the [SessionCookie] (the web app); null when there is none.
 */
fun ApplicationRequest.sessionToken(): String? = sessionCredential()?.token

/** Like [sessionToken], and also says which of the two the token came from. */
fun ApplicationRequest.sessionCredential(): SessionCredential? {
    val authorization = headers[HttpHeaders.Authorization]?.trim()
    val bearer =
        authorization
            ?.split(' ', limit = 2)
            ?.takeIf { it.size == 2 && it[0].equals("Bearer", ignoreCase = true) }
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    if (bearer != null) return SessionCredential(bearer, fromCookie = false)
    val cookie = cookies[SessionCookie.NAME, CookieEncoding.RAW]?.takeIf { it.isNotEmpty() }
    return cookie?.let { SessionCredential(it, fromCookie = true) }
}

/**
 * Ktor authentication by session (AC-8, AC-13): accepts a request whose
 * [sessionToken] belongs to a live session in [SessionStore], and sets
 * [SignedIn]. Every failure, whatever the reason, gets the same
 * `401 {"result":"unauthorized"}`, so it reveals nothing about the account.
 *
 * A request by cookie that changes something must also carry this server's own
 * `Origin` ([OriginCheck]); otherwise it gets `403` and sets no cookie (slice
 * 005 AC-5). A dead cookie gets the `401` first.
 *
 * A request accepted by cookie gets the same cookie back with a fresh
 * Max-Age, so the browser keeps it for 90 days from its last use (AC-8).
 * A request accepted by bearer token, or rejected, sets no cookie.
 */
class SessionAuthProvider internal constructor(
    config: Config,
) : AuthenticationProvider(config) {
    private val sessions = config.sessions
    private val origins = config.origins

    class Config internal constructor(
        name: String?,
    ) : AuthenticationProvider.Config(name) {
        lateinit var sessions: SessionStore
        lateinit var origins: OriginCheck
    }

    override suspend fun onAuthenticate(context: AuthenticationContext) {
        val credential = context.call.request.sessionCredential()
        val accountId = credential?.let { withContext(Dispatchers.IO) { sessions.authenticate(it.token) } }
        if (credential != null && accountId != null) {
            if (credential.fromCookie && !origins.allowsCookie(context.call.request)) {
                context.challenge(CHALLENGE_KEY, AuthenticationFailedCause.InvalidCredentials) { challenge, call ->
                    call.respondWrongOrigin()
                    challenge.complete()
                }
                return
            }
            context.principal(name, SignedIn(accountId))
            if (credential.fromCookie) {
                context.call.response.headers
                    .append(HttpHeaders.SetCookie, SessionCookie.set(credential.token))
            }
        } else {
            context.challenge(CHALLENGE_KEY, AuthenticationFailedCause.InvalidCredentials) { challenge, call ->
                call.respondText(UNAUTHORIZED_BODY, ContentType.Application.Json, HttpStatusCode.Unauthorized)
                challenge.complete()
            }
        }
    }

    private companion object {
        const val CHALLENGE_KEY = "StowSession"
        const val UNAUTHORIZED_BODY = """{"result":"unauthorized"}"""
    }
}

/** Registers [SessionAuthProvider] as [SESSION_AUTH]. */
fun AuthenticationConfig.stowSession(
    sessions: SessionStore,
    origins: OriginCheck,
) {
    val config = SessionAuthProvider.Config(SESSION_AUTH)
    config.sessions = sessions
    config.origins = origins
    register(SessionAuthProvider(config))
}
