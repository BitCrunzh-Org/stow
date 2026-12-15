package app.stow.client.sync

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActionsRequest
import app.stow.api.ActionsResponse
import app.stow.api.RejectReason
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.client.auth.FakeTokenStore
import app.stow.client.net.BASE_URL
import app.stow.client.net.SESSION_TOKEN
import app.stow.client.net.StowApi
import app.stow.client.net.respondJson
import app.stow.client.store.LocalStore
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.io.IOException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/** Monday 14 December 2026, 10:00 in Copenhagen: virtual time 0 of every sync test. */
val SYNC_START: Instant = Instant.parse("2026-12-14T09:00:00Z")

/**
 * A clock that reads the test scheduler's virtual time, so the engine's
 * waiting (`delay`) and the queue's holds move together and no test sleeps.
 */
class SchedulerClock(
    private val scheduler: TestCoroutineScheduler,
    private val start: Instant = SYNC_START,
) : Clock {
    override fun now(): Instant = start + scheduler.currentTime.milliseconds
}

/** How the fake server answers one `POST /api/actions`, given the actions in it. */
typealias Reply = suspend MockRequestHandleScope.(List<Action>) -> HttpResponseData

/** Every action applied. */
val applyAll: Reply = { actions -> respondResults(actions.map { ActionResult.Applied(it.clientActionId) }) }

/** Every action applied except those in [rejected], which get their reason. */
fun rejecting(rejected: Map<String, RejectReason>): Reply =
    { actions ->
        respondResults(
            actions.map { action ->
                val reason = rejected[action.clientActionId]
                val id = action.clientActionId
                if (reason == null) ActionResult.Applied(id) else ActionResult.Rejected(id, reason)
            },
        )
    }

/** Answers [status] with the server's usual `{"result": ...}` body. */
fun status(
    status: HttpStatusCode,
    result: String = "error",
): Reply = { respondJson(status, """{"result":"$result"}""") }

/** The connection drops before an answer arrives. */
val connectionLost: Reply = { throw IOException("connection reset") }

/** The server never answers; the client's request timeout ends the call. */
val neverAnswers: Reply = { awaitCancellation() }

/** Waits for [gate] and then applies every action. */
fun applyAllAfter(gate: CompletableDeferred<Unit>): Reply =
    { actions ->
        gate.await()
        applyAll(actions)
    }

/** 413 for a batch of more than [limit] actions, else every action applied. */
fun tooLargeAbove(limit: Int): Reply =
    { actions ->
        if (actions.size > limit) status(HttpStatusCode.PayloadTooLarge, "too_large")(actions) else applyAll(actions)
    }

/** 413 for every batch that holds the action [id], even when it is the only action; else every action applied. */
fun tooLargeWhenHolding(id: String): Reply =
    { actions ->
        if (actions.any { it.clientActionId == id }) {
            status(HttpStatusCode.PayloadTooLarge, "too_large")(actions)
        } else {
            applyAll(actions)
        }
    }

/** A 200 whose results are [results] of the actions sent, whatever they are (fewer, or other ids). */
fun answering(results: (List<Action>) -> List<ActionResult>): Reply = { actions -> respondResults(results(actions)) }

private fun MockRequestHandleScope.respondResults(results: List<ActionResult>): HttpResponseData =
    respondJson(HttpStatusCode.OK, StowJson.encodeToString(ActionsResponse.serializer(), ActionsResponse(results)))

/** One `POST /api/actions` the phone made, at virtual time [atMillis]. */
class SentBatch(
    val atMillis: Long,
    val actions: List<Action>,
) {
    val ids: List<String> get() = actions.map { it.clientActionId }
}

/**
 * A fake Stow server for the sync engine (plan 003 "Test strategy"): it runs
 * on the test scheduler, records every batch of actions with the virtual time
 * it arrived, and answers with the scripted [replies] in turn, then with
 * [otherwise]. Any other route is recorded in [otherRequests] and answered 404.
 */
class FakeActionsServer(
    private val scheduler: TestCoroutineScheduler,
) {
    val batches = mutableListOf<SentBatch>()
    val otherRequests = mutableListOf<String>()
    private val replies = ArrayDeque<Reply>()
    var otherwise: Reply = applyAll

    /** The next requests get [next] in order; after them, [otherwise]. */
    fun thenReply(vararg next: Reply) {
        replies.addAll(next)
    }

    /** Every action id the server has seen, in the order it saw them, repeats included. */
    val sentIds: List<String> get() = batches.flatMap { it.ids }

    val engine =
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = StandardTestDispatcher(scheduler)
                addHandler { request ->
                    if (request.method == HttpMethod.Post && request.url.encodedPath == Routes.ACTIONS) {
                        val body = request.body.toByteArray().decodeToString()
                        val actions = StowJson.decodeFromString(ActionsRequest.serializer(), body).actions
                        batches += SentBatch(scheduler.currentTime, actions)
                        val reply = replies.removeFirstOrNull() ?: otherwise
                        reply(actions)
                    } else {
                        otherRequests += "${request.method.value} ${request.url.encodedPath}"
                        respondJson(HttpStatusCode.NotFound, """{"result":"not_found"}""")
                    }
                }
            },
        )
}

/**
 * The phone side of one sync test: the store, the action queue on the
 * virtual clock, the API client against [server] and the engine under test.
 */
class Phone(
    val store: LocalStore,
    val server: FakeActionsServer,
    scheduler: TestCoroutineScheduler,
) {
    val clock = SchedulerClock(scheduler)
    val queue = ActionQueue(store, clock)
    val api = StowApi(baseUrl = BASE_URL, tokenStore = FakeTokenStore(SESSION_TOKEN), engine = server.engine)
    val engine = SyncEngine(store = store, queue = queue, api = api, clock = clock)

    /** The unsent actions' ids, in queue order. */
    suspend fun queuedIds(): List<String> = store.pendingActions().map { it.action.clientActionId }
}

/**
 * A [LocalStore] that, once [holdNextDelete] is called, stops the next
 * `deletePending` until the returned gate is opened. Used to stop Undo
 * half-way: after it has read the queue and before it has deleted the action.
 */
class GatedDeleteStore(
    private val inner: LocalStore,
) : LocalStore by inner {
    private var gate: CompletableDeferred<Unit>? = null

    fun holdNextDelete(): CompletableDeferred<Unit> = CompletableDeferred<Unit>().also { gate = it }

    override suspend fun deletePending(clientActionId: String) {
        val waitFor = gate
        gate = null
        waitFor?.await()
        inner.deletePending(clientActionId)
    }
}
