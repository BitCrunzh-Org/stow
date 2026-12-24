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
import app.stow.api.helper.AnswerProposalRequest
import app.stow.api.helper.AskFirstRequest
import app.stow.api.helper.HelperActivityResponse
import app.stow.api.helper.HelperProposalsResponse
import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.InvitationResponse
import app.stow.api.helper.InviteHelperRequest
import app.stow.api.helper.PauseRequest
import app.stow.api.helper.PermissionsRequest
import app.stow.api.helper.SentAlertsResponse
import app.stow.api.helper.SettleRequest
import app.stow.api.helper.SetupRequest
import app.stow.client.auth.TokenStore
import app.stow.client.helpers.SeenByHelperState
import app.stow.client.helpers.readPausedPreview
import app.stow.client.helpers.readPreview
import app.stow.domain.helper.Permission
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.parameter
import io.ktor.http.HttpMethod
import io.ktor.http.encodeURLPathPart
import kotlinx.datetime.LocalDate

/** The routes that need a session; a 401 on one ends it (AC-9). */
internal const val API_PREFIX = "/api/"

/**
 * The Stow server's HTTP API, one suspend function per route the app uses
 * (plan 003 `net/StowApi.kt`). Every call gives an [ApiResult] instead of
 * throwing. The session token is read from the token store on every call and
 * sent only as a bearer header. No logging plugin is installed: the client
 * logs no bodies or headers (AC-45).
 */
@Suppress("TooManyFunctions") // one function per route, by design
class StowApi private constructor(
    private val base: String,
    private val client: HttpClient,
    private val readToken: suspend () -> String?,
) : AutoCloseable {
    /** @param baseUrl the configured Stow server from the app shell, such as `https://stow.example.org`. */
    constructor(
        baseUrl: String,
        tokenStore: TokenStore,
        engine: HttpClientEngine,
        requestTimeoutMillis: Long = REQUEST_TIMEOUT_MILLIS,
    ) : this(baseUrl.trimEnd('/'), stowHttpClient(engine, requestTimeoutMillis), tokenStore::get)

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

    /**
     * This api, but always with the session token [token], whoever has signed in since. It uses the same HTTP client,
     * which is closed here and not there.
     */
    internal fun withToken(token: String?): StowApi =
        StowApi(base, client) { token }.also { it.unauthorizedListener = unauthorizedListener }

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

    /** `GET /api/helpers` (slice 005 AC-6, AC-8): the user's open invitation and their helper. */
    suspend fun helpers(): ApiResult<HelpersResponse> {
        val read = parse(HelpersResponse.serializer())
        return call(HttpMethod.Get, Routes.HELPERS, read = read)
    }

    /** `POST /api/helpers/invitation` (slice 005 AC-6): offers [permissions], in place of any open invitation. */
    suspend fun inviteHelper(permissions: Set<Permission>): ApiResult<InvitationResponse> =
        call(HttpMethod.Post, Routes.HELPERS_INVITATION, read = parse(InvitationResponse.serializer())) {
            jsonBody(InviteHelperRequest(permissions.sorted()))
        }

    /** `DELETE /api/helpers/invitation` (slice 005 AC-6); also Ok when there is none. */
    suspend fun cancelInvitation(): ApiResult<Unit> = call(HttpMethod.Delete, Routes.HELPERS_INVITATION, read = noBody)

    /** `PATCH /api/helpers/connection` (slice 005 AC-11): [permissions] are all the helper has from now on. */
    suspend fun changeHelper(permissions: Set<Permission>): ApiResult<HelpersResponse> =
        call(HttpMethod.Patch, Routes.HELPERS_CONNECTION, read = parse(HelpersResponse.serializer())) {
            jsonBody(PermissionsRequest(permissions.sorted()))
        }

    /**
     * `POST /api/helpers/requests/{id}` (slice 005 AC-8, AC-11): approves the helper's request [id], so that they
     * have [permissions], or declines it with null.
     */
    suspend fun settleRequest(
        id: Long,
        permissions: Set<Permission>?,
    ): ApiResult<HelpersResponse> =
        call(
            HttpMethod.Post,
            Routes.HELPERS_REQUEST.replace("{id}", id.toString()),
            read = parse(HelpersResponse.serializer()),
        ) {
            jsonBody(SettleRequest(approve = permissions != null, permissions = permissions?.sorted()))
        }

    /** `POST /api/helpers/setup` (slice 005 AC-14): gives the helper setup rights for 24 hours, or ends them. */
    suspend fun setupHelper(active: Boolean): ApiResult<HelpersResponse> =
        call(HttpMethod.Post, Routes.HELPERS_SETUP, read = parse(HelpersResponse.serializer())) {
            jsonBody(SetupRequest(active))
        }

    /** `POST /api/helpers/pause` (slice 005 AC-15): pauses the helper until the day [until] begins; null resumes. */
    suspend fun pauseHelper(until: LocalDate?): ApiResult<HelpersResponse> =
        call(HttpMethod.Post, Routes.HELPERS_PAUSE, read = parse(HelpersResponse.serializer())) {
            jsonBody(PauseRequest(until))
        }

    /** `POST /api/helpers/ask-first` (slice 005 AC-13): whether each task the helper adds waits for the user. */
    suspend fun askFirst(active: Boolean): ApiResult<HelpersResponse> =
        call(HttpMethod.Post, Routes.HELPERS_ASK_FIRST, read = parse(HelpersResponse.serializer())) {
            jsonBody(AskFirstRequest(active))
        }

    /** `GET /api/helpers/proposals` (slice 005 AC-13): the tasks that wait for the user, oldest first. */
    suspend fun proposals(): ApiResult<HelperProposalsResponse> =
        call(HttpMethod.Get, Routes.HELPERS_PROPOSALS, read = parse(HelperProposalsResponse.serializer()))

    /**
     * `POST /api/helpers/proposals/{id}` (slice 005 AC-13): approves the task that waits, or declines it. Gives those
     * that wait after that; an approved one is still there when it could not be added.
     */
    suspend fun answerProposal(
        id: Long,
        approve: Boolean,
    ): ApiResult<HelperProposalsResponse> =
        call(
            HttpMethod.Post,
            Routes.HELPERS_PROPOSAL.replace("{id}", id.toString()),
            read = parse(HelperProposalsResponse.serializer()),
        ) {
            jsonBody(AnswerProposalRequest(approve))
        }

    /** `DELETE /api/helpers/connection` (slice 005 AC-16): ends the helper's access; also Ok when there is none. */
    suspend fun removeHelper(): ApiResult<Unit> = call(HttpMethod.Delete, Routes.HELPERS_CONNECTION, read = noBody)

    /** `DELETE /api/helpers/connection?ended={id}` (slice 005 AC-16): the user has seen the note [noteId]. */
    suspend fun confirmEnded(noteId: Long): ApiResult<Unit> =
        call(HttpMethod.Delete, Routes.HELPERS_CONNECTION, read = noBody) { parameter("ended", noteId) }

    /** `GET /api/helpers/activity` (slice 005 AC-40): what helpers changed, the newest, or those before [before]. */
    suspend fun helperActivity(before: Long?): ApiResult<HelperActivityResponse> =
        call(HttpMethod.Get, Routes.HELPERS_ACTIVITY, read = parse(HelperActivityResponse.serializer())) {
            if (before != null) parameter("before", before)
        }

    /** `GET /api/helpers/alerts` (slice 005 AC-40): the alerts helpers were sent, as [helperActivity]. */
    suspend fun sentAlerts(before: Long?): ApiResult<SentAlertsResponse> =
        call(HttpMethod.Get, Routes.HELPERS_ALERTS, read = parse(SentAlertsResponse.serializer())) {
            if (before != null) parameter("before", before)
        }

    /** `GET /api/helpers/preview` (slice 005 AC-12): what the helper gets of the plan now, or that they are paused. */
    internal suspend fun helperPreview(): ApiResult<SeenByHelperState> =
        withTokenFor(Routes.HELPERS_PREVIEW) { token ->
            client.send(HttpMethod.Get, base + Routes.HELPERS_PREVIEW, ::readPreview, ::readPausedPreview) {
                if (token != null) bearerAuth(token)
            }
        }

    private suspend fun <T> call(
        method: HttpMethod,
        path: String,
        withSession: Boolean = true,
        read: BodyReader<T>,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): ApiResult<T> = withTokenFor(path, withSession) { token -> send(method, path, token, read, configure) }

    /** Gives [request] the session token, null only without a session, and tells when the answer is unauthorized. */
    private suspend fun <T> withTokenFor(
        path: String,
        withSession: Boolean = true,
        request: suspend (token: String?) -> ApiResult<T>,
    ): ApiResult<T> {
        val token = if (withSession) readToken() else null
        val result = if (withSession && token == null) ApiResult.Unauthorized else request(token)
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
        client.send(method, base + path, read) {
            if (token != null) bearerAuth(token)
            configure()
        }
}
