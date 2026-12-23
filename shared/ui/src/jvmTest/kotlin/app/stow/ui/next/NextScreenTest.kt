package app.stow.ui.next

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.NextDetailsDto
import app.stow.client.views.AnotherDayChoice
import app.stow.client.views.Next
import app.stow.client.views.PostponeChoices
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_done_today
import app.stow.ui.resources.next_due_today
import app.stow.ui.resources.next_nothing_more_today
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.next_then
import app.stow.ui.resources.postpone_another_day
import app.stow.ui.resources.postpone_skip
import app.stow.ui.resources.postpone_skip_today
import app.stow.ui.resources.postpone_time_passed
import app.stow.ui.resources.undo
import app.stow.ui.screenReaderLabel
import app.stow.ui.shownText
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-20 Next screen (AC-22, AC-23, AC-24, AC-39) as Compose UI tests on the JVM target (CI only).
 * The screen is stateless: it shows a `NextState` (see [NextFlowTest]) and reports taps.
 *
 * API (names chosen by these tests), package `app.stow.ui.next`:
 * - `interface NextActions { fun done(); fun postpone(); fun closePostpone(); fun later(minutes: Int);
 *    fun pickTime(time: LocalTime); fun anotherDay(); fun skip(); fun undo(); fun undoGone() }`
 * - `@Composable fun NextScreen(state: NextState, actions: NextActions)`; the Undo bar calls `undoGone()`
 *   5 seconds (`UNDO_HOLD`) after it shows.
 * - `object NextTags` with `TITLE`, `DUE`, `ANCHOR`, `ENERGY`, `THEN`, `DONE_COUNT`, `NOTHING_LEFT`,
 *   `CALM_IMAGE`, `DONE`, `POSTPONE`, `PICK_TIME`, `ANOTHER_DAY`, `SKIP`, `UNDO`, `PROBLEM` and
 *   `fun later(minutes: Int): String`
 * - Danish strings: `next_due_today` ("Today"), `next_anchored` (anchor icon label), `next_then`
 *   ("Then: %1$s"), plurals `next_done_today` ("%1$d done today"), `next_nothing_more_today`, `next_done`,
 *   `next_postpone` ("Udsæt"), `postpone_another_day`, `postpone_skip_today`, `postpone_skip`,
 *   `postpone_time_passed`, `undo`.
 *
 * The title's large text size is checked by eye in the trial (Views "Next task view"), not here.
 */
@OptIn(ExperimentalTestApi::class)
class NextScreenTest {
    private val taps = mutableListOf<String>()

    private fun tap(name: String) {
        taps += name
    }

    private val actions =
        object : NextActions {
            override fun done() = tap("done")

            override fun postpone() = tap("postpone")

            override fun closePostpone() = tap("close")

            override fun later(minutes: Int) = tap("later $minutes")

            override fun pickTime(time: LocalTime) = tap("pick $time")

            override fun anotherDay() = tap("another day")

            override fun skip() = tap("skip")

            override fun undo() = tap("undo")

            override fun undoGone() = tap("undo gone")

            override fun tickSubtask(subtaskId: String) = tap("tick $subtaskId")

            override fun answerDone(done: Boolean) = tap("answer $done")
        }

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun row(
        title: String,
        time: LocalTime? = null,
        anchored: Boolean = false,
    ) = TodayRow(
        occurrenceId = "occ-$title",
        taskId = "task-$title",
        repeatDate = TODAY,
        date = TODAY,
        time = time,
        title = title,
        energy = 2,
        durationMinutes = 30,
        note = null,
        priority = Priority.NORMAL,
        anchored = anchored,
    )

    private val dentist = row("Tandlæge", LocalTime(8, 0))
    private val medicine = row("Medicin", LocalTime(20, 0), anchored = true)
    private val dishes = row("Opvask")

    private fun showing(
        task: TodayRow?,
        then: TodayRow? = null,
        doneCount: Int? = null,
        details: NextDetailsDto = NextDetailsDto(),
    ) = NextState(next = Next(task, then, doneCount, details))

    private fun ComposeUiTest.show(state: NextState) = setContent { NextScreen(state, actions) }

    private val laterChoices = listOf(15, 30, 60)

    // AC-22 what Next shows

    @Test
    fun `AC-22 shows the task's title and its time`() =
        runComposeUiTest {
            show(showing(dentist))

            assertEquals("Tandlæge", onNodeWithTag(NextTags.TITLE).shownText())
            assertEquals("08:00", onNodeWithTag(NextTags.DUE).shownText())
        }

    @Test
    fun `AC-22 a task open for the day is due Today`() =
        runComposeUiTest {
            show(showing(dishes))

            assertEquals(text(Res.string.next_due_today), onNodeWithTag(NextTags.DUE).shownText())
        }

    @Test
    fun `AC-22 an Anchored task shows the anchor icon with a screen reader label`() =
        runComposeUiTest {
            show(showing(medicine))

            assertEquals(text(Res.string.next_anchored), onNodeWithTag(NextTags.ANCHOR).screenReaderLabel())
        }

    @Test
    fun `AC-22 a task that is not Anchored shows no anchor icon`() =
        runComposeUiTest {
            show(showing(dentist))

            onNodeWithTag(NextTags.ANCHOR).assertDoesNotExist()
        }

    @Test
    fun `AC-22 energy and the Then line show only when turned on`() {
        runComposeUiTest {
            show(showing(dentist, then = dishes))

            onNodeWithTag(NextTags.ENERGY).assertDoesNotExist()
            onNodeWithTag(NextTags.THEN).assertDoesNotExist()
        }
        runComposeUiTest {
            show(showing(dentist, then = dishes, details = NextDetailsDto(energy = true, thenLine = true)))

            assertTrue("2" in onNodeWithTag(NextTags.ENERGY).shownText())
            val then = runBlocking { getString(Res.string.next_then, "Opvask") }
            assertEquals(then, onNodeWithTag(NextTags.THEN).shownText())
        }
    }

    // AC-23 Done and nothing left

    @Test
    fun `AC-23 the Done button is labelled and reports the tap`() =
        runComposeUiTest {
            show(showing(dentist))

            assertEquals(text(Res.string.next_done), onNodeWithTag(NextTags.DONE).shownText())
            onNodeWithTag(NextTags.DONE).performClick()
            assertEquals(listOf("done"), taps)
        }

    @Test
    fun `AC-23 with nothing left it says Nothing more today with a calm image and the done count`() =
        runComposeUiTest {
            show(showing(null, doneCount = 5, details = NextDetailsDto(doneCount = true)))

            assertEquals(text(Res.string.next_nothing_more_today), onNodeWithTag(NextTags.NOTHING_LEFT).shownText())
            onNodeWithTag(NextTags.CALM_IMAGE).assertExists()
            val count = runBlocking { getPluralString(Res.plurals.next_done_today, 5, 5) }
            assertEquals(count, onNodeWithTag(NextTags.DONE_COUNT).shownText())
            onNodeWithTag(NextTags.DONE).assertDoesNotExist()
            onNodeWithTag(NextTags.POSTPONE).assertDoesNotExist()
        }

    @Test
    fun `AC-23 the done count is hidden while the detail is off`() =
        runComposeUiTest {
            show(showing(null))

            onNodeWithTag(NextTags.DONE_COUNT).assertDoesNotExist()
        }

    // AC-24 Postpone sheet

    @Test
    fun `AC-24 the Postpone button reads Udsaet and opens the sheet`() =
        runComposeUiTest {
            show(showing(dentist))

            assertEquals(text(Res.string.next_postpone), onNodeWithTag(NextTags.POSTPONE).shownText())
            onNodeWithTag(NextTags.POSTPONE).performClick()
            assertEquals(listOf("postpone"), taps)
        }

    @Test
    fun `AC-24 the sheet offers 15, 30 and 60 minutes, a picked time, Another day and Skip`() =
        runComposeUiTest {
            val choices = PostponeChoices(laterChoices, pickATime = true, anotherDay = AnotherDayChoice.ANOTHER_DAY)
            show(showing(dentist).copy(postpone = PostponeSheet(dentist, choices)))

            laterChoices.forEach { assertTrue(onNodeWithTag(NextTags.later(it)).shownText().isNotBlank()) }
            assertTrue(onNodeWithTag(NextTags.PICK_TIME).shownText().isNotBlank())
            assertEquals(text(Res.string.postpone_another_day), onNodeWithTag(NextTags.ANOTHER_DAY).shownText())
            assertEquals(text(Res.string.postpone_skip), onNodeWithTag(NextTags.SKIP).shownText())

            onNodeWithTag(NextTags.later(30)).performClick()
            onNodeWithTag(NextTags.ANOTHER_DAY).performClick()
            onNodeWithTag(NextTags.SKIP).performClick()
            assertEquals(listOf("later 30", "another day", "skip"), taps)
        }

    @Test
    fun `AC-24 for a task that repeats every day the sheet reads Skip today`() =
        runComposeUiTest {
            val choices = PostponeChoices(laterChoices, pickATime = true, anotherDay = AnotherDayChoice.SKIP_TODAY)
            show(showing(dishes).copy(postpone = PostponeSheet(dishes, choices)))

            assertEquals(text(Res.string.postpone_skip_today), onNodeWithTag(NextTags.ANOTHER_DAY).shownText())
        }

    @Test
    fun `AC-24 the sheet for an Anchored task has no picked time and no Another day`() =
        runComposeUiTest {
            val choices = PostponeChoices(laterChoices, pickATime = false, anotherDay = null)
            show(showing(medicine).copy(postpone = PostponeSheet(medicine, choices)))

            laterChoices.forEach { onNodeWithTag(NextTags.later(it)).assertExists() }
            onNodeWithTag(NextTags.SKIP).assertExists()
            onNodeWithTag(NextTags.PICK_TIME).assertDoesNotExist()
            onNodeWithTag(NextTags.ANOTHER_DAY).assertDoesNotExist()
        }

    @Test
    fun `AC-24 a picked time that has passed is explained in the sheet`() =
        runComposeUiTest {
            val choices = PostponeChoices(laterChoices, pickATime = true, anotherDay = AnotherDayChoice.ANOTHER_DAY)
            val sheet = PostponeSheet(dentist, choices)
            show(showing(dentist).copy(postpone = sheet, problem = NextProblem.TIME_PASSED))

            assertEquals(text(Res.string.postpone_time_passed), onNodeWithTag(NextTags.PROBLEM).shownText())
        }

    // AC-39 Undo bar

    @Test
    fun `AC-39 the Undo bar shows after Done and reports the tap`() =
        runComposeUiTest {
            show(showing(dishes).copy(undo = UndoOffer("action-1")))

            assertTrue(text(Res.string.undo) in onNodeWithTag(NextTags.UNDO).shownText())
            onNodeWithTag(NextTags.UNDO).performClick()
            assertTrue("undo" in taps)
        }

    @Test
    fun `AC-39 the Undo bar goes after 5 seconds`() =
        runComposeUiTest {
            mainClock.autoAdvance = false
            show(showing(dishes).copy(undo = UndoOffer("action-1")))

            mainClock.advanceTimeBy(4_000)
            assertTrue("undo gone" !in taps)
            mainClock.advanceTimeBy(1_100)
            assertTrue("undo gone" in taps)
        }
}
