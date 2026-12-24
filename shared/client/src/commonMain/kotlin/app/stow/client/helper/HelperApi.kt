package app.stow.client.helper

import app.stow.api.AccountDto
import app.stow.api.LinkRequest
import app.stow.api.Routes
import app.stow.api.SessionRequest
import app.stow.api.WebSessionResponse
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.PausedResponse
import app.stow.client.net.API_PREFIX
import app.stow.client.net.ApiResult
import app.stow.client.net.BodyReader
import app.stow.client.net.jsonBody
import app.stow.client.net.noBody
import app.stow.client.net.parse
import app.stow.client.net.readBody
import app.stow.client.net.send
import app.stow.client.net.stowHttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.LocalDate

/**
 * The Stow server's HTTP API for the helper web app (plan 005; AC-4). The session token is in an HttpOnly cookie
 * that the browser sends by itself, so nothing here sees or sends one. Nothing is logged (AC-45).
 *
 * @param baseUrl the server the page came from; the cookie goes nowhere else.
 */
class HelperApi(
    baseUrl: String,
    engine: HttpClientEngine,
) {
    private val base = baseUrl.trimEnd('/')
    private val client = stowHttpClient(engine)

    /**
     * Goes up each time the server has set or removed the cookie. The page cannot read the cookie, so this is how
     * an answer to a request sent with an older one is told apart.
     */
    internal var cookieNumber = 0
        private set

    private var unauthorizedListener: () -> Unit = {}

    /** Calls [listener] when an `/api` call shows that the present cookie no longer signs in. */
    internal fun onUnauthorized(listener: () -> Unit) {
        unauthorizedListener = listener
    }

    /** `GET /api/me`: the account the cookie signs in. */
    suspend fun me(): ApiResult<AccountDto> = call(HttpMethod.Get, Routes.ME, parse(AccountDto.serializer()))

    /** `POST /auth/link`: asks for a sign-in link that opens the web app. */
    internal suspend fun requestLink(email: String): ApiResult<Unit> =
        call(HttpMethod.Post, Routes.AUTH_LINK, noBody) { jsonBody(LinkRequest(email, web = true)) }

    /** `POST /auth/session`: the answer sets the cookie. */
    internal suspend fun redeem(
        token: String,
        nickname: String?,
    ): ApiResult<WebSessionResponse> =
        call(HttpMethod.Post, Routes.AUTH_SESSION, parse(WebSessionResponse.serializer())) {
            jsonBody(SessionRequest(token, nickname, web = true))
        }.also { if (it is ApiResult.Ok) cookieNumber++ }

    /** `POST /auth/sign-out`: the answer removes the cookie. */
    internal suspend fun signOut(): ApiResult<Unit> =
        call(HttpMethod.Post, Routes.AUTH_SIGN_OUT, noBody).also { if (it is ApiResult.Ok) cookieNumber++ }

    /** `GET /api/helper/connection`; only inside [HelperSession.whileSignedInAs], as [plan]. */
    internal suspend fun connection(): ApiResult<HelperConnectionResponse> =
        call(HttpMethod.Get, Routes.HELPER_CONNECTION, parse(HelperConnectionResponse.serializer()))

    /**
     * `GET /api/helper/plan`; [etag] is that of the plan already held, or null to get it in full. Only inside
     * [HelperSession.whileSignedInAs]: the server sets the cookie again with each answer.
     */
    internal suspend fun plan(etag: String?): ApiResult<HelperPlanAnswer> =
        call(HttpMethod.Get, Routes.HELPER_PLAN, ::readPlan, ::readUnchangedOrPaused) {
            if (etag != null) header(HttpHeaders.IfNoneMatch, etag)
        }

    private suspend fun <T> call(
        method: HttpMethod,
        path: String,
        read: BodyReader<T>,
        readFirst: suspend (HttpResponse) -> ApiResult<T>? = { null },
        configure: HttpRequestBuilder.() -> Unit = {},
    ): ApiResult<T> {
        val sentWith = cookieNumber
        val result = noAnswerAsResult { client.send(method, base + path, read, readFirst, configure) }
        val ended = result == ApiResult.Unauthorized && path.startsWith(API_PREFIX)
        if (ended && sentWith == cookieNumber) unauthorizedListener()
        return result
    }
}

/** What the server says about the plan; its other refusals are an [ApiResult.Rejected]. */
internal sealed interface HelperPlanAnswer {
    data class New(
        val plan: HelperPlan,
        val etag: String?,
    ) : HelperPlanAnswer

    /** A `304`: the plan already held is still right. */
    data object Unchanged : HelperPlanAnswer

    /** The user has paused the helper; this answer alone has a day beside its code (AC-15). */
    data class Paused(
        val until: LocalDate,
    ) : HelperPlanAnswer
}

private suspend fun readPlan(response: HttpResponse): ApiResult<HelperPlanAnswer> {
    val plan = readBody(response, HelperPlan.serializer()) ?: return ApiResult.ServerError
    return ApiResult.Ok(HelperPlanAnswer.New(plan, response.headers[HttpHeaders.ETag]))
}

private suspend fun readUnchangedOrPaused(response: HttpResponse): ApiResult<HelperPlanAnswer>? =
    when (response.status) {
        HttpStatusCode.NotModified -> {
            ApiResult.Ok(HelperPlanAnswer.Unchanged)
        }

        HttpStatusCode.Forbidden -> {
            readBody(response, PausedResponse.serializer())
                ?.takeIf { it.result == PausedResponse.PAUSED }
                ?.let { ApiResult.Ok(HelperPlanAnswer.Paused(it.until)) }
        }

        else -> {
            null
        }
    }

/**
 * Ktor's browser engine throws a plain [Error], not an `IOException`, when the browser got no answer. Its
 * subclasses, such as a failed assertion or no memory left, are real errors and pass through.
 */
private suspend fun <T> noAnswerAsResult(call: suspend () -> ApiResult<T>): ApiResult<T> =
    try {
        call()
    } catch (
        @Suppress("TooGenericExceptionCaught") e: Error,
    ) {
        if (e::class != Error::class) throw e
        ApiResult.NetworkError
    }
