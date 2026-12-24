package app.stow.ui.helpers

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.pageSays
import app.stow.ui.helper.says
import app.stow.ui.helper.words
import app.stow.ui.resources.Res
import app.stow.ui.resources.helpers_ask_first
import app.stow.ui.resources.helpers_ask_first_about
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.helpers_proposal_not_added
import app.stow.ui.resources.helpers_proposals
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-16, third part (AC-13, with AC-11, AC-15 and AC-44): "Ask me first" on the phone's Helpers page, as
 * [HelpersScreenTest]. The logic is tested in `HelpersProposalsTest` (`shared/client`) and the cards themselves in
 * [ProposalCardsTest].
 *
 * API: [HelpersTags] gains `ASK_FIRST` (the switch, with its words) and `PROPOSALS` (the section with its heading, on
 * this page only). In the section are the `ProposalCards`; there is no section without any proposal.
 *
 * Danish strings for the owner to read: `helpers_ask_first` ("Spørg mig først"), `helpers_ask_first_about` ("Du
 * godkender opgaver, %1$s tilføjer, før de kommer i planen.") and `helpers_proposals` ("Opgaver til godkendelse").
 *
 * Reading: a waiting helper has no such switch, as they have none of the others.
 */
@OptIn(ExperimentalTestApi::class)
class AskFirstScreenTest {
    private val server = HelpersPageServer()

    private fun page(test: HelpersPagePhone.() -> Unit) =
        runComposeUiTest {
            val phone = HelpersPagePhone(this, server)
            try {
                phone.open()
                phone.await(HelpersTags.HELPER)
                phone.test()
            } finally {
                phone.close()
            }
        }

    private fun HelpersPagePhone.awaitSwitch(on: Boolean) =
        awaitThat("Ask me first is $on") {
            val config = ui.onNodeWithTag(HelpersTags.ASK_FIRST).fetchSemanticsNode().config
            config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState(on)
        }

    @Test
    fun `AC-13 AC-15 the switch says what it does and works at once also during a pause`() {
        val helper = bo().helper?.copy(pausedUntil = LocalDate(2026, 12, 21))
        server.overview = NOBODY.copy(helper = helper)
        page {
            ui.onNodeWithTag(HelpersTags.ASK_FIRST).assertIsOff()
            assertEquals("Spørg mig først", words(Res.string.helpers_ask_first))
            assertTrue("Spørg mig først" in ui.says(HelpersTags.ASK_FIRST))
            val about = "Du godkender opgaver, Bo tilføjer, før de kommer i planen."
            assertEquals(about, words(Res.string.helpers_ask_first_about, "Bo"))
            assertTrue(about in ui.pageSays())

            ui.choose(HelpersTags.ASK_FIRST)
            awaitSwitch(on = true)
            assertEquals(NOBODY.copy(helper = helper?.copy(askFirst = true)), server.overview)

            ui.choose(HelpersTags.ASK_FIRST)
            awaitSwitch(on = false)
            assertEquals(NOBODY.copy(helper = helper), server.overview)
        }
    }

    @Test
    fun `AC-11 AC-13 the switch stays as it was with the reason when that failed`() {
        server.overview = bo()
        page {
            server.failing = true
            ui.choose(HelpersTags.ASK_FIRST)
            await(HelpersTags.PROBLEM)

            assertEquals(words(Res.string.helpers_no_contact), ui.says(HelpersTags.PROBLEM).trim())
            ui.onNodeWithTag(HelpersTags.ASK_FIRST).assertIsOff()
        }
    }

    @Test
    fun `AC-13 a helper who is not connected yet cannot be asked about first`() {
        server.overview = bo(waiting = true, asks = CO_PLANNER)
        page { assertFalse(ui.isShown(HelpersTags.ASK_FIRST)) }
    }

    @Test
    fun `AC-13 the tasks that wait have a section of their own until all are answered`() {
        server.overview = bo()
        page {
            assertFalse(ui.isShown(HelpersTags.PROPOSALS))

            server.proposals.waiting = listOf(CHOIR.proposed(3), STAMPS.proposed(5))
            comeBackTo()
            await(HelpersTags.PROPOSALS)
            val heading =
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading) and
                    hasText(words(Res.string.helpers_proposals)) and
                    hasAnyAncestor(hasTestTag(HelpersTags.PROPOSALS))
            ui.onNode(heading).assertExists()
            assertTrue("Tag noder med" in ui.says(HelpersTags.PROPOSALS))

            ui.choose(HelpersTags.proposalApprove(5))
            awaitGone(HelpersTags.proposal(5))
            ui.choose(HelpersTags.proposalDecline(3))
            awaitGone(HelpersTags.proposal(3))
            assertEquals(listOf(5L to true, 3L to false), server.proposals.answers)
            assertFalse(words(Res.string.helpers_proposals) in ui.pageSays())
        }
    }

    @Test
    fun `AC-13 an answer that was not done is said at the proposal and it stays`() {
        server.overview = bo()
        server.proposals.waiting = listOf(CHOIR.proposed(3))
        server.proposals.cannotBeAdded = setOf(3)
        page {
            await(HelpersTags.proposal(3))
            server.failing = true
            ui.choose(HelpersTags.proposalApprove(3))
            awaitReason(words(Res.string.helpers_no_contact))
            assertFalse(ui.isShown(HelpersTags.PROBLEM), "it is said once")

            server.failing = false
            ui.choose(HelpersTags.proposalApprove(3))
            awaitReason(words(Res.string.helpers_proposal_not_added))
            assertTrue(ui.isShown(HelpersTags.proposal(3)))
        }
    }

    private fun HelpersPagePhone.awaitReason(expected: String) {
        val tag = HelpersTags.proposalProblem(3)
        awaitThat(expected) { ui.hasPart(tag) && ui.partSays(tag) == expected }
    }
}
