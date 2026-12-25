package app.stow.ui.week

import app.stow.client.views.ExpiredReasonKind
import app.stow.domain.Priority
import app.stow.domain.TaskType
import kotlinx.datetime.LocalDate

/** Test tags of the Week view, the waiting and expired lists, the moved mark and an opened day; never shown. */
object WeekTags :
    TaskCardTags,
    WaitingTags,
    ExpiredTags {
    const val ASK = "week-ask"
    const val ASK_YES = "week-ask-yes"
    const val ASK_NO = "week-ask-no"
    const val DAY_CHOICE = "week-day-choice"
    const val DAY_CHOICE_CLOSE = "week-day-choice-close"
    const val WAITING_LINE = "week-waiting-line"
    const val WAITING_LIST = "week-waiting-list"
    const val WAITING_CLOSE = "week-waiting-close"
    const val UNDO = "week-undo"
    const val DAY_TITLE = "week-day-title"
    const val DAY_BACK = "week-day-back"
    const val EXPIRED_LINE = "week-expired-line"
    const val EXPIRED_LIST = "week-expired-list"
    const val EXPIRED_CLOSE = "week-expired-close"
    const val EXPIRED_NONE = "week-expired-none"
    const val FILTER_LAST_WEEK = "week-filter-last-week"
    const val MARK_SHEET = "week-mark-sheet"
    const val MARK_UNDO = "week-mark-undo"
    const val MARK_CLOSE = "week-mark-close"

    /** The whole row of [date], where a dragged task is dropped. */
    fun day(date: LocalDate): String = "week-day-$date"

    /** The heading of [date]'s row: name, count, load and birthdays; a tap opens the day. */
    fun dayHeading(date: LocalDate): String = "week-day-heading-$date"

    /** The number of tasks on [date]. */
    fun count(date: LocalDate): String = "week-count-$date"

    /** The load of [date] in words. */
    fun load(date: LocalDate): String = "week-load-$date"

    /** The birthdays on [date]. */
    fun birthdays(date: LocalDate): String = "week-birthdays-$date"

    /** [date] in the day choice. */
    fun choose(date: LocalDate): String = "week-choose-$date"

    /** The priority mark on occurrence [occurrenceId] in its day's row. */
    fun priority(occurrenceId: String): String = "week-priority-$occurrenceId"

    /** The picture of occurrence [occurrenceId] in its day's row while "Vis ikoner" is on (AC-35 "Icons"). */
    fun picture(occurrenceId: String): String = "week-picture-$occurrenceId"

    /** The moved mark on occurrence [occurrenceId] in its day's row. */
    fun movedMark(occurrenceId: String): String = "week-moved-mark-$occurrenceId"
}

/** Test tags of a task's card (AC-29a), part of [WeekTags]. */
interface TaskCardTags {
    /** The card of occurrence [occurrenceId] in its day's row. */
    fun task(occurrenceId: String): String = "week-task-$occurrenceId"

    /** The round tick on occurrence [occurrenceId]'s card. */
    fun tick(occurrenceId: String): String = "week-tick-$occurrenceId"

    /** Move on occurrence [occurrenceId]'s card. */
    fun moveButton(occurrenceId: String): String = "week-move-$occurrenceId"
}

/** Test tags of the waiting list (AC-32), part of [WeekTags]. */
interface WaitingTags {
    /** The waiting list's entry of occurrence [occurrenceId]: title and since when. */
    fun waiting(occurrenceId: String): String = "week-waiting-$occurrenceId"

    /** "Sæt på en dag" for occurrence [occurrenceId]. */
    fun place(occurrenceId: String): String = "week-place-$occurrenceId"

    /** "Lad den gå" for occurrence [occurrenceId]. */
    fun letGo(occurrenceId: String): String = "week-let-go-$occurrenceId"
}

/** Test tags of the expired list (AC-33), part of [WeekTags]. */
interface ExpiredTags {
    /** The expired list's entry of occurrence [occurrenceId]: title, reason and date. */
    fun expired(occurrenceId: String): String = "week-expired-$occurrenceId"

    /** "Planlæg igen" for occurrence [occurrenceId]. */
    fun replan(occurrenceId: String): String = "week-replan-$occurrenceId"

    /** The expired list's filter chip of [type]. */
    fun filterType(type: TaskType): String = "week-filter-type-$type"

    /** The expired list's filter chip of [priority]. */
    fun filterPriority(priority: Priority): String = "week-filter-priority-$priority"

    /** The expired list's filter chip of [kind]. */
    fun filterReason(kind: ExpiredReasonKind): String = "week-filter-reason-$kind"
}
