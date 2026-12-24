package app.stow.client.net

import app.stow.api.Action
import app.stow.client.auth.FakeTokenStore
import app.stow.client.auth.TokenStore
import app.stow.domain.helper.PermissionPreset
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.http.headersOf
import kotlinx.datetime.LocalDate

const val BASE_URL = "https://stow.example.org"
const val SESSION_TOKEN = "session-token-one"

/** One request the client made, as the fake server saw it. */
class Recorded(
    val method: HttpMethod,
    val url: Url,
    val headers: Headers,
    val contentType: ContentType?,
    val body: String,
)

/**
 * A fake Stow server on Ktor's `MockEngine` (plan 003 "Test strategy"): it
 * records every request and answers with [answer], which a test sets.
 */
class ScriptedServer {
    val requests = mutableListOf<Recorded>()

    var answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData = {
        respondJson(HttpStatusCode.OK, "{}")
    }

    val engine =
        MockEngine { request ->
            requests +=
                Recorded(
                    method = request.method,
                    url = request.url,
                    headers = request.headers,
                    contentType = request.body.contentType,
                    body = request.body.toByteArray().decodeToString(),
                )
            answer(request)
        }

    /** Every call answers [status] with [body] as JSON. */
    fun answerAll(
        status: HttpStatusCode,
        body: String,
    ) {
        answer = { respondJson(status, body) }
    }

    /** Every call fails before an answer arrives, as a dropped connection or a timeout does. */
    fun failAll(error: Throwable) {
        answer = { throw error }
    }

    val last: Recorded get() = requests.last()
}

fun MockRequestHandleScope.respondJson(
    status: HttpStatusCode,
    body: String,
): HttpResponseData = respond(body, status, headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()))

fun stowApi(
    server: ScriptedServer,
    tokens: TokenStore = FakeTokenStore(SESSION_TOKEN),
    baseUrl: String = BASE_URL,
    requestTimeoutMillis: Long = 30_000L,
): StowApi =
    StowApi(
        baseUrl = baseUrl,
        tokenStore = tokens,
        engine = server.engine,
        requestTimeoutMillis = requestTimeoutMillis,
    )

val TODAY = LocalDate(2026, 12, 12)

val someActions: List<Action> =
    listOf(
        Action.MarkDone(clientActionId = "action-1", taskId = "task-1", repeatDate = TODAY),
        Action.PushRestOfToday(clientActionId = "action-2", date = TODAY),
        Action.MarkSkipped(clientActionId = "action-3", taskId = "task-2", repeatDate = TODAY),
    )

/** One call the app makes, named for failure messages. */
class RouteCall(
    val name: String,
    val call: suspend (StowApi) -> ApiResult<*>,
)

/** The `/api` routes the app uses; each needs the session token. */
val apiRoutes: List<RouteCall> =
    listOf(
        RouteCall("GET /api/me") { it.me() },
        RouteCall("PATCH /api/me") { it.changeNickname("Kim") },
        RouteCall("POST /api/actions") { it.sendActions(someActions) },
        RouteCall("GET /api/changes") { it.changes(since = null) },
        RouteCall("GET /api/changes?since=42") { it.changes(since = 42L) },
        RouteCall("GET /api/push-preview") { it.pushPreview() },
        RouteCall("GET /api/tasks/task-1/moves") { it.taskMoves("task-1") },
        RouteCall("GET /api/helpers") { it.helpers() },
        RouteCall("POST /api/helpers/invitation") { it.inviteHelper(PermissionPreset.SUPPORT.permissions) },
        RouteCall("PATCH /api/helpers/connection") { it.changeHelper(PermissionPreset.SUPPORT.permissions) },
        RouteCall("POST /api/helpers/requests/5") { it.settleRequest(5, permissions = null) },
        RouteCall("POST /api/helpers/setup") { it.setupHelper(active = true) },
        RouteCall("POST /api/helpers/pause") { it.pauseHelper(until = null) },
    )

/** The sign-in routes, which need no session. */
val signInRoutes: List<RouteCall> =
    listOf(
        RouteCall("POST /auth/link") { it.requestLink("kim@example.org") },
        RouteCall("POST /auth/session") { it.redeem(token = "link-token", nickname = null) },
    )

val signOutRoute = RouteCall("POST /auth/sign-out") { it.signOut() }

/** Beside [apiRoutes], as their answers have no body to read. */
val deleteRoutes: List<RouteCall> =
    listOf(
        RouteCall("DELETE /api/helpers/invitation") { it.cancelInvitation() },
        RouteCall("DELETE /api/helpers/connection") { it.removeHelper() },
        RouteCall("DELETE /api/helpers/connection?ended=31") { it.confirmEnded(noteId = 31) },
    )

val allRoutes: List<RouteCall> = signInRoutes + signOutRoute + apiRoutes + deleteRoutes
