package app.stow.client.helper

import app.stow.api.Routes
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.PermissionsChanged
import app.stow.api.helper.PermissionsRequest
import app.stow.client.auth.ALEX
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.helper.ConnectingServer.Companion.ENDED
import app.stow.client.helper.ConnectingServer.Companion.MORE
import app.stow.client.sync.SYNC_START
import app.stow.domain.helper.Permission
import io.ktor.http.HttpMethod
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 005 T-9 (AC-11, AC-15, AC-16, AC-28): the logic of the Connection area.
 *
 * API chosen here, package `app.stow.client.helper`:
 * - `HelperPlanHolder.connection: StateFlow<HelperConnectionResponse?>`: the server's last answer, also without a
 *   connection (its `ended` notes); null when there is none, during a pause and when the account changes
 * - `class HelperConnection(api: HelperApi, session: HelperSession, plan: HelperPlanHolder)` with
 *   `suspend fun ask(permissions: Set<Permission>): Boolean`, `suspend fun leave(): Boolean`,
 *   `suspend fun markSeen(shown: HelperConnectionResponse): Boolean` and
 *   `suspend fun confirmEnded(note: EndedConnectionDto): Boolean`; true when the server has done it. Each then
 *   has the plan holder ask again. A note is not nullable, so a confirmation without an id cannot be written.
 *
 * Reading: [HelperConnection.markSeen] and [HelperConnection.confirmEnded] are called when the helper is done with
 * the message, not when it first shows, as it is gone with the next answer.
 */
class HelperConnectionTest {
    private val ConnectingPage.now get() = plan.connection.value

    private suspend fun ConnectingPage.openConnected() = open(ConnectionState.CONNECTED)

    @Test
    fun `AC-28 the connection has what the server says and is gone after signing out`() =
        connectingPage {
            assertNull(now)
            openConnected()
            val more =
                base.connection.copy(
                    asked = MORE.sorted(),
                    changed = PermissionsChanged(listOf(Permission.GET_ALERTS), emptyList()),
                    setupUntil = SYNC_START + 5.hours,
                )
            base.connection = more
            pass(1.minutes)
            assertEquals(more, now)

            session.signOut()
            test.runCurrent()

            assertNull(now)
        }

    @Test
    fun `AC-15 a pause clears the plan and gives the day it ends`() =
        connectingPage {
            openConnected()
            server.pausedUntil = HelperPlanFixtures.TOMORROW

            pass(1.minutes)

            assertEquals<HelperPlanState>(HelperPlanState.Paused(HelperPlanFixtures.TOMORROW), plan.state.value)
            assertNull(now)
        }

    @Test
    fun `AC-11 a change is told until it was shown and one made meanwhile is still told`() =
        connectingPage {
            val less = PermissionsChanged(emptyList(), listOf(Permission.ADD_TASKS))
            openConnected()
            base.connection = base.connection.copy(changed = less)
            pass(1.minutes)
            val shown = checkNotNull(now)
            base.connection = base.connection.copy(permissions = MORE.sorted())
            pass(1.minutes)

            assertTrue(connection.markSeen(shown))
            test.runCurrent()
            assertEquals(shown.permissions, server.body<PermissionsRequest>().permissions)
            assertEquals(less, now?.changed)

            assertTrue(connection.markSeen(checkNotNull(now)))
            test.runCurrent()
            assertNull(now?.changed)
        }

    @Test
    fun `AC-11 asking for more waits beside the permissions the helper has now`() =
        connectingPage {
            openConnected()
            val slow = CompletableDeferred<Unit>().also { server.gate = it }
            repeat(2) { test.launch { connection.ask(MORE - Permission.SEE_PLAN) } }
            test.runCurrent()
            slow.complete(Unit)
            test.runCurrent()

            assertEquals(
                Routes.HELPER_REQUESTS,
                server.sent
                    .single()
                    .url.encodedPath,
                "a double tap asks once",
            )
            assertEquals(MORE, now?.asked?.toSet())
            assertEquals(HelperPlanFixtures.connection(ConnectionState.CONNECTED).permissions, now?.permissions)
        }

    @Test
    fun `AC-16 asking after the user has ended it shows that it has ended`() =
        connectingPage {
            openConnected()
            base.connection = HelperPlanFixtures.connection(ConnectionState.NONE).copy(ended = listOf(ENDED))

            assertFalse(connection.ask(MORE))
            test.runCurrent()

            assertEquals<HelperPlanState>(HelperPlanState.NotConnected(waiting = false), plan.state.value)
            assertEquals(listOf(ENDED), now?.ended)
        }

    @Test
    fun `AC-16 leaving takes the plan away at once and without an answer nothing is said to have ended`() =
        connectingPage {
            openConnected()
            base.offline = true
            assertFalse(connection.leave())
            test.runCurrent()
            assertIs<HelperPlanState.Shown>(plan.state.value)

            base.offline = false
            server.connectionGate = CompletableDeferred()
            assertTrue(connection.leave())
            test.runCurrent()

            assertEquals<HelperPlanState>(HelperPlanState.NotConnected(waiting = false), plan.state.value)
            assertNotEquals(ConnectionState.CONNECTED, now?.state)
            assertEquals(ConnectionState.NONE, base.connection.state)
        }

    @Test
    fun `AC-16 a helper can leave while waiting and during a pause`() {
        listOf(ConnectionState.WAITING to null, ConnectionState.CONNECTED to HelperPlanFixtures.TOMORROW)
            .forEach { (state, pause) ->
                connectingPage {
                    server.pausedUntil = pause
                    open(state)

                    assertTrue(connection.leave())

                    assertEquals(ConnectionState.NONE, base.connection.state)
                }
            }
    }

    @Test
    fun `AC-16 an ended connection is told until confirmed and confirming never ends a live one`() =
        connectingPage {
            openConnected()
            base.connection = base.connection.copy(ended = listOf(ENDED))
            pass(1.minutes)
            assertEquals(listOf(ENDED), now?.ended)
            base.offline = true
            assertFalse(connection.confirmEnded(ENDED))
            base.offline = false

            repeat(2) { assertTrue(connection.confirmEnded(ENDED)) }
            test.runCurrent()

            assertEquals(emptyList(), now?.ended)
            assertEquals(ConnectionState.CONNECTED, now?.state)
            server.sent.forEach {
                assertEquals(HttpMethod.Delete, it.method)
                assertEquals("${Routes.HELPER_CONNECTION}?ended=${ENDED.id}", it.url.encodedPathAndQuery)
            }
        }

    @Test
    fun `AC-16 a leave tapped during another sign-in is never sent for the new account`() =
        connectingPage {
            openConnected()
            base.account = ALEX
            val slow = CompletableDeferred<Unit>().also { base.authGate = it }
            test.launch { session.redeem(LINK_TOKEN) }
            test.runCurrent()
            test.launch { connection.leave() }
            test.runCurrent()
            slow.complete(Unit)
            test.runCurrent()

            assertTrue(server.sent.isEmpty())
            assertIs<HelperPlanState.Shown>(plan.state.value)
            assertFalse(base.crossedAuth)
        }
}
