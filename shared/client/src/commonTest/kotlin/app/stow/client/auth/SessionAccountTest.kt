package app.stow.client.auth

import app.stow.api.NicknameRequest
import app.stow.api.ResultResponse
import app.stow.api.Routes
import app.stow.api.StowJson
import app.stow.client.net.SESSION_TOKEN
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * T-10 session manager, keeping and ending a session (plan 003
 * `auth/Session.kt`; AC-9, AC-10).
 *
 * - A 401 on an `/api` call shows the sign-in screen again and keeps the
 *   local plan, the unsent actions and the notices (AC-9). The sync engine
 *   reports its 401 with `onUnauthorized()`; the manager's own `/api` calls
 *   handle theirs.
 * - The next sign-in for the same account carries on; for another account
 *   the local plan, the queue and the notices are deleted before the state
 *   says signed in, so nothing of the old account is shown (AC-9).
 * - Sign out calls `POST /auth/sign-out` with the session token (skipped
 *   when offline) and deletes the token, the plan, the queue and the notices.
 * - Settings show the account (`GET /api/me`) and change the nickname
 *   (`PATCH /api/me`) (AC-10).
 *
 * Required API, besides that in [SessionSignInTest]:
 * - `suspend fun restore(): SessionState` — reads the token store at app start
 * - `suspend fun onUnauthorized()`
 * - `suspend fun signOut()`
 * - `suspend fun account(): AccountResult`;
 *   `suspend fun changeNickname(nickname: String): AccountResult`;
 *   `sealed interface AccountResult` with `data class Ok(val account: AccountDto)`
 *   and the objects `InvalidNickname`, `Unauthorized`, `Unavailable`
 *
 * T-28 adds the server's nickname rule on the phone (AC-10): trimmed, 1 to 40
 * characters counted as code points (an emoji is one), no control
 * characters; a nickname that breaks it gets `InvalidNickname` and is not sent.
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class SessionAccountTest {
    private suspend fun assertKimsPlanKept(store: LocalStore) {
        assertEquals(listOf(kimsUnsentDone), store.pendingActions().map { it.action })
        assertEquals(1, store.notices().size)
        assertEquals(StoreFixtures.mondaySnapshot.tasks.toSet(), store.serverCopy().tasks.toSet())
        assertEquals(StoreFixtures.mondaySnapshot.cursor, store.syncState().cursor)
    }

    private suspend fun assertEverythingDeleted(store: LocalStore) {
        assertTrue(store.pendingActions().isEmpty(), "the queue is deleted")
        assertTrue(store.notices().isEmpty(), "the notices are deleted")
        assertTrue(store.serverCopy().tasks.isEmpty(), "the plan is deleted")
        assertTrue(store.serverCopy().occurrences.isEmpty(), "the plan is deleted")
        assertNull(store.serverCopy().settings, "the plan settings are deleted")
        assertNull(store.syncState().cursor, "the next pull is a full plan")
    }

    // ---- AC-9 starting with or without a session ---------------------------------

    @Test
    fun `AC-9 starts on the sign-in screen when no session is stored`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())

            assertEquals(SessionState.SIGNED_OUT, phone.session.restore())
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    @Test
    fun `AC-9 starts signed in when a session is stored`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)

            assertEquals(SessionState.SIGNED_IN, phone.session.restore())
            assertEquals(SessionState.SIGNED_IN, phone.session.state.value)
        }

    @Test
    fun `AC-9 remembers which account signed in`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore())
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM))

            phone.session.redeem(LINK_TOKEN)

            assertEquals(KIM.email, phone.store.syncState().accountEmail)
        }

    // ---- AC-9 a 401 from the server ----------------------------------------------

    @Test
    fun `AC-9 shows the sign-in screen after a 401 and keeps the plan the queue and the notices`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.session.restore()

            phone.session.onUnauthorized()

            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
            assertKimsPlanKept(phone.store)
            assertEquals(KIM.email, phone.store.syncState().accountEmail)
        }

    @Test
    fun `AC-9 carries on with the plan and the queue when the same account signs in again`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.session.restore()
            phone.session.onUnauthorized()
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(KIM))

            val result = phone.session.redeem(LINK_TOKEN)

            assertEquals(RedeemResult.SignedIn(KIM), result)
            assertEquals(SessionState.SIGNED_IN, phone.session.state.value)
            assertKimsPlanKept(phone.store)
            assertEquals(NEW_SESSION, phone.tokens.get())
        }

    @Test
    fun `AC-9 deletes the plan the queue and the notices when another account signs in`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.session.restore()
            phone.session.onUnauthorized()
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(ALEX))

            val result = phone.session.redeem(LINK_TOKEN)

            assertEquals(RedeemResult.SignedIn(ALEX), result)
            assertEverythingDeleted(phone.store)
            assertEquals(ALEX.email, phone.store.syncState().accountEmail)
            assertEquals(NEW_SESSION, phone.tokens.get())
            assertEquals(SessionState.SIGNED_IN, phone.session.state.value)
        }

    @Test
    fun `AC-9 deletes the other account before the app shows itself signed in`() =
        storeTest { harness ->
            val store = WipeWatchingStore(harness.openStore())
            val phone = SignInPhone(store, storedToken = SESSION_TOKEN)
            store.session = phone.session
            store.holdKimsPlan()
            phone.session.restore()
            phone.session.onUnauthorized()
            phone.server.reply(Routes.AUTH_SESSION, HttpStatusCode.OK, sessionBody(ALEX))

            phone.session.redeem(LINK_TOKEN)

            assertEquals(listOf<SessionState?>(SessionState.SIGNED_OUT), store.statesWhenWiped)
        }

    @Test
    fun `AC-9 keeps the plan when a sign-in after a 401 fails`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.session.restore()
            phone.session.onUnauthorized()
            phone.server.reply(
                Routes.AUTH_SESSION,
                HttpStatusCode.Unauthorized,
                resultBody(ResultResponse.INVALID_TOKEN),
            )

            phone.session.redeem(LINK_TOKEN)

            assertKimsPlanKept(phone.store)
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    // ---- AC-9 signing out ----------------------------------------------------------

    @Test
    fun `AC-9 sign out tells the server with the session token`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.server.reply(Routes.AUTH_SIGN_OUT, HttpStatusCode.NoContent, "")
            phone.session.restore()

            phone.session.signOut()

            val sent = phone.server.requestsTo(Routes.AUTH_SIGN_OUT).single()
            assertEquals(HttpMethod.Post, sent.method)
            assertEquals("Bearer $SESSION_TOKEN", sent.headers[HttpHeaders.Authorization])
        }

    @Test
    fun `AC-9 sign out deletes the token the plan the queue and the notices`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.server.reply(Routes.AUTH_SIGN_OUT, HttpStatusCode.NoContent, "")
            phone.session.restore()

            phone.session.signOut()

            assertNull(phone.tokens.get())
            assertEverythingDeleted(phone.store)
            assertNull(phone.store.syncState().accountEmail)
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    @Test
    fun `AC-9 sign out offline still deletes the token the plan the queue and the notices`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.server.offline = true
            phone.session.restore()

            phone.session.signOut()

            assertNull(phone.tokens.get())
            assertEverythingDeleted(phone.store)
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    @Test
    fun `AC-9 sign out still deletes everything when the server fails`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.server.reply(
                Routes.AUTH_SIGN_OUT,
                HttpStatusCode.InternalServerError,
                resultBody(ResultResponse.INTERNAL_ERROR),
            )
            phone.session.restore()

            phone.session.signOut()

            assertNull(phone.tokens.get())
            assertEverythingDeleted(phone.store)
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
        }

    // ---- AC-10 account and nickname ------------------------------------------------

    @Test
    fun `AC-10 shows the account email and nickname from the server`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.server.reply(Routes.ME, HttpStatusCode.OK, accountBody(KIM))

            val result = phone.session.account()

            assertEquals(AccountResult.Ok(KIM), result)
            val sent = phone.server.requestsTo(Routes.ME).single()
            assertEquals(HttpMethod.Get, sent.method)
        }

    @Test
    fun `AC-10 changes the nickname on the server and shows the new one`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            val renamed = KIM.copy(nickname = "Kim B")
            phone.server.reply(Routes.ME, HttpStatusCode.OK, accountBody(renamed))

            val result = phone.session.changeNickname("Kim B")

            assertEquals(AccountResult.Ok(renamed), result)
            val sent = phone.server.requestsTo(Routes.ME).single()
            assertEquals(HttpMethod.Patch, sent.method)
            assertEquals(NicknameRequest("Kim B"), StowJson.decodeFromString(NicknameRequest.serializer(), sent.body))
        }

    @Test
    fun `AC-10 asks again when the server refuses the new nickname`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.server.reply(Routes.ME, HttpStatusCode.BadRequest, resultBody(ResultResponse.INVALID_NICKNAME))

            assertEquals(AccountResult.InvalidNickname, phone.session.changeNickname("   "))
        }

    @Test
    fun `AC-10 says the account cannot be shown when no answer came`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.server.offline = true

            assertIs<AccountResult.Unavailable>(phone.session.account())
        }

    @Test
    fun `AC-9 a 401 on the account call shows the sign-in screen and keeps the plan`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.session.restore()
            phone.server.reply(Routes.ME, HttpStatusCode.Unauthorized, resultBody(ResultResponse.UNAUTHORIZED))

            val result = phone.session.account()

            assertEquals(AccountResult.Unauthorized, result)
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
            assertKimsPlanKept(phone.store)
        }

    @Test
    fun `AC-9 a 401 on the nickname change shows the sign-in screen and keeps the plan`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.store.holdKimsPlan()
            phone.session.restore()
            phone.server.reply(Routes.ME, HttpStatusCode.Unauthorized, resultBody(ResultResponse.UNAUTHORIZED))

            val result = phone.session.changeNickname("Kim B")

            assertEquals(AccountResult.Unauthorized, result)
            assertEquals(SessionState.SIGNED_OUT, phone.session.state.value)
            assertKimsPlanKept(phone.store)
        }

    // ---- AC-10 the nickname rule (T-28) ---------------------------------------------

    @Test
    fun `AC-10 does not send a nickname of more than 40 characters`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.server.reply(Routes.ME, HttpStatusCode.OK, accountBody(KIM))

            val result = phone.session.changeNickname("\uD83C\uDF3B".repeat(41))

            assertEquals(AccountResult.InvalidNickname, result)
            assertTrue(phone.server.requestsTo(Routes.ME).isEmpty(), "a refused nickname is not sent")
        }

    @Test
    fun `AC-10 counts characters as the server does so 40 emoji are one nickname`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            val flowers = "\uD83C\uDF3B".repeat(40)
            phone.server.reply(Routes.ME, HttpStatusCode.OK, accountBody(KIM.copy(nickname = flowers)))

            val result = phone.session.changeNickname("  $flowers ")

            assertEquals(AccountResult.Ok(KIM.copy(nickname = flowers)), result)
            val sent = phone.server.requestsTo(Routes.ME).single()
            assertEquals(NicknameRequest(flowers), StowJson.decodeFromString(NicknameRequest.serializer(), sent.body))
        }

    @Test
    fun `AC-10 does not send a nickname with a control character`() =
        storeTest { harness ->
            val phone = SignInPhone(harness.openStore(), storedToken = SESSION_TOKEN)
            phone.server.reply(Routes.ME, HttpStatusCode.OK, accountBody(KIM))

            assertEquals(AccountResult.InvalidNickname, phone.session.changeNickname("Kim\u0007"))
            assertTrue(phone.server.requestsTo(Routes.ME).isEmpty(), "a refused nickname is not sent")
        }
}

/** A store that records the session state each time it is wiped. */
private class WipeWatchingStore(
    private val inner: LocalStore,
) : LocalStore by inner {
    var session: SessionManager? = null
    val statesWhenWiped = mutableListOf<SessionState?>()

    override suspend fun wipe() {
        statesWhenWiped += session?.state?.value
        inner.wipe()
    }
}
