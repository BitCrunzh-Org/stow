package app.stow.ui.helper

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.api.helper.AnswerOfferRequest
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperConnectionResponse
import app.stow.api.helper.OfferResponse
import app.stow.api.helper.OpenInvitationRequest
import app.stow.api.helper.PausedResponse
import app.stow.api.helper.PermissionsRequest
import app.stow.client.helper.HelperActionSender
import app.stow.client.helper.HelperApi
import app.stow.client.helper.HelperConnection
import app.stow.client.helper.HelperInvitation
import app.stow.client.helper.HelperLink
import app.stow.client.helper.HelperPlanHolder
import app.stow.client.helper.HelperSession
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.OpenedLinks
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.datetime.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Instant

private typealias Answer = Pair<HttpStatusCode, String>

/** Mette's server, who is invited by or helps Sara. It keeps what it is told, as the real one does. */
internal class ConnectingServer {
    /** A request that changes something; [call] is such as `DELETE /api/helper/connection?ended=31`. */
    class Sent(
        val call: String,
        val body: String,
    )

    val sent = CopyOnWriteArrayList<Sent>()
    val lookUps = AtomicInteger()

    @Volatile var signedIn = true

    @Volatile var connection = NOBODY

    @Volatile var pausedUntil: LocalDate? = null

    /** What the right code is refused with. */
    @Volatile var refusal: String? = null

    /** Changes get no useful answer and are not carried out. */
    @Volatile var failing = false

    /** Changes are answered when it opens. */
    @Volatile var gate = CompletableDeferred(Unit)

    val engine =
        MockEngine { request ->
            val path = request.url.encodedPath
            val answer =
                if (request.method == HttpMethod.Get) {
                    read(path)
                } else {
                    val body = request.body.toByteArray().decodeToString()
                    val ended = request.url.parameters["ended"]
                    sent += Sent("${request.method.value} $path" + ended?.let { "?ended=$it" }.orEmpty(), body)
                    gate.await()
                    if (failing) HttpStatusCode.ServiceUnavailable to "" else change(path, body, ended)
                }
            respond(answer.second, answer.first, headersOf(HttpHeaders.ContentType, "application/json"))
        }

    fun changes(path: String) = sent.filter { path in it.call }

    private fun read(path: String): Answer {
        val until = pausedUntil
        return when {
            path == Routes.ME -> {
                lookUps.incrementAndGet()
                if (signedIn) ok(ME) else result(HttpStatusCode.Unauthorized, "unauthorized")
            }

            until != null -> {
                HttpStatusCode.Forbidden to
                    StowJson.encodeToString(PausedResponse(PausedResponse.PAUSED, until))
            }

            path == Routes.HELPER_CONNECTION -> {
                connectionNow()
            }

            else -> {
                ok(StowJson.encodeToString(HelperScreenFixtures.plan))
            }
        }
    }

    private fun change(
        path: String,
        body: String,
        ended: String?,
    ): Answer =
        when (path) {
            Routes.AUTH_LINK -> {
                result(HttpStatusCode.Accepted, "link_sent")
            }

            Routes.HELPER_INVITATION -> {
                offer(StowJson.decodeFromString<OpenInvitationRequest>(body).code)
            }

            Routes.HELPER_ANSWER -> {
                val asked = StowJson.decodeFromString<AnswerOfferRequest>(body).permissions
                val waits = HelperConnectionResponse(ConnectionState.WAITING, "Sara", emptyList(), asked, null)
                connection = if (asked == null) SUPPORT else waits
                connectionNow()
            }

            Routes.HELPER_REQUESTS -> {
                connection = connection.copy(asked = StowJson.decodeFromString<PermissionsRequest>(body).permissions)
                connectionNow()
            }

            Routes.HELPER_CONNECTION_SEEN -> {
                connection = connection.copy(changed = null)
                HttpStatusCode.NoContent to ""
            }

            else -> {
                pausedUntil = pausedUntil.takeIf { ended != null }
                val others = connection.ended.filter { it.id.toString() != ended }
                connection = if (ended == null) NOBODY else connection.copy(ended = others)
                HttpStatusCode.NoContent to ""
            }
        }

    private fun offer(code: String): Answer {
        val refused = refusal
        return when {
            code != CODE -> result(HttpStatusCode.BadRequest, ResultResponse.WRONG_CODE)
            refused == null -> ok(StowJson.encodeToString(OfferResponse(7, "Sara", SUPPORT.permissions)))
            refused == ResultResponse.INVALID_INVITATION -> result(HttpStatusCode.NotFound, refused)
            else -> result(HttpStatusCode.Conflict, refused)
        }
    }

    private fun connectionNow() = ok(StowJson.encodeToString(connection))

    private fun ok(json: String) = HttpStatusCode.OK to json

    private fun result(
        status: HttpStatusCode,
        code: String,
    ) = status to """{"result":"$code"}"""

    companion object {
        const val CODE = "048213"
        private const val ME = """{"email":"mette@example.org","nickname":"Mette"}"""
        val NOBODY = HelperConnectionResponse(ConnectionState.NONE, null, emptyList(), null, null)
        val SUPPORT = HelperScreenFixtures.connection.copy(permissions = PermissionPreset.SUPPORT.permissions.sorted())
    }
}

/** The web app as `Main.kt` puts it together, in front of a [ConnectingServer]. */
@OptIn(ExperimentalTestApi::class)
internal class ConnectingPage(
    val ui: ComposeUiTest,
) {
    val server = ConnectingServer()
    private val api = HelperApi("https://stow.example.org", server.engine)
    private val session = HelperSession(api)
    private val clock =
        object : Clock {
            override fun now(): Instant = HelperScreenFixtures.FETCHED
        }
    private val notifications = FakeNotifications()
    val plan = HelperPlanHolder(api, session, clock, notifications.permission)
    val invitation = HelperInvitation(api, session, plan)
    private val connection = HelperConnection(api, session, plan)
    private val sender = HelperActionSender(api, session, plan)

    fun open() =
        ui.setContent {
            val links = OpenedLinks(HelperLink::token)
            HelperApp(session, links, plan, invitation, connection, sender, notifications, clock) {
                HelperScreenFixtures.COPENHAGEN
            }
        }

    fun openInvitation() = invitation.open("InViTaTiOnToKeN")

    fun await(tag: String) = awaitThat(tag) { ui.isShown(tag) }

    fun awaitGone(tag: String) = awaitThat("no $tag") { !ui.isShown(tag) }

    fun awaitWords(
        tag: String,
        expected: String,
    ) = awaitThat("$tag: $expected") { ui.isShown(tag) && ui.says(tag).trim() == expected }

    fun awaitThat(
        what: String,
        isSo: () -> Boolean,
    ) = ui.waitUntil(what, TIMEOUT) { isSo() }

    /** Presses the control tagged [tag] twice before the server has answered, and then lets it answer. */
    fun pressTwice(tag: String) {
        server.gate = CompletableDeferred()
        ui.choose(tag)
        if (ui.isShown(tag)) ui.onNodeWithTag(tag).performClick()
        ui.waitForIdle()
        server.gate.complete(Unit)
    }

    /** The keyboard goes on from the control or heading tagged [tag]. */
    fun awaitFocus(tag: String) {
        await(tag)
        ui.waitForIdle()
        val focused = ui.onAllNodes(isFocused()).fetchSemanticsNodes()
        val expected = ui.onNodeWithTag(tag).fetchSemanticsNode()
        assertEquals(listOf(expected.id), focused.map { it.id }, "the focus is not on $tag")
    }

    private companion object {
        const val TIMEOUT = 10_000L
    }
}
