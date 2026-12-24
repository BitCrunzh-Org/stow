package app.stow.ui.today

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeLeft
import app.stow.api.Action
import app.stow.client.views.PostponeChoices
import app.stow.client.views.PreviewSource
import app.stow.client.views.PushPreviewText
import app.stow.client.views.PushScreen
import app.stow.client.views.PushUndo
import app.stow.client.views.StayingTask
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.next.NextTags
import app.stow.ui.next.PostponeSheet
import app.stow.ui.next.UndoOffer
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.push_cancel
import app.stow.ui.resources.push_confirm
import app.stow.ui.resources.push_local_preview
import app.stow.ui.resources.push_moving
import app.stow.ui.resources.push_undo
import app.stow.ui.resources.push_undo_too_late
import app.stow.ui.resources.push_undo_try_again
import app.stow.ui.resources.push_undone
import app.stow.ui.resources.today_any_time
import app.stow.ui.resources.today_done
import app.stow.ui.resources.today_earlier_not_marked
import app.stow.ui.resources.today_folded
import app.stow.ui.resources.today_mark_done
import app.stow.ui.resources.today_push
import app.stow.ui.resources.today_unfolded
import app.stow.ui.resources.today_with_time
import app.stow.ui.resources.undo
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalTime
import kotlinx.datetime.minus
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-21 Today list and push screen (spec 003 AC-25, AC-28, AC-29, with AC-24 and AC-39) as Compose UI
 * tests on the JVM target (CI only). The screen is stateless: it shows a `TodayState` and a
 * `PushScreenState` (see [TodayFlowTest], [PushScreenFlowTest]) and reports taps.
 *
 * API (names chosen here), package `app.stow.ui.today`:
 * - `interface TodayActions { fun tick(row: TodayRow); fun postpone(row: TodayRow); fun closePostpone();
 *    fun later(minutes: Int); fun pickTime(time: LocalTime); fun anotherDay(); fun skip(); fun undo();
 *    fun undoGone(); fun toggleDone(); fun toggleEarlier(); fun openPush(); fun cancelPush(); fun confirmPush();
 *    fun undoPush(); fun pushMessageShown() }`
 * - `@Composable fun TodayScreen(state: TodayState, push: PushScreenState, actions: TodayActions)`.
 * - `object TodayTags`: `GROUP_NOW`, `GROUP_WITH_TIME`, `GROUP_ANY_TIME`, `GROUP_DONE`, `GROUP_EARLIER`
 *   (group headings; Done and Earlier fold on a tap), `fun row(occurrenceId)`, `fun tick(occurrenceId)`,
 *   `UNDO`, `PUSH`, `PUSH_LOADING`, `PUSH_MOVING`, `PUSH_STAYING`, `PUSH_SOURCE_LOCAL`, `PUSH_CONFIRM`,
 *   `PUSH_CANCEL`, `PUSH_UNDO`, `PUSH_MESSAGE`. The Postpone sheet keeps the `NextTags` of the Next view.
 * - Danish strings: `today_with_time` ("Nu og senere", T-27d), `today_any_time`,
 *   plurals `today_done` ("Færdige (%1$d)") and `today_earlier_not_marked` ("Tidligere (%1$d)", T-27d),
 *   `today_mark_done` ("%1$s" is the title; the tick's label),
 *   `today_push`, plurals `push_moving` ("%1$d opgaver flyttes til senere dage."), `push_local_preview`,
 *   `push_confirm`, `push_cancel`, `push_undo`, `push_undone` (TakenOut and Sent), `push_undo_try_again`,
 *   `push_undo_too_late`; `next_postpone` ("Udsæt") labels the row's Postpone action.
 *
 * T-27b (AC-25 and AC-40 as changed by the owner on 2026-12-22): the groups read, top to bottom, Earlier not
 * marked (folded), With a time (every task with a time today, the one happening now included, in time
 * order; `Today.withTime`), Any time today and Done (folded). A folded group's heading carries an arrow and
 * tells a screen reader whether it is folded: its state description is `today_folded` (suggested "Foldet
 * sammen") while closed and `today_unfolded` (suggested "Foldet ud") while open.
 *
 * Readings chosen: an empty group shows no heading; swiping a row from the end opens the Postpone sheet,
 * and the same is offered to screen readers as a custom action labelled "Udsæt"; the push's Undo is a
 * button that stays all day; the staying sentence's exact wording is left to the strings (each staying
 * title and time is in it).
 */
@OptIn(ExperimentalTestApi::class)
class TodayScreenTest {
    private val recorder = RecordingTodayActions()
    private val actions: TodayActions = recorder
    private val taps: List<String> get() = recorder.taps

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun row(
        name: String,
        title: String,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", TODAY, TODAY, time, title, 2, 30, null, Priority.NORMAL, false)

    private val dentist = row("dentist", "Tandlæge", LocalTime(15, 20))
    private val medicine = row("medicine", "Medicin", LocalTime(20, 0))
    private val laundry = row("laundry", "Vasketøj")
    private val dishes = row("dishes", "Opvask")
    private val doneRows = (1..4).map { row("done$it", "Færdig $it") }
    private val yesterday = TODAY.minus(1, DateTimeUnit.DAY)
    private val earlier = row("gym", "Træning").copy(date = yesterday, repeatDate = yesterday)

    private fun today(
        withTime: List<TodayRow> = listOf(dentist, medicine),
        done: List<TodayRow> = doneRows,
        earlierNotMarked: List<TodayRow> = listOf(earlier),
        showPush: Boolean = true,
    ) = Today(
        withTime = withTime,
        anyTime = listOf(laundry, dishes),
        done = done,
        earlierNotMarked = earlierNotMarked,
        calendarOn = true,
        calendar = null,
        load = null,
        showPush = showPush,
        day = TODAY,
    )

    private fun ComposeUiTest.show(
        state: TodayState = TodayState(today()),
        push: PushScreenState = PushScreenState(),
    ) = setContent { TodayScreen(state, push, actions) }

    private val preview =
        PushScreen(PushPreviewText(4, listOf(StayingTask("Medicin", LocalTime(20, 0)))), PreviewSource.SERVER)

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    private fun ComposeUiTest.topOf(tag: String) = onNodeWithTag(tag).getUnclippedBoundsInRoot().top

    /** The test tags of the headings on the screen, top to bottom. */
    private fun ComposeUiTest.headingTagsTopDown(): List<String> =
        onAllNodes(isHeading)
            .fetchSemanticsNodes()
            .sortedBy { it.boundsInRoot.top }
            .map { it.config.getOrNull(SemanticsProperties.TestTag).orEmpty() }

    private fun ComposeUiTest.stateOf(tag: String): String? =
        onNodeWithTag(tag).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    // AC-25 groups

    @Test
    fun `AC-25 shows the Nu og senere and Any time today headings with their rows`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.today_with_time), onNodeWithTag(TodayTags.GROUP_WITH_TIME).shownText())
            assertEquals(text(Res.string.today_any_time), onNodeWithTag(TodayTags.GROUP_ANY_TIME).shownText())
            listOf(dentist, medicine, laundry, dishes).forEach {
                assertTrue(it.title in onNodeWithTag(TodayTags.row(it.occurrenceId)).shownText())
            }
        }

    @Test
    fun `AC-25 the group of tasks with a time is called Nu og senere`() {
        assertEquals("Nu og senere", text(Res.string.today_with_time))
    }

    @Test
    fun `AC-40 the earlier group is called Tidligere with its count`() {
        assertEquals("Tidligere (1)", runBlocking { getPluralString(Res.plurals.today_earlier_not_marked, 1, 1) })
        assertEquals("Tidligere (3)", runBlocking { getPluralString(Res.plurals.today_earlier_not_marked, 3, 3) })
    }

    @Test
    fun `AC-40 Today shows the earlier heading as Tidligere with its count`() =
        runComposeUiTest {
            show()

            assertEquals("Tidligere (1)", onNodeWithTag(TodayTags.GROUP_EARLIER).shownText())
        }

    @Test
    fun `AC-25 Today shows the heading of the tasks with a time as Nu og senere`() =
        runComposeUiTest {
            show()

            assertEquals("Nu og senere", onNodeWithTag(TodayTags.GROUP_WITH_TIME).shownText())
        }

    @Test
    fun `AC-25 lists Tidligere then Nu og senere then Any time today then Done from the top`() =
        runComposeUiTest {
            show()

            val expected =
                listOf(
                    TodayTags.GROUP_EARLIER,
                    TodayTags.GROUP_WITH_TIME,
                    TodayTags.GROUP_ANY_TIME,
                    TodayTags.GROUP_DONE,
                )
            assertEquals(expected, headingTagsTopDown())
        }

    @Test
    fun `AC-25 has no separate group for the task happening now`() =
        runComposeUiTest {
            show(TodayState(today(done = emptyList(), earlierNotMarked = emptyList())))

            assertEquals(listOf(TodayTags.GROUP_WITH_TIME, TodayTags.GROUP_ANY_TIME), headingTagsTopDown())
        }

    @Test
    fun `AC-25 the task happening now sits in Nu og senere in time order above Any time today`() =
        runComposeUiTest {
            show()

            val dentistTop = topOf(TodayTags.row(dentist.occurrenceId))
            val medicineTop = topOf(TodayTags.row(medicine.occurrenceId))
            assertTrue(topOf(TodayTags.GROUP_WITH_TIME) < dentistTop, "15:20 is under the Nu og senere heading")
            assertTrue(dentistTop < medicineTop, "15:20 is above 20:00")
            assertTrue(medicineTop < topOf(TodayTags.GROUP_ANY_TIME), "20:00 is above Any time today")
        }

    @Test
    fun `AC-40 the open Tidligere rows sit above the tasks with a time`() =
        runComposeUiTest {
            show(TodayState(today(), earlierOpen = true))

            val earlierTop = topOf(TodayTags.row(earlier.occurrenceId))
            assertTrue(topOf(TodayTags.GROUP_EARLIER) < earlierTop)
            assertTrue(earlierTop < topOf(TodayTags.GROUP_WITH_TIME), "earlier rows come before Nu og senere")
        }

    @Test
    fun `AC-25 an empty group shows no heading`() =
        runComposeUiTest {
            show(TodayState(today(withTime = emptyList(), done = emptyList(), earlierNotMarked = emptyList())))

            onNodeWithTag(TodayTags.GROUP_WITH_TIME).assertDoesNotExist()
            onNodeWithTag(TodayTags.GROUP_DONE).assertDoesNotExist()
            onNodeWithTag(TodayTags.GROUP_EARLIER).assertDoesNotExist()
            onNodeWithTag(TodayTags.DONE_ARROW, useUnmergedTree = true).assertDoesNotExist()
            onNodeWithTag(TodayTags.EARLIER_ARROW, useUnmergedTree = true).assertDoesNotExist()
        }

    @Test
    fun `AC-25 Done is folded with its count and a tap on the heading unfolds it`() {
        runComposeUiTest {
            show()

            val count = runBlocking { getPluralString(Res.plurals.today_done, 4, 4) }
            assertEquals(count, onNodeWithTag(TodayTags.GROUP_DONE).shownText())
            onNodeWithTag(TodayTags.row("occ-done1")).assertDoesNotExist()
            onNodeWithTag(TodayTags.GROUP_DONE).performScrollTo().performClick()
            assertEquals(listOf("toggle done"), taps)
        }
        runComposeUiTest {
            show(TodayState(today(), doneOpen = true))

            onNodeWithTag(TodayTags.row("occ-done1")).assertExists()
        }
    }

    @Test
    fun `AC-40 Tidligere is folded with its count and a tap on the heading unfolds it`() {
        runComposeUiTest {
            show()

            val heading = runBlocking { getPluralString(Res.plurals.today_earlier_not_marked, 1, 1) }
            assertEquals(heading, onNodeWithTag(TodayTags.GROUP_EARLIER).shownText())
            onNodeWithTag(TodayTags.row(earlier.occurrenceId)).assertDoesNotExist()
            onNodeWithTag(TodayTags.GROUP_EARLIER).performClick()
            assertEquals(listOf("toggle earlier"), taps)
        }
        runComposeUiTest {
            show(TodayState(today(), earlierOpen = true))

            onNodeWithTag(TodayTags.row(earlier.occurrenceId)).assertExists()
        }
    }

    @Test
    fun `AC-25 a folded group shows an arrow next to its heading`() =
        runComposeUiTest {
            show()

            mapOf(TodayTags.GROUP_EARLIER to TodayTags.EARLIER_ARROW, TodayTags.GROUP_DONE to TodayTags.DONE_ARROW)
                .forEach { (heading, arrow) ->
                    onNodeWithTag(heading).performScrollTo()
                    val headingBounds = onNodeWithTag(heading).getUnclippedBoundsInRoot()
                    val arrowBounds = onNodeWithTag(arrow, useUnmergedTree = true).getUnclippedBoundsInRoot()
                    val arrowMiddle = (arrowBounds.top + arrowBounds.bottom) / 2
                    assertTrue(
                        arrowMiddle > headingBounds.top && arrowMiddle < headingBounds.bottom,
                        "the arrow $arrow is on the line of its heading $heading",
                    )
                }
        }

    @Test
    fun `AC-25 a tap on the arrow of a folded group opens it`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.EARLIER_ARROW, useUnmergedTree = true).performClick()
            onNodeWithTag(TodayTags.DONE_ARROW, useUnmergedTree = true).performScrollTo().performClick()

            assertEquals(listOf("toggle earlier", "toggle done"), taps)
        }

    @Test
    fun `AC-25 AC-44 a folded group heading is said as a button and stays a heading`() =
        runComposeUiTest {
            show()

            listOf(TodayTags.GROUP_EARLIER, TodayTags.GROUP_DONE).forEach { tag ->
                onNodeWithTag(tag).assertHasClickAction()
                val node = onNodeWithTag(tag).fetchSemanticsNode()
                assertTrue(isHeading.matches(node), "$tag is a heading")
                assertEquals(Role.Button, node.config.getOrNull(SemanticsProperties.Role), "the role of $tag")
            }
        }

    @Test
    fun `AC-25 a screen reader hears that a closed group is folded`() =
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.today_folded), stateOf(TodayTags.GROUP_EARLIER))
            assertEquals(text(Res.string.today_folded), stateOf(TodayTags.GROUP_DONE))
        }

    @Test
    fun `AC-25 a screen reader hears that an opened group is open`() =
        runComposeUiTest {
            show(TodayState(today(), doneOpen = true, earlierOpen = true))

            assertEquals(text(Res.string.today_unfolded), stateOf(TodayTags.GROUP_EARLIER))
            assertEquals(text(Res.string.today_unfolded), stateOf(TodayTags.GROUP_DONE))
        }

    @Test
    fun `AC-25 the folded and open states are said in different words`() {
        val folded = text(Res.string.today_folded)
        val open = text(Res.string.today_unfolded)

        assertTrue(folded.isNotBlank() && open.isNotBlank())
        assertTrue(folded != open, "folded and open read the same: $folded")
    }

    @Test
    fun `AC-25 the groups that are not folded have no fold arrow or fold state`() =
        runComposeUiTest {
            show()

            assertEquals(null, stateOf(TodayTags.GROUP_WITH_TIME))
            assertEquals(null, stateOf(TodayTags.GROUP_ANY_TIME))
        }

    // AC-25 tick, swipe to Postpone, Undo

    @Test
    fun `AC-25 the round tick is labelled with the task and marks that row done`() =
        runComposeUiTest {
            show()

            val label = runBlocking { getString(Res.string.today_mark_done, "Vasketøj") }
            assertEquals(label, onNodeWithTag(TodayTags.tick(laundry.occurrenceId)).screenReaderLabel())
            onNodeWithTag(TodayTags.tick(laundry.occurrenceId)).performClick()
            assertEquals(listOf("tick occ-laundry"), taps)
        }

    @Test
    fun `AC-25 swiping a row opens Postpone for that row`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.row(laundry.occurrenceId)).performTouchInput { swipeLeft() }
            waitForIdle()

            assertEquals(listOf("postpone occ-laundry"), taps)
        }

    @Test
    fun `AC-25 a screen reader can postpone a row without swiping, through an action labelled Udsaet`() =
        runComposeUiTest {
            show()

            val node = onNodeWithTag(TodayTags.row(laundry.occurrenceId)).fetchSemanticsNode()
            val customActions = node.config.getOrNull(SemanticsActions.CustomActions).orEmpty()
            val postpone = customActions.single { it.label == text(Res.string.next_postpone) }
            runOnIdle { postpone.action() }

            assertEquals(listOf("postpone occ-laundry"), taps)
        }

    @Test
    fun `AC-24 the Postpone sheet opens over the list with the Next view's choices`() =
        runComposeUiTest {
            val sheet = PostponeSheet(laundry, PostponeChoices(listOf(15, 30, 60), pickATime = true, anotherDay = null))
            show(TodayState(today(), postpone = sheet))

            onNodeWithTag(NextTags.later(30)).performClick()
            onNodeWithTag(NextTags.SKIP).performClick()
            assertEquals(listOf("later 30", "skip"), taps)
        }

    @Test
    fun `AC-39 after a tick the Undo bar reads Fortryd and goes after 5 seconds`() =
        runComposeUiTest {
            mainClock.autoAdvance = false
            show(TodayState(today(), undo = UndoOffer("action-1")))

            assertEquals(text(Res.string.undo), onNodeWithTag(TodayTags.UNDO).shownText())
            onNodeWithTag(TodayTags.UNDO).performClick()
            mainClock.advanceTimeBy(5_100)
            assertEquals(listOf("undo", "undo gone"), taps)
        }

    // AC-28 push

    @Test
    fun `AC-28 Push the rest of today shows when something can move and opens the push screen`() {
        runComposeUiTest {
            show()

            assertEquals(text(Res.string.today_push), onNodeWithTag(TodayTags.PUSH).shownText())
            onNodeWithTag(TodayTags.PUSH).performClick()
            assertEquals(listOf("open push"), taps)
        }
        runComposeUiTest {
            show(TodayState(today(showPush = false)))

            onNodeWithTag(TodayTags.PUSH).assertDoesNotExist()
        }
    }

    @Test
    fun `AC-28 while the preview is on its way the push screen waits and offers no Confirm`() =
        runComposeUiTest {
            show(push = PushScreenState(open = true))

            onNodeWithTag(TodayTags.PUSH_LOADING).assertExists()
            onNodeWithTag(TodayTags.PUSH_CONFIRM).assertDoesNotExist()
        }

    @Test
    fun `AC-28 the push screen says how many move and which tasks stay, with Confirm and Cancel`() =
        runComposeUiTest {
            show(push = PushScreenState(open = true, preview = preview))

            val moving = runBlocking { getPluralString(Res.plurals.push_moving, 4, 4) }
            assertEquals(moving, onNodeWithTag(TodayTags.PUSH_MOVING).shownText())
            val staying = onNodeWithTag(TodayTags.PUSH_STAYING).shownText()
            assertTrue("Medicin" in staying && "20:00" in staying, staying)
            onNodeWithTag(TodayTags.PUSH_SOURCE_LOCAL).assertDoesNotExist()
            assertEquals(text(Res.string.push_confirm), onNodeWithTag(TodayTags.PUSH_CONFIRM).shownText())
            assertEquals(text(Res.string.push_cancel), onNodeWithTag(TodayTags.PUSH_CANCEL).shownText())
            onNodeWithTag(TodayTags.PUSH_CONFIRM).performClick()
            onNodeWithTag(TodayTags.PUSH_CANCEL).performClick()
            assertEquals(listOf("confirm push", "cancel push"), taps)
        }

    @Test
    fun `AC-28 a preview worked out on the phone says so, and with nothing staying there is no staying line`() =
        runComposeUiTest {
            val local = PushScreen(PushPreviewText(2, emptyList()), PreviewSource.LOCAL)
            show(push = PushScreenState(open = true, preview = local))

            assertEquals(text(Res.string.push_local_preview), onNodeWithTag(TodayTags.PUSH_SOURCE_LOCAL).shownText())
            onNodeWithTag(TodayTags.PUSH_STAYING).assertDoesNotExist()
        }

    // AC-29 push Undo

    @Test
    fun `AC-29 after a push its Undo button shows and reports the tap`() {
        runComposeUiTest {
            show(push = PushScreenState(undoOffered = true))

            assertEquals(text(Res.string.push_undo), onNodeWithTag(TodayTags.PUSH_UNDO).shownText())
            onNodeWithTag(TodayTags.PUSH_UNDO).performClick()
            assertEquals(listOf("undo push"), taps)
        }
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.PUSH_UNDO).assertDoesNotExist()
        }
    }

    @Test
    fun `AC-29 the push Undo's outcome is said in words`() {
        val expected =
            mapOf(
                PushUndo.TakenOut to Res.string.push_undone,
                PushUndo.Sent(Action.UndoMoves("action-2", listOf(60L))) to Res.string.push_undone,
                PushUndo.TryAgain to Res.string.push_undo_try_again,
                PushUndo.TooLate to Res.string.push_undo_too_late,
            )
        expected.forEach { (outcome, words) ->
            runComposeUiTest {
                show(push = PushScreenState(message = outcome))

                assertEquals(text(words), onNodeWithTag(TodayTags.PUSH_MESSAGE).shownText())
            }
        }
    }
}
