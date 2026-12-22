package app.stow.client.net

import app.stow.api.AccountDto
import app.stow.api.Action
import app.stow.api.ActionsRequest
import app.stow.api.ActionsResponse
import app.stow.api.ChangeFeed
import app.stow.api.LinkRequest
import app.stow.api.MovesResponse
import app.stow.api.NicknameRequest
import app.stow.api.PushPreviewResponse
import app.stow.api.Routes
import app.stow.api.SessionRequest
import app.stow.api.SessionResponse
import app.stow.api.StowJson
import app.stow.client.auth.TokenStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.parameter
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException

private const val REQUEST_TIMEOUT_MILLIS = 30_000L
private const val CONNECT_TIMEOUT_MILLIS = 10_000L

/** The routes that need a session; a 401 on one ends it (AC-9). */
private const val API_PREFIX = "/api/"

/**
 * The Stow server's HTTP API, one suspend function per route the app uses
 * (plan 003 `net/StowApi.kt`). Every call gives an [ApiResult] instead of
 * throwing. The session token is read from [tokenStore] on every call and
 * sent only as a bearer header. No logging plugin is installed: the client
 * logs no bodies or headers (AC-45).
 *
 * @param baseUrl the configured Stow server from the app shell, such as `https://stow.example.org`.
 */
@Suppress("TooManyFunctions") // one function per route, by design
class StowApi(
    baseUrl: String,
    private val tokenStore: TokenStore,
    engine: HttpClientEngine,
    requestTimeoutMillis: Long = REQUEST_TIMEOUT_MILLIS,
) : AutoCloseable {
    private val base = baseUrl.trimEnd('/')

    private val client =
        HttpClient(engine) {
            expectSuccess = false
            install(ContentNegotiation) { json(StowJson) }
            // Without this a hung connection never returns and the send queue stalls (AC-14, AC-15).
            install(HttpTimeout) {
                this.requestTimeoutMillis = requestTimeoutMillis
                connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
                socketTimeoutMillis = requestTimeoutMillis
            }
        }

    private var unauthorizedListener: (suspend (sentWith: String?) -> Unit)? = null

    /**
     * Calls [listener] after every `/api` call that ends unauthorized (a 401, or no session token), whoever made
     * it, so the session can end in one place (AC-9). The listener gets the session token the request was sent
     * with (null when there was none), so a late 401 for an older session can be told apart (review note on
     * PR 124). A later listener replaces an earlier one.
     */
    fun onUnauthorized(listener: suspend (sentWith: String?) -> Unit) {
        unauthorizedListener = listener
    }

    /** Releases the HTTP client, for example when the server URL changes. */
    override fun close() = client.close()

    /** `POST /auth/link` (AC-5): asks for a sign-in link to [email]. */
    suspend fun requestLink(email: String): ApiResult<Unit> =
        call(HttpMethod.Post, Routes.AUTH_LINK, withSession = false, read = noBody) {
            jsonBody(LinkRequest(email))
        }

    /** `POST /auth/session` (AC-6): redeems the link [token], with a [nickname] when the server asked for one. */
    suspend fun redeem(
        token: String,
        nickname: String?,
    ): ApiResult<SessionResponse> =
        call(HttpMethod.Post, Routes.AUTH_SESSION, withSession = false, read = parse(SessionResponse.serializer())) {
            jsonBody(SessionRequest(token, nickname))
        }

    /** `POST /auth/sign-out` (AC-9): ends the stored session on the server. */
    suspend fun signOut(): ApiResult<Unit> = call(HttpMethod.Post, Routes.AUTH_SIGN_OUT, read = noBody)

    /** `GET /api/me` (AC-10). */
    suspend fun me(): ApiResult<AccountDto> = call(HttpMethod.Get, Routes.ME, read = parse(AccountDto.serializer()))

    /** `PATCH /api/me` (AC-10). */
    suspend fun changeNickname(nickname: String): ApiResult<AccountDto> =
        call(HttpMethod.Patch, Routes.ME, read = parse(AccountDto.serializer())) {
            jsonBody(NicknameRequest(nickname))
        }

    /** `POST /api/actions` (AC-14): sends [actions] in the order given. */
    suspend fun sendActions(actions: List<Action>): ApiResult<ActionsResponse> =
        call(HttpMethod.Post, Routes.ACTIONS, read = parse(ActionsResponse.serializer())) {
            jsonBody(ActionsRequest(actions))
        }

    /** `GET /api/changes` (AC-15): the full plan when [since] is null, else the changes after that cursor. */
    suspend fun changes(since: Long?): ApiResult<ChangeFeed> =
        call(HttpMethod.Get, Routes.CHANGES, read = parse(ChangeFeed.serializer())) {
            if (since != null) parameter("since", since)
        }

    /** `GET /api/push-preview` (AC-28). */
    suspend fun pushPreview(): ApiResult<PushPreviewResponse> =
        call(HttpMethod.Get, Routes.PUSH_PREVIEW, read = parse(PushPreviewResponse.serializer()))

    /** `GET /api/tasks/{id}/moves` (AC-38); [taskId] stays one path segment. */
    suspend fun taskMoves(taskId: String): ApiResult<MovesResponse> =
        call(
            HttpMethod.Get,
            Routes.TASK_MOVES.replace("{id}", taskId.encodeURLPathPart()),
            read = parse(MovesResponse.serializer()),
        )

    private suspend fun <T> call(
        method: HttpMethod,
        path: String,
        withSession: Boolean = true,
        read: BodyReader<T>,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): ApiResult<T> {
        val token = if (withSession) tokenStore.get() else null
        val result =
            if (withSession && token == null) ApiResult.Unauthorized else send(method, path, token, read, configure)
        if (result == ApiResult.Unauthorized && path.startsWith(API_PREFIX)) unauthorizedListener?.invoke(token)
        return result
    }

    /** Sends one request, with [token] as the bearer header when there is one. */
    private suspend fun <T> send(
        method: HttpMethod,
        path: String,
        token: String?,
        read: BodyReader<T>,
        configure: HttpRequestBuilder.() -> Unit,
    ): ApiResult<T> =
        try {
            val response =
                client.request {
                    this.method = method
                    url(base + path)
                    if (token != null) bearerAuth(token)
                    configure()
                }
            answer(response, read)
        } catch (e: CancellationException) {
            throw e
        } catch (_: HttpRequestTimeoutException) {
            ApiResult.NetworkError
        } catch (_: IOException) {
            ApiResult.NetworkError
        }
}
