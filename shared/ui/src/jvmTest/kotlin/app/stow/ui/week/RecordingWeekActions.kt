package app.stow.ui.week

import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.ui.next.UndoOffer
import kotlinx.datetime.LocalDate

/**
 * [WeekActions] that write down every tap in [taps] as a short line, such as `open 2026-12-17`,
 * `drag occ-laundry 2026-12-16` or `let go occ-mowing`, for the Week screen tests (T-23, T-24, T-26, T-41, T-43).
 * Each expired-list filter reported is also kept whole in [filters].
 */
class RecordingWeekActions : WeekActions {
    val taps = mutableListOf<String>()
    val filters = mutableListOf<ExpiredFilter>()

    private fun tap(name: String) {
        taps += name
    }

    override fun openDay(date: LocalDate) = tap("open $date")

    override fun openTask(row: TodayRow) = tap("open task ${row.occurrenceId}")

    override fun done(row: TodayRow) = tap("done ${row.occurrenceId}")

    override fun untick(row: TodayRow) = tap("untick ${row.occurrenceId}")

    override fun tickGone(offer: UndoOffer) = tap("tick gone ${offer.clientActionId}")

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

    override fun openExpired() = tap("open expired")

    override fun closeExpired() = tap("close expired")

    override fun filterExpired(filter: ExpiredFilter) {
        filters += filter
        tap("filter")
    }

    override fun replan(entry: ExpiredEntry) = tap("replan ${entry.occurrenceId}")

    override fun openMark(occurrenceId: String) = tap("open mark $occurrenceId")

    override fun closeMark() = tap("close mark")

    override fun undoMove() = tap("undo move")
}
