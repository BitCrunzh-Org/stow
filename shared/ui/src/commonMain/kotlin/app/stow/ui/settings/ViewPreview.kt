package app.stow.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.client.views.BusyItem
import app.stow.client.views.Next
import app.stow.client.views.Today
import app.stow.client.views.TodayRow
import app.stow.client.views.Week
import app.stow.client.views.WeekDay
import app.stow.domain.Priority
import app.stow.domain.TaskType
import app.stow.planner.LoadLevel
import app.stow.ui.next.NextScreen
import app.stow.ui.next.NextState
import app.stow.ui.resources.Res
import app.stow.ui.resources.sample_doctor
import app.stow.ui.resources.sample_laundry
import app.stow.ui.resources.sample_medicine
import app.stow.ui.resources.sample_shopping
import app.stow.ui.resources.settings_preview
import app.stow.ui.today.PushScreenState
import app.stow.ui.today.TodayScreen
import app.stow.ui.today.TodayState
import app.stow.ui.week.WeekScreen
import app.stow.ui.week.WeekState
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.plus
import org.jetbrains.compose.resources.stringResource

/** The preview's height: room for the top of the view, so the switches stay close by. */
private val PREVIEW_HEIGHT = 360.dp

/** The day the sample tasks are on; Today shows its date and Week its weekday. */
private val SAMPLE_DAY = LocalDate.parse("2026-03-02")

/** The push screen stays closed in the preview. */
private val NoPush = PushScreenState()

/** A sample busy block without a title on the first sample day, so the Busy time switches show (AC-35). */
private val SAMPLE_BUSY =
    BusyItem(
        start = LocalTime(hour = 12, minute = 0),
        end = LocalTime(hour = 13, minute = 0),
        restUntil = LocalTime(hour = 13, minute = 0),
        title = null,
    )

/** How many days the Week preview shows. */
private const val SAMPLE_WEEK_DAYS = 3

/**
 * The live preview of [view] with [settings] (AC-35): the view's own screen with sample tasks, so it looks and
 * reads like the real view; taps in it do nothing.
 */
@Composable
internal fun ViewPreview(
    settings: ViewSettingsDto,
    view: AppViewDto,
) {
    Text(
        stringResource(Res.string.settings_preview),
        Modifier.padding(top = 16.dp),
        style = MaterialTheme.typography.titleSmall,
    )
    Surface(
        Modifier.fillMaxWidth().height(PREVIEW_HEIGHT).testTag(SettingsTags.PREVIEW),
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        val rows = sampleRows()
        when (view) {
            AppViewDto.NEXT -> NextScreen(NextState(next = sampleNext(settings, rows)), NoNextActions)
            AppViewDto.TODAY -> TodayScreen(TodayState(today = sampleToday(settings, rows)), NoPush, NoTodayActions)
            AppViewDto.WEEK -> WeekScreen(WeekState(week = sampleWeek(settings, rows)), NoWeekActions)
        }
    }
}

/**
 * Four sample tasks on [SAMPLE_DAY]: two at set times (the first Anchored), two any time; [SAMPLE_BUSY] at noon.
 * The first two have a pictogram and the last two only a type, so "Vis ikoner" shows both kinds (AC-35 "Icons").
 */
@Composable
private fun sampleRows(): List<TodayRow> =
    listOf(
        sampleRow("1", stringResource(Res.string.sample_medicine), LocalTime(hour = 8, minute = 0), energy = 1)
            .copy(anchored = true, type = TaskType.DAILY_CARE, pictogram = "medicine"),
        sampleRow("2", stringResource(Res.string.sample_doctor), LocalTime(hour = 10, minute = 0), energy = 2)
            .copy(type = TaskType.APPOINTMENT, pictogram = "doctor_1a"),
        sampleRow("3", stringResource(Res.string.sample_laundry), null, energy = 3)
            .copy(priority = Priority.HIGH, type = TaskType.HOUSEHOLD),
        sampleRow("4", stringResource(Res.string.sample_shopping), null, energy = 2),
    )

private fun sampleRow(
    id: String,
    title: String,
    time: LocalTime?,
    energy: Int,
): TodayRow =
    TodayRow(
        occurrenceId = "sample-$id",
        taskId = "sample-$id",
        repeatDate = SAMPLE_DAY,
        date = SAMPLE_DAY,
        time = time,
        title = title,
        energy = energy,
        durationMinutes = 30,
        note = null,
        priority = Priority.NORMAL,
        anchored = false,
    )

private fun sampleNext(
    settings: ViewSettingsDto,
    rows: List<TodayRow>,
): Next = Next(task = rows[0], then = rows[1], doneCount = 2, details = settings.next)

private fun sampleToday(
    settings: ViewSettingsDto,
    rows: List<TodayRow>,
): Today =
    Today(
        withTime = rows.take(2),
        anyTime = rows.drop(2),
        done = emptyList(),
        earlierNotMarked = emptyList(),
        calendarOn = settings.calendarOn,
        calendar = null,
        load = LoadLevel.ROOM_LEFT.takeIf { settings.today.dayLoad },
        showPush = false,
        day = SAMPLE_DAY,
        details = settings.today,
        busy = listOf(SAMPLE_BUSY).takeIf { settings.today.busyTime }.orEmpty(),
    )

private fun sampleWeek(
    settings: ViewSettingsDto,
    rows: List<TodayRow>,
): Week {
    val perDay = listOf(rows.dropLast(1), listOf(rows.last()), emptyList())
    val loads = listOf(LoadLevel.FULL, LoadLevel.ROOM_LEFT, LoadLevel.ROOM_LEFT)
    val days =
        (0 until SAMPLE_WEEK_DAYS).map { index ->
            val date = SAMPLE_DAY.plus(index, DateTimeUnit.DAY)
            val dayRows = perDay[index].map { it.copy(date = date, repeatDate = date) }
            WeekDay(
                date = date,
                dayOfWeek = date.dayOfWeek,
                taskCount = dayRows.size.takeIf { settings.week.tasksPerDay },
                load = loads[index].takeIf { settings.week.dayLoad },
                birthdays = emptyList(),
                rows = dayRows,
                busy = listOf(SAMPLE_BUSY).takeIf { index == 0 && settings.week.busyTime }.orEmpty(),
            )
        }
    return Week(days = days, waitingCount = 0, expiredCount = 0, details = settings.week)
}
