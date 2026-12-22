package app.stow.ui.next

/** Test tags of the Next view; never shown to the user. */
object NextTags {
    const val TITLE = "next-title"

    /** The shown task's picture while "Vis ikoner" is on (AC-35 "Icons"). */
    const val PICTURE = "next-picture"
    const val DUE = "next-due"
    const val ANCHOR = "next-anchor"
    const val ENERGY = "next-energy"
    const val PRIORITY = "next-priority"
    const val NOTE = "next-note"
    const val MOVED_MARK = "next-moved-mark"
    const val THEN = "next-then"
    const val DONE_COUNT = "next-done-count"
    const val NOTHING_LEFT = "next-nothing-left"
    const val CALM_IMAGE = "next-calm-image"
    const val DONE = "next-done"
    const val POSTPONE = "next-postpone"
    const val PICK_TIME = "postpone-pick-time"
    const val ANOTHER_DAY = "postpone-another-day"
    const val SKIP = "postpone-skip"
    const val UNDO = "next-undo"
    const val PROBLEM = "postpone-problem"

    /** The Later today choice of [minutes] in the Postpone sheet. */
    fun later(minutes: Int): String = "postpone-later-$minutes"
}
