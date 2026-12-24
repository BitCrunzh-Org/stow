package app.stow.ui.helpers

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.RepeatRuleDto
import app.stow.api.SubtaskDto
import app.stow.api.TaskDto
import app.stow.api.helper.ProposalDto
import app.stow.client.helpers.ProposalProblem
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.pageSays
import app.stow.ui.helper.says
import app.stow.ui.helper.words
import app.stow.ui.resources.Res
import app.stow.ui.resources.day_monday
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.helper_repeat_monthly
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.helpers_proposal_approve
import app.stow.ui.resources.helpers_proposal_approve_name
import app.stow.ui.resources.helpers_proposal_approved
import app.stow.ui.resources.helpers_proposal_decline
import app.stow.ui.resources.helpers_proposal_decline_name
import app.stow.ui.resources.helpers_proposal_declined
import app.stow.ui.resources.helpers_proposal_not_added
import app.stow.ui.resources.helpers_proposal_wants
import app.stow.ui.resources.task_form_repeat_daily
import app.stow.ui.resources.task_form_repeat_none
import app.stow.ui.resources.task_type_appointment
import app.stow.ui.resources.task_type_household
import app.stow.ui.theme.StowTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/**
 * Slice 005 T-16, third part (AC-13, AC-43, AC-44): the tasks that wait for the user's yes, as Today and the Helpers
 * page both show them. Where they show is tested in [ProposalsInTodayTest] and [AskFirstScreenTest].
 *
 * API, package `app.stow.ui.helpers`:
 * - `@Composable internal fun ProposalCards(proposals: List<ProposalDto>, problem: ProposalProblem?, onAnswer: suspend
 *   (proposal: ProposalDto, approve: Boolean) -> Boolean)`: one card each in the order given, and nothing at all
 *   without any. [ProposalProblem] is that of `app.stow.client.helpers`. The answer is whether it was done.
 * - [HelpersTags] gains `proposal(id: Long)` (a card), its buttons `proposalApprove(id: Long)` and
 *   `proposalDecline(id: Long)`, `proposalProblem(id: Long)` (why the last answer was not done, in the card) and
 *   `PROPOSAL_ANSWERED` (what is said of the one just answered)
 *
 * Danish strings for the owner to read; %1$s is the task's title unless named:
 * - `helpers_proposal_wants` "%1$s vil tilføje: %2$s" (the helper's nickname, the title)
 * - `helpers_proposal_approve` "Godkend" and `helpers_proposal_decline` "Afvis"; to a screen reader
 *   `helpers_proposal_approve_name` "Godkend %1$s" and `helpers_proposal_decline_name` "Afvis %1$s"
 * - `helpers_proposal_approved` "%1$s er godkendt og kommer i planen." and `helpers_proposal_declined` "%1$s kommer
 *   ikke i planen."
 * - `helpers_proposal_not_added` "Opgaven kunne ikke komme i planen. Du kan lade den stå eller afvise den."
 * - without contact the words of `helpers_no_contact`, as on the rest of the page
 *
 * Readings:
 * - The day is said with its name and date, also for today. A task for any time of the day has no time. A task that
 *   does not repeat says nothing of repeating.
 * - The picture is decorative, as on every task, so only the type's words are tested.
 * - The check-in cards say nothing after an answer. Here a line does, read out politely, as the card alone would go
 *   without a word. It takes no focus and goes by itself after `MESSAGE_TIME`, as `helper_proposed` does on the web.
 *   Nothing is said when the answer was not done and the proposal is gone.
 */
@OptIn(ExperimentalTestApi::class)
class ProposalCardsTest {
    private val choir = CHOIR.proposed(3)
    private val stamps = STAMPS.proposed(5)
    private var shown by mutableStateOf(listOf(choir, stamps))
    private var problem by mutableStateOf<ProposalProblem?>(null)
    private val answers = mutableListOf<Pair<Long, Boolean>>()

    /** What an answer does; by default it is done, and the proposal goes. */
    private var onAnswer: (ProposalDto) -> Boolean = { answered ->
        shown = shown - answered
        true
    }

    private fun cards(test: ComposeUiTest.() -> Unit) =
        runComposeUiTest {
            setContent {
                StowTheme {
                    Column {
                        ProposalCards(shown, problem) { proposal, approve ->
                            answers += proposal.id to approve
                            onAnswer(proposal)
                        }
                    }
                }
            }
            waitForIdle()
            test()
        }

    /** [this], or what is in it, is read out when it comes. */
    private fun SemanticsNode.isPolite(): Boolean =
        config.getOrNull(SemanticsProperties.LiveRegion) == LiveRegionMode.Polite || children.any { it.isPolite() }

    private fun ComposeUiTest.assertIsPolite(tag: String) =
        assertTrue(onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().isPolite(), "$tag is read out")

    private fun ComposeUiTest.saysOf(task: TaskDto): String {
        shown = listOf(task.proposed(3))
        waitForIdle()
        return says(HelpersTags.proposal(3))
    }

    @Test
    fun `AC-13 a card says who wants to add what and when with its type points and note`() =
        cards {
            assertEquals("Bo vil tilføje: Korprøve", words(Res.string.helpers_proposal_wants, "Bo", "Korprøve"))
            val expected =
                mapOf(
                    choir to
                        listOf(
                            words(Res.string.day_thursday),
                            "17/12",
                            "10:00",
                            words(Res.string.task_type_appointment),
                            words(Res.string.helper_points, 3),
                            "Tag noder med",
                        ),
                    stamps to
                        listOf(
                            words(Res.string.day_monday),
                            "14/12",
                            words(Res.string.task_type_household),
                            words(Res.string.helper_points, 2),
                        ),
                )
            expected.forEach { (proposal, details) ->
                val said = says(HelpersTags.proposal(proposal.id))
                val wants = words(Res.string.helpers_proposal_wants, "Bo", proposal.task.title)
                (details + wants).forEach { assertTrue(it in said, "\"$it\" is not in: $said") }
            }
            assertFalse(Regex("""\d[:.]\d\d""") in says(HelpersTags.proposal(stamps.id)), "it has no time")

            val tops = shown.map { onNodeWithTag(HelpersTags.proposal(it.id)).fetchSemanticsNode().positionInRoot.y }
            assertTrue(tops[0] < tops[1], "in the order given: $tops")
        }

    @Test
    fun `AC-13 a card says how often the task comes only when it repeats`() =
        cards {
            assertFalse(words(Res.string.task_form_repeat_none) in saysOf(STAMPS))
            val daily = saysOf(STAMPS.copy(repeat = RepeatRuleDto.Daily))
            assertTrue(words(Res.string.task_form_repeat_daily) in daily, daily)
            val monthly = saysOf(STAMPS.copy(repeat = RepeatRuleDto.MonthlyOnDay(14)))
            assertTrue(words(Res.string.helper_repeat_monthly, 14) in monthly, monthly)
        }

    /** The user says yes to the whole task, so nothing of it may come as a surprise. */
    @Test
    fun `AC-13 AC-47 a card lists the subtasks of the task in order`() =
        cards {
            val steps = listOf("Finde kuverter", "Skrive adresser")
            val said = saysOf(STAMPS.copy(subtasks = steps.mapIndexed { i, title -> SubtaskDto("s$i", title) }))
            val places = steps.map { said.indexOf(it) }
            assertTrue(-1 !in places && places == places.sorted(), said)
        }

    @Test
    fun `AC-13 AC-44 the buttons say Godkend and Afvis and name the task to a screen reader`() =
        cards {
            assertEquals("Godkend", words(Res.string.helpers_proposal_approve))
            assertEquals("Afvis", words(Res.string.helpers_proposal_decline))
            shown.forEach { proposal ->
                val id = proposal.id
                val buttons =
                    listOf(
                        Triple(
                            HelpersTags.proposalApprove(id),
                            Res.string.helpers_proposal_approve,
                            Res.string.helpers_proposal_approve_name,
                        ),
                        Triple(
                            HelpersTags.proposalDecline(id),
                            Res.string.helpers_proposal_decline,
                            Res.string.helpers_proposal_decline_name,
                        ),
                    )
                buttons.forEach { (tag, label, name) ->
                    val config = onNodeWithTag(tag).fetchSemanticsNode().config
                    assertEquals(listOf(words(label)), config.getOrNull(SemanticsProperties.Text)?.map { it.text })
                    val said = config.getOrNull(SemanticsProperties.ContentDescription)
                    assertEquals(listOf(words(name, proposal.task.title)), said)
                }
                val controls = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(HelpersTags.proposal(id))))
                assertEquals(buttons.size, controls.fetchSemanticsNodes().size, "nothing else to press")
            }
        }

    @Test
    fun `AC-13 AC-44 the card goes when it is answered and what came of it is read out for a while`() =
        cards {
            assertFalse(isShown(HelpersTags.PROPOSAL_ANSWERED))

            choose(HelpersTags.proposalApprove(stamps.id))
            assertFalse(isShown(HelpersTags.proposal(stamps.id)))
            assertTrue(isShown(HelpersTags.proposal(choir.id)))
            val approved = words(Res.string.helpers_proposal_approved, "Køb frimærker")
            assertEquals(approved, says(HelpersTags.PROPOSAL_ANSWERED).trim())
            assertIsPolite(HelpersTags.PROPOSAL_ANSWERED)

            choose(HelpersTags.proposalDecline(choir.id))
            val declined = words(Res.string.helpers_proposal_declined, "Korprøve")
            assertEquals(declined, says(HelpersTags.PROPOSAL_ANSWERED).trim(), "also after the last one")
            assertEquals(listOf(stamps.id to true, choir.id to false), answers)

            mainClock.advanceTimeBy(10.seconds.inWholeMilliseconds)
            waitForIdle()
            assertEquals("", pageSays().trim())
        }

    @Test
    fun `AC-13 AC-43 an answer that was not done is said in its own card in plain words`() =
        cards {
            onAnswer = { false }
            val reasons =
                mapOf(
                    ProposalProblem.Reason.NO_CONTACT to words(Res.string.helpers_no_contact),
                    ProposalProblem.Reason.NOT_ADDED to words(Res.string.helpers_proposal_not_added),
                )
            assertEquals(ProposalProblem.Reason.entries.toSet(), reasons.keys)
            reasons.forEach { (reason, expected) ->
                choose(HelpersTags.proposalApprove(choir.id))
                problem = ProposalProblem(choir.id, reason)
                waitForIdle()

                assertEquals(expected, partSays(HelpersTags.proposalProblem(choir.id)))
                assertIsPolite(HelpersTags.proposalProblem(choir.id))
                assertTrue(expected in says(HelpersTags.proposal(choir.id)))
                assertFalse(hasPart(HelpersTags.proposalProblem(stamps.id)))
                assertFalse(isShown(HelpersTags.PROPOSAL_ANSWERED))
            }
        }

    @Test
    fun `AC-13 one already answered elsewhere goes without a word`() =
        cards {
            onAnswer = { answered ->
                shown = shown - answered
                false
            }
            choose(HelpersTags.proposalApprove(choir.id))

            assertFalse(isShown(HelpersTags.proposal(choir.id)))
            assertFalse(isShown(HelpersTags.PROPOSAL_ANSWERED))
        }
}
