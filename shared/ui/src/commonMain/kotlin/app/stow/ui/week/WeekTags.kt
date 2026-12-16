package app.stow.ui.week

import kotlinx.datetime.LocalDate

/** Test tags of the Week view, the waiting list and an opened day; never shown to the user. */
object WeekTags {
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

    /** Occurrence [occurrenceId] in its day's row. */
    fun task(occurrenceId: String): String = "week-task-$occurrenceId"

    /** [date] in the day choice. */
    fun choose(date: LocalDate): String = "week-choose-$date"

    /** The waiting list's entry of occurrence [occurrenceId]: title and since when. */
    fun waiting(occurrenceId: String): String = "week-waiting-$occurrenceId"

    /** "Sæt på en dag" for occurrence [occurrenceId]. */
    fun place(occurrenceId: String): String = "week-place-$occurrenceId"

    /** "Lad den gå" for occurrence [occurrenceId]. */
    fun letGo(occurrenceId: String): String = "week-let-go-$occurrenceId"
}
