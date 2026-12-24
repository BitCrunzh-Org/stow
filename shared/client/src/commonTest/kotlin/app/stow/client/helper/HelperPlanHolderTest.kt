package app.stow.client.helper

import app.stow.api.ResultResponse
import app.stow.api.StowJson
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.PausedResponse
import app.stow.client.auth.ALEX
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.resultBody
import app.stow.client.net.BASE_URL
import app.stow.client.sync.SYNC_START
import app.stow.client.sync.SchedulerClock
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Slice 005 T-6 (AC-21; plan 005 "The helper's data"): getting the helper's plan and holding it in memory.
 *
 * API chosen here, package `app.stow.client.helper`:
 * - `class HelperPlanHolder(api: HelperApi, session: HelperSession, clock: Clock)` with
 *   `val state: StateFlow<HelperPlanState>` (first `Loading`), `fun start(scope: CoroutineScope): Job`,
 *   `fun onShown()`, `fun onHidden()` (the page counts as shown at start) and `fun reload()`, which is called after
 *   the helper's own actions. It follows `session.state`: it asks only while somebody is signed in.
 * - `sealed interface HelperPlanState`: `Loading` (also when nobody is signed in), `Unreachable` (nothing to show
 *   yet), `NotConnected(waiting: Boolean)`, `Paused(until: LocalDate)`, `NotAllowed` and
 *   `Shown(connection: HelperConnectionResponse, plan: HelperPlan, fetchedAt: Instant, unreachable: Boolean)`
 *
 * Readings: a `304` confirms the plan, so it renews `fetchedAt`; a `5xx` counts as not reached. A request for the
 * helper's data is never open together with a sign-in or sign-out, as the server sends the cookie again with each
 * answer and a slow one could put an old cookie back. Whether it is cancelled or waited for is free.
 *
 * T-23 (AC-37, AC-38) adds the last parameter `notifications: StateFlow<NotificationPermission>`, which is
 * [BrowserNotifications.permission]. It has no default, so that no one leaves it out unseen. A hidden page goes on
 * asking once a minute while the plan it has says `alertSettings.browser` and the browser allows notifications.
 * Otherwise it asks for nothing until it is shown, as before.
 *
 * Readings: a page without a plan, as during a pause, has no such setting, so in the background it stops until it is
 * shown. A server that cannot be reached takes no plan away, so there the asking goes on.
 */
class HelperPlanHolderTest {
    private class Page(
        val test: TestScope,
    ) {
        val server = FakeHelperServer(test.testScheduler)
        private val api = HelperApi(BASE_URL, server.engine)
        val session = HelperSession(api)
        val permission = MutableStateFlow(NotificationPermission.ALLOWED)
        val holder = HelperPlanHolder(api, session, SchedulerClock(test.testScheduler), permission)
        val state get() = holder.state.value
        val shown get() = assertIs<HelperPlanState.Shown>(state)

        suspend fun open() {
            session.restore()
            holder.start(test.backgroundScope)
            test.runCurrent()
        }

        fun pass(time: Duration) {
            test.advanceTimeBy(time)
            test.runCurrent()
        }
    }

    private fun page(test: suspend Page.() -> Unit) = runTest { Page(this).test() }

    private val changedPlan = HelperPlanFixtures.plan(listOf(HelperPlanFixtures.task("new")))

    // ---- Asking ----

    @Test
    fun `AC-21 the plan is asked for when the page opens and shown with its time`() =
        page {
            assertEquals(HelperPlanState.Loading, state)

            open()

            val expected = HelperPlanState.Shown(server.connection, server.plan, SYNC_START, unreachable = false)
            assertEquals(expected, state)
            assertNull(server.planRequests.single().ifNoneMatch)
        }

    @Test
    fun `AC-21 nothing is asked for while nobody is signed in`() =
        page {
            holder.start(test.backgroundScope)
            pass(3.minutes)

            assertEquals(HelperPlanState.Loading, state)
            assertTrue(server.planRequests.isEmpty())
        }

    @Test
    fun `AC-21 a change shows within a minute`() =
        page {
            open()
            server.plan = changedPlan

            pass(1.minutes)

            assertEquals(changedPlan, shown.plan)
            assertEquals(SYNC_START + 1.minutes, shown.fetchedAt)
        }

    @Test
    fun `AC-21 an unchanged plan is asked for about once a minute by its ETag and stays shown`() =
        page {
            open()

            pass(5.minutes)

            assertTrue(server.planRequests.size in 5..7, "${server.planRequests.size} requests in five minutes")
            server.planRequests.drop(1).forEach { assertNotNull(it.ifNoneMatch) }
            assertEquals(server.plan, shown.plan)
            assertFalse(shown.unreachable)
            assertTrue(shown.fetchedAt >= SYNC_START + 4.minutes, "a 304 says the plan is still right")
        }

    @Test
    fun `AC-21 a hidden page asks for nothing and asks at once when it is shown again`() =
        page {
            open()
            holder.onHidden()
            pass(10.minutes)
            assertEquals(1, server.planRequests.size)
            server.plan = changedPlan

            holder.onShown()
            test.runCurrent()

            assertEquals(changedPlan, shown.plan)
            pass(1.minutes)
            assertEquals(3, server.planRequests.size, "the once-a-minute asking goes on")
        }

    private fun planWithBrowser(on: Boolean): HelperPlan {
        val settings = HelperPlanFixtures.alertSettings(browser = on)
        return HelperPlanFixtures.plan().copy(alertSettings = settings)
    }

    @Test
    fun `AC-38 AC-21 a hidden page goes on asking once a minute while the browser can tell`() =
        page {
            server.plan = planWithBrowser(on = true)
            open()
            holder.onHidden()

            pass(5.minutes)

            assertTrue(server.planRequests.size in 5..7, "${server.planRequests.size} requests in five minutes")
            server.offline = true
            pass(3.minutes)
            server.offline = false
            val newer = planWithBrowser(on = true).copy(toTell = listOf(1))
            server.plan = newer
            pass(1.minutes)
            assertEquals(newer, shown.plan, "after a time without the server")
        }

    @Test
    fun `AC-37 AC-38 AC-10 a hidden page asks for nothing when the browser cannot tell`() =
        page {
            open()
            val on = planWithBrowser(on = true)
            val cases =
                NotificationPermission.entries.filter { it != NotificationPermission.ALLOWED }.map { it to on } +
                    (NotificationPermission.ALLOWED to planWithBrowser(on = false)) +
                    // As without Get alerts.
                    (NotificationPermission.ALLOWED to HelperPlanFixtures.plan())
            cases.forEach { (says, plan) ->
                permission.value = says
                server.plan = plan
                holder.onShown()
                test.runCurrent()
                val asked = server.planRequests.size

                holder.onHidden()
                pass(10.minutes)

                assertEquals(asked, server.planRequests.size, "$says ${plan.alertSettings}")
            }
        }

    @Test
    fun `AC-37 AC-38 a hidden page stops asking when notifications are turned off meanwhile`() =
        runTest {
            val waysOff: List<Page.() -> Unit> =
                listOf(
                    { permission.value = NotificationPermission.BLOCKED },
                    // On another page. This one hears it with its next question.
                    { server.plan = planWithBrowser(on = false) },
                )
            waysOff.forEachIndexed { index, turnOff ->
                Page(this).run {
                    server.plan = planWithBrowser(on = true)
                    open()
                    holder.onHidden()
                    pass(2.minutes)
                    assertTrue(server.planRequests.size > 1, "it asks until then")
                    turnOff()
                    pass(1.minutes)
                    val asked = server.planRequests.size

                    pass(10.minutes)

                    assertEquals(asked, server.planRequests.size, "way no. $index")
                }
            }
        }

    @Test
    fun `AC-21 AC-38 a page opened in the background asks for nothing until it is shown`() =
        page {
            server.plan = planWithBrowser(on = true)
            holder.onHidden()
            open()
            pass(5.minutes)
            assertEquals(0, server.planRequests.size)

            holder.onShown()
            test.runCurrent()

            assertEquals(server.plan, shown.plan)
        }

    @Test
    fun `AC-21 the plan is asked for at once after the helper's own action`() =
        page {
            open()
            pass(10.seconds)
            server.plan = changedPlan

            holder.reload()
            test.runCurrent()

            assertEquals(changedPlan, shown.plan)
        }

    @Test
    fun `AC-21 an action during a slow answer gives one more round and never two at once`() =
        page {
            open()
            val gate = CompletableDeferred<Unit>().also { server.planGate = it }
            holder.reload()
            test.runCurrent()
            server.plan = changedPlan
            repeat(5) { holder.reload() }
            test.runCurrent()
            assertEquals(2, server.planRequests.size)

            gate.complete(Unit)
            test.runCurrent()

            assertEquals(changedPlan, shown.plan, "the slow answer is from before the action")
            assertEquals(3, server.planRequests.size)
            assertEquals(1, server.mostPlansInFlight)
        }

    // ---- The server cannot be reached ----

    @Test
    fun `AC-21 without an answer the last plan stays with its time and the page says so`() =
        page {
            open()
            val before = shown
            val failures: List<Pair<String, (Boolean) -> Unit>> =
                listOf(
                    "offline" to { on -> server.offline = on },
                    "500" to { on ->
                        val error = HttpStatusCode.InternalServerError to resultBody(ResultResponse.INTERNAL_ERROR)
                        server.refusal = error.takeIf { on }
                    },
                )
            failures.forEach { (name, fail) ->
                val last = shown.fetchedAt
                fail(true)
                pass(3.minutes)
                assertEquals(before.copy(fetchedAt = last, unreachable = true), state, name)

                fail(false)
                pass(1.minutes)
                assertFalse(shown.unreachable, name)
                assertTrue(shown.fetchedAt > last, name)
            }
        }

    @Test
    fun `AC-21 a server that never answers is asked by one request at a time`() =
        page {
            open()
            server.planGate = CompletableDeferred()

            pass(5.minutes)

            assertEquals(1, server.mostPlansInFlight)
            assertTrue(shown.unreachable)
            assertEquals(SYNC_START, shown.fetchedAt)
        }

    @Test
    fun `AC-21 a page that never reached the server says so and loads when it can`() =
        page {
            session.restore()
            server.offline = true
            holder.start(test.backgroundScope)
            test.runCurrent()
            assertEquals(HelperPlanState.Unreachable, state)

            server.offline = false
            pass(1.minutes)

            assertEquals(server.plan, shown.plan)
        }

    // ---- Access that ends ----

    @Test
    fun `AC-21 a refusal clears the plan at once and a later plan is asked for in full`() =
        page {
            val until = HelperPlanFixtures.TOMORROW
            val paused = StowJson.encodeToString(PausedResponse(PausedResponse.PAUSED, until))
            val refusals =
                listOf(
                    resultBody(ResultResponse.NOT_CONNECTED) to HelperPlanState.NotConnected(waiting = false),
                    paused to HelperPlanState.Paused(until),
                    resultBody(ResultResponse.NOT_ALLOWED) to HelperPlanState.NotAllowed,
                )
            open()
            refusals.forEach { (body, expected) ->
                server.refusal = HttpStatusCode.Forbidden to body
                pass(1.minutes)
                assertEquals<HelperPlanState>(expected, state)

                server.refusal = null
                pass(1.minutes)
                assertNull(server.planRequests.last().ifNoneMatch, "after $expected")
                assertEquals(server.plan, shown.plan)
            }
        }

    @Test
    fun `AC-21 a helper who waits for the user is told apart from one without a connection`() =
        page {
            server.refusal = HttpStatusCode.Forbidden to resultBody(ResultResponse.NOT_CONNECTED)
            server.connection = HelperPlanFixtures.connection(ConnectionState.WAITING)
            open()
            assertEquals<HelperPlanState>(HelperPlanState.NotConnected(waiting = true), state)

            server.connection = HelperPlanFixtures.connection(ConnectionState.NONE)
            pass(1.minutes)

            assertEquals<HelperPlanState>(HelperPlanState.NotConnected(waiting = false), state)
        }

    @Test
    fun `AC-21 a 401 ends the session and clears the plan and stops the asking`() =
        page {
            open()
            server.refusal = HttpStatusCode.Unauthorized to resultBody(ResultResponse.UNAUTHORIZED)

            pass(1.minutes)

            assertEquals(HelperState.SignedOut, session.state.value)
            assertEquals(HelperPlanState.Loading, state)
            val asked = server.planRequests.size
            pass(5.minutes)
            assertEquals(asked, server.planRequests.size)
        }

    @Test
    fun `AC-21 signing out clears the plan and a sign-out that failed does not`() =
        page {
            open()
            server.signOutStatus = HttpStatusCode.InternalServerError
            assertFalse(session.signOut())
            server.plan = changedPlan
            pass(1.minutes)
            assertEquals(changedPlan, shown.plan, "still signed in, so the asking goes on")

            server.signOutStatus = HttpStatusCode.NoContent
            assertTrue(session.signOut())
            test.runCurrent()

            assertEquals(HelperPlanState.Loading, state)
        }

    // ---- A sign-in or sign-out while the plan is asked for ----

    @Test
    fun `AC-21 a new sign-in never shows the plan of the one before`() =
        page {
            open()
            server.account = ALEX
            val late = CompletableDeferred<Unit>().also { server.planGate = it }
            holder.reload()
            test.runCurrent()

            val signInAnswer = CompletableDeferred<Unit>().also { server.authGate = it }
            val signingIn = test.async { session.redeem(LINK_TOKEN) }
            test.runCurrent()
            late.complete(Unit)
            test.runCurrent()
            server.plan = changedPlan
            val alexPlan = CompletableDeferred<Unit>().also { server.planGate = it }
            signInAnswer.complete(Unit)
            signingIn.await()
            test.runCurrent()

            assertEquals(HelperState.SignedIn(ALEX), session.state.value)
            assertEquals(HelperPlanState.Loading, state)
            alexPlan.complete(Unit)
            test.runCurrent()
            assertEquals(changedPlan, shown.plan)
            assertNull(server.planRequests.last().ifNoneMatch)
        }

    @Test
    fun `AC-21 the plan is never asked for across a sign-in`() = neverAcross { redeem(LINK_TOKEN) }

    @Test
    fun `AC-21 the plan is never asked for across a sign-out`() = neverAcross { signOut() }

    /** A slow answer about the plan is on its way when [change] starts, and more is asked for while it goes on. */
    private fun neverAcross(change: suspend HelperSession.() -> Unit) =
        page {
            open()
            val slowPlan = CompletableDeferred<Unit>().also { server.planGate = it }
            val slowAuth = CompletableDeferred<Unit>().also { server.authGate = it }
            holder.reload()
            test.runCurrent()
            assertEquals(1, server.plansInFlight)

            val changing = test.async { session.change() }
            test.runCurrent()
            slowPlan.complete(Unit)
            holder.reload()
            holder.onShown()
            pass(20.seconds)
            assertEquals(0, server.plansInFlight)
            slowAuth.complete(Unit)
            changing.await()
            test.runCurrent()

            assertFalse(server.crossedAuth)
        }
}
