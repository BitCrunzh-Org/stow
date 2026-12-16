package app.stow.ui.task

/** Test tags of a task's move history; never shown to the user. */
object HistoryTags {
    const val TITLE = "history-title"
    const val LIST = "history-list"
    const val EMPTY = "history-empty"
    const val CLOSE = "history-close"

    /** Move [moveId]: its days, why and who, one item. */
    fun row(moveId: Long): String = "history-row-$moveId"

    /** Undo on move [moveId]. */
    fun undo(moveId: Long): String = "history-undo-$moveId"
}
