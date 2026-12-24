package app.stow.client.helpers

import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelpersResponse
import app.stow.api.helper.PermissionsChanged
import app.stow.client.auth.ALEX
import app.stow.client.auth.LINK_TOKEN
import app.stow.client.auth.SessionState
import app.stow.client.sync.SYNC_START
import app.stow.domain.helper.Permission
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

/**
 * Slice 005 T-8 (AC-6, AC-8, AC-11, AC-45): the logic of the phone's Helpers page.
 *
 * API chosen here, package `app.stow.client.helpers` (the user's side; `client.helper` is the helper's web app):
 * - `class Helpers(api: StowApi, session: SessionManager)`, one for the whole app, with `val state:
 *   StateFlow<HelpersState>`, `fun start(scope: CoroutineScope): Job` (follows the session) and `suspend fun load()`,
 *   for each time the page is opened or the app comes back to it
 * - `suspend fun invite(permissions: Set<Permission>): Boolean`, by default Support, `cancelInvitation()`,
 *   `change(permission: Permission, on: Boolean)`, `approve(request: PermissionRequestDto, permissions:
 *   Set<Permission>)`, by default those asked for, and `decline(request: PermissionRequestDto)`; each is true only
 *   when the server has done it. The request is the one the user saw, so no other is ever answered.
 * - `data class HelpersState(val now: HelpersResponse?, val made: InvitationResponse?, val problem: HelpersProblem?)`:
 *   the server's last answer (null before the first), the link and code while that invitation is the open one, and
 *   why the last thing was not done. All null when signed out.
 * - `enum class HelpersProblem { NO_CONTACT, OUT_OF_DATE }`; OUT_OF_DATE comes with a fresh answer in `now`
 * - `val ConnectedHelperDto.asked: PermissionsChanged?`: what the request adds to and takes from their permissions
 *
 * Five new functions on `StowApi` send the requests. Nothing here is given the store or the action queue.
 */
class HelpersTest {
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
                { helpers.change(Permission.GET_ALERTS, on = false) },
                { helpers.change(Permission.SEE_PLAN, on = false) },
            )

            val expected = bo(SUPPORT + Permission.MARK - Permission.GET_ALERTS)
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
    fun `AC-6 AC-8 a double tap sends one request and both taps get its answer`() =
        helpersTest {
            val done = mutableListOf<Boolean>()
            val taps: List<Pair<HelpersResponse, suspend () -> Boolean>> =
                listOf(
                    NOBODY to { helpers.invite() },
                    bo(asks = 6L to CO_PLANNER) to { helpers.approve(request) },
                    bo() to { helpers.change(Permission.MARK, on = true) },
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
    fun `AC-15 a paused helper with setup rights is shown as that`() =
        helpersTest {
            val paused =
                bo().helper?.copy(setupUntil = SYNC_START + 5.hours, pausedUntil = LocalDate(2026, 12, 21))
            open(NOBODY.copy(helper = paused))
            assertEquals(paused, helper)

            assertTrue(helpers.change(Permission.MARK, on = true))

            assertEquals(paused?.pausedUntil, helper?.pausedUntil)
            assertEquals(SUPPORT + Permission.MARK, permissions)
        }
}
