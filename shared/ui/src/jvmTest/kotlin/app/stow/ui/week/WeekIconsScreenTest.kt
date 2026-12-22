package app.stow.ui.week

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.api.WeekDetailsDto
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.planner.LoadLevel
import app.stow.ui.PictureChecks.assertDecorative
import app.stow.ui.PictureChecks.assertNothingReads
import app.stow.ui.PictureChecks.countTag
import app.stow.ui.PictureChecks.waitForOne
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_type_household
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-27c: the Week view's "Vis ikoner" switch (spec 003 AC-35 "Icons", AC-52). Off by default; while it is on
 * each task in a day's row has its pictogram, or its type icon when it has none, as a small picture (24 dp) in
 * front of its title. The picture is decorative: screen readers skip it. Which picture is chosen is pinned by
 * [app.stow.ui.pictogram.TaskPictureTest]. Compose UI tests on the JVM target (CI only).
 *
 * The week: today morning pills (pictogram "medicine"); Thursday laundry (Household, no pictogram).
 *
 * API assumed (names chosen here):
 * - `WeekDetailsDto.icons: Boolean = false` (`shared/api`, see `ViewSettingsDtoTest`).
 * - `TodayRow.type` and `TodayRow.pictogram` (`shared/client`, see `RowPictureTest`).
 * - `WeekTags.picture(occurrenceId)`: the picture of that task (the image itself, so its size is the picture's
 *   size), inside the node tagged `WeekTags.task(occurrenceId)`.
 *
 * Not pinned: pictures in an opened day, in the waiting list and in the expired list.
 */
@OptIn(ExperimentalTestApi::class)
class WeekIconsScreenTest {
    private val recorder = RecordingWeekActions()

    private val pills =
        TodayRow(
            "occ-pills",
            "task-pills",
            TODAY,
            TODAY,
            null,
            "Morgenpiller",
            1,
            10,
            null,
            Priority.NORMAL,
            false,
            type = TaskType.DAILY_CARE,
            pictogram = "medicine",
        )
    private val laundry =
        pills.copy(
            occurrenceId = "occ-laundry",
            taskId = "task-laundry",
            repeatDate = THURSDAY,
            date = THURSDAY,
            title = "Vasketøj",
            type = TaskType.HOUSEHOLD,
            pictogram = null,
        )

    private val iconsOn = WeekDetailsDto(icons = true)

    private fun week(details: WeekDetailsDto): Week {
        val days =
            (0 until 7).map { offset ->
                val date = day(offset)
                val rows =
                    when (date) {
                        TODAY -> listOf(pills)
                        THURSDAY -> listOf(laundry)
                        else -> emptyList()
                    }
                WeekDay(date, date.dayOfWeek, rows.size, LoadLevel.ROOM_LEFT, emptyList(), rows)
            }
        return Week(days, waitingCount = 0, expiredCount = 0, details = details)
    }

    private fun ComposeUiTest.show(details: WeekDetailsDto = WeekDetailsDto()) =
        setContent { WeekScreen(WeekState(week(details)), recorder) }

    private fun ComposeUiTest.picture(occurrenceId: String): SemanticsNodeInteraction =
        onNodeWithTag(WeekTags.picture(occurrenceId), useUnmergedTree = true)

    /** The task of [occurrenceId] and every node in it. */
    private fun taskOf(occurrenceId: String): SemanticsMatcher {
        val task = hasTestTag(WeekTags.task(occurrenceId))
        return task or hasAnyAncestor(task)
    }

    @Test
    fun `AC-35 Week shows no pictures while Vis ikoner is off as by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(WeekTags.task("occ-pills")).assertExists()
            assertEquals(0, countTag(WeekTags.picture("occ-pills")))
            assertEquals(0, countTag(WeekTags.picture("occ-laundry")))
        }

    @Test
    fun `AC-35 Week shows the pictogram of a task that has one while Vis ikoner is on`() =
        runComposeUiTest {
            show(iconsOn)

            waitForOne(WeekTags.picture("occ-pills"))
        }

    @Test
    fun `AC-35 Week shows the type icon of a task without a pictogram while Vis ikoner is on`() =
        runComposeUiTest {
            show(iconsOn)

            waitForOne(WeekTags.picture("occ-laundry"))
        }

    @Test
    fun `AC-35 Week puts each picture inside its own task`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(WeekTags.picture("occ-laundry"))

            val inTask = hasAnyAncestor(hasTestTag(WeekTags.task("occ-laundry")))
            onNode(hasTestTag(WeekTags.picture("occ-laundry")) and inTask, useUnmergedTree = true).assertExists()
        }

    @Test
    fun `AC-35 Week draws the pictures 24 dp large`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(WeekTags.picture("occ-pills"))
            waitForOne(WeekTags.picture("occ-laundry"))

            picture("occ-pills").assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
            picture("occ-laundry").assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
        }

    @Test
    fun `AC-35 Week draws the picture in front of the title`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(WeekTags.picture("occ-pills"))

            val picture = picture("occ-pills").getBoundsInRoot()
            val inTask = hasAnyAncestor(hasTestTag(WeekTags.task("occ-pills")))
            val title = onNode(hasText("Morgenpiller", substring = true) and inTask, useUnmergedTree = true)
            val bounds = title.getBoundsInRoot()
            assertTrue(picture.right <= bounds.left, "picture $picture is not in front of the title $bounds")
        }

    @Test
    fun `AC-35 Week keeps the pictogram from the screen reader so the title is read once`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(WeekTags.picture("occ-pills"))

            picture("occ-pills").assertDecorative()
            assertNothingReads("medicine", scope = taskOf("occ-pills"))
        }

    @Test
    fun `AC-35 Week keeps the type icon from the screen reader`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(WeekTags.picture("occ-laundry"))

            picture("occ-laundry").assertDecorative()
            val household = runBlocking { getString(Res.string.task_type_household) }
            assertNothingReads(null, scope = taskOf("occ-laundry"), alsoNot = listOf(household))
        }
}
