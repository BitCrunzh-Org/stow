package app.stow.ui.week

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import app.stow.api.WeekDetailsDto
import app.stow.client.views.BusyItem
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_busy
import app.stow.ui.resources.week_busy_range
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.WEDNESDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-27a: Week "Busy time" (spec 003 AC-35 as updated for OQ-18 #121): each day row shows that day's busy blocks
 * as time ranges only ("Optaget 8–15"), without titles. Only while the Week "Busy time" switch is on (off by
 * default). Compose UI tests on the JVM target (CI only).
 *
 * The week: today (Tuesday) school 08:00 to 14:00 titled "Skole" (private) and therapy 16:30 to 17:15 titled
 * "Terapi"; Wednesday school 08:00 to 14:00 without a title; Thursday nothing busy. Today has one task.
 *
 * API added (names chosen here):
 * - `WeekDay.busy: List<BusyItem>` (`shared/client`, see `BusyDetailsTest`), filled while the switch is on.
 * - Danish string `week_busy_range` ("Optaget %1$s–%2$s"), one text per busy block in the day's row, with the
 *   start and end time as hours without leading zero and without minutes on the hour ("8", "14"), else hour and
 *   minutes ("16:30", "17:15").
 * The screen also checks `Week.details.busyTime` itself, so busy items with the switch off draw nothing.
 */
@OptIn(ExperimentalTestApi::class)
class WeekBusyTimeScreenTest {
    private val recorder = RecordingWeekActions()

    private val laundry =
        TodayRow("occ-laundry", "task-laundry", TODAY, TODAY, null, "Vasketøj", 2, 30, null, Priority.NORMAL, false)

    private val school = BusyItem(LocalTime(8, 0), LocalTime(14, 0), LocalTime(15, 0), "Skole")
    private val therapy = BusyItem(LocalTime(16, 30), LocalTime(17, 15), LocalTime(17, 15), "Terapi")
    private val untitledSchool = school.copy(title = null)

    private fun week(details: WeekDetailsDto): Week {
        val days =
            (0 until 7).map { offset ->
                val date = day(offset)
                val busy =
                    when (date) {
                        TODAY -> listOf(school, therapy)
                        WEDNESDAY -> listOf(untitledSchool)
                        else -> emptyList()
                    }
                val rows = if (date == TODAY) listOf(laundry) else emptyList()
                WeekDay(date, date.dayOfWeek, rows.size, LoadLevel.ROOM_LEFT, emptyList(), rows, busy = busy)
            }
        return Week(days, waitingCount = 0, expiredCount = 0, details = details)
    }

    private fun ComposeUiTest.show(details: WeekDetailsDto = WeekDetailsDto()) =
        setContent { WeekScreen(WeekState(week(details)), recorder) }

    private val busyOn = WeekDetailsDto(busyTime = true)

    private fun range(
        start: String,
        end: String,
    ): String = runBlocking { getString(Res.string.week_busy_range, start, end) }

    /** The nodes matching [matcher] inside the row of [date]. */
    private fun ComposeUiTest.countInDay(
        date: LocalDate,
        matcher: SemanticsMatcher,
    ): Int {
        val inDay = hasAnyAncestor(hasTestTag(WeekTags.day(date)))
        return onAllNodes(matcher and inDay, useUnmergedTree = true).fetchSemanticsNodes().size
    }

    private val optaget get() = runBlocking { getString(Res.string.today_busy) }

    @Test
    fun `AC-35 Week shows no busy time while Busy time is off as by default`() =
        runComposeUiTest {
            show()

            onNodeWithTag(WeekTags.day(TODAY)).assertExists()
            assertEquals(0, countInDay(TODAY, hasText(optaget, substring = true)))
            assertEquals(0, countInDay(WEDNESDAY, hasText(optaget, substring = true)))
        }

    @Test
    fun `AC-35 Week shows a busy block as Optaget with its time range while Busy time is on`() =
        runComposeUiTest {
            show(busyOn)

            assertEquals("Optaget 8–14", range("8", "14"))
            assertEquals(1, countInDay(WEDNESDAY, hasText(range("8", "14"))))
        }

    @Test
    fun `AC-35 Week shows each of the day's busy blocks as its own time range`() =
        runComposeUiTest {
            show(busyOn)

            assertEquals(1, countInDay(TODAY, hasText(range("8", "14"))))
            assertEquals(1, countInDay(TODAY, hasText(range("16:30", "17:15"))))
        }

    @Test
    fun `AC-35 Week shows busy time without titles also when the block has one`() =
        runComposeUiTest {
            show(busyOn)

            assertEquals(0, countInDay(TODAY, hasText("Skole", substring = true)))
            assertEquals(0, countInDay(TODAY, hasText("Terapi", substring = true)))
        }

    @Test
    fun `AC-35 Week shows no busy time on a day without it`() =
        runComposeUiTest {
            show(busyOn)

            onNodeWithTag(WeekTags.day(THURSDAY)).assertExists()
            assertEquals(0, countInDay(THURSDAY, hasText(optaget, substring = true)))
        }

    @Test
    fun `AC-35 Week keeps the day's tasks next to its busy time`() =
        runComposeUiTest {
            show(busyOn)

            onNodeWithTag(WeekTags.task("occ-laundry")).assertExists()
        }
}
