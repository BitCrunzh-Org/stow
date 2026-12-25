package app.stow.ui.today

import kotlinx.datetime.LocalTime

/**
 * Test tags of the Today view and the push screen; never shown to the user.
 * The Postpone sheet keeps the Next view's tags.
 */
@Suppress("TooManyFunctions") // One for each kind of item in the view.
object TodayTags {
    const val GROUP_WITH_TIME = "today-group-with-time"
    const val GROUP_ANY_TIME = "today-group-any-time"
    const val GROUP_DONE = "today-group-done"
    const val GROUP_EARLIER = "today-group-earlier"

    /** The date at the top, and the arrows beside it (AC-40). */
    const val DAY_TITLE = "today-day-title"
    const val DAY_BEFORE = "today-day-before"
    const val DAY_AFTER = "today-day-after"

    /** "I dag", on every other day. */
    const val BACK_TO_TODAY = "today-back-to-today"

    /** The heading over an earlier day's tasks that are not marked. */
    const val GROUP_NOT_MARKED = "today-group-not-marked"

    /** The line on an earlier day with nothing. */
    const val NOTHING = "today-nothing"

    /** The fold arrow in the "Tidligere" heading's line. */
    const val EARLIER_ARROW = "today-earlier-arrow"

    /** The fold arrow in the Done heading's line. */
    const val DONE_ARROW = "today-done-arrow"
    const val UNDO = "today-undo"
    const val PUSH = "today-push"
    const val PUSH_LOADING = "push-loading"
    const val PUSH_MOVING = "push-moving"
    const val PUSH_STAYING = "push-staying"
    const val PUSH_SOURCE_LOCAL = "push-source-local"
    const val PUSH_CONFIRM = "push-confirm"
    const val PUSH_CANCEL = "push-cancel"
    const val PUSH_UNDO = "push-undo"
    const val PUSH_MESSAGE = "push-message"
    const val SHOW_LIST = "today-show-list"
    const val SHOW_CALENDAR = "today-show-calendar"
    const val CALENDAR = "today-calendar"
    const val OPEN_STRIP = "today-open-strip"
    const val LOAD = "today-load"

    /** Every busy row of the list (AC-35 "Busy time"); one per busy block. */
    const val BUSY_ROW = "today-busy-row"

    /** The card of occurrence [occurrenceId]. */
    fun row(occurrenceId: String): String = "today-row-$occurrenceId"

    /** The round tick of occurrence [occurrenceId]'s row. */
    fun tick(occurrenceId: String): String = "today-tick-$occurrenceId"

    /** Move on occurrence [occurrenceId]'s card. */
    fun moveButton(occurrenceId: String): String = "today-move-$occurrenceId"

    /** The priority mark in occurrence [occurrenceId]'s row. */
    fun priority(occurrenceId: String): String = "today-priority-$occurrenceId"

    /** The picture in occurrence [occurrenceId]'s row while "Vis ikoner" is on (AC-35 "Icons"). */
    fun picture(occurrenceId: String): String = "today-picture-$occurrenceId"

    /** The moved mark in occurrence [occurrenceId]'s row. */
    fun movedMark(occurrenceId: String): String = "today-moved-mark-$occurrenceId"

    /** Skip on occurrence [occurrenceId]'s row in "Tidligere" or on an earlier day. */
    fun skip(occurrenceId: String): String = "today-skip-$occurrenceId"

    /** The empty calendar slot starting at [time]. */
    fun slot(time: LocalTime): String = "today-slot-$time"

    /** The busy block starting at [start]. */
    fun busy(start: LocalTime): String = "today-busy-$start"

    /** The shaded rest after the busy block starting at [start]. */
    fun rest(start: LocalTime): String = "today-rest-$start"

    /** Occurrence [occurrenceId] on the calendar timeline. */
    fun calendarTask(occurrenceId: String): String = "today-calendar-task-$occurrenceId"
}
