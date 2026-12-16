package app.stow.ui.week

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.WeekDetailsDto
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.next_anchored
import app.stow.ui.resources.next_energy
import app.stow.ui.resources.priority_mark_high
import app.stow.ui.screenReaderLabel
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-27 part 2: the Week view shows only the details that are on (spec 003 AC-35; Views "Detail settings":
 * Week has Anchor icon, Day load and Tasks per day on, Time, Energy, Priority mark, Done count, Busy time and
 * Moved mark off). Day load and Tasks per day are pinned by [WeekScreenTest] and `WeekModelTest`, the moved
 * mark by [WeekExpiredScreenTest]; these tests pin Time, Anchor icon, Energy and Priority mark.
 * Compose UI tests on the JVM target (CI only).
 *
 * The week: today medicine at 20:00 (Anchored, High, 3 energy points) and laundry; Thursday the car wash.
 *
 * API added (names chosen here):
 * - `Week.details: WeekDetailsDto` (`shared/client`, see `DetailSwitchesTest`): the screen reads the switches
 *   from it.
 * - `WeekTags.priority(occurrenceId)`: the priority mark on a task in its day's row.
 * - Danish string `priority_mark_high` ("Høj prioritet"), as in the Next view; energy reads as `next_energy`
 *   ("%1$d energipoint"), as in the Next view.
 *
 * Not pinned, as the Views spec does not say what they look like in a day row: Week's Done count and Busy time
 * switches (see the T-27 report).
 */
@OptIn(ExperimentalTestApi::class)
class WeekDetailsScreenTest {
    private val recorder = RecordingWeekActions()

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private val medicine =
        TodayRow(
            "occ-medicine",
            "task-medicine",
            TODAY,
            TODAY,
            LocalTime(20, 0),
            "Medicin",
            3,
            30,
            null,
            Priority.HIGH,
            true,
        )
    private val laundry =
        medicine.copy(
            occurrenceId = "occ-laundry",
            taskId = "task-laundry",
            time = null,
            title = "Vasketøj",
            energy = 2,
            priority = Priority.NORMAL,
            anchored = false,
        )
    private val car =
        laundry.copy(
            occurrenceId = "occ-car",
            taskId = "task-car",
            repeatDate = THURSDAY,
            date = THURSDAY,
            title = "Vaske bil",
        )

    private fun week(details: WeekDetailsDto): Week {
        val days =
            (0 until 7).map { offset ->
                val date = day(offset)
                val rows =
                    when (date) {
                        TODAY -> listOf(medicine, laundry)
                        THURSDAY -> listOf(car)
                        else -> emptyList()
                    }
                WeekDay(date, date.dayOfWeek, rows.size, LoadLevel.ROOM_LEFT, emptyList(), rows)
            }
        return Week(days, waitingCount = 0, expiredCount = 0, details = details)
    }

    private fun ComposeUiTest.show(details: WeekDetailsDto = WeekDetailsDto()) =
        setContent { WeekScreen(WeekState(week(details)), recorder) }

    /** The nodes matching [matcher] inside the task of occurrence [occurrenceId]. */
    private fun ComposeUiTest.countInTask(
        occurrenceId: String,
        matcher: SemanticsMatcher,
    ): Int {
        val inTask = hasAnyAncestor(hasTestTag(WeekTags.task(occurrenceId)))
        return onAllNodes(matcher and inTask, useUnmergedTree = true).fetchSemanticsNodes().size
    }

    private fun ComposeUiTest.tagCount(tag: String): Int {
        val nodes = onAllNodes(hasTestTag(tag), useUnmergedTree = true)
        return nodes.fetchSemanticsNodes().size
    }

    private val anchoredLabel get() = hasContentDescription(text(Res.string.next_anchored))

    // Time of the task (default off)

    @Test
    fun `AC-35 Week leaves the task's time out while the Time detail is off as by default`() =
        runComposeUiTest {
            show()

            assertEquals(1, countInTask("occ-medicine", hasText("Medicin", substring = true)))
            assertEquals(0, countInTask("occ-medicine", hasText("20:00", substring = true)))
        }

    @Test
    fun `AC-35 Week shows the task's time while the Time detail is on`() =
        runComposeUiTest {
            show(WeekDetailsDto(time = true))

            assertEquals(1, countInTask("occ-medicine", hasText("20:00", substring = true)))
        }

    // Anchor icon (default on)

    @Test
    fun `AC-35 Week shows the anchor icon on an Anchored task while the detail is on as by default`() =
        runComposeUiTest {
            show()

            assertEquals(1, countInTask("occ-medicine", anchoredLabel))
            assertEquals(0, countInTask("occ-laundry", anchoredLabel))
        }

    @Test
    fun `AC-35 Week leaves the anchor icon out while the Anchor icon detail is off`() =
        runComposeUiTest {
            show(WeekDetailsDto(anchorIcon = false))

            onNodeWithTag(WeekTags.task("occ-medicine")).assertExists()
            assertEquals(0, countInTask("occ-medicine", anchoredLabel))
        }

    // Energy per task (default off)

    @Test
    fun `AC-35 Week leaves energy out while the Energy detail is off as by default`() =
        runComposeUiTest {
            show()

            val energy = runBlocking { getString(Res.string.next_energy, 3) }
            onNodeWithTag(WeekTags.task("occ-medicine")).assertExists()
            assertEquals(0, countInTask("occ-medicine", hasText(energy, substring = true)))
        }

    @Test
    fun `AC-35 Week shows each task's energy while the Energy detail is on`() =
        runComposeUiTest {
            show(WeekDetailsDto(energy = true))

            val three = runBlocking { getString(Res.string.next_energy, 3) }
            val two = runBlocking { getString(Res.string.next_energy, 2) }
            assertEquals(1, countInTask("occ-medicine", hasText(three, substring = true)))
            assertEquals(1, countInTask("occ-car", hasText(two, substring = true)))
        }

    // Priority mark (default off)

    @Test
    fun `AC-35 Week leaves the priority mark out while the Priority mark detail is off as by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(WeekTags.task("occ-medicine")).assertExists()
            assertEquals(0, tagCount(WeekTags.priority("occ-medicine")))
        }

    @Test
    fun `AC-35 Week marks a High priority task while the Priority mark detail is on`() =
        runComposeUiTest {
            show(WeekDetailsDto(priorityMark = true))

            val markNode = onNodeWithTag(WeekTags.priority("occ-medicine"), useUnmergedTree = true)
            assertEquals(text(Res.string.priority_mark_high), markNode.screenReaderLabel())
            assertEquals(0, tagCount(WeekTags.priority("occ-laundry")))
        }
}
