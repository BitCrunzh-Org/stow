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

    /** A `Set-Cookie` value that stores [token]. */
    fun set(token: String): String = "$NAME=$token; Path=/; Secure; HttpOnly; SameSite=Lax"

    /** A `Set-Cookie` value that removes the cookie. */
    val clear: String = "$NAME=; Path=/; Max-Age=0; Secure; HttpOnly; SameSite=Lax"
}

/**
 * The session token a request carries: `Authorization: Bearer <token>` (the
 * phone) or else the [SessionCookie] (the web app); null when there is none.
 */
fun ApplicationRequest.sessionToken(): String? {
    val authorization = headers[HttpHeaders.Authorization]?.trim()
    val bearer =
        authorization
            ?.split(' ', limit = 2)
            ?.takeIf { it.size == 2 && it[0].equals("Bearer", ignoreCase = true) }
            ?.get(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    return bearer ?: cookies[SessionCookie.NAME, CookieEncoding.RAW]?.takeIf { it.isNotEmpty() }
}

/**
 * Ktor authentication by session (AC-8, AC-13): accepts a request whose
 * [sessionToken] belongs to a live session in [SessionStore], and sets
 * [SignedIn]. Every failure, whatever the reason, gets the same
 * `401 {"result":"unauthorized"}`, so it reveals nothing about the account.
 */
class SessionAuthProvider internal constructor(
    config: Config,
) : AuthenticationProvider(config) {
    private val sessions = config.sessions

    class Config internal constructor(
        name: String?,
    ) : AuthenticationProvider.Config(name) {
        lateinit var sessions: SessionStore
    }

    override suspend fun onAuthenticate(context: AuthenticationContext) {
        val token = context.call.request.sessionToken()
        val accountId = token?.let { withContext(Dispatchers.IO) { sessions.authenticate(it) } }
        if (accountId != null) {
            context.principal(name, SignedIn(accountId))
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
fun AuthenticationConfig.stowSession(sessions: SessionStore) {
    register(SessionAuthProvider(SessionAuthProvider.Config(SESSION_AUTH).apply { this.sessions = sessions }))
}
