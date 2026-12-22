package app.stow.ui.week

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.day_thursday
import app.stow.ui.resources.day_tuesday
import app.stow.ui.week.WeekUiFixtures.FRIDAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * T-27b Week day headings (spec 003 AC-30 as changed by the owner on 2026-12-22): days are clearly
 * separated from each other, and a day's heading line looks clearly different from its task titles (the
 * spec's example: a tinted heading band in bold, the tasks below it in regular text). Compose UI tests on
 * the JVM target.
 *
 * The week: Tuesday 15 to Monday 21 December 2026. Today laundry and medicine at 20:00; Wednesday empty;
 * Thursday the car wash and shopping; Friday the bank.
 *
 * Structure pinned (existing tags, see [WeekScreenTest]): `WeekTags.day(date)` is the day's own section
 * (heading and its tasks), `WeekTags.dayHeading(date)` its heading, read as a heading by a screen reader,
 * `WeekTags.task(occurrenceId)` a task row, not a heading.
 *
 * Readings chosen: "clearly different" is pinned as the day's name being drawn bold (SemiBold or heavier,
 * set on the text's style) while task titles are drawn regular (lighter than SemiBold); the tint is not
 * pinned (colours are left to the theme). "Clearly separated" is pinned as each day being its own section,
 * the sections not overlapping, with at least 8 dp between one day's section and the next.
 */
@OptIn(ExperimentalTestApi::class)
class WeekDayHeadingsScreenTest {
    private val recorder = RecordingWeekActions()

    private fun text(resource: StringResource): String = runBlocking { getString(resource) }

    private fun row(
        name: String,
        title: String,
        date: LocalDate,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, false)

    private val laundry = row("laundry", "Vasketøj", TODAY)
    private val medicine = row("medicine", "Medicin", TODAY, LocalTime(20, 0))
    private val car = row("car", "Vaske bil", THURSDAY)
    private val shop = row("shop", "Handle ind", THURSDAY)
    private val bank = row("bank", "Ringe til banken", FRIDAY)

    private val rowsByOffset = mapOf(0 to listOf(medicine, laundry), 2 to listOf(car, shop), 3 to listOf(bank))

    private val week: Week =
        Week(
            days =
                (0..6).map { offset ->
                    val date = day(offset)
                    val rows = rowsByOffset[offset].orEmpty()
                    WeekDay(date, date.dayOfWeek, rows.size, LoadLevel.ROOM_LEFT, emptyList(), rows)
                },
            waitingCount = 0,
            expiredCount = 0,
        )

    private fun ComposeUiTest.show() = setContent { WeekScreen(WeekState(week), recorder) }

    private val isHeading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    /** The weight the text node matching [matcher] (unmerged tree) is drawn in. */
    private fun ComposeUiTest.weightOf(matcher: SemanticsMatcher): FontWeight {
        val node = onNode(matcher, useUnmergedTree = true).fetchSemanticsNode()
        val getLayout = assertNotNull(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action)
        val layouts = mutableListOf<TextLayoutResult>()
        getLayout(layouts)
        return layouts
            .first()
            .layoutInput.style.fontWeight ?: FontWeight.Normal
    }

    private fun dayNameIn(
        date: LocalDate,
        name: StringResource,
    ) = hasText(text(name), substring = true) and hasAnyAncestor(hasTestTag(WeekTags.dayHeading(date)))

    private fun titleIn(row: TodayRow) =
        hasText(row.title, substring = true) and hasAnyAncestor(hasTestTag(WeekTags.task(row.occurrenceId)))

    @Test
    fun `AC-30 each day's heading is read as a heading by a screen reader`() =
        runComposeUiTest {
            show()

            (0..6).forEach { offset ->
                val heading = onNodeWithTag(WeekTags.dayHeading(day(offset))).fetchSemanticsNode()
                assertTrue(isHeading.matches(heading), "the heading of day $offset is not a heading")
            }
        }

    @Test
    fun `AC-30 a task row is not read as a heading`() =
        runComposeUiTest {
            show()

            listOf(laundry, medicine, car, shop, bank).forEach { row ->
                val node = onNodeWithTag(WeekTags.task(row.occurrenceId)).fetchSemanticsNode()
                assertTrue(!isHeading.matches(node), "${row.title} is read as a heading")
            }
        }

    @Test
    fun `AC-30 each day is its own section with its heading on top and its tasks below it`() =
        runComposeUiTest {
            show()

            val section = onNodeWithTag(WeekTags.day(THURSDAY)).getUnclippedBoundsInRoot()
            val heading = onNodeWithTag(WeekTags.dayHeading(THURSDAY)).getUnclippedBoundsInRoot()
            assertTrue(heading.top >= section.top && heading.bottom <= section.bottom, "the heading is in its day")
            listOf(car, shop).forEach { row ->
                val task = onNodeWithTag(WeekTags.task(row.occurrenceId)).getUnclippedBoundsInRoot()
                assertTrue(task.top >= section.top && task.bottom <= section.bottom, "${row.title} is in its day")
                assertTrue(heading.bottom <= task.top + 1.dp, "${row.title} is below the heading, not in it")
            }
        }

    @Test
    fun `AC-30 days are separated from each other by a gap`() =
        runComposeUiTest {
            show()

            (0 until 6).forEach { offset ->
                val upper = onNodeWithTag(WeekTags.day(day(offset))).getUnclippedBoundsInRoot()
                val lower = onNodeWithTag(WeekTags.day(day(offset + 1))).getUnclippedBoundsInRoot()
                val gap = lower.top - upper.bottom
                assertTrue(gap >= 8.dp, "day $offset and day ${offset + 1} are only $gap apart")
            }
        }

    @Test
    fun `AC-30 a day's name in its heading is drawn bold`() =
        runComposeUiTest {
            show()

            listOf(TODAY to Res.string.day_tuesday, THURSDAY to Res.string.day_thursday).forEach { (date, name) ->
                val weight = weightOf(dayNameIn(date, name))
                assertTrue(weight >= FontWeight.SemiBold, "the day's name on $date is drawn in $weight")
            }
        }

    @Test
    fun `AC-30 task titles under a day's heading are drawn in regular text`() =
        runComposeUiTest {
            show()

            listOf(laundry, car, bank).forEach { row ->
                val weight = weightOf(titleIn(row))
                assertTrue(weight < FontWeight.SemiBold, "${row.title} is drawn in $weight")
            }
        }
}
