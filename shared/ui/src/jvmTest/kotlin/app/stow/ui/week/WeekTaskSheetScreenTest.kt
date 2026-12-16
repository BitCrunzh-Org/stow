package app.stow.ui.week

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.ui.next.NextFixtures.TODAY
import app.stow.ui.week.WeekUiFixtures.THURSDAY
import app.stow.ui.week.WeekUiFixtures.day
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-26 tapping a task in a Week row opens the task sheet (spec 003 AC-37), as Compose UI tests on the JVM
 * target. The screen is stateless; the taps go to `WeekActions` (see [RecordingWeekActions]).
 *
 * API (names chosen here): `WeekActions` gains `fun openTask(row: TodayRow)`; the app opens the task sheet
 * for it. A tap on the day's heading still opens the day (AC-30), and a long press still drags (AC-31).
 */
@OptIn(ExperimentalTestApi::class)
class WeekTaskSheetScreenTest {
    private val actions = RecordingWeekActions()
    private val taps: List<String> get() = actions.taps

    private fun row(
        name: String,
        title: String,
        date: LocalDate,
        time: LocalTime? = null,
    ) = TodayRow("occ-$name", "task-$name", date, date, time, title, 2, 30, null, Priority.NORMAL, false)

    private val laundry = row("laundry", "Vasketøj", TODAY)
    private val bank = row("bank", "Ringe til banken", THURSDAY, LocalTime(10, 0))

    private val week =
        Week(
            days =
                (0..6).map { offset ->
                    val date = day(offset)
                    val rows = listOf(laundry, bank).filter { it.date == date }
                    WeekDay(date, date.dayOfWeek, rows.size, null, emptyList(), rows)
                },
            waitingCount = 0,
            expiredCount = 0,
        )

    @Test
    fun `AC-37 tapping a task in today's row opens the task sheet for it`() =
        runComposeUiTest {
            setContent { WeekScreen(WeekState(week), actions) }

            onNodeWithTag(WeekTags.task(laundry.occurrenceId)).performClick()

            assertEquals(listOf("open task occ-laundry"), taps)
        }

    @Test
    fun `AC-37 tapping a task on a later day opens the task sheet for it`() =
        runComposeUiTest {
            setContent { WeekScreen(WeekState(week), actions) }

            onNodeWithTag(WeekTags.task(bank.occurrenceId)).performClick()

            assertEquals(listOf("open task occ-bank"), taps)
        }

    @Test
    fun `AC-37 tapping a day's heading still opens the day and not a task sheet`() =
        runComposeUiTest {
            setContent { WeekScreen(WeekState(week), actions) }

            onNodeWithTag(WeekTags.dayHeading(THURSDAY)).performClick()

            assertEquals(listOf("open $THURSDAY"), taps)
        }
}
