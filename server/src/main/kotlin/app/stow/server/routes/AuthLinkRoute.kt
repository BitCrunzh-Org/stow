package app.stow.server.routes

import app.stow.server.auth.EmailAddresses
import app.stow.server.auth.LinkRateLimiter
import app.stow.server.auth.SignInLinks
import app.stow.server.mail.Mailer
import app.stow.server.mail.SignInMail
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.slf4j.LoggerFactory

private const val PATH = "/auth/link"
private const val MAX_BODY_BYTES = 2_048L

private val accepted = AuthLinkResponse("link_sent")
private val invalidEmail = AuthLinkResponse("invalid_email")
private val tooManyRequests = AuthLinkResponse("too_many_requests")
private val mailUnavailable = AuthLinkResponse("mail_unavailable")

private val log = LoggerFactory.getLogger("app.stow.server.routes.AuthLinkRoute")

/**
 * `POST /auth/link` with `{"email": "..."}` (AC-5, AC-9, AC-11; ADR-0009).
 *
 * - A usable address gets `202` with the same body whether or not it has an
 *   account. Sign-up is open, so every address gets a link (AC-11); no
 *   account is created here (that is AC-7). The mail is sent before the
 *   answer.
 * - Anything else (bad address, no `email`, not JSON) gets `400`.
 * - Over a limit of [limiter] gets `429`; no link is made and nothing is sent.
 * - When the mail server fails, the answer is `503` with a fixed body, so the
 *   user knows to try again. The failure does not depend on whether the
 *   address has an account, so it reveals nothing about accounts. The made
 *   link is left to expire unused. Only the exception type is logged:
 *   mail-server messages can hold the address (design §8.5).
 *
 * Neither the address nor the token is ever logged.
 *
 * The link is `<publicBaseUrl>/sign-in?token=<token>`.
 */
fun Route.authLinkRoute(
    publicBaseUrl: String,
    links: SignInLinks,
    limiter: LinkRateLimiter,
    mailer: Mailer,
    mail: SignInMail,
) {
    val linkBase = publicBaseUrl.trimEnd('/') + "/sign-in?token="
    post(PATH) {
        val email = readEmail(call)
        when {
            email == null -> {
                call.respond(HttpStatusCode.BadRequest, invalidEmail)
            }

            !limiter.tryAcquire(email, clientIp(call)) -> {
                call.respond(HttpStatusCode.TooManyRequests, tooManyRequests)
            }

            else -> {
                val sent =
                    withContext(Dispatchers.IO) {
                        val token = links.create(email)
                        sendQuietly(mailer, email, mail.subject, mail.body(linkBase + token))
                    }
                if (sent) {
                    call.respond(HttpStatusCode.Accepted, accepted)
                } else {
                    call.respond(HttpStatusCode.ServiceUnavailable, mailUnavailable)
                }
            }
        }
    }
}

/** The normalised address from the JSON body, or null when there is none. */
private suspend fun readEmail(call: ApplicationCall): String? {
    val text = readBoundedBody(call)
    val json =
        try {
            text?.let(Json::parseToJsonElement)
        } catch (ignored: SerializationException) {
            null
        }
    val field = (json as? JsonObject)?.get("email") as? JsonPrimitive
    return field?.takeIf { it.isString }?.content?.let(EmailAddresses::normalise)
}

/**
 * The body as UTF-8 text, or null when it is over [MAX_BODY_BYTES].
 *
 * A declared `Content-Length` over the limit is rejected without reading the
 * body. Otherwise at most one byte more than the limit is read, so a huge or
 * endless body never fills the heap or holds the request open.
 */
private suspend fun readBoundedBody(call: ApplicationCall): String? {
    val declared = call.request.contentLength()
    if (declared != null && declared > MAX_BODY_BYTES) return null
    val bytes = call.receiveChannel().readRemaining(MAX_BODY_BYTES + 1).readByteArray()
    return if (bytes.size > MAX_BODY_BYTES) null else bytes.decodeToString()
}

/**
 * The client's IP address: the rightmost `X-Forwarded-For` entry, which the
 * reverse proxy in front of the server adds (ADR-0010), so entries a client
 * forges in front of it are ignored. Without the header it is the
 * connection's remote address.
 */
private fun clientIp(call: ApplicationCall): String =
    call.request.headers
        .getAll(HttpHeaders.XForwardedFor)
        ?.lastOrNull()
        ?.substringAfterLast(',')
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?: call.request.local.remoteAddress

@Suppress("TooGenericExceptionCaught") // Any mail failure gives the same answer.
private fun sendQuietly(
    mailer: Mailer,
    to: String,
    subject: String,
    body: String,
): Boolean =
    try {
        mailer.send(to, subject, body)
        true
    } catch (e: Exception) {
        log.error("Sign-in mail could not be sent ({})", e.javaClass.name)
        false
    }
