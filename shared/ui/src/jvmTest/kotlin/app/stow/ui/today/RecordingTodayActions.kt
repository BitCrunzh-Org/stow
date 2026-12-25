package app.stow.ui.today

import app.stow.client.views.TodayRow
import app.stow.ui.next.UndoOffer
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

/**
 * [TodayActions] that write down every tap in [taps] as a short line, such as
 * `tick occ-laundry`, `calendar true`, `add 2026-12-15 17:00` or
 * `open task occ-laundry`, for the Today screen tests (T-21, T-22, T-26, T-41, T-43, T-44).
 */
class RecordingTodayActions : TodayActions {
    val taps = mutableListOf<String>()

    private fun tap(name: String) {
        taps += name
    }

    override fun tick(row: TodayRow) = tap("tick ${row.occurrenceId}")

    override fun untick(row: TodayRow) = tap("untick ${row.occurrenceId}")

    override fun tickGone(offer: UndoOffer) = tap("tick gone ${offer.clientActionId}")

    override fun openTask(row: TodayRow) = tap("open task ${row.occurrenceId}")

    override fun skipEarlier(row: TodayRow) = tap("skip earlier ${row.occurrenceId}")

    override fun postpone(row: TodayRow) = tap("postpone ${row.occurrenceId}")

    override fun moveChoice(row: TodayRow) = tap("move choice ${row.occurrenceId}")

    override fun chooseDay(date: LocalDate) = tap("choose $date")

    override fun closeDayChoice() = tap("close choice")

    override fun closePostpone() = tap("close")

    override fun later(minutes: Int) = tap("later $minutes")

    override fun pickTime(time: LocalTime) = tap("pick $time")

    override fun anotherDay() = tap("another day")

    override fun skip() = tap("skip")

    override fun undo() = tap("undo")

    override fun undoGone() = tap("undo gone")

    override fun toggleDone() = tap("toggle done")

    override fun toggleEarlier() = tap("toggle earlier")

    override fun openPush() = tap("open push")

    override fun cancelPush() = tap("cancel push")

    override fun confirmPush() = tap("confirm push")

    override fun undoPush() = tap("undo push")

    override fun pushMessageShown() = tap("message shown")

    override fun dayBefore() = tap("day before")

    override fun dayAfter() = tap("day after")

    override fun backToToday() = tap("back to today")

    override fun showCalendar(shown: Boolean) = tap("calendar $shown")

    override fun addAt(
        day: LocalDate,
        time: LocalTime,
    ) = tap("add $day $time")
}
