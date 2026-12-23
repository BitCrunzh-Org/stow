package app.stow.ui.checkins

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.checkins.CheckInQuestion
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.ui.checkins.CheckInUiFixtures.YESTERDAY
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_appointment_question
import app.stow.ui.resources.checkin_as_planned
import app.stow.ui.resources.checkin_day_question
import app.stow.ui.resources.checkin_follow_up_title
import app.stow.ui.resources.checkin_heavier
import app.stow.ui.resources.checkin_keep
import app.stow.ui.resources.checkin_keeps_sliding_question
import app.stow.ui.resources.checkin_let_go
import app.stow.ui.resources.checkin_lighter
import app.stow.ui.resources.checkin_no
import app.stow.ui.resources.checkin_smaller
import app.stow.ui.resources.checkin_yes
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-10 the check-in cards (spec 004 AC-17, AC-18, AC-19, with AC-20 and AC-23) as Compose UI tests on the JVM
 * target. The cards are stateless: they show a `CheckInState` (see [CheckInFlowAppointmentTest]) and report
 * taps. The app shows them in Today (see [CheckInWiringTest]).
 *
 * API (names chosen here), package `app.stow.ui.checkins`:
 * - `interface CheckInActions { fun answer(card: CheckInCard, answer: CheckInAnswer); fun dismiss(card: CheckInCard);
 *    fun addFollowUp(); fun closeFollowUp(); fun confirmLetGo(); fun cancelLetGo() }`.
 * - `@Composable fun CheckInCards(state: CheckInState, actions: CheckInActions)`: one card per
 *   `state.cards`, in order; the follow-up offer while `state.followUp` is set; the Let it go question while
 *   `state.confirmLetGo` is set. Nothing at all when the state is empty.
 * - `object CheckInTags`: `fun card(card: CheckInCard)` (the card; its shown text holds the question),
 *   `fun answer(card: CheckInCard, answer: CheckInAnswer)` (one button per answer the kind allows),
 *   `fun dismiss(card: CheckInCard)`, `FOLLOW_UP` (the offer; its shown text holds the task's title),
 *   `FOLLOW_UP_ADD`, `FOLLOW_UP_CLOSE`, `LET_GO_QUESTION`, `LET_GO_YES`, `LET_GO_NO`.
 *
 * Danish strings (AC-23; the quoted ones are the spec's words): `checkin_appointment_question`
 * ("Var du til %1$s?"), `checkin_yes` (suggested "Ja"), `checkin_no` ("Nej"), `checkin_follow_up_title`
 * ("Ny tid: %1$s"), `checkin_keeps_sliding_question` ("Den her bliver ved med at glide. Behold, gør mindre
 * eller lad gå?"), `checkin_keep` (suggested "Behold"), `checkin_smaller` ("Gør mindre"), `checkin_let_go`
 * ("Lad gå"), `checkin_day_question` ("Hvordan føltes i dag i forhold til planen?"), `checkin_lighter`
 * ("Lettere"), `checkin_as_planned` ("Som planlagt"), `checkin_heavier` ("Tungere"). The words of the
 * dismiss control, the offer's add and close, and the Let it go question and its buttons are the
 * implementer's, in resources, plain and blame-free; here only their screen reader labels are checked.
 */
@OptIn(ExperimentalTestApi::class)
class CheckInCardsScreenTest {
    private val taps = mutableListOf<String>()

    private val actions =
        object : CheckInActions {
            override fun answer(
                card: CheckInCard,
                answer: CheckInAnswer,
            ) {
                taps += "answer ${card.question.kind} $answer"
            }

            override fun dismiss(card: CheckInCard) {
                taps += "dismiss ${card.question.kind}"
            }

            override fun addFollowUp() {
                taps += "add follow-up"
            }

            override fun closeFollowUp() {
                taps += "close follow-up"
            }

            override fun confirmLetGo() {
                taps += "confirm let go"
            }

            override fun cancelLetGo() {
                taps += "cancel let go"
            }
        }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun text(
        resource: StringResource,
        title: String,
    ): String = runBlocking { getString(resource, title) }

    private val appointment =
        CheckInCard(
            CheckInQuestion(CheckInKind.APPOINTMENT, "task-dentist", YESTERDAY, "occ-dentist", null),
            "Tandlæge",
        )
    private val sliding =
        CheckInCard(
            CheckInQuestion(CheckInKind.KEEPS_SLIDING, "task-letter", TODAY, "occ-letter", null),
            "Brev til kommunen",
        )
    private val day =
        CheckInCard(CheckInQuestion(CheckInKind.DAY_FEELING, null, TODAY, null, null), null)

    private fun ComposeUiTest.show(state: CheckInState) = setContent { CheckInCards(state, actions) }

    private fun ComposeUiTest.tap(tag: String) {
        onNodeWithTag(tag).performScrollTo().performClick()
        waitForIdle()
    }

    @Test
    fun `AC-17 the appointment card asks Var du til with the title`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(appointment)))

            val shown = onNodeWithTag(CheckInTags.card(appointment)).shownText()
            assertTrue("Var du til Tandlæge?" in shown, "the card reads: $shown")
            assertTrue(text(Res.string.checkin_appointment_question, "Tandlæge") in shown)
        }

    @Test
    fun `AC-17 the appointment card offers Yes and No and reports the tap`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(appointment)))

            assertEquals(
                text(Res.string.checkin_yes),
                onNodeWithTag(CheckInTags.answer(appointment, CheckInAnswer.YES)).shownText(),
            )
            assertEquals(
                text(Res.string.checkin_no),
                onNodeWithTag(CheckInTags.answer(appointment, CheckInAnswer.NO)).shownText(),
            )
            tap(CheckInTags.answer(appointment, CheckInAnswer.YES))
            tap(CheckInTags.answer(appointment, CheckInAnswer.NO))

            assertEquals(listOf("answer APPOINTMENT YES", "answer APPOINTMENT NO"), taps)
        }

    @Test
    fun `AC-17 the follow-up offer shows Ny tid with the title and adds it on one tap`() =
        runComposeUiTest {
            show(CheckInState(followUp = FollowUpOffer(title = "Ny tid: Tandlæge")))

            val shown = onNodeWithTag(CheckInTags.FOLLOW_UP).shownText()
            assertTrue("Ny tid: Tandlæge" in shown, "the offer reads: $shown")
            assertEquals("Ny tid: Tandlæge", text(Res.string.checkin_follow_up_title, "Tandlæge"))
            tap(CheckInTags.FOLLOW_UP_ADD)

            assertEquals(listOf("add follow-up"), taps)
        }

    @Test
    fun `AC-17 the follow-up offer can be closed without adding`() =
        runComposeUiTest {
            show(CheckInState(followUp = FollowUpOffer(title = "Ny tid: Tandlæge")))

            tap(CheckInTags.FOLLOW_UP_CLOSE)

            assertEquals(listOf("close follow-up"), taps)
        }

    @Test
    fun `AC-18 the keeps sliding card asks Behold goer mindre eller lad gaa`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(sliding)))

            val shown = onNodeWithTag(CheckInTags.card(sliding)).shownText()
            val question = "Den her bliver ved med at glide. Behold, gør mindre eller lad gå?"
            assertTrue(question in shown, "the card reads: $shown")
            assertTrue(text(Res.string.checkin_keeps_sliding_question) in shown)
            assertTrue("Brev til kommunen" in shown, "the card names the task: $shown")
        }

    @Test
    fun `AC-18 the keeps sliding card offers Keep Make smaller and Let it go and reports the tap`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(sliding)))

            val buttons =
                listOf(
                    CheckInAnswer.KEEP to Res.string.checkin_keep,
                    CheckInAnswer.SMALLER to Res.string.checkin_smaller,
                    CheckInAnswer.LET_GO to Res.string.checkin_let_go,
                )
            buttons.forEach { (answer, words) ->
                assertEquals(text(words), onNodeWithTag(CheckInTags.answer(sliding, answer)).shownText())
                tap(CheckInTags.answer(sliding, answer))
            }

            assertEquals(
                listOf("answer KEEPS_SLIDING KEEP", "answer KEEPS_SLIDING SMALLER", "answer KEEPS_SLIDING LET_GO"),
                taps,
            )
        }

    @Test
    fun `AC-18 Let it go on a one-off task asks first and reports Yes and No`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(sliding), confirmLetGo = sliding))

            onNodeWithTag(CheckInTags.LET_GO_QUESTION).assertExists()
            tap(CheckInTags.LET_GO_NO)
            tap(CheckInTags.LET_GO_YES)

            assertEquals(listOf("cancel let go", "confirm let go"), taps)
        }

    @Test
    fun `AC-18 there is no Let it go question while none is asked`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(sliding)))

            onNodeWithTag(CheckInTags.LET_GO_QUESTION).assertDoesNotExist()
        }

    @Test
    fun `AC-19 the end-of-day card asks Hvordan foeltes i dag i forhold til planen`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(day)))

            val shown = onNodeWithTag(CheckInTags.card(day)).shownText()
            assertTrue("Hvordan føltes i dag i forhold til planen?" in shown, "the card reads: $shown")
            assertTrue(text(Res.string.checkin_day_question) in shown)
        }

    @Test
    fun `AC-19 the end-of-day card answers Lettere Som planlagt or Tungere with one tap`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(day)))

            val buttons =
                listOf(
                    Triple(CheckInAnswer.LIGHTER, Res.string.checkin_lighter, "Lettere"),
                    Triple(CheckInAnswer.AS_PLANNED, Res.string.checkin_as_planned, "Som planlagt"),
                    Triple(CheckInAnswer.HEAVIER, Res.string.checkin_heavier, "Tungere"),
                )
            buttons.forEach { (answer, words, danish) ->
                val shown = onNodeWithTag(CheckInTags.answer(day, answer)).shownText()
                assertEquals(text(words), shown)
                assertEquals(danish, shown)
                tap(CheckInTags.answer(day, answer))
            }

            assertEquals(
                listOf("answer DAY_FEELING LIGHTER", "answer DAY_FEELING AS_PLANNED", "answer DAY_FEELING HEAVIER"),
                taps,
            )
        }

    @Test
    fun `AC-20 every card can be dismissed without an answer`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(appointment, sliding, day)))

            tap(CheckInTags.dismiss(appointment))
            tap(CheckInTags.dismiss(sliding))
            tap(CheckInTags.dismiss(day))

            assertEquals(listOf("dismiss APPOINTMENT", "dismiss KEEPS_SLIDING", "dismiss DAY_FEELING"), taps)
        }

    @Test
    fun `AC-23 no cards show while there is no question`() =
        runComposeUiTest {
            show(CheckInState())

            listOf(appointment, sliding, day).forEach { onNodeWithTag(CheckInTags.card(it)).assertDoesNotExist() }
            onNodeWithTag(CheckInTags.FOLLOW_UP).assertDoesNotExist()
        }

    private fun SemanticsNode.says(): String {
        val text = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
        val description = config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString(" ")
        return (text + " " + description).trim()
    }

    private fun ComposeUiTest.assertEveryControlIsLabelled(what: String) {
        waitForIdle()
        val controls = onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertTrue(controls.isNotEmpty(), "$what shows no controls, so the check proves nothing")
        val unnamed = controls.filter { it.says().isEmpty() }
        assertTrue(
            unnamed.isEmpty(),
            "$what has controls a screen reader cannot name:\n" +
                unnamed.joinToString("\n") { it.config.getOrNull(SemanticsProperties.TestTag) ?: "(no tag)" },
        )
    }

    @Test
    fun `AC-23 every control on the check-in cards has a screen reader label`() =
        runComposeUiTest {
            show(CheckInState(cards = listOf(appointment, sliding, day)))

            assertEveryControlIsLabelled("the check-in cards")
        }

    @Test
    fun `AC-23 every control in the follow-up offer and the Let it go question has a screen reader label`() =
        runComposeUiTest {
            show(CheckInState(followUp = FollowUpOffer(title = "Ny tid: Tandlæge"), confirmLetGo = sliding))

            assertEveryControlIsLabelled("the follow-up offer and the Let it go question")
        }
}
