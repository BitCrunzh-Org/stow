package app.stow.client.helper

import app.stow.api.Action
import app.stow.api.ActionResult
import app.stow.api.ActionsRequest
import app.stow.api.ActionsResponse
import app.stow.api.RejectReason
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.AlertSettingsDto
import app.stow.api.helper.AnswerOfferRequest
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HandledTaskDto
import app.stow.api.helper.HelperProposalDto
import app.stow.api.helper.HelperPushPreview
import app.stow.api.helper.OfferResponse
import app.stow.api.helper.OpenInvitationRequest
import app.stow.api.helper.PausedResponse
import app.stow.api.helper.PermissionsRequest
import app.stow.client.auth.resultBody
import app.stow.client.net.BASE_URL
import app.stow.client.net.Recorded
import app.stow.client.sync.SchedulerClock
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.io.IOException
import kotlin.time.Duration
import kotlin.time.Instant

/** The token in Sara's invitation link, and the code she gives beside it. */
const val INVITATION_TOKEN = "InViTaTiOnToKeN0123456789-_AbCdEfGhIjKlMnOp"
const val CODE = "048213"

private val NO_CONTENT = HttpStatusCode.NoContent to ""

/**
 * The routes that connect a helper, change what they ask for and end it, in front of a [FakeHelperServer]. They
 * answer as `HelperConnectionRoutes` and `EndConnectionRoute` do: a `DELETE` that names no end note ends the
 * connection, and a pause refuses everything but `DELETE`.
 */
class ConnectingServer(
    private val base: FakeHelperServer,
) {
    /** Every request but the asking for the connection and the plan. */
    val sent = mutableListOf<Recorded>()
    var pausedUntil: LocalDate? = null

    /** Refuses the code (once it is right) or the answer to the offer with this `409`. */
    var refusal: String? = null

    /** Why an action is refused, if it is. As on the real server, the result is kept under the action's id. */
    var refuseAction: (Action) -> RejectReason? = { null }
    val appliedActions = mutableListOf<Action>()

    /** The user has "Ask me first" on: what is added waits in the plan's proposals and is not applied. */
    var asksFirst = false
    private val actionResults = mutableMapOf<String, ActionResult>()

    /** What a push would do; null when the helper may not push. */
    var pushPreview: HelperPushPreview? = null

    /** Answers a request to mark something Handled with this instead, when set. */
    var refuseHandled: Pair<HttpStatusCode, String>? = null

    /** Answers a request to change the alert settings with this instead, when set. */
    var refuseAlertSettings: Pair<HttpStatusCode, String>? = null

    /** The next request is carried out, but its answer never arrives. */
    var loseAnswer = false

    /** A request in [sent], or one for the connection, is answered when its gate opens. */
    var gate: CompletableDeferred<Unit>? = null
    var connectionGate: CompletableDeferred<Unit>? = null
    private var wrongCodes = 0

    init {
        base.connecting = ::answer
    }

    inline fun <reified T> body(at: Int = sent.lastIndex): T = StowJson.decodeFromString(sent[at].body)

    private suspend fun answer(request: HttpRequestData): Pair<HttpStatusCode, String>? {
        val path = request.url.encodedPath
        val read = path == Routes.HELPER_PLAN || request.method == HttpMethod.Get
        if (!read) {
            val body = request.body.toByteArray().decodeToString()
            sent += Recorded(request.method, request.url, request.headers, request.body.contentType, body)
        }
        val result =
            when {
                request.method == HttpMethod.Delete -> end(request.url.parameters["ended"])
                pausedUntil != null -> HttpStatusCode.Forbidden to paused(checkNotNull(pausedUntil))
                else -> posted(path)
            }
        if (read) connectionGate?.takeIf { path == Routes.HELPER_CONNECTION }?.await() else gate?.await()
        if (!read && loseAnswer) {
            loseAnswer = false
            throw IOException("the answer is lost")
        }
        return result
    }

    private fun posted(path: String): Pair<HttpStatusCode, String>? =
        when (path) {
            Routes.HELPER_INVITATION -> open(body())
            Routes.HELPER_ANSWER -> connect(body())
            Routes.HELPER_REQUESTS -> ask(body())
            Routes.HELPER_ACTIONS -> act(body())
            Routes.HELPER_PUSH_PREVIEW -> preview()
            Routes.HELPER_HANDLED -> handle(body())
            Routes.HELPER_ALERT_SETTINGS -> setAlerts(body())
            Routes.HELPER_CONNECTION_SEEN -> NO_CONTENT.also { seen(body()) }
            else -> null
        }

    private fun open(request: OpenInvitationRequest): Pair<HttpStatusCode, String> {
        val valid = request.token == INVITATION_TOKEN && wrongCodes < 5 && !isConnected()
        if (valid && request.code != CODE) wrongCodes++
        return when {
            !valid || wrongCodes == 5 -> notValid()
            request.code != CODE -> HttpStatusCode.BadRequest to resultBody(ResultResponse.WRONG_CODE)
            else -> refused() ?: (HttpStatusCode.OK to StowJson.encodeToString(OFFER))
        }
    }

    private fun connect(request: AnswerOfferRequest): Pair<HttpStatusCode, String> =
        refused() ?: if (request.invitationId != OFFER.invitationId || isConnected()) {
            notValid()
        } else {
            val state = if (request.permissions == null) ConnectionState.CONNECTED else ConnectionState.WAITING
            base.connection = HelperPlanFixtures.connection(state).copy(asked = request.permissions)
            connection()
        }

    private fun ask(request: PermissionsRequest): Pair<HttpStatusCode, String> {
        if (!isConnected()) return HttpStatusCode.Forbidden to resultBody(ResultResponse.NOT_CONNECTED)
        base.connection = base.connection.copy(asked = request.permissions)
        return connection()
    }

    private fun act(request: ActionsRequest): Pair<HttpStatusCode, String> {
        val results =
            request.actions.map { action ->
                val id = action.clientActionId
                actionResults.getOrPut(id) {
                    val reason = refuseAction(action)
                    when {
                        reason != null -> ActionResult.Rejected(id, reason)
                        asksFirst && action is Action.AddTask -> propose(action)
                        else -> ActionResult.Applied(id).also { appliedActions += action }
                    }
                }
            }
        return HttpStatusCode.OK to StowJson.encodeToString(ActionsResponse(results))
    }

    private fun propose(add: Action.AddTask): ActionResult {
        val task = HelperPlanFixtures.task(add.task.id).copy(title = add.task.title, addedByHelper = true)
        val waiting = base.plan.proposals
        val madeAt = Instant.parse("2026-12-14T09:00:00Z")
        base.plan = base.plan.copy(proposals = waiting + HelperProposalDto(waiting.size + 1L, madeAt, task))
        return ActionResult.Proposed(add.clientActionId)
    }

    private fun handle(request: HandledRequest): Pair<HttpStatusCode, String> {
        refuseHandled?.let { return it }
        val now = base.plan
        base.plan =
            now.copy(
                alerts = now.alerts?.filter { it.id !in request.alerts },
                waiting =
                    now.waiting?.map {
                        val marked = HandledTaskDto(it.taskId, it.repeatDate) in request.waiting
                        it.copy(handled = it.handled || marked)
                    },
                sliding = now.sliding?.filter { HandledTaskDto(it.taskId, it.repeatDate) !in request.sliding },
            )
        return NO_CONTENT
    }

    private fun setAlerts(settings: AlertSettingsDto): Pair<HttpStatusCode, String> {
        refuseAlertSettings?.let { return it }
        base.plan = base.plan.copy(alertSettings = settings)
        return NO_CONTENT
    }

    private fun preview() =
        pushPreview?.let { HttpStatusCode.OK to StowJson.encodeToString(it) }
            ?: (HttpStatusCode.Forbidden to resultBody(ResultResponse.NOT_ALLOWED))

    private fun seen(request: PermissionsRequest) {
        if (request.permissions == base.connection.permissions) base.connection = base.connection.copy(changed = null)
    }

    private fun end(note: String?): Pair<HttpStatusCode, String> {
        val ended = base.connection.ended
        base.connection =
            if (note == null) {
                HelperPlanFixtures.connection(ConnectionState.NONE).copy(permissions = emptyList(), ended = ended)
            } else {
                base.connection.copy(ended = ended.filter { it.id.toString() != note })
            }
        return NO_CONTENT
    }

    private fun isConnected() = base.connection.state != ConnectionState.NONE

    private fun connection() = HttpStatusCode.OK to StowJson.encodeToString(base.connection)

    private fun refused() = refusal?.let { HttpStatusCode.Conflict to resultBody(it) }

    private fun notValid() = HttpStatusCode.NotFound to resultBody(ResultResponse.INVALID_INVITATION)

    private fun paused(until: LocalDate) = StowJson.encodeToString(PausedResponse(PausedResponse.PAUSED, until))

    companion object {
        val OFFER = OfferResponse(7, "Sara", PermissionPreset.SUPPORT.permissions.sorted())
        val MORE: Set<Permission> = PermissionPreset.CO_PLANNER.permissions
        val ENDED = EndedConnectionDto(31, "Sara")
    }
}

/** The web app's logic as `Main.kt` puts it together, in front of the fake server. */
class ConnectingPage(
    val test: TestScope,
) {
    val base = FakeHelperServer(test.testScheduler)
    val server = ConnectingServer(base)
    private val api = HelperApi(BASE_URL, base.engine)
    val session = HelperSession(api)

    /** What the browser says to notifications. */
    val permission = MutableStateFlow(NotificationPermission.ALLOWED)
    val plan = HelperPlanHolder(api, session, SchedulerClock(test.testScheduler), permission)
    val invitation = HelperInvitation(api, session, plan)
    val connection = HelperConnection(api, session, plan)
    val sender = HelperActionSender(api, session, plan)

    fun start() {
        plan.start(test.backgroundScope)
        invitation.start(test.backgroundScope)
        test.runCurrent()
    }

    /** Opens the page as the signed-in Kim, who is in [state] with Sara. */
    suspend fun open(state: ConnectionState) {
        base.connection = HelperPlanFixtures.connection(state)
        session.restore()
        start()
    }

    fun pass(time: Duration) {
        test.advanceTimeBy(time)
        test.runCurrent()
    }
}

fun connectingPage(test: suspend ConnectingPage.() -> Unit) = runTest { ConnectingPage(this).test() }
