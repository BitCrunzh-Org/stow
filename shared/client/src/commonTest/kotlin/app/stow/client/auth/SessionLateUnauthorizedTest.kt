package app.stow.client.auth

import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.client.net.SESSION_TOKEN
import app.stow.client.net.respondJson
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.client.sync.ActionQueue
import app.stow.client.sync.SendOutcome
import app.stow.client.sync.SyncEngine
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * T-28 follow-up (review note on PR 124; spec 003 AC-9): a 401 ends the session only when it answers a request
 * sent with the session token that is stored now. A request sent with an old token can be answered after the
 * user has signed in again; that late 401 is about the old session and must not clear the new token or show the
 * sign-in screen.
 *
 * Required behaviour (how is the implementer's choice, for example `StowApi` tells its unauthorized listener
 * which token the request was sent with, and `SessionManager` ignores the 401 when that is no longer the stored
 * token): a late 401 for token A after token B was stored leaves the session signed in with B. A 401 for the
 * stored token still shows the sign-in screen and keeps the plan, the queue and the notices.
 */
class SessionLateUnauthorizedTest {
    private val clock =
        object : Clock {
            override fun now(): Instant = StoreFixtures.FIRST_PULL + 1.hours
        }

    /** A request to one `/api` path that the server holds until [answer] is completed, then answers 401. */
    private class HeldUnauthorized(
        val path: String,
    ) {
        val arrived = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
    }

    /** Kim signed in with [SESSION_TOKEN] (token A); requests to [held]'s path wait and then get a 401. */
    private suspend fun signedInKim(
        store: LocalStore,
        held: HeldUnauthorized,
    ): SignInPhone {
        val phone = SignInPhone(store, storedToken = SESSION_TOKEN)
        phone.store.holdKimsPlan()
        phone.session.restore()
        phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM, token = NEW_SESSION))
        val usual = phone.server.scripted.answer
        phone.server.scripted.answer = { request ->
            if (request.url.encodedPath == held.path) {
                held.arrived.complete(Unit)
                held.answer.await()
                respondJson(HttpStatusCode.Unauthorized, resultBody(ResultResponse.UNAUTHORIZED))
            } else {
                usual(request)
            }
        }
        return phone
    }

    private fun SignInPhone.sentWithOldToken(path: String) {
        val authorization = server.requestsTo(path).single().headers[HttpHeaders.Authorization]
        assertEquals("Bearer $SESSION_TOKEN", authorization, "the held request was sent with the old token")
    }

    private suspend fun assertSignedInWithNewToken(phone: SignInPhone) {
        assertEquals(SessionState.SIGNED_IN, phone.session.state.value)
        assertEquals(NEW_SESSION, phone.tokens.get())
    }

    @Test
    fun `AC-9 a late 401 for the old token after signing in again keeps the new session`() =
        storeTest { harness ->
            val held = HeldUnauthorized(Routes.PUSH_PREVIEW)
            val phone = signedInKim(harness.openStore(), held)
            val preview = async { phone.api.pushPreview() }
            held.arrived.await()

            phone.session.redeem(LINK_TOKEN)
            assertSignedInWithNewToken(phone)
            held.answer.complete(Unit)
            preview.await()

            phone.sentWithOldToken(Routes.PUSH_PREVIEW)
            assertSignedInWithNewToken(phone)
        }

    @Test
    fun `AC-9 a late 401 on a send made with the old token keeps the new session and the queue`() =
        storeTest { harness ->
            val held = HeldUnauthorized(Routes.ACTIONS)
            val phone = signedInKim(harness.openStore(), held)
            val queue = ActionQueue(phone.store, clock)
            val engine = SyncEngine(store = phone.store, queue = queue, api = phone.api, clock = clock)
            val sending = async { engine.sendDue() }
            held.arrived.await()

            phone.session.redeem(LINK_TOKEN)
            held.answer.complete(Unit)
            assertEquals(SendOutcome.UNAUTHORIZED, sending.await())

            phone.sentWithOldToken(Routes.ACTIONS)
            assertSignedInWithNewToken(phone)
            assertEquals(listOf(kimsUnsentDone), phone.store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-9 a late 401 for the token still stored shows the sign-in screen and keeps the plan and the queue`() =
        storeTest { harness ->
            val held = HeldUnauthorized(Routes.PUSH_PREVIEW)
            val phone = signedInKim(harness.openStore(), held)
            val preview = async { phone.api.pushPreview() }
            held.arrived.await()

            held.answer.complete(Unit)
            preview.await()

            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
            assertEquals(null, phone.tokens.get())
            assertEquals(listOf(kimsUnsentDone), phone.store.pendingActions().map { it.action })
            assertEquals(1, phone.store.notices().size)
            assertEquals(
                StoreFixtures.mondaySnapshot.tasks.toSet(),
                phone.store
                    .serverCopy()
                    .tasks
                    .toSet(),
            )
        }
}
