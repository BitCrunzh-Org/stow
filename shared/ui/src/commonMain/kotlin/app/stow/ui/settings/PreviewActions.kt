package app.stow.ui.settings

import app.stow.client.views.ExpiredEntry
import app.stow.client.views.ExpiredFilter
import app.stow.client.views.TodayRow
import app.stow.client.views.WaitingEntry
import app.stow.ui.next.NextActions
import app.stow.ui.next.PostponeActions
import app.stow.ui.next.UndoOffer
import app.stow.ui.today.PushActions
import app.stow.ui.today.TodayActions
import app.stow.ui.today.TodayRowActions
import app.stow.ui.week.DayChoiceActions
import app.stow.ui.week.ExpiredActions
import app.stow.ui.week.MarkActions
import app.stow.ui.week.MoveChoiceActions
import app.stow.ui.week.WaitingActions
import app.stow.ui.week.WeekActions
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime

// The views in the settings preview (AC-35) show sample tasks: every tap there does nothing.

private object NoPostponeActions : PostponeActions {
    override fun closePostpone() = Unit

    override fun later(minutes: Int) = Unit

    override fun pickTime(time: LocalTime) = Unit

    override fun anotherDay() = Unit

    override fun skip() = Unit
}

internal object NoNextActions : NextActions, PostponeActions by NoPostponeActions {
    override fun done() = Unit

    override fun postpone() = Unit

    override fun undo() = Unit

    override fun undoGone() = Unit

    override fun tickSubtask(subtaskId: String) = Unit

    override fun answerDone(done: Boolean) = Unit
}

private object NoPushActions : PushActions {
    override fun openPush() = Unit

    override fun cancelPush() = Unit

    override fun confirmPush() = Unit

    override fun undoPush() = Unit

    override fun pushMessageShown() = Unit
}

private object NoTodayRowActions : TodayRowActions {
    override fun tick(row: TodayRow) = Unit

    override fun untick(row: TodayRow) = Unit

    override fun openTask(row: TodayRow) = Unit

    override fun postpone(row: TodayRow) = Unit

    override fun skipEarlier(row: TodayRow) = Unit
}

private object NoMoveChoiceActions : MoveChoiceActions {
    override fun moveChoice(row: TodayRow) = Unit

    override fun chooseDay(date: LocalDate) = Unit

    override fun closeDayChoice() = Unit
}

internal object NoTodayActions :
    TodayActions,
    PostponeActions by NoPostponeActions,
    PushActions by NoPushActions,
    TodayRowActions by NoTodayRowActions,
    MoveChoiceActions by NoMoveChoiceActions {
    override fun tickGone(offer: UndoOffer) = Unit

    override fun undo() = Unit

    override fun undoGone() = Unit

    override fun toggleDone() = Unit

    override fun toggleEarlier() = Unit

    override fun dayBefore() = Unit

    override fun dayAfter() = Unit

    override fun backToToday() = Unit

    override fun showCalendar(shown: Boolean) = Unit

    override fun addAt(
        day: LocalDate,
        time: LocalTime,
    ) = Unit
}

private object NoDayChoiceActions : DayChoiceActions, MoveChoiceActions by NoMoveChoiceActions {
    override fun placeChoice(entry: WaitingEntry) = Unit

    override fun answerUnanchor(yes: Boolean) = Unit
}

private object NoWaitingActions : WaitingActions {
    override fun openWaiting() = Unit

    override fun closeWaiting() = Unit

    override fun letGo(entry: WaitingEntry) = Unit

    override fun undo() = Unit

    override fun undoGone() = Unit
}

private object NoExpiredActions : ExpiredActions {
    override fun openExpired() = Unit

    override fun closeExpired() = Unit

    override fun filterExpired(filter: ExpiredFilter) = Unit

    override fun replan(entry: ExpiredEntry) = Unit
}

private object NoMarkActions : MarkActions {
    override fun openMark(occurrenceId: String) = Unit

    override fun closeMark() = Unit

    override fun undoMove() = Unit
}

internal object NoWeekActions :
    WeekActions,
    DayChoiceActions by NoDayChoiceActions,
    WaitingActions by NoWaitingActions,
    ExpiredActions by NoExpiredActions,
    MarkActions by NoMarkActions {
    override fun openDay(date: LocalDate) = Unit

    override fun openTask(row: TodayRow) = Unit

    override fun done(row: TodayRow) = Unit

    override fun untick(row: TodayRow) = Unit

    override fun tickGone(offer: UndoOffer) = Unit

    override fun drag(
        occurrenceId: String,
        toDate: LocalDate,
    ) = Unit
}
