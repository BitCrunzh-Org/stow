package app.stow.client.helpers

import app.stow.api.AccountDto
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.AskFirstRequest
import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.InvitationResponse
import app.stow.api.helper.InviteHelperRequest
import app.stow.api.helper.OpenInvitationDto
import app.stow.api.helper.PauseRequest
import app.stow.api.helper.PermissionRequestDto
import app.stow.api.helper.PermissionsRequest
import app.stow.api.helper.SettleRequest
import app.stow.api.helper.SetupRequest
import app.stow.client.auth.FakeTokenStore
import app.stow.client.auth.KIM
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.SessionManager
import app.stow.client.auth.TokenStore
import app.stow.client.auth.resultBody
import app.stow.client.auth.sessionBody
import app.stow.client.net.BASE_URL
import app.stow.client.net.SESSION_TOKEN
import app.stow.client.net.StowApi
import app.stow.client.net.respondJson
import app.stow.client.store.LocalStore
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.client.sync.SYNC_START
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalDate
import kotlinx.io.IOException
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.Instant

val SUPPORT: Set<Permission> = PermissionPreset.SUPPORT.permissions
val CO_PLANNER: Set<Permission> = PermissionPreset.CO_PLANNER.permissions
val NOBODY = HelpersResponse(invitation = null, helper = null)

/** Bo helps Kim, or waits for Kim to answer request [asks]. */
fun bo(
    permissions: Set<Permission> = SUPPORT,
    waiting: Boolean = false,
    asks: Pair<Long, Set<Permission>>? = null,
) = HelpersResponse(
    invitation = null,
    helper =
        ConnectedHelperDto(
            nickname = "Bo",
            waiting = waiting,
            permissions = permissions.sorted(),
            request = asks?.let { (id, wanted) -> PermissionRequestDto(id, wanted.sorted()) },
        ),
)

/** The day it is for Kim, and when setup rights given now end. */
val HELPERS_TODAY = LocalDate(2026, 12, 14)
val SETUP_END: Instant = SYNC_START + 24.hours

/** Another helper, Eva, has left. */
val EVA_LEFT = EndedConnectionDto(31, "Eva")

/** The answer to invitation [number]; the time it ends has nanoseconds, as the server's clock gives them. */
fun linkOf(number: Int) = "$BASE_URL/helper#invitation=ToKeN-$number"

fun codeOf(number: Int) = "04821$number"

fun endOf(number: Int): Instant = SYNC_START + 48.hours + number.minutes + 123_456_789.nanoseconds

/** [this] as the server's database keeps it, in whole microseconds, so as `GET /api/helpers` gives it. */
private fun Instant.stored() = Instant.fromEpochSeconds(epochSeconds, nanosecondsOfSecond / 1_000 * 1_000)

/** A fake Stow server on the test scheduler, whose `/api/helpers` answers as `UserHelperRoutes` does. */
class FakeHelpersServer(
    scheduler: TestCoroutineScheduler,
) {
    var overview = NOBODY
    var account = KIM
    var offline = false

    /** `GET` gets no answer while other requests do. */
    var readsFail = false
    var unauthorized = false

    /** The next request is carried out, but its answer never arrives. */
    var loseAnswer = false

    /** A request under `/api/helpers` is carried out at once and answered when the gate opens. */
    var gate: CompletableDeferred<Unit>? = null

    val proposals = FakeProposals()
    val lists = FakeHelperLists()
    val preview = FakePreview()

    /** The paths asked for with `GET`. */
    val reads = mutableListOf<String>()

    /** Every request but `GET`, as `POST /api/helpers/invitation`, and the session token each came with. */
    val sent = mutableListOf<String>()
    val sentWith = mutableListOf<String?>()
    private var invitations = 0

    val engine =
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(scheduler)
                addHandler { request ->
                    if (offline || (readsFail && request.method == HttpMethod.Get)) throw IOException("no network")
                    val (status, body) = answer(request)
                    respondJson(status, body)
                }
            },
        )

    private suspend fun answer(request: HttpRequestData): Pair<HttpStatusCode, String> {
        val path = request.url.encodedPath
        return when {
            path == Routes.AUTH_SESSION -> {
                HttpStatusCode.OK to sessionBody(account, tokenOf(account))
            }

            path == Routes.AUTH_SIGN_OUT -> {
                HttpStatusCode.NoContent to ""
            }

            unauthorized || request.headers[HttpHeaders.Authorization] == null -> {
                HttpStatusCode.Unauthorized to
                    resultBody(ResultResponse.UNAUTHORIZED)
            }

            else -> {
                helpers(request, path)
            }
        }
    }

    private suspend fun helpers(
        request: HttpRequestData,
        path: String,
    ): Pair<HttpStatusCode, String> {
        if (request.method == HttpMethod.Get) {
            reads += path
        } else {
            sent += "${request.method.value} ${request.url.encodedPathAndQuery}"
            sentWith += request.headers[HttpHeaders.Authorization]?.removePrefix("Bearer ")
        }
        val body = request.body.toByteArray().decodeToString()
        val answer =
            when (request.method to path) {
                HttpMethod.Get to Routes.HELPERS -> now()
                HttpMethod.Post to Routes.HELPERS_INVITATION -> invite(StowJson.decodeFromString(body))
                HttpMethod.Delete to Routes.HELPERS_INVITATION -> cancel()
                HttpMethod.Patch to Routes.HELPERS_CONNECTION -> change(StowJson.decodeFromString(body))
                HttpMethod.Delete to Routes.HELPERS_CONNECTION -> end(request.url.parameters["ended"])
                HttpMethod.Post to Routes.HELPERS_SETUP -> setup(StowJson.decodeFromString(body))
                HttpMethod.Post to Routes.HELPERS_PAUSE -> pause(StowJson.decodeFromString(body))
                HttpMethod.Post to Routes.HELPERS_ASK_FIRST -> askFirst(StowJson.decodeFromString(body))
                HttpMethod.Get to Routes.HELPERS_PROPOSALS -> proposals.now()
                HttpMethod.Get to lists.pathOf(path) -> lists.answer(request)
                else -> previewOrAnswer(request, path, body)
            }
        gate?.await()
        if (loseAnswer) {
            loseAnswer = false
            throw IOException("the answer is lost")
        }
        return answer
    }

    /** What the helper sees, or the user's answer to a proposal or to the helper's request. */
    private fun previewOrAnswer(
        request: HttpRequestData,
        path: String,
        body: String,
    ) = when {
        path == Routes.HELPERS_PREVIEW -> preview.answer(request)
        proposals.pathOf(path) != null -> proposals.answer(path, StowJson.decodeFromString(body))
        else -> settle(path, StowJson.decodeFromString(body))
    }

    private fun now() = HttpStatusCode.OK to StowJson.encodeToString(overview)

    private fun refused(result: String) = HttpStatusCode.Conflict to resultBody(result)

    /** The real server answers 400 to a list without it, and the app must never send one. */
    private fun List<Permission>.checked() = sorted().also { check(Permission.SEE_PLAN in it) { "no See the plan" } }

    private fun invite(request: InviteHelperRequest): Pair<HttpStatusCode, String> {
        if (overview.helper != null) return refused(ResultResponse.USER_HAS_HELPER)
        val offered = (request.permissions ?: SUPPORT.toList()).checked()
        val number = ++invitations
        overview = overview.copy(invitation = OpenInvitationDto(offered, endOf(number).stored()))
        val made = InvitationResponse(linkOf(number), codeOf(number), endOf(number))
        return HttpStatusCode.OK to StowJson.encodeToString(made)
    }

    private fun cancel(): Pair<HttpStatusCode, String> {
        overview = overview.copy(invitation = null)
        return HttpStatusCode.NoContent to ""
    }

    private fun change(request: PermissionsRequest): Pair<HttpStatusCode, String> {
        val helper = overview.helper?.takeIf { !it.waiting } ?: return refused(ResultResponse.NOT_CONNECTED)
        overview = overview.copy(helper = helper.copy(permissions = request.permissions.checked()))
        return now()
    }

    private fun setup(request: SetupRequest): Pair<HttpStatusCode, String> {
        val helper = overview.helper?.takeIf { !it.waiting } ?: return refused(ResultResponse.NOT_CONNECTED)
        overview = overview.copy(helper = helper.copy(setupUntil = SETUP_END.takeIf { request.active }))
        return now()
    }

    private fun pause(request: PauseRequest): Pair<HttpStatusCode, String> {
        val helper = overview.helper?.takeIf { !it.waiting } ?: return refused(ResultResponse.NOT_CONNECTED)
        val until = request.until
        val isPossible = until == null || until > HELPERS_TODAY
        if (isPossible) overview = overview.copy(helper = helper.copy(pausedUntil = until))
        return if (isPossible) now() else HttpStatusCode.BadRequest to resultBody(ResultResponse.INVALID_REQUEST)
    }

    private fun askFirst(request: AskFirstRequest): Pair<HttpStatusCode, String> {
        val helper = overview.helper?.takeIf { !it.waiting } ?: return refused(ResultResponse.NOT_CONNECTED)
        overview = overview.copy(helper = helper.copy(askFirst = request.active))
        return now()
    }

    /** With the id of a note it only confirms that one; without, it ends the connection, also a waiting one. */
    private fun end(noteId: String?): Pair<HttpStatusCode, String> {
        if (noteId == null) proposals.waiting = emptyList()
        overview =
            if (noteId == null) {
                overview.copy(helper = null)
            } else {
                overview.copy(ended = overview.ended.filter { it.id != noteId.toLong() })
            }
        return HttpStatusCode.NoContent to ""
    }

    /** Declined, a waiting helper gets what the user offered and any other keeps what they have. */
    private fun settle(
        path: String,
        request: SettleRequest,
    ): Pair<HttpStatusCode, String> {
        check(request.approve == (request.permissions != null)) { "approving names the permissions, declining none" }
        val helper = overview.helper?.takeIf { path == "${Routes.HELPERS}/requests/${it.request?.id}" }
        if (helper == null) return HttpStatusCode.NotFound to resultBody(ResultResponse.NOT_FOUND)
        val permissions = request.permissions?.checked() ?: helper.permissions
        overview = overview.copy(helper = helper.copy(waiting = false, permissions = permissions, request = null))
        return now()
    }
}

/** The token a sign-in as [account] gives; the phone starts with [SESSION_TOKEN]. */
fun tokenOf(account: AccountDto) = "session of ${account.email}"

/** Runs [beforeGet] once, after the next caller has asked for the token and before it is read. */
class InterruptedTokenStore(
    private val tokens: TokenStore,
) : TokenStore by tokens {
    var beforeGet: (() -> Unit)? = null

    override suspend fun get(): String? {
        beforeGet?.also { beforeGet = null }?.invoke()
        return tokens.get()
    }
}

/** Kim's phone, signed in, in front of [server]. */
class HelpersPhone(
    val test: TestScope,
    store: LocalStore,
) {
    val server = FakeHelpersServer(test.testScheduler)
    private val tokens = InterruptedTokenStore(FakeTokenStore(SESSION_TOKEN))
    private val api = StowApi(BASE_URL, tokens, server.engine)
    val session = SessionManager(api, tokens, store)
    val helpers = startHelpers()
    val state get() = helpers.state.value

    /** The logic as a start of the app makes it, with nothing kept from the last one. */
    fun startHelpers() = Helpers(api, session).also { it.start(test.backgroundScope) }

    /** The page is opened, or the app comes back to it, with [overview] on the server. */
    suspend fun open(overview: HelpersResponse = server.overview) {
        server.overview = overview
        helpers.load()
    }

    /**
     * [account] signs in while the next request is about to read the token. The sign-in may have to wait until the
     * token is read, so it is not waited for.
     */
    fun signInBeforeTokenIsRead(account: AccountDto) {
        server.account = account
        tokens.beforeGet = {
            test.launch { session.redeem(LINK_TOKEN) }
            test.runCurrent()
        }
    }

    /** Runs [taps] one after another while the server is slow to answer the first. */
    fun whileSlow(vararg taps: suspend () -> Unit) {
        val slow = CompletableDeferred<Unit>().also { server.gate = it }
        taps.forEach { tap ->
            test.launch { tap() }
            test.runCurrent()
        }
        slow.complete(Unit)
        test.runCurrent()
        server.gate = null
    }
}

fun helpersTest(body: suspend HelpersPhone.() -> Unit) =
    storeTest { harness ->
        val phone = HelpersPhone(this, harness.openStore())
        phone.session.restore()
        runCurrent()
        phone.body()
    }
