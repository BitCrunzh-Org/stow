package app.stow.client.helpers

import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.PermissionsChanged
import app.stow.client.auth.ALEX
import app.stow.client.auth.KIM
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.SessionState
import app.stow.domain.helper.Permission
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-8 and T-10 (AC-6, AC-8, AC-11, AC-14 to AC-16, AC-45): the logic of the phone's Helpers page.
 *
 * API chosen here, package `app.stow.client.helpers` (the user's side; `client.helper` is the helper's web app):
 * - `class Helpers(api: StowApi, session: SessionManager)`, one for the whole app, with `val state:
 *   StateFlow<HelpersState>`, `fun start(scope: CoroutineScope): Job` (follows the session) and `suspend fun load()`,
 *   for each time the page is opened or the app comes back to it
 * - `suspend fun invite(permissions: Set<Permission>): Boolean`, by default Support, `cancelInvitation()`,
 *   `change(permission: Permission, on: Boolean)`, `approve(request: PermissionRequestDto, permissions:
 *   Set<Permission>)`, by default those asked for, and `decline(request: PermissionRequestDto)`; each is true only
 *   when the server has done it. The request is the one the user saw, so no other is ever answered.
 * - T-10, each as those above: `setupRights(on: Boolean)`, `pause(until: LocalDate)`, `resume()`, `remove()` (also
 *   turns a waiting helper away) and `confirmEnded(note: EndedConnectionDto)`, which never ends a connection
 * - `data class HelpersState(val now: HelpersResponse?, val made: InvitationResponse?, val problem: HelpersProblem?)`:
 *   the server's last answer (null before the first), the link and code while that invitation is the open one, and
 *   why the last thing was not done. All null when signed out.
 * - `enum class HelpersProblem { NO_CONTACT, OUT_OF_DATE }`; OUT_OF_DATE comes with a fresh answer in `now`
 * - `val ConnectedHelperDto.asked: PermissionsChanged?`: what the request adds to and takes from their permissions
 *
 * `StowApi` has a function for each request, those of T-10 being `setupHelper(active: Boolean)`,
 * `pauseHelper(until: LocalDate?)`, `removeHelper()` and `confirmEnded(noteId: Long)`. Nothing here is given the
 * store or the action queue.
 *
 * Readings: a day the server refuses to pause until is no longer to come, as after midnight, so that is OUT_OF_DATE.
 * A request begun by one account may still go out with that account's token when another signs in, never with the
 * other's (review note on PR 204); how is up to the implementation, and the new session must live on.
 */
class HelpersTest {
    private val nextWeek = LocalDate(2026, 12, 21)
    private val HelpersPhone.helper get() = state.now?.helper
    private val HelpersPhone.permissions get() = helper?.permissions?.toSet()
    private val HelpersPhone.request get() = checkNotNull(helper?.request)

    private fun HelpersPhone.assertInvitation(number: Int) {
        assertEquals(linkOf(number), state.made?.link)
        assertEquals(codeOf(number), state.made?.code)
        assertEquals(endOf(number), state.made?.expiresAt)
        assertNotNull(state.now?.invitation)
    }

    @Test
    fun `AC-6 an invitation offers Support and its link and code stay while it is open`() =
        helpersTest {
            assertEquals(HelpersState(now = null, made = null, problem = null), state)
            open()
            assertEquals(NOBODY, state.now)

            assertTrue(helpers.invite())
            assertInvitation(1)
            assertEquals(
                SUPPORT,
                state.now
                    ?.invitation
                    ?.permissions
                    ?.toSet(),
            )

            open()
            assertInvitation(1)
        }

    @Test
    fun `AC-6 after a restart only that an invitation is open and until when is known`() =
        helpersTest {
            assertTrue(helpers.invite(CO_PLANNER))

            val restarted = startHelpers()
            restarted.load()

            assertEquals(server.overview, restarted.state.value.now)
            assertEquals(
                CO_PLANNER,
                restarted.state.value.now
                    ?.invitation
                    ?.permissions
                    ?.toSet(),
            )
            assertNull(restarted.state.value.made)
        }

    @Test
    fun `AC-6 a new invitation replaces the open one also when its answer is lost`() =
        helpersTest {
            helpers.invite()
            assertTrue(helpers.invite(CO_PLANNER))
            assertInvitation(2)
            assertEquals(
                CO_PLANNER,
                state.now
                    ?.invitation
                    ?.permissions
                    ?.toSet(),
            )

            server.loseAnswer = true
            assertFalse(helpers.invite())
            assertEquals(HelpersProblem.NO_CONTACT, state.problem)
            open()

            assertNull(state.made, "the link that was replaced no longer works")
            assertEquals(server.overview, state.now)
        }

    @Test
    fun `AC-6 a cancelled invitation is gone and a helper who had just answered it is shown`() =
        helpersTest {
            listOf(NOBODY, bo()).forEach { meanwhile ->
                server.overview = NOBODY
                helpers.invite()
                if (meanwhile != NOBODY) server.overview = meanwhile

                assertTrue(helpers.cancelInvitation())

                assertEquals(HelpersState(now = meanwhile, made = null, problem = null), state)
            }
        }

    @Test
    fun `AC-45 the link and code are not in the printed state and go when the user signs out`() =
        helpersTest {
            helpers.invite()
            listOf(linkOf(1), codeOf(1)).forEach { assertFalse(it in "$state $helpers", "printed") }

            session.signOut()
            test.runCurrent()

            assertEquals(HelpersState(now = null, made = null, problem = null), state)
        }

    @Test
    fun `AC-45 nothing of one account is shown to the next one`() =
        helpersTest {
            helpers.invite()
            server.account = ALEX
            session.redeem(LINK_TOKEN)
            test.runCurrent()
            assertEquals(HelpersState(now = null, made = null, problem = null), state)

            server.overview = NOBODY
            whileSlow({ helpers.invite() }, { session.signOut() })

            assertEquals(HelpersState(now = null, made = null, problem = null), state, "an answer that came too late")
        }

    @Test
    fun `AC-8 a waiting helper's request is shown against the offer`() =
        helpersTest {
            open(bo(waiting = true, asks = 5L to CO_PLANNER - Permission.GET_ALERTS))

            assertEquals(true, helper?.waiting)
            // Editing all tasks covers editing those the helper added, so nothing is given up there.
            val added = listOf(Permission.EDIT_ALL, Permission.MOVE_TASKS)
            assertEquals(PermissionsChanged(added, listOf(Permission.GET_ALERTS)), helper?.asked)
            open(bo())
            assertNull(helper?.asked)
        }

    @Test
    fun `AC-8 the user approves or adjusts or declines and the helper is connected`() =
        helpersTest {
            val adjusted = SUPPORT + Permission.MOVE_TASKS
            val answers: List<Pair<Set<Permission>, suspend () -> Boolean>> =
                listOf(
                    CO_PLANNER to { helpers.approve(request) },
                    adjusted to { helpers.approve(request, adjusted - Permission.SEE_PLAN) },
                    // The user made the offer, so it stands.
                    SUPPORT to { helpers.decline(request) },
                )
            answers.forEach { (permissions, answer) ->
                open(bo(waiting = true, asks = 5L to CO_PLANNER))

                assertTrue(answer())

                assertEquals(HelpersState(now = bo(permissions), made = null, problem = null), state)
                assertEquals(bo(permissions), server.overview)
            }
        }

    @Test
    fun `AC-11 a later request changes nothing until it is answered`() =
        helpersTest {
            open(bo(asks = 6L to CO_PLANNER))
            assertEquals(SUPPORT, permissions)
            assertTrue(helpers.change(Permission.ANSWER_SLIDING, on = false))
            assertEquals(6L, request.id)

            assertTrue(helpers.decline(request))
            assertEquals(SUPPORT - Permission.ANSWER_SLIDING, permissions)

            open(bo(asks = 7L to CO_PLANNER))
            assertTrue(helpers.approve(request))
            assertEquals(bo(CO_PLANNER), state.now)
        }

    @Test
    fun `AC-11 switches tapped one after another all count also while the page loads`() =
        helpersTest {
            open(bo())

            whileSlow(
                { helpers.load() },
                { helpers.change(Permission.MARK, on = true) },
                { helpers.pause(nextWeek) },
                { helpers.change(Permission.GET_ALERTS, on = false) },
                { helpers.setupRights(on = true) },
                { helpers.change(Permission.SEE_PLAN, on = false) },
            )

            val switched = bo(SUPPORT + Permission.MARK - Permission.GET_ALERTS)
            val expected =
                NOBODY.copy(helper = switched.helper?.copy(setupUntil = SETUP_END, pausedUntil = nextWeek))
            assertEquals(expected, server.overview)
            assertEquals(expected, state.now)
        }

    @Test
    fun `AC-11 what is out of date is not done and what is true now is shown`() =
        helpersTest {
            val shown = bo(asks = 6L to CO_PLANNER)
            val left = NOBODY.copy(ended = listOf(EndedConnectionDto(31, "Bo")))
            val cases: List<Triple<String, HelpersResponse, suspend () -> Boolean>> =
                listOf(
                    Triple("another request", bo(asks = 7L to SUPPORT + Permission.PUSH_DAY)) {
                        helpers.approve(request)
                    },
                    Triple("settled on another phone", bo(CO_PLANNER)) { helpers.decline(request) },
                    Triple("the helper has left", left) { helpers.change(Permission.MARK, on = true) },
                    Triple("left before setup", left) { helpers.setupRights(on = true) },
                    Triple("left before a pause", left) { helpers.pause(nextWeek) },
                    Triple("a day that has come", shown) { helpers.pause(HELPERS_TODAY) },
                    Triple("a helper after all", bo()) { helpers.invite() },
                )
            cases.forEach { (name, meanwhile, action) ->
                open(shown)
                server.overview = meanwhile

                assertFalse(action(), name)

                assertEquals(HelpersState(meanwhile, made = null, problem = HelpersProblem.OUT_OF_DATE), state, name)
                assertEquals(meanwhile, server.overview, name)
            }
        }

    @Test
    fun `AC-11 without contact nothing is said to be done and nothing is sent later`() =
        helpersTest {
            server.offline = true
            open()
            assertEquals(HelpersState(now = null, made = null, problem = HelpersProblem.NO_CONTACT), state)

            val cases: List<Pair<HelpersResponse, List<suspend () -> Boolean>>> =
                listOf(
                    NOBODY to listOf({ helpers.invite() }, { helpers.cancelInvitation() }),
                    bo(asks = 6L to CO_PLANNER) to
                        listOf(
                            { helpers.change(Permission.MARK, on = true) },
                            { helpers.approve(request) },
                            { helpers.decline(request) },
                            { helpers.setupRights(on = true) },
                            { helpers.pause(nextWeek) },
                            { helpers.resume() },
                            { helpers.remove() },
                            { helpers.confirmEnded(EVA_LEFT) },
                        ),
                )
            cases.forEach { (before, actions) ->
                server.offline = false
                open(before)
                server.offline = true
                actions.forEach { action ->
                    assertFalse(action())
                    assertEquals(HelpersState(before, made = null, problem = HelpersProblem.NO_CONTACT), state)
                }
            }

            server.offline = false
            open()

            assertEquals(HelpersState(bo(asks = 6L to CO_PLANNER), made = null, problem = null), state)
            assertEquals(emptyList(), server.sent)
        }

    @Test
    fun `AC-11 a 401 shows the sign-in screen and leaves nothing behind`() =
        helpersTest {
            open(bo())
            server.unauthorized = true

            assertFalse(helpers.change(Permission.MARK, on = true))
            test.runCurrent()

            assertEquals(SessionState.SIGNED_OUT, session.state.value)
            assertEquals(HelpersState(now = null, made = null, problem = null), state)
        }

    @Test
    fun `AC-6 AC-8 AC-14 AC-16 a double tap sends one request and both taps get its answer`() =
        helpersTest {
            val done = mutableListOf<Boolean>()
            val taps: List<Pair<HelpersResponse, suspend () -> Boolean>> =
                listOf(
                    NOBODY to { helpers.invite() },
                    bo(asks = 6L to CO_PLANNER) to { helpers.approve(request) },
                    bo() to { helpers.change(Permission.MARK, on = true) },
                    bo() to { helpers.setupRights(on = true) },
                    bo() to { helpers.pause(nextWeek) },
                    bo() to { helpers.remove() },
                    NOBODY.copy(ended = listOf(EVA_LEFT)) to { helpers.confirmEnded(EVA_LEFT) },
                )
            taps.forEach { (before, tap) ->
                open(before)
                server.sent.clear()
                done.clear()

                whileSlow({ done += tap() }, { done += tap() })

                assertEquals(1, server.sent.size, "${server.sent}")
                assertEquals(listOf(true, true), done)
                assertNull(state.problem)
            }
        }

    @Test
    fun `AC-14 AC-15 setup rights and a pause are given and ended beside the chosen permissions`() =
        helpersTest {
            open(bo())
            assertTrue(helpers.setupRights(on = true))
            assertEquals(SETUP_END, helper?.setupUntil)
            assertTrue(helpers.pause(nextWeek))
            assertTrue(helpers.change(Permission.MARK, on = true))
            assertEquals(server.overview, state.now)
            assertEquals(nextWeek, helper?.pausedUntil)

            assertTrue(helpers.setupRights(on = false))
            assertNull(helper?.setupUntil)
            assertEquals(nextWeek, helper?.pausedUntil, "the pause goes on")
            assertTrue(helpers.resume())

            assertEquals(HelpersState(bo(SUPPORT + Permission.MARK), made = null, problem = null), state)
        }

    @Test
    fun `AC-16 a removed helper is gone also when they waited or the page cannot be read again`() =
        helpersTest {
            listOf(bo(), bo(waiting = true, asks = 5L to CO_PLANNER)).forEach { before ->
                listOf(false, true).forEach { readsFail ->
                    open(before)
                    server.readsFail = readsFail

                    assertTrue(helpers.remove())

                    assertEquals(HelpersState(NOBODY, made = null, problem = null), state)
                    assertEquals(NOBODY, server.overview)
                    server.readsFail = false
                }
            }
        }

    @Test
    fun `AC-16 confirming that a connection has ended takes that note away and no helper`() =
        helpersTest {
            val other = EndedConnectionDto(32, "Ida")
            listOf(false, true).forEach { readsFail ->
                open(bo().copy(ended = listOf(EVA_LEFT, other)))
                server.readsFail = readsFail

                assertTrue(helpers.confirmEnded(EVA_LEFT))

                val expected = bo().copy(ended = listOf(other))
                assertEquals(HelpersState(expected, made = null, problem = null), state)
                assertEquals(expected, server.overview)
                server.readsFail = false
            }
        }

    @Test
    fun `AC-45 nothing goes out in the name of another account that signs in at that moment`() =
        helpersTest {
            val asking = bo(asks = 6L to CO_PLANNER).copy(ended = listOf(EVA_LEFT))
            val actions: List<Pair<HelpersResponse, suspend () -> Boolean>> =
                listOf(
                    NOBODY to { helpers.invite() },
                    NOBODY to { helpers.cancelInvitation() },
                    asking to { helpers.change(Permission.MARK, on = true) },
                    asking to { helpers.approve(request) },
                    asking to { helpers.decline(request) },
                    asking to { helpers.setupRights(on = true) },
                    asking to { helpers.pause(nextWeek) },
                    asking to { helpers.resume() },
                    asking to { helpers.remove() },
                    asking to { helpers.confirmEnded(EVA_LEFT) },
                )
            actions.forEachIndexed { index, (before, action) ->
                val next = if (index % 2 == 0) ALEX else KIM
                open(before)
                server.sent.clear()
                server.sentWith.clear()
                val sessionBefore = session.sessionNumber.value
                signInBeforeTokenIsRead(next)

                val done = action()
                test.runCurrent()

                assertEquals(sessionBefore + 1, session.sessionNumber.value, "$index: only the sign-in counts")
                assertEquals(SessionState.SIGNED_IN, session.state.value, "$index")
                assertFalse(tokenOf(next) in server.sentWith, "$index: ${server.sent} in the name of $next")
                assertEquals(server.sent.isNotEmpty(), done, "$index: true only when the server has done it")
                assertEquals(HelpersState(now = null, made = null, problem = null), state, "$index")
            }
        }
}
