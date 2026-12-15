package app.stow.client.auth

import app.stow.api.AccountDto
import app.stow.api.Action
import app.stow.api.RejectReason
import app.stow.api.ResultResponse
import app.stow.api.SessionRequest
import app.stow.api.SessionResponse
import app.stow.api.StowJson
import app.stow.client.net.Recorded
import app.stow.client.net.ScriptedServer
import app.stow.client.net.respondJson
import app.stow.client.net.stowApi
import app.stow.client.store.ActionKind
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures
import io.ktor.http.HttpStatusCode
import kotlinx.io.IOException

/** The token in Kim's sign-in link (43 base64url characters, as the server writes them). */
const val LINK_TOKEN = "AbCdEfGhIjKlMnOpQrStUvWxYz0123456789-_AbCdE"

/** The session token the server gives for [LINK_TOKEN]. */
const val NEW_SESSION = "session-token-new"

val KIM = AccountDto(email = "kim@example.org", nickname = "Kim")
val ALEX = AccountDto(email = "alex@example.org", nickname = "Alex")

/**
 * A fake Stow server for the session tests: each path answers with the
 * replies queued for it in turn, and keeps giving the last one. A path with
 * no replies answers `404 not_found`. With [offline] every call fails before
 * an answer arrives.
 */
class SessionServer {
    val scripted = ScriptedServer()
    private val replies = mutableMapOf<String, ArrayDeque<Pair<HttpStatusCode, String>>>()
    var offline = false

    init {
        scripted.answer = { request ->
            if (offline) throw IOException("no network")
            val queue = replies[request.url.encodedPath]
            val reply =
                when {
                    queue == null || queue.isEmpty() -> HttpStatusCode.NotFound to resultBody(ResultResponse.NOT_FOUND)
                    queue.size > 1 -> queue.removeFirst()
                    else -> queue.first()
                }
            respondJson(reply.first, reply.second)
        }
    }

    /** Queues [status] with [body] as the next answer on [path]. */
    fun reply(
        path: String,
        status: HttpStatusCode,
        body: String,
    ) {
        replies.getOrPut(path) { ArrayDeque() }.addLast(status to body)
    }

    /** Every request to [path], in order. */
    fun requestsTo(path: String): List<Recorded> = scripted.requests.filter { it.url.encodedPath == path }
}

/** The server's usual fixed error body. */
fun resultBody(value: String): String = StowJson.encodeToString(ResultResponse(value))

/** The body of a successful `POST /auth/session` for [account]. */
fun sessionBody(
    account: AccountDto,
    token: String = NEW_SESSION,
): String = StowJson.encodeToString(SessionResponse.serializer(), SessionResponse(token, account))

fun accountBody(account: AccountDto): String = StowJson.encodeToString(AccountDto.serializer(), account)

/** The `POST /auth/session` body the phone sent. */
fun Recorded.sessionRequest(): SessionRequest = StowJson.decodeFromString(SessionRequest.serializer(), body)

/**
 * The phone side of one session test: [store], a token store holding
 * [storedToken], the API client against [server] and the manager under test.
 */
class SignInPhone(
    val store: LocalStore,
    storedToken: String? = null,
) {
    val server = SessionServer()
    val tokens = FakeTokenStore(storedToken)
    val api = stowApi(server.scripted, tokens)
    val session = SessionManager(api = api, tokens = tokens, store = store)
}

/** One unsent action on Kim's phone. */
val kimsUnsentDone = Action.MarkDone("kim-action-1", "task-laundry", StoreFixtures.MONDAY)

/** Kim's phone after using the app: Monday's plan, one unsent Done and one notice, signed in as Kim. */
suspend fun LocalStore.holdKimsPlan() {
    applyFeed(StoreFixtures.mondaySnapshot, FeedKind.SNAPSHOT, StoreFixtures.FIRST_PULL)
    setAccountEmail(KIM.email)
    addPending(kimsUnsentDone, notBefore = StoreFixtures.FIRST_PULL)
    addNotice(RejectReason.ANCHORED, ActionKind.MOVE_BY_HAND, "task-dentist", "Tandlæge")
}
