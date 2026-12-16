package app.stow.ui.week

import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import kotlinx.datetime.LocalDate

/**
 * [WeekActions] that write down every tap in [taps] as a short line, such as `open 2026-12-17`,
 * `drag occ-laundry 2026-12-16` or `let go occ-mowing`, for the Week screen tests (T-23).
 */
class RecordingWeekActions : WeekActions {
    val taps = mutableListOf<String>()

    private fun tap(name: String) {
        taps += name
    }

    override fun openDay(date: LocalDate) = tap("open $date")

    override fun drag(
        occurrenceId: String,
        toDate: LocalDate,
    ) = tap("drag $occurrenceId $toDate")

    override fun moveChoice(row: TodayRow) = tap("move choice ${row.occurrenceId}")

    override fun placeChoice(entry: WaitingEntry) = tap("place choice ${entry.occurrenceId}")

    override fun chooseDay(date: LocalDate) = tap("choose $date")

    override fun closeDayChoice() = tap("close choice")

    override fun answerUnanchor(yes: Boolean) = tap("unanchor $yes")

    override fun openWaiting() = tap("open waiting")

    override fun closeWaiting() = tap("close waiting")

    override fun letGo(entry: WaitingEntry) = tap("let go ${entry.occurrenceId}")

    override fun undo() = tap("undo")

    override fun undoGone() = tap("undo gone")
}
