package app.stow.ui.today

/**
 * Test tags of the Today view and the push screen; never shown to the user.
 * The Postpone sheet keeps the Next view's tags.
 */
object TodayTags {
    const val GROUP_NOW = "today-group-now"
    const val GROUP_AT_SET_TIMES = "today-group-at-set-times"
    const val GROUP_ANY_TIME = "today-group-any-time"
    const val GROUP_DONE = "today-group-done"
    const val GROUP_EARLIER = "today-group-earlier"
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

    /** The row of occurrence [occurrenceId]. */
    fun row(occurrenceId: String): String = "today-row-$occurrenceId"

    /** The round tick of occurrence [occurrenceId]'s row. */
    fun tick(occurrenceId: String): String = "today-tick-$occurrenceId"
}
