package app.stow.ui.helpers

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.api.TaskDto
import app.stow.client.checkins.CheckInQuestion
import app.stow.domain.CheckInKind
import app.stow.ui.checkins.CheckInCard
import app.stow.ui.checkins.CheckInTags
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.pageSays
import app.stow.ui.helper.words
import app.stow.ui.nav.ShellTags
import app.stow.ui.next.NextFixtures.openTask
import app.stow.ui.resources.Res
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.helpers_out_of_date
import app.stow.ui.settings.SettingsPage
import app.stow.ui.settings.SettingsTags
import app.stow.ui.settings.page
import app.stow.ui.today.TodayTags
import app.stow.ui.week.WeekTags
import kotlinx.coroutines.CompletableDeferred
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-16, third part (AC-13): the helper's proposals in Today, in the whole app ([app.stow.ui.StowApp]) over
 * a fake server. How a card looks and what it says is tested in [ProposalCardsTest].
 *
 * API: `CheckInTags.AREA`, around all the cards at the top of Today, which scroll together.
 *
 * Readings:
 * - The app calls `Helpers.refresh()` for each sync, and it syncs when it comes to the front, so nothing in the app
 *   shells changes. An approved task is synced for at once, also when the page it was approved on is left meanwhile.
 * - Several check-in cards all show, and scroll in at most 360 dp. The proposals join them in that same room, below
 *   the questions, so the list keeps its place however many there are.
 * - When there is nothing to show, Today says nothing of helpers, also when the server cannot be reached.
 */
@OptIn(ExperimentalTestApi::class)
class ProposalsInTodayTest {
    private val phoneZone = TimeZone.getDefault()
    private val server = HelpersPageServer()
    private val laundry = openTask("laundry", "Vasketøj").copy(date = MONDAY)
    private val laundryRow = TodayTags.row("occ-laundry")
    private val stampsRow = TodayTags.row("occ-stamps")

    @BeforeTest
    fun inCopenhagen() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Copenhagen"))

    @AfterTest
    fun backHome() = TimeZone.setDefault(phoneZone)

    /** Kim's app in Today with the laundry on the list, once that shows. */
    private fun app(test: HelpersPagePhone.() -> Unit) =
        runComposeUiTest {
            if (server.proposals.plan == null) server.proposals.planWith(laundry)
            val phone = HelpersPagePhone(this, server)
            try {
                phone.openApp()
                phone.await(laundryRow)
                phone.test()
            } finally {
                phone.close()
            }
        }

    private fun boProposes(vararg tasks: TaskDto) {
        server.overview = bo()
        server.proposals.waiting = tasks.mapIndexed { index, task -> task.proposed(index + 1L) }
    }

    /** Presses the control tagged [tag] on the Helpers page, which lies over Today with the same cards. */
    private fun HelpersPagePhone.chooseOnPage(tag: String) =
        ui
            .onAllNodesWithTag(tag)
            .filterToOne(hasAnyAncestor(hasTestTag(HelpersTags.PROPOSALS)))
            .performScrollTo()
            .performClick()

    @Test
    fun `AC-13 a task the helper adds comes above the list in Today at the next sync`() {
        server.overview = bo()
        app {
            assertFalse(ui.isShown(HelpersTags.proposal(1)))

            boProposes(STAMPS)
            sync()
            await(HelpersTags.proposal(1))

            val card = ui.onNodeWithTag(HelpersTags.proposal(1)).fetchSemanticsNode().boundsInRoot
            val row = ui.onNodeWithTag(laundryRow).fetchSemanticsNode().positionInRoot
            assertTrue(card.height > 0 && card.bottom <= row.y, "$card is not above $row")
            assertFalse(ui.isShown(stampsRow), "it is not in the plan")
        }
    }

    @Test
    fun `AC-13 the card is in Today for today only`() {
        boProposes(STAMPS)
        app {
            await(HelpersTags.proposal(1))
            ui.choose(ShellTags.tab(AppViewDto.NEXT))
            assertFalse(ui.isShown(HelpersTags.proposal(1)))

            ui.choose(ShellTags.tab(AppViewDto.WEEK))
            assertFalse(ui.isShown(HelpersTags.proposal(1)))
            ui.choose(WeekTags.dayHeading(MONDAY))
            await(WeekTags.DAY_TITLE)
            assertFalse(ui.isShown(HelpersTags.proposal(1)), "a day opened from the week")

            ui.choose(ShellTags.tab(AppViewDto.TODAY))
            await(HelpersTags.proposal(1))
        }
    }

    @Test
    fun `AC-13 an approved task is in the list at once and a declined one just goes`() {
        boProposes(STAMPS, CHOIR)
        app {
            await(HelpersTags.proposal(2))
            ui.choose(HelpersTags.proposalApprove(1))
            await(stampsRow)
            awaitGone(HelpersTags.proposal(1))

            ui.choose(HelpersTags.proposalDecline(2))
            awaitGone(HelpersTags.proposal(2))
            assertEquals(listOf(1L to true, 2L to false), server.proposals.answers)
        }
    }

    @Test
    fun `AC-13 a task approved on the Helpers page is in the list also when the page is left before the answer`() {
        boProposes(STAMPS)
        val slow = CompletableDeferred<Unit>().also { server.proposals.gate = it }
        app {
            ui.choose(ShellTags.SETTINGS_BUTTON)
            ui.choose(SettingsTags.page(SettingsPage.HELPERS))
            await(HelpersTags.PROPOSALS)
            chooseOnPage(HelpersTags.proposalApprove(1))
            awaitThat("the server has the answer") { server.proposals.answers.isNotEmpty() }
            ui.choose(SettingsTags.CLOSE)
            awaitGone(HelpersTags.PROPOSALS)
            slow.complete(Unit)

            await(stampsRow)
            awaitGone(HelpersTags.proposal(1))
        }
    }

    @Test
    fun `AC-13 without contact the card stays with the reason and nothing is sent later`() {
        boProposes(STAMPS)
        app {
            await(HelpersTags.proposal(1))
            server.failing = true
            ui.choose(HelpersTags.proposalApprove(1))
            val reason = HelpersTags.proposalProblem(1)
            awaitThat("the reason") { ui.hasPart(reason) }
            assertEquals(words(Res.string.helpers_no_contact), ui.partSays(reason))

            server.failing = false
            sync()
            awaitThat("contact again") { !ui.hasPart(reason) }
            assertTrue(ui.isShown(HelpersTags.proposal(1)))
            assertEquals(emptyList(), server.proposals.answers)
        }
    }

    @Test
    fun `AC-13 without a helper or before anything is known Today says nothing of it`() {
        listOf(false, true).forEach { failing ->
            server.overview = if (failing) bo() else NOBODY
            server.failing = failing
            app {
                // Requests take turns, so the first is done when the second comes.
                repeat(2) {
                    val before = server.asked
                    sync()
                    awaitThat("the app asks") { server.asked > before }
                }
                ui.waitForIdle()

                assertFalse(ui.isShown(CheckInTags.AREA), "failing: $failing")
                listOf(Res.string.helpers_no_contact, Res.string.helpers_out_of_date).forEach {
                    assertFalse(words(it) in ui.pageSays(), "failing: $failing")
                }
            }
        }
    }

    @Test
    fun `AC-13 many proposals and a question scroll together in limited room above the list`() {
        server.proposals.planWith(laundry)
        val sliding = SignalDto(SignalKindDto.KEEPS_SLIDING, laundry.id, MONDAY)
        server.proposals.plan = server.proposals.plan?.copy(signals = listOf(sliding))
        val question = CheckInQuestion(CheckInKind.KEEPS_SLIDING, laundry.id, MONDAY, "occ-laundry", null)
        val card = CheckInTags.card(CheckInCard(question, laundry.title))
        boProposes(CHOIR, STAMPS, CHOIR, STAMPS, CHOIR)
        app {
            val cards = listOf(card) + (1L..5L).map { HelpersTags.proposal(it) }
            cards.forEach { await(it) }

            val inArea = hasAnyAncestor(hasTestTag(CheckInTags.AREA))
            val nodes = cards.map { ui.onNode(hasTestTag(it) and inArea).fetchSemanticsNode() }
            val tops = nodes.map { it.positionInRoot.y }
            assertEquals(tops.sorted().distinct(), tops, "the question first, then the oldest proposal")
            val area = ui.onNodeWithTag(CheckInTags.AREA).fetchSemanticsNode()
            val most = with(area.layoutInfo.density) { MOST_ROOM.toPx() }
            assertTrue(area.size.height <= most, "${area.size} is more than $most")
            ui.onNodeWithTag(HelpersTags.proposalApprove(5)).performScrollTo().assertIsDisplayed()
        }
    }

    private companion object {
        val MOST_ROOM = 360.dp
    }
}
