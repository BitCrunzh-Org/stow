package app.stow.client.helper

import app.stow.api.StowJson
import app.stow.api.helper.ConnectionState
import app.stow.api.helper.PausedResponse
import app.stow.client.auth.ALEX
import app.stow.client.auth.LINK_TOKEN
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes

/**
 * Slice 005 T-23 (AC-37, AC-38, with AC-10, AC-15, AC-19, AC-21 and AC-36): when the browser is to tell the helper that
 * something may need them. Which alerts may be told of now is the server's `HelperPlan.toTell`, tested there.
 *
 * API chosen here, package `app.stow.client.helper`:
 * - `class HelperNews(session: HelperSession, plan: HelperPlanHolder)` with
 *   `suspend fun follow(tell: suspend (nickname: String) -> Unit)`. It goes on until it is cancelled and calls `tell`
 *   once for each plan that has news, with the nickname of the user whose plan it is, and not with what the news is.
 *   News are the ids in `toTell` that were neither told before nor in the first plan
 * - `enum class NotificationPermission { NOT_ASKED, ALLOWED, BLOCKED, UNSUPPORTED }` and
 *   `interface BrowserNotifications { val permission: StateFlow<NotificationPermission>; fun ask();
 *   fun show(title: String, onOpen: () -> Unit) }`, which `HelperApp` is given. `ask` is no suspend function, as a
 *   browser may refuse to ask when it is not called in the very press. `apps/helper-web` has the real one
 *
 * Readings:
 * - All alerts in the first plan after the page opened or somebody signed in count as seen, also those not in `toTell`
 *   yet: they are in Attention, on which the page opens.
 * - What was told is kept in memory only, for as long as the same account is signed in, also through a pause, a lost
 *   permission and a time without the server. What came meanwhile and was never told is told after it, once.
 * - An alert that is taken out of `toTell` and is back, as after quiet hours, is not told again.
 * - It follows the plan whether the browser shows notifications or not. So allowing them brings nothing old.
 */
class HelperNewsTest {
    /** The nicknames told, one for each notification. */
    private val told = mutableListOf<String>()

    /** The plan has these [alerts], and the browser may tell of [toTell]. */
    private fun ConnectingPage.serve(
        alerts: List<Long>,
        toTell: List<Long> = alerts,
    ) {
        base.plan =
            HelperPlanFixtures.plan().copy(
                alerts = alerts.map(HelperPlanFixtures::alert),
                alertSettings = HelperPlanFixtures.alertSettings(browser = true),
                toTell = toTell,
            )
    }

    /** The page's next question gets a plan with these. */
    private fun ConnectingPage.next(
        alerts: List<Long>,
        toTell: List<Long> = alerts,
    ) {
        serve(alerts, toTell)
        pass(1.minutes)
    }

    private fun ConnectingPage.follow() {
        test.backgroundScope.launch { HelperNews(session, plan).follow { told += it } }
    }

    private suspend fun ConnectingPage.openWith(
        alerts: List<Long>,
        toTell: List<Long> = alerts,
    ) {
        serve(alerts, toTell)
        follow()
        open(ConnectionState.CONNECTED)
        pass(3.minutes)
        assertEquals(emptyList(), told, "what the page opened with")
    }

    @Test
    fun `AC-38 alerts that come while the page is open are told once with one notification for all`() =
        connectingPage {
            openWith(listOf(1))

            next(listOf(3, 2, 1))
            assertEquals(listOf("Sara"), told)
            pass(5.minutes)
            next(listOf(2))
            assertEquals(listOf("Sara"), told, "nothing new")

            next(listOf(4, 2))
            assertEquals(listOf("Sara", "Sara"), told)
        }

    @Test
    fun `AC-38 AC-21 a hidden page tells within a minute`() =
        connectingPage {
            openWith(emptyList())
            plan.onHidden()

            next(listOf(1))

            assertEquals(listOf("Sara"), told)
        }

    @Test
    fun `AC-37 an alert is told when it may be and not again after the next quiet hours`() =
        connectingPage {
            openWith(emptyList())
            next(listOf(1), toTell = emptyList())
            assertEquals(emptyList(), told, "in quiet hours")

            next(listOf(1))
            assertEquals(listOf("Sara"), told)

            next(listOf(1), toTell = emptyList())
            next(listOf(1))
            assertEquals(listOf("Sara"), told)
        }

    @Test
    fun `AC-37 AC-38 an alert that was in Attention when the page opened in quiet hours is not told when they end`() =
        connectingPage {
            openWith(listOf(1), toTell = emptyList())

            next(listOf(1))
            assertEquals(emptyList(), told)

            next(listOf(2, 1))
            assertEquals(listOf("Sara"), told)
        }

    @Test
    fun `AC-10 AC-15 AC-21 after a gap nothing is told again and what came in it is told once`() =
        runTest {
            val paused = StowJson.encodeToString(PausedResponse(PausedResponse.PAUSED, HelperPlanFixtures.TOMORROW))
            val gaps: Map<String, ConnectingPage.(Boolean) -> Unit> =
                mapOf(
                    "a pause" to { on -> base.refusal = (HttpStatusCode.Forbidden to paused).takeIf { on } },
                    "no Get alerts" to { on -> if (on) base.plan = HelperPlanFixtures.plan() },
                    "no network" to { on -> base.offline = on },
                )
            gaps.forEach { (name, gap) ->
                told.clear()
                ConnectingPage(this).run {
                    openWith(listOf(1))
                    next(listOf(2, 1))
                    assertEquals(listOf("Sara"), told, name)

                    gap(true)
                    pass(5.minutes)
                    gap(false)
                    next(listOf(2, 1))
                    pass(1.minutes)
                    assertEquals(listOf("Sara"), told, "told again during or after $name")

                    gap(true)
                    pass(5.minutes)
                    gap(false)
                    next(listOf(3, 2, 1))
                    pass(1.minutes)
                    assertEquals(listOf("Sara", "Sara"), told, "what came during $name")
                }
            }
        }

    /** Whether the old plan is gone before or after the new sign-in is seen depends on who follows first. */
    @Test
    fun `AC-38 when another helper signs in what they find is not news and what comes later is`() =
        runTest {
            listOf(true, false).forEach { followsFirst ->
                told.clear()
                ConnectingPage(this).run {
                    serve(listOf(1))
                    if (followsFirst) follow()
                    open(ConnectionState.CONNECTED)
                    if (!followsFirst) follow()
                    pass(1.minutes)

                    base.account = ALEX
                    serve(listOf(7, 6))
                    session.redeem(LINK_TOKEN)
                    test.runCurrent()
                    pass(2.minutes)
                    assertEquals(emptyList(), told, "follows first: $followsFirst")

                    next(listOf(8, 7, 6))
                    assertEquals(listOf("Sara"), told, "follows first: $followsFirst")
                }
            }
        }

    @Test
    fun `AC-38 AC-5 what was told is forgotten at sign-out and what is there at the next sign-in is not news`() =
        connectingPage {
            openWith(emptyList())
            session.signOut()
            serve(listOf(1))
            pass(5.minutes)

            session.redeem(LINK_TOKEN)
            test.runCurrent()
            pass(1.minutes)

            assertEquals(emptyList(), told)
        }
}
