package app.stow.client.helpers

import app.stow.api.Routes
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelpersResponse
import app.stow.client.auth.ALEX
import app.stow.client.auth.LINK_TOKEN
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 005 T-16, third part (AC-13, with AC-11, AC-15, AC-16 and AC-45): "Ask me first" in the logic of the user's
 * phone. How the app calls it, and what is shown, is tested in `shared/ui`.
 *
 * API, added to what [HelpersTest] describes:
 * - `suspend fun Helpers.askFirst(on: Boolean): Boolean`, a setting as the others there. Whether it is on is
 *   `ConnectedHelperDto.askFirst` in `HelpersState.now`.
 * - `suspend fun Helpers.approve(proposal: ProposalDto): Boolean` and `decline(proposal: ProposalDto): Boolean`: true
 *   only when the server has done it, and then the task is added or dropped.
 * - `suspend fun Helpers.refresh()`: asks the server how it is, for each time the app syncs. As `load()`, but one that
 *   fails changes nothing and says nothing. Both ask for the proposals too when a settled helper is connected.
 * - `HelpersState` gains, last, `val proposals: List<ProposalDto> = emptyList()` (oldest first, as the server gives
 *   them) and `val proposalProblem: ProposalProblem? = null`
 * - `data class ProposalProblem(val proposalId: Long, val reason: Reason)` with the nested
 *   `enum class Reason { NO_CONTACT, NOT_ADDED }`: why the last answer to that proposal was not done. It is apart from
 *   `problem`, which is about the Helpers page.
 * - In `StowApi`, as the other requests there: `askFirst(active: Boolean)`, `proposals()` and
 *   `answerProposal(id: Long, approve: Boolean)`
 *
 * Readings:
 * - NOT_ADDED stays with its proposal through a refresh, or the sync after an answer would take it away unread.
 *   NO_CONTACT goes when there is contact again.
 * - An answer to a proposal that no longer waits (404) is not a problem: the list is asked for again, and when that
 *   fails the proposal is gone all the same.
 * - When the helper is removed their proposals go at once, as they do on the server.
 */
class HelpersProposalsTest {
    private val nextWeek = LocalDate(2026, 12, 21)
    private val stamps = proposal(3, "Køb frimærker")
    private val choir = proposal(5, "Korprøve")
    private val nothing = HelpersState(now = null, made = null, problem = null)

    private fun askedFirst(on: Boolean = true) = HelpersResponse(null, bo().helper?.copy(askFirst = on))

    /** Bo is connected, both tasks wait and the phone knows it. */
    private suspend fun HelpersPhone.withBoth() {
        server.overview = askedFirst()
        server.proposals.waiting = listOf(stamps, choir)
        helpers.refresh()
        assertEquals(listOf(stamps, choir), state.proposals)
    }

    @Test
    fun `AC-13 AC-15 Ask me first is off until it is switched on and can be switched during a pause`() =
        helpersTest {
            open(bo())
            assertEquals(false, state.now?.helper?.askFirst)

            assertTrue(helpers.askFirst(on = true))
            assertEquals(HelpersState(askedFirst(), made = null, problem = null), state)
            assertEquals(askedFirst(), server.overview)

            assertTrue(helpers.pause(nextWeek))
            assertTrue(helpers.askFirst(on = false))
            assertEquals(bo().helper?.copy(pausedUntil = nextWeek), state.now?.helper)
        }

    @Test
    fun `AC-11 AC-13 a switch that fails goes back and says why and a double tap is sent once`() =
        helpersTest {
            open(bo())
            server.offline = true
            assertFalse(helpers.askFirst(on = true))
            assertEquals(HelpersState(bo(), made = null, problem = HelpersProblem.NO_CONTACT), state)
            server.offline = false
            open()
            assertEquals(bo(), state.now, "nothing is sent later")

            val done = mutableListOf<Boolean>()
            whileSlow({ done += helpers.askFirst(on = true) }, { done += helpers.askFirst(on = true) })
            assertEquals(listOf(true, true), done)
            assertEquals(1, server.sent.size, "${server.sent}")

            val left = NOBODY.copy(ended = listOf(EndedConnectionDto(31, "Bo")))
            server.overview = left
            assertFalse(helpers.askFirst(on = false))
            assertEquals(HelpersState(left, made = null, problem = HelpersProblem.OUT_OF_DATE), state)
        }

    @Test
    fun `AC-13 proposals are asked for with the page and with each sync but only with a connected helper`() =
        helpersTest {
            server.proposals.waiting = listOf(stamps, choir)
            listOf(NOBODY, bo(waiting = true, asks = 5L to CO_PLANNER)).forEach { without ->
                server.overview = without
                helpers.refresh()
                helpers.load()
                assertEquals(HelpersState(without, made = null, problem = null), state)
            }
            assertFalse(Routes.HELPERS_PROPOSALS in server.reads)

            val asks: List<suspend () -> Unit> = listOf({ helpers.refresh() }, { helpers.load() })
            asks.forEach { ask ->
                // They also wait after Ask me first is switched off again, and during a pause.
                server.overview = HelpersResponse(null, bo().helper?.copy(pausedUntil = nextWeek))
                server.proposals.waiting = listOf(stamps, choir)
                ask()
                assertEquals(listOf(stamps, choir), state.proposals)

                server.proposals.waiting = listOf(choir)
                ask()
                assertEquals(listOf(choir), state.proposals, "one is answered on another phone")
            }
        }

    @Test
    fun `AC-13 a refresh that fails says nothing and keeps what is known`() =
        helpersTest {
            server.overview = askedFirst()
            server.proposals.waiting = listOf(stamps)
            server.offline = true
            helpers.refresh()
            assertEquals(nothing, state)
            server.offline = false

            withBoth()
            val known = state
            server.offline = true
            helpers.refresh()
            assertEquals(known, state)

            server.offline = false
            server.proposals.readsFail = true
            helpers.refresh()
            assertEquals(known, state)
            helpers.load()
            assertEquals(known.proposals, state.proposals)
        }

    @Test
    fun `AC-13 an answer is carried out and only that proposal goes`() =
        helpersTest {
            withBoth()

            assertTrue(helpers.approve(choir))
            assertEquals(HelpersState(askedFirst(), null, null, proposals = listOf(stamps)), state)
            assertTrue(helpers.decline(stamps))
            assertEquals(HelpersState(askedFirst(), null, null), state)

            assertEquals(listOf(choir.id), server.proposals.approved)
            assertEquals(listOf(stamps.id), server.proposals.declined)
        }

    @Test
    fun `AC-13 without contact the answer is not done and not sent later and the proposal stays`() =
        helpersTest {
            withBoth()
            val known = state
            server.offline = true

            val answers: List<suspend () -> Boolean> = listOf({ helpers.approve(choir) }, { helpers.decline(choir) })
            answers.forEach { answer ->
                assertFalse(answer())
                val problem = ProposalProblem(choir.id, ProposalProblem.Reason.NO_CONTACT)
                assertEquals(known.copy(proposalProblem = problem), state)
            }

            server.offline = false
            helpers.refresh()
            assertEquals(known, state)
            assertEquals(emptyList(), server.sent)
        }

    @Test
    fun `AC-13 an approval whose answer is lost is seen at the next sync`() =
        helpersTest {
            withBoth()
            server.loseAnswer = true

            assertFalse(helpers.approve(choir))
            assertEquals(ProposalProblem.Reason.NO_CONTACT, state.proposalProblem?.reason)
            helpers.refresh()

            assertEquals(HelpersState(askedFirst(), null, null, proposals = listOf(stamps)), state)
        }

    @Test
    fun `AC-13 a proposal already answered elsewhere goes quietly also when the list cannot be read again`() =
        helpersTest {
            val later = proposal(8, "Ring til Ida")
            listOf(false, true).forEach { readsFail ->
                withBoth()
                server.proposals.waiting = listOf(stamps, later)
                server.readsFail = readsFail

                assertFalse(helpers.approve(choir))

                val left = if (readsFail) listOf(stamps) else listOf(stamps, later)
                assertEquals(HelpersState(askedFirst(), null, null, proposals = left), state)
                server.readsFail = false
            }
        }

    @Test
    fun `AC-13 a task that could not be added stays and that is said until it is answered`() =
        helpersTest {
            withBoth()
            server.proposals.cannotBeAdded += choir.id

            assertFalse(helpers.approve(choir))
            val notAdded = ProposalProblem(choir.id, ProposalProblem.Reason.NOT_ADDED)
            val expected = HelpersState(askedFirst(), null, null, listOf(stamps, choir), notAdded)
            assertEquals(expected, state)
            helpers.refresh()
            assertEquals(expected, state)

            assertTrue(helpers.decline(choir))
            assertNull(state.proposalProblem)
            assertEquals(listOf(stamps), state.proposals)
        }

    @Test
    fun `AC-13 a double press sends once and of two answers the first counts`() =
        helpersTest {
            withBoth()
            val done = mutableListOf<Boolean>()

            whileSlow({ done += helpers.approve(choir) }, { done += helpers.approve(choir) })
            assertEquals(1, server.sent.size, "${server.sent}")
            assertEquals(listOf(true, true), done)

            whileSlow({ helpers.approve(stamps) }, { helpers.decline(stamps) })
            assertEquals(listOf(choir.id, stamps.id), server.proposals.approved)
            assertEquals(emptyList(), server.proposals.declined)
            assertEquals(HelpersState(askedFirst(), null, null), state)
        }

    @Test
    fun `AC-13 AC-16 the proposals go with the helper also when the page cannot be read again`() =
        helpersTest {
            listOf(false, true).forEach { readsFail ->
                withBoth()
                server.readsFail = readsFail

                assertTrue(helpers.remove())

                assertEquals(HelpersState(NOBODY, made = null, problem = null), state)
                server.readsFail = false
            }

            withBoth()
            server.overview = NOBODY.copy(ended = listOf(EVA_LEFT))
            helpers.refresh()
            assertEquals(emptyList(), state.proposals, "the helper has left")
        }

    @Test
    fun `AC-13 AC-45 signing out drops the proposals and what comes too late is not shown to the next one`() =
        helpersTest {
            withBoth()
            whileSlow({ helpers.refresh() }, { session.signOut() })
            assertEquals(nothing, state)

            server.account = ALEX
            session.redeem(LINK_TOKEN)
            test.runCurrent()
            assertEquals(nothing, state)
        }
}
