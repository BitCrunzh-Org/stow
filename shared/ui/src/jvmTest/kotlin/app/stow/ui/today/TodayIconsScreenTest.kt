package app.stow.ui.today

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
import app.stow.api.TodayDetailsDto
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.ui.PictureChecks.assertDecorative
import app.stow.ui.PictureChecks.assertNothingReads
import app.stow.ui.PictureChecks.countTag
import app.stow.ui.PictureChecks.waitForOne
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_type_household
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * T-27c: the Today view's "Vis ikoner" switch (spec 003 AC-35 "Icons", AC-52). Off by default; while it is on
 * each task row has its pictogram, or its type icon when it has none, as a small picture (24 dp) in front of its
 * title. The picture is decorative: screen readers skip it. Which picture is chosen is pinned by
 * [app.stow.ui.pictogram.TaskPictureTest]. Compose UI tests on the JVM target (CI only), list layout.
 *
 * The day: morning pills at 08:00 (pictogram "medicine") and laundry any time (Household, no pictogram).
 *
 * API assumed (names chosen here):
 * - `TodayDetailsDto.icons: Boolean = false` (`shared/api`, see `ViewSettingsDtoTest`).
 * - `TodayRow.type` and `TodayRow.pictogram` (`shared/client`, see `RowPictureTest`).
 * - `TodayTags.picture(occurrenceId)`: the picture in that task's row (the image itself, so its size is the
 *   picture's size), inside the node tagged `TodayTags.row(occurrenceId)`.
 *
 * Not pinned: pictures on the calendar layout, in the Done group and in "Tidligere".
 */
@OptIn(ExperimentalTestApi::class)
class TodayIconsScreenTest {
    private val recorder = RecordingTodayActions()

    private val pills =
        TodayRow(
            "occ-pills",
            "task-pills",
            TODAY,
            TODAY,
            LocalTime(8, 0),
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
            time = null,
            title = "Vasketøj",
            type = TaskType.HOUSEHOLD,
            pictogram = null,
        )

    private val iconsOn = TodayDetailsDto(icons = true)

    private fun today(details: TodayDetailsDto) =
        Today(
            withTime = listOf(pills),
            anyTime = listOf(laundry),
            done = emptyList(),
            earlierNotMarked = emptyList(),
            calendarOn = true,
            calendar = null,
            load = null,
            showPush = false,
            day = TODAY,
            details = details,
        )

    private fun ComposeUiTest.show(details: TodayDetailsDto = TodayDetailsDto()) =
        setContent { TodayScreen(TodayState(today(details)), PushScreenState(), recorder) }

    private fun ComposeUiTest.picture(occurrenceId: String): SemanticsNodeInteraction =
        onNodeWithTag(TodayTags.picture(occurrenceId), useUnmergedTree = true)

    /** The row of [occurrenceId] and every node in it. */
    private fun rowOf(occurrenceId: String): SemanticsMatcher {
        val row = hasTestTag(TodayTags.row(occurrenceId))
        return row or hasAnyAncestor(row)
    }

    /** The text node of [title] inside the row of [occurrenceId]. */
    private fun ComposeUiTest.titleIn(
        occurrenceId: String,
        title: String,
    ): SemanticsNodeInteraction {
        val inRow = hasAnyAncestor(hasTestTag(TodayTags.row(occurrenceId)))
        return onNode(hasText(title, substring = true) and inRow, useUnmergedTree = true)
    }

    @Test
    fun `AC-35 Today shows no pictures while Vis ikoner is off as by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(TodayTags.row("occ-pills")).assertExists()
            assertEquals(0, countTag(TodayTags.picture("occ-pills")))
            assertEquals(0, countTag(TodayTags.picture("occ-laundry")))
        }

    @Test
    fun `AC-35 Today shows the pictogram in the row of a task that has one while Vis ikoner is on`() =
        runComposeUiTest {
            show(iconsOn)

            waitForOne(TodayTags.picture("occ-pills"))
            assertEquals(1, countTag(TodayTags.picture("occ-pills")))
        }

    @Test
    fun `AC-35 Today shows the type icon in the row of a task without a pictogram while Vis ikoner is on`() =
        runComposeUiTest {
            show(iconsOn)

            waitForOne(TodayTags.picture("occ-laundry"))
        }

    @Test
    fun `AC-35 Today puts each picture inside its own task's row`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(TodayTags.picture("occ-pills"))

            val inPillsRow = hasAnyAncestor(hasTestTag(TodayTags.row("occ-pills")))
            onNode(hasTestTag(TodayTags.picture("occ-pills")) and inPillsRow, useUnmergedTree = true).assertExists()
        }

    @Test
    fun `AC-35 Today draws the pictures 24 dp large`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(TodayTags.picture("occ-pills"))
            waitForOne(TodayTags.picture("occ-laundry"))

            picture("occ-pills").assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
            picture("occ-laundry").assertWidthIsEqualTo(24.dp).assertHeightIsEqualTo(24.dp)
        }

    @Test
    fun `AC-35 Today draws the picture in front of the title`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(TodayTags.picture("occ-laundry"))

            val picture = picture("occ-laundry").getBoundsInRoot()
            val title = titleIn("occ-laundry", "Vasketøj").getBoundsInRoot()
            assertTrue(picture.right <= title.left, "picture $picture is not in front of the title $title")
        }

    @Test
    fun `AC-35 Today keeps the pictogram from the screen reader so the title is read once`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(TodayTags.picture("occ-pills"))

            picture("occ-pills").assertDecorative()
            assertNothingReads("medicine", scope = rowOf("occ-pills"))
        }

    @Test
    fun `AC-35 Today keeps the type icon from the screen reader`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(TodayTags.picture("occ-laundry"))

            picture("occ-laundry").assertDecorative()
            val household = runBlocking { getString(Res.string.task_type_household) }
            assertNothingReads(null, scope = rowOf("occ-laundry"), alsoNot = listOf(household))
        }
}
