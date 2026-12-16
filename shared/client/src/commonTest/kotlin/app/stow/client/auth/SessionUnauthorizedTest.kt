package app.stow.client.auth

import app.stow.api.ActionResult
import app.stow.api.ActionsRequest
import app.stow.api.ActionsResponse
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.client.net.SESSION_TOKEN
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.client.sync.ActionQueue
import app.stow.client.sync.SyncEngine
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

/**
 * T-28 a 401 on any `/api` call ends the session (spec 003 AC-9): the app shows the sign-in screen again and
 * keeps the local plan, the unsent actions and the notices; when the same account signs in again, sync carries
 * on with the kept queue.
 *
 * Required API: a `SessionManager(api, tokens, store)` hears every 401 its `StowApi` gets on an `/api` call,
 * whoever made the call (the sync engine sending or pulling, the push preview, the move history, the account),
 * and handles it as `onUnauthorized()`. How it hears them is the implementer's choice.
 */
class SessionUnauthorizedTest {
    private val clock =
        object : Clock {
            override fun now(): Instant = StoreFixtures.FIRST_PULL + 1.hours
        }

    private fun SignInPhone.engine(): SyncEngine {
        val queue = ActionQueue(store, clock)
        return SyncEngine(store = store, queue = queue, api = api, clock = clock)
    }

    private suspend fun signedInKim(store: LocalStore): SignInPhone {
        val phone = SignInPhone(store, storedToken = SESSION_TOKEN)
        phone.store.holdKimsPlan()
        phone.session.restore()
        return phone
    }

    private suspend fun assertSignInShownAndPlanKept(phone: SignInPhone) {
        assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        assertEquals(listOf(kimsUnsentDone), phone.store.pendingActions().map { it.action })
        assertEquals(1, phone.store.notices().size)
        val tasks = phone.store.serverCopy().tasks
        assertEquals(StoreFixtures.mondaySnapshot.tasks.toSet(), tasks.toSet())
    }

    private fun unauthorized(): String = resultBody(ResultResponse.UNAUTHORIZED)

    @Test
    fun `AC-9 a 401 while sending shows the sign-in screen and keeps the plan the queue and the notices`() =
        storeTest { harness ->
            val phone = signedInKim(harness.openStore())
            phone.server.reply(Routes.ACTIONS, HttpStatusCode.Unauthorized, unauthorized())

            phone.engine().syncNow()

            assertSignInShownAndPlanKept(phone)
        }

    @Test
    fun `AC-9 a 401 while pulling shows the sign-in screen and keeps the plan the queue and the notices`() =
        storeTest { harness ->
            val phone = signedInKim(harness.openStore())
            phone.server.reply(Routes.CHANGES, HttpStatusCode.Unauthorized, unauthorized())

            phone.engine().pull()

            assertSignInShownAndPlanKept(phone)
        }

    @Test
    fun `AC-9 a 401 on the push preview shows the sign-in screen and keeps the plan`() =
        storeTest { harness ->
            val phone = signedInKim(harness.openStore())
            phone.server.reply(Routes.PUSH_PREVIEW, HttpStatusCode.Unauthorized, unauthorized())

            phone.api.pushPreview()

            assertSignInShownAndPlanKept(phone)
        }

    @Test
    fun `AC-9 sends the kept actions with the new session when the same account signs in again`() =
        storeTest { harness ->
            val phone = signedInKim(harness.openStore())
            val engine = phone.engine()
            val applied = ActionsResponse(listOf(ActionResult.Applied(kimsUnsentDone.clientActionId)))
            phone.server.reply(Routes.ACTIONS, HttpStatusCode.Unauthorized, unauthorized())
            phone.server.reply(Routes.ACTIONS, HttpStatusCode.OK, StowJson.encodeToString(applied))
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM))
            engine.sendDue()

            phone.session.redeem(LINK_TOKEN)
            engine.sendDue()

            val resent = phone.server.requestsTo(Routes.ACTIONS).last()
            assertEquals("Bearer $NEW_SESSION", resent.headers[HttpHeaders.Authorization])
            val body = StowJson.decodeFromString(ActionsRequest.serializer(), resent.body)
            assertEquals(listOf(kimsUnsentDone), body.actions)
        }
}
