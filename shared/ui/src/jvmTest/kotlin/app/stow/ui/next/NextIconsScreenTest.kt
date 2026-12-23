package app.stow.ui.next

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsEqualTo
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.api.NextDetailsDto
import app.stow.client.views.Next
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
 * T-27c: the Next view's "Vis ikoner" switch (spec 003 AC-35 "Icons", AC-52). Off by default; while it is on the
 * shown task has its pictogram, or its type icon when it has none, as a large picture (64 dp) above its title.
 * The picture is decorative: screen readers skip it, so the title is not read twice. Which picture is chosen is
 * pinned by [app.stow.ui.pictogram.TaskPictureTest]. Compose UI tests on the JVM target (CI only).
 *
 * API assumed (names chosen here):
 * - `NextDetailsDto.icons: Boolean = false` (`shared/api`, see `ViewSettingsDtoTest`).
 * - `TodayRow.type` and `TodayRow.pictogram` (`shared/client`, see `RowPictureTest`).
 * - `NextTags.PICTURE`: the shown task's picture (the image itself, so its size is the picture's size).
 *
 * Not pinned: whether the "Then:" line shows a picture.
 */
@OptIn(ExperimentalTestApi::class)
class NextIconsScreenTest {
    private val noActions =
        object : NextActions {
            override fun done() = Unit

            override fun postpone() = Unit

            override fun closePostpone() = Unit

            override fun later(minutes: Int) = Unit

            override fun pickTime(time: LocalTime) = Unit

            override fun anotherDay() = Unit

            override fun skip() = Unit

            override fun undo() = Unit

            override fun undoGone() = Unit

            override fun tickSubtask(subtaskId: String) = Unit

            override fun answerDone(done: Boolean) = Unit
        }

    /** Morning pills at 08:00 with the Mulberry "medicine" pictogram (words "Medicin", "tage medicin"). */
    private val medicine =
        TodayRow(
            occurrenceId = "occ-medicine",
            taskId = "task-medicine",
            repeatDate = TODAY,
            date = TODAY,
            time = LocalTime(8, 0),
            title = "Morgenpiller",
            energy = 2,
            durationMinutes = 30,
            note = null,
            priority = Priority.NORMAL,
            anchored = false,
            type = TaskType.DAILY_CARE,
            pictogram = "medicine",
        )

    /** Laundry, a Household task without a pictogram. */
    private val laundry =
        medicine.copy(
            occurrenceId = "occ-laundry",
            taskId = "task-laundry",
            time = null,
            title = "Vasketøj",
            type = TaskType.HOUSEHOLD,
            pictogram = null,
        )

    private val iconsOn = NextDetailsDto(icons = true)

    private fun ComposeUiTest.show(
        details: NextDetailsDto = NextDetailsDto(),
        row: TodayRow = medicine,
    ) = setContent { NextScreen(NextState(next = Next(row, null, null, details)), noActions) }

    @Test
    fun `AC-35 Next shows no picture while Vis ikoner is off as by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(NextTags.TITLE).assertExists()
            assertEquals(0, countTag(NextTags.PICTURE))
        }

    @Test
    fun `AC-35 Next shows the task's pictogram while Vis ikoner is on`() =
        runComposeUiTest {
            show(iconsOn)

            waitForOne(NextTags.PICTURE)
        }

    @Test
    fun `AC-35 Next shows the type icon of a task without a pictogram while Vis ikoner is on`() =
        runComposeUiTest {
            show(iconsOn, row = laundry)

            waitForOne(NextTags.PICTURE)
        }

    @Test
    fun `AC-35 Next shows no picture for a task with a pictogram while Vis ikoner is off`() =
        runComposeUiTest {
            show(NextDetailsDto(icons = false), row = medicine)

            onNodeWithTag(NextTags.TITLE).assertExists()
            assertEquals(0, countTag(NextTags.PICTURE))
        }

    @Test
    fun `AC-35 Next draws the picture 64 dp large`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(NextTags.PICTURE)

            onNodeWithTag(NextTags.PICTURE, useUnmergedTree = true)
                .assertWidthIsEqualTo(64.dp)
                .assertHeightIsEqualTo(64.dp)
        }

    @Test
    fun `AC-35 Next draws the picture above the title`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(NextTags.PICTURE)

            val picture = onNodeWithTag(NextTags.PICTURE, useUnmergedTree = true).getBoundsInRoot()
            val title = onNodeWithTag(NextTags.TITLE, useUnmergedTree = true).getBoundsInRoot()
            assertTrue(picture.bottom <= title.top, "picture $picture is not above the title $title")
        }

    @Test
    fun `AC-35 Next keeps the pictogram from the screen reader so the title is read once`() =
        runComposeUiTest {
            show(iconsOn)
            waitForOne(NextTags.PICTURE)

            onNodeWithTag(NextTags.PICTURE, useUnmergedTree = true).assertDecorative()
            assertNothingReads("medicine", scope = hasAnyAncestor(isRoot()))
        }

    @Test
    fun `AC-35 Next keeps the type icon from the screen reader`() =
        runComposeUiTest {
            show(iconsOn, row = laundry)
            waitForOne(NextTags.PICTURE)

            onNodeWithTag(NextTags.PICTURE, useUnmergedTree = true).assertDecorative()
            val household = runBlocking { getString(Res.string.task_type_household) }
            assertNothingReads(null, scope = hasAnyAncestor(isRoot()), alsoNot = listOf(household))
        }
}
